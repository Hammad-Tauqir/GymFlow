import { createParamDecorator, type ExecutionContext } from '@nestjs/common';
import { randomUUID } from 'node:crypto';
import type { IncomingMessage } from 'node:http';
import type { Request } from 'express';

export interface RequestMeta {
  ipAddress: string | null;
  userAgent: string | null;
  requestId: string | null;
}

const REQUEST_ID_PATTERN = /^[A-Za-z0-9-]{8,64}$/;

/** Accept a well-formed client X-Request-Id for tracing; otherwise generate one. */
export function resolveRequestId(req: IncomingMessage): string {
  const header = req.headers['x-request-id'];
  const value = Array.isArray(header) ? header[0] : header;
  return value && REQUEST_ID_PATTERN.test(value) ? value : randomUUID();
}

export function requestMetaFrom(req: Request): RequestMeta {
  const ua = req.headers['user-agent'];
  return {
    ipAddress: req.ip ? req.ip.slice(0, 64) : null,
    userAgent: ua ? ua.slice(0, 500) : null,
    requestId: (req as unknown as { id?: string }).id ?? null,
  };
}

export const ReqMeta = createParamDecorator(
  (_: unknown, ctx: ExecutionContext): RequestMeta =>
    requestMetaFrom(ctx.switchToHttp().getRequest<Request>()),
);
