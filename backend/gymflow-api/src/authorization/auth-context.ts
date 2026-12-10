import {
  createParamDecorator,
  type ExecutionContext,
  SetMetadata,
} from '@nestjs/common';
import type { Request } from 'express';
import type { PermissionKey } from './permission-catalog.js';

/**
 * Server-derived request identity. Built by JwtAuthGuard from the DB session row,
 * never from client-supplied gymId/branchId/role values.
 */
export interface AuthContext {
  userId: string;
  sessionId: string;
  gymId: string;
  gymUserId: string;
  roleKey: string;
  permissions: ReadonlySet<string>;
  /** true = may access every branch of gymId. */
  allBranches: boolean;
  /** Explicit branch grants (only meaningful when allBranches is false). */
  branchIds: readonly string[];
  isPlatformAdmin: boolean;
}

export type AuthenticatedRequest = Request & { auth?: AuthContext };

export const IS_PUBLIC_KEY = 'gymflow:isPublic';
export const PERMISSIONS_KEY = 'gymflow:permissions';

/** Route needs no access token (login, refresh, health). */
export const Public = () => SetMetadata(IS_PUBLIC_KEY, true);

/** Caller must hold ALL listed permissions in the current gym. */
export const RequirePermissions = (...permissions: PermissionKey[]) =>
  SetMetadata(PERMISSIONS_KEY, permissions);

export const CurrentAuth = createParamDecorator(
  (_: unknown, ctx: ExecutionContext): AuthContext => {
    const req = ctx.switchToHttp().getRequest<AuthenticatedRequest>();
    if (!req.auth) {
      // Programming error: route is missing the global auth guard or is marked @Public().
      throw new Error('CurrentAuth used on a route without authentication');
    }
    return req.auth;
  },
);

/** Prisma `where` fragment restricting branches to those the caller may access. */
export function branchScope(auth: AuthContext): {
  gymId: string;
  id?: { in: string[] };
} {
  return auth.allBranches
    ? { gymId: auth.gymId }
    : { gymId: auth.gymId, id: { in: [...auth.branchIds] } };
}
