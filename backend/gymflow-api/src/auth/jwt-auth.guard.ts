import {
  type CanActivate,
  type ExecutionContext,
  Injectable,
} from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import { ApiError } from '../common/errors/api-error.js';
import { PrismaService } from '../database/prisma.service.js';
import {
  type AuthenticatedRequest,
  IS_PUBLIC_KEY,
} from '../authorization/auth-context.js';
import { TokenService } from './token.service.js';
import {
  loadSessionWithContext,
  sessionInvalidReason,
  toAuthContext,
} from './session-loader.js';

/**
 * Global guard. Verifies the access JWT, then loads the session from PostgreSQL so that
 * logout, revocation, suspension and permission changes take effect immediately.
 */
@Injectable()
export class JwtAuthGuard implements CanActivate {
  constructor(
    private readonly reflector: Reflector,
    private readonly tokens: TokenService,
    private readonly prisma: PrismaService,
  ) {}

  async canActivate(context: ExecutionContext): Promise<boolean> {
    const isPublic = this.reflector.getAllAndOverride<boolean>(IS_PUBLIC_KEY, [
      context.getHandler(),
      context.getClass(),
    ]);
    if (isPublic) return true;

    const req = context.switchToHttp().getRequest<AuthenticatedRequest>();
    const header = req.headers.authorization;
    if (!header?.startsWith('Bearer ')) throw ApiError.unauthorized();

    const payload = await this.tokens.verifyAccessToken(header.slice(7).trim());
    if (!payload)
      throw ApiError.unauthorized(
        'INVALID_ACCESS_TOKEN',
        'Access token is invalid or expired',
      );

    const session = await loadSessionWithContext(this.prisma, payload.sid);
    if (!session || session.userId !== payload.sub) {
      throw ApiError.unauthorized(
        'INVALID_ACCESS_TOKEN',
        'Access token is invalid or expired',
      );
    }
    const reason = sessionInvalidReason(session);
    if (reason)
      throw ApiError.unauthorized(
        reason,
        'Your session is no longer valid. Please sign in again.',
      );

    req.auth = toAuthContext(session);
    return true;
  }
}
