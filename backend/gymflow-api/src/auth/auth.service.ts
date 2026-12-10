import { HttpStatus, Injectable } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { AuditActions, AuditService } from '../audit/audit.service.js';
import { ApiError } from '../common/errors/api-error.js';
import type { RequestMeta } from '../common/http/request-meta.js';
import type { AppEnv } from '../config/env.js';
import { PrismaService } from '../database/prisma.service.js';
import type { AuthContext } from '../authorization/auth-context.js';
import type {
  LoginDto,
  MeResponseDto,
  TokenResponseDto,
} from './dto/auth.dto.js';
import { PasswordService } from './password.service.js';
import {
  loadSessionWithContext,
  sessionInvalidReason,
  toAuthContext,
} from './session-loader.js';
import { TokenService } from './token.service.js';

const DAY_MS = 24 * 60 * 60 * 1000;

@Injectable()
export class AuthService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly passwords: PasswordService,
    private readonly tokens: TokenService,
    private readonly audit: AuditService,
    private readonly config: ConfigService<AppEnv, true>,
  ) {}

  async login(dto: LoginDto, meta: RequestMeta): Promise<TokenResponseDto> {
    const email = dto.email.trim().toLowerCase();
    const user = await this.prisma.user.findFirst({
      where: { email, deletedAt: null },
    });

    const passwordOk = user
      ? await this.passwords.verify(user.passwordHash, dto.password)
      : await this.passwords.verifyAgainstDummy(dto.password);

    if (!user || !passwordOk || user.status !== 'ACTIVE') {
      await this.audit.record({
        action: AuditActions.LOGIN_FAILED,
        actorUserId: user?.id ?? null,
        metadata: {
          reason: !user
            ? 'unknown_email'
            : !passwordOk
              ? 'bad_password'
              : 'user_inactive',
        },
        meta,
      });
      // Same response for every failure so attackers cannot enumerate accounts.
      throw ApiError.unauthorized(
        'INVALID_CREDENTIALS',
        'Email or password is incorrect',
      );
    }

    const memberships = await this.prisma.gymUser.findMany({
      where: {
        userId: user.id,
        status: 'ACTIVE',
        deletedAt: null,
        gym: { status: 'ACTIVE', deletedAt: null },
      },
      include: { gym: true },
      orderBy: { createdAt: 'asc' },
    });

    let membership = memberships[0];
    if (dto.gymSlug) {
      membership = memberships.find((m) => m.gym.slug === dto.gymSlug)!;
      if (!membership) {
        await this.audit.record({
          action: AuditActions.LOGIN_FAILED,
          actorUserId: user.id,
          metadata: { reason: 'gym_access_denied' },
          meta,
        });
        throw ApiError.forbidden(
          'GYM_ACCESS_DENIED',
          'You do not have access to this gym',
        );
      }
    } else if (memberships.length === 0) {
      await this.audit.record({
        action: AuditActions.LOGIN_FAILED,
        actorUserId: user.id,
        metadata: { reason: 'no_gym_access' },
        meta,
      });
      throw ApiError.forbidden(
        'NO_GYM_ACCESS',
        'Your account is not linked to an active gym',
      );
    } else if (memberships.length > 1) {
      throw new ApiError(
        HttpStatus.CONFLICT,
        'GYM_SELECTION_REQUIRED',
        'Select which gym to sign in to',
        {
          gyms: memberships.map((m) => ({
            slug: m.gym.slug,
            name: m.gym.name,
          })),
        },
      );
    }

    const now = new Date();
    const sessionExpiresAt = new Date(now.getTime() + this.sessionMaxAgeMs);
    const refreshToken = TokenService.generateRefreshToken();
    const refreshExpiresAt = this.refreshExpiry(now, sessionExpiresAt);

    const session = await this.prisma.$transaction(async (tx) => {
      const created = await tx.userSession.create({
        data: {
          userId: user.id,
          gymId: membership.gymId,
          gymUserId: membership.id,
          deviceId: dto.deviceId ?? null,
          deviceName: dto.deviceName ?? null,
          userAgent: meta.userAgent,
          ipAddress: meta.ipAddress,
          expiresAt: sessionExpiresAt,
        },
      });
      await tx.refreshToken.create({
        data: {
          sessionId: created.id,
          tokenHash: TokenService.hashRefreshToken(refreshToken),
          expiresAt: refreshExpiresAt,
        },
      });
      await tx.user.update({
        where: { id: user.id },
        data: { lastLoginAt: now },
      });
      await this.audit.record(
        {
          action: AuditActions.LOGIN_SUCCEEDED,
          gymId: membership.gymId,
          actorUserId: user.id,
          entityType: 'UserSession',
          entityId: created.id,
          meta,
        },
        tx,
      );
      return created;
    });

    return this.buildTokenResponse(session.id, refreshToken, refreshExpiresAt);
  }

  /**
   * Rotates a refresh token. Each token is single-use: presenting a used/revoked token is
   * treated as theft and revokes the whole session (all devices holding that session's tokens).
   */
  async refresh(
    rawToken: string,
    meta: RequestMeta,
  ): Promise<TokenResponseDto> {
    const tokenHash = TokenService.hashRefreshToken(rawToken);
    const existing = await this.prisma.refreshToken.findUnique({
      where: { tokenHash },
      include: { session: true },
    });
    if (!existing) {
      throw ApiError.unauthorized(
        'INVALID_REFRESH_TOKEN',
        'Refresh token is invalid',
      );
    }

    if (existing.usedAt || existing.revokedAt) {
      await this.handleReuse(
        existing.sessionId,
        existing.session.userId,
        existing.session.gymId,
        meta,
      );
    }

    const now = new Date();
    if (existing.expiresAt <= now) {
      throw ApiError.unauthorized(
        'REFRESH_TOKEN_EXPIRED',
        'Your session has expired. Please sign in again.',
      );
    }

    const session = await loadSessionWithContext(
      this.prisma,
      existing.sessionId,
    );
    const invalid = session
      ? sessionInvalidReason(session, now)
      : 'SESSION_REVOKED';
    if (!session || invalid) {
      if (session && !session.revokedAt && invalid !== 'SESSION_EXPIRED') {
        await this.revokeSession(session.id, invalid!.toLowerCase());
      }
      throw ApiError.unauthorized(
        invalid!,
        'Your session is no longer valid. Please sign in again.',
      );
    }

    const newToken = TokenService.generateRefreshToken();
    const newExpiresAt = this.refreshExpiry(now, session.expiresAt);

    const rotated = await this.prisma.$transaction(async (tx) => {
      // Conditional update closes the race where two requests present the same token at once.
      const claimed = await tx.refreshToken.updateMany({
        where: { id: existing.id, usedAt: null, revokedAt: null },
        data: { usedAt: now },
      });
      if (claimed.count !== 1) return false;

      const next = await tx.refreshToken.create({
        data: {
          sessionId: session.id,
          tokenHash: TokenService.hashRefreshToken(newToken),
          expiresAt: newExpiresAt,
        },
      });
      await tx.refreshToken.update({
        where: { id: existing.id },
        data: { replacedById: next.id },
      });
      await tx.userSession.update({
        where: { id: session.id },
        data: { lastUsedAt: now },
      });
      await this.audit.record(
        {
          action: AuditActions.TOKEN_REFRESHED,
          gymId: session.gymId,
          actorUserId: session.userId,
          entityType: 'UserSession',
          entityId: session.id,
          meta,
        },
        tx,
      );
      return true;
    });

    if (!rotated) {
      await this.handleReuse(session.id, session.userId, session.gymId, meta);
    }
    return this.buildTokenResponse(session.id, newToken, newExpiresAt);
  }

  async logout(auth: AuthContext, meta: RequestMeta): Promise<void> {
    await this.revokeSession(auth.sessionId, 'logout');
    await this.audit.record({
      action: AuditActions.LOGOUT,
      gymId: auth.gymId,
      actorUserId: auth.userId,
      entityType: 'UserSession',
      entityId: auth.sessionId,
      meta,
    });
  }

  async me(auth: AuthContext): Promise<MeResponseDto> {
    const session = await loadSessionWithContext(this.prisma, auth.sessionId);
    if (!session) throw ApiError.unauthorized();
    return this.describeSession(session);
  }

  // ---------------------------------------------------------------------------

  private get sessionMaxAgeMs(): number {
    return this.config.get('SESSION_MAX_AGE_DAYS', { infer: true }) * DAY_MS;
  }

  private refreshExpiry(now: Date, sessionExpiresAt: Date): Date {
    const ttl =
      this.config.get('REFRESH_TOKEN_TTL_DAYS', { infer: true }) * DAY_MS;
    return new Date(Math.min(now.getTime() + ttl, sessionExpiresAt.getTime()));
  }

  private async handleReuse(
    sessionId: string,
    userId: string,
    gymId: string,
    meta: RequestMeta,
  ): Promise<never> {
    await this.revokeSession(sessionId, 'refresh_token_reuse');
    await this.audit.record({
      action: AuditActions.REFRESH_TOKEN_REUSE_DETECTED,
      gymId,
      actorUserId: userId,
      entityType: 'UserSession',
      entityId: sessionId,
      meta,
    });
    throw ApiError.unauthorized(
      'REFRESH_TOKEN_REUSED',
      'This sign-in was ended for security reasons. Please sign in again.',
    );
  }

  private async revokeSession(
    sessionId: string,
    reason: string,
  ): Promise<void> {
    const now = new Date();
    await this.prisma.$transaction([
      this.prisma.userSession.updateMany({
        where: { id: sessionId, revokedAt: null },
        data: { revokedAt: now, revokedReason: reason },
      }),
      this.prisma.refreshToken.updateMany({
        where: { sessionId, revokedAt: null },
        data: { revokedAt: now },
      }),
    ]);
  }

  private async buildTokenResponse(
    sessionId: string,
    refreshToken: string,
    refreshExpiresAt: Date,
  ): Promise<TokenResponseDto> {
    const session = await loadSessionWithContext(this.prisma, sessionId);
    if (!session) throw ApiError.unauthorized();
    const access = await this.tokens.signAccessToken(
      session.userId,
      session.id,
    );
    return {
      tokenType: 'Bearer',
      accessToken: access.token,
      accessTokenExpiresAt: access.expiresAt.toISOString(),
      refreshToken,
      refreshTokenExpiresAt: refreshExpiresAt.toISOString(),
      // describeSession returns a plain object literal (DTO class is only a type), so no prototype is lost.
      // oxlint-disable-next-line typescript/no-misused-spread
      ...(await this.describeSession(session)),
    };
  }

  private async describeSession(
    session: NonNullable<Awaited<ReturnType<typeof loadSessionWithContext>>>,
  ): Promise<MeResponseDto> {
    const ctx = toAuthContext(session);
    const branches = await this.prisma.branch.findMany({
      where: {
        gymId: ctx.gymId,
        deletedAt: null,
        isActive: true,
        ...(ctx.allBranches ? {} : { id: { in: [...ctx.branchIds] } }),
      },
      select: { id: true, name: true, code: true },
      orderBy: { name: 'asc' },
    });
    return {
      sessionId: session.id,
      user: {
        id: session.user.id,
        email: session.user.email,
        fullName: session.user.fullName,
      },
      gym: {
        id: session.gym.id,
        name: session.gym.name,
        slug: session.gym.slug,
        timezone: session.gym.timezone,
        defaultCurrency: session.gym.defaultCurrency,
      },
      role: { key: session.gymUser.role.key, name: session.gymUser.role.name },
      permissions: [...ctx.permissions].sort(),
      allBranches: ctx.allBranches,
      branches,
    };
  }
}
