import {
  type CanActivate,
  type ExecutionContext,
  Injectable,
} from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import { ApiError } from '../common/errors/api-error.js';
import {
  type AuthenticatedRequest,
  IS_PUBLIC_KEY,
  PERMISSIONS_KEY,
} from './auth-context.js';

/** Runs after JwtAuthGuard. Enforces @RequirePermissions using server-loaded permissions. */
@Injectable()
export class PermissionsGuard implements CanActivate {
  constructor(private readonly reflector: Reflector) {}

  canActivate(context: ExecutionContext): boolean {
    const targets = [context.getHandler(), context.getClass()];
    if (this.reflector.getAllAndOverride<boolean>(IS_PUBLIC_KEY, targets))
      return true;

    const required = this.reflector.getAllAndOverride<string[] | undefined>(
      PERMISSIONS_KEY,
      targets,
    );
    if (!required || required.length === 0) return true;

    const auth = context.switchToHttp().getRequest<AuthenticatedRequest>().auth;
    if (!auth) throw ApiError.unauthorized();

    const missing = required.filter((p) => !auth.permissions.has(p));
    if (missing.length > 0) {
      throw ApiError.forbidden(
        'PERMISSION_DENIED',
        'You do not have permission to do this',
      );
    }
    return true;
  }
}
