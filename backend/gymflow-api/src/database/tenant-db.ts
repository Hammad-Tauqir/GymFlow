import { Injectable } from '@nestjs/common';
import type { Prisma } from '../generated/prisma/client.js';
import { PrismaService } from './prisma.service.js';

export type TenantTx = Prisma.TransactionClient;

/**
 * Runs work inside a transaction bound to one gym for PostgreSQL row-level security.
 *
 * Tables with RLS (Member, GymCounter, OutboxEvent, IdempotencyRecord) only show/accept rows
 * whose gymId equals the transaction-local `app.gym_id` setting. Services must still filter by
 * gymId explicitly; RLS is the second line of defence if a query forgets to.
 */
@Injectable()
export class TenantDb {
  constructor(private readonly prisma: PrismaService) {}

  run<T>(
    gymId: string,
    fn: (tx: TenantTx) => Promise<T>,
    options?: { timeout?: number },
  ): Promise<T> {
    return this.prisma.$transaction(
      async (tx) => {
        // `true` = local to this transaction; it is reset on commit/rollback, so pooled
        // connections never leak one gym's context into another request.
        await tx.$executeRaw`SELECT set_config('app.gym_id', ${gymId}, true)`;
        return fn(tx);
      },
      { timeout: options?.timeout ?? 15_000 },
    );
  }
}
