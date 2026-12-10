import { Injectable, Logger } from '@nestjs/common';
import { PrismaService } from '../database/prisma.service.js';
import type { Prisma } from '../generated/prisma/client.js';
import type { RequestMeta } from '../common/http/request-meta.js';

export const AuditActions = {
  LOGIN_SUCCEEDED: 'auth.login_succeeded',
  LOGIN_FAILED: 'auth.login_failed',
  TOKEN_REFRESHED: 'auth.token_refreshed',
  REFRESH_TOKEN_REUSE_DETECTED: 'auth.refresh_token_reuse_detected',
  LOGOUT: 'auth.logout',
  MEMBER_CREATED: 'member.created',
  MEMBER_UPDATED: 'member.updated',
  MEMBER_DEACTIVATED: 'member.deactivated',
  MEMBER_REACTIVATED: 'member.reactivated',
} as const;

export interface AuditEntry {
  action: string;
  gymId?: string | null;
  actorUserId?: string | null;
  entityType?: string;
  entityId?: string;
  metadata?: Prisma.InputJsonValue;
  meta?: RequestMeta;
}

@Injectable()
export class AuditService {
  private readonly logger = new Logger(AuditService.name);

  constructor(private readonly prisma: PrismaService) {}

  /**
   * Writes an audit row. Security events are recorded best-effort: a failed audit
   * write is logged loudly but does not turn a valid request into a 500.
   */
  async record(
    entry: AuditEntry,
    tx?: Prisma.TransactionClient,
  ): Promise<void> {
    const client = tx ?? this.prisma;
    try {
      await client.auditLog.create({
        data: {
          action: entry.action,
          gymId: entry.gymId ?? null,
          actorUserId: entry.actorUserId ?? null,
          entityType: entry.entityType ?? null,
          entityId: entry.entityId ?? null,
          metadata: entry.metadata,
          ipAddress: entry.meta?.ipAddress ?? null,
          userAgent: entry.meta?.userAgent ?? null,
          requestId: entry.meta?.requestId ?? null,
        },
      });
    } catch (err) {
      if (tx) throw err; // inside a transaction the caller decides
      this.logger.error(
        { err, action: entry.action },
        'Failed to write audit log',
      );
    }
  }
}
