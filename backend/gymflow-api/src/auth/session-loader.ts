import type { PrismaService } from '../database/prisma.service.js';
import type { AuthContext } from '../authorization/auth-context.js';

/** Prisma include shape used wherever a session must be turned into an AuthContext. */
export const SESSION_CONTEXT_INCLUDE = {
  user: true,
  gym: true,
  gymUser: {
    include: {
      role: { include: { permissions: { include: { permission: true } } } },
      branches: true,
    },
  },
} as const;

type LoadedSession = NonNullable<
  Awaited<ReturnType<typeof loadSessionWithContext>>
>;

export function loadSessionWithContext(
  prisma: PrismaService,
  sessionId: string,
) {
  return prisma.userSession.findUnique({
    where: { id: sessionId },
    include: SESSION_CONTEXT_INCLUDE,
  });
}

export type SessionInvalidReason =
  | 'SESSION_REVOKED'
  | 'SESSION_EXPIRED'
  | 'USER_INACTIVE'
  | 'GYM_INACTIVE'
  | 'GYM_ACCESS_REVOKED';

/** Every condition that must hold for a session to be usable right now. */
export function sessionInvalidReason(
  s: LoadedSession,
  now = new Date(),
): SessionInvalidReason | null {
  if (s.revokedAt) return 'SESSION_REVOKED';
  if (s.expiresAt <= now) return 'SESSION_EXPIRED';
  if (s.user.deletedAt || s.user.status !== 'ACTIVE') return 'USER_INACTIVE';
  if (s.gym.deletedAt || s.gym.status !== 'ACTIVE') return 'GYM_INACTIVE';
  if (
    s.gymUser.deletedAt ||
    s.gymUser.status !== 'ACTIVE' ||
    s.gymUser.gymId !== s.gymId
  ) {
    return 'GYM_ACCESS_REVOKED';
  }
  return null;
}

export function toAuthContext(s: LoadedSession): AuthContext {
  return {
    userId: s.userId,
    sessionId: s.id,
    gymId: s.gymId,
    gymUserId: s.gymUserId,
    roleKey: s.gymUser.role.key,
    permissions: new Set(
      s.gymUser.role.permissions.map((rp) => rp.permission.key),
    ),
    allBranches: s.gymUser.allBranches,
    branchIds: s.gymUser.branches.map((b) => b.branchId),
    isPlatformAdmin: s.user.isPlatformAdmin,
  };
}
