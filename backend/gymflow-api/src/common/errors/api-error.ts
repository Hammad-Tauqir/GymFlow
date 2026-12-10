import { HttpException, HttpStatus } from '@nestjs/common';

/**
 * Error with a stable machine-readable `code` for clients (the Android app switches on it).
 * Messages are safe to show to end users and never contain secrets.
 */
export class ApiError extends HttpException {
  constructor(
    status: HttpStatus,
    public readonly code: string,
    message: string,
    public readonly details?: unknown,
  ) {
    super({ code, message, details }, status);
  }

  static unauthorized(
    code = 'UNAUTHORIZED',
    message = 'Authentication required',
  ): ApiError {
    return new ApiError(HttpStatus.UNAUTHORIZED, code, message);
  }

  static forbidden(
    code = 'FORBIDDEN',
    message = 'You do not have permission to do this',
  ): ApiError {
    return new ApiError(HttpStatus.FORBIDDEN, code, message);
  }

  static notFound(
    code = 'NOT_FOUND',
    message = 'Resource not found',
  ): ApiError {
    return new ApiError(HttpStatus.NOT_FOUND, code, message);
  }

  static badRequest(
    code: string,
    message: string,
    details?: unknown,
  ): ApiError {
    return new ApiError(HttpStatus.BAD_REQUEST, code, message, details);
  }

  static conflict(code: string, message: string, details?: unknown): ApiError {
    return new ApiError(HttpStatus.CONFLICT, code, message, details);
  }

  static unprocessable(code: string, message: string): ApiError {
    return new ApiError(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
  }
}
