import type { ExecutionContext } from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import { HttpException } from '@nestjs/common';
import type { AuthContext } from './auth-context.js';
import { IS_PUBLIC_KEY, PERMISSIONS_KEY, branchScope } from './auth-context.js';
import { PermissionsGuard } from './permissions.guard.js';

function ctx(
  meta: Record<string, unknown>,
  auth?: Partial<AuthContext>,
): {
  guard: PermissionsGuard;
  context: ExecutionContext;
} {
  const reflector = {
    getAllAndOverride: (key: string) => meta[key],
  } as unknown as Reflector;
  const context = {
    getHandler: () => () => undefined,
    getClass: () => class {},
    switchToHttp: () => ({ getRequest: () => ({ auth }) }),
  } as unknown as ExecutionContext;
  return { guard: new PermissionsGuard(reflector), context };
}

const baseAuth: AuthContext = {
  userId: 'u',
  sessionId: 's',
  gymId: 'g',
  gymUserId: 'gu',
  roleKey: 'receptionist',
  permissions: new Set(['gym.read', 'branches.read']),
  allBranches: false,
  branchIds: ['b1'],
  isPlatformAdmin: false,
};

describe('PermissionsGuard', () => {
  it('allows public routes', () => {
    const { guard, context } = ctx({
      [IS_PUBLIC_KEY]: true,
      [PERMISSIONS_KEY]: ['users.read'],
    });
    expect(guard.canActivate(context)).toBe(true);
  });

  it('allows authenticated routes without permission metadata', () => {
    const { guard, context } = ctx({}, baseAuth);
    expect(guard.canActivate(context)).toBe(true);
  });

  it('allows when all required permissions are held', () => {
    const { guard, context } = ctx(
      { [PERMISSIONS_KEY]: ['gym.read', 'branches.read'] },
      baseAuth,
    );
    expect(guard.canActivate(context)).toBe(true);
  });

  it('denies with 403 PERMISSION_DENIED when any permission is missing', () => {
    const { guard, context } = ctx(
      { [PERMISSIONS_KEY]: ['gym.read', 'users.read'] },
      baseAuth,
    );
    try {
      guard.canActivate(context);
      expect.unreachable();
    } catch (e) {
      expect((e as HttpException).getStatus()).toBe(403);
      expect((e as HttpException).getResponse()).toMatchObject({
        code: 'PERMISSION_DENIED',
      });
    }
  });

  it('denies with 401 when there is no auth context', () => {
    const { guard, context } = ctx({ [PERMISSIONS_KEY]: ['gym.read'] });
    expect(() => guard.canActivate(context)).toThrow(HttpException);
  });

  it('does not treat role names as permissions', () => {
    const { guard, context } = ctx(
      { [PERMISSIONS_KEY]: ['users.read'] },
      { ...baseAuth, roleKey: 'owner' },
    );
    expect(() => guard.canActivate(context)).toThrow(HttpException);
  });
});

describe('branchScope', () => {
  it('limits to explicit branches when allBranches is false', () => {
    expect(branchScope(baseAuth)).toEqual({ gymId: 'g', id: { in: ['b1'] } });
  });

  it('is gym-wide when allBranches is true', () => {
    expect(branchScope({ ...baseAuth, allBranches: true })).toEqual({
      gymId: 'g',
    });
  });
});
