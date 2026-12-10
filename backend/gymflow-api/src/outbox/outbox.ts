import type { Prisma } from '../generated/prisma/client.js';

export interface OutboxEventInput {
  gymId: string;
  aggregateType: string;
  aggregateId: string;
  eventType: string;
  /** Identifiers and field names only. Never put PII or secrets in outbox payloads. */
  payload: Prisma.InputJsonValue;
}

/**
 * Records a domain event in the same transaction as the business change (transactional outbox).
 * A separate relay publishes unpublished rows; nothing calls webhooks directly after a write.
 */
export async function enqueueOutboxEvent(
  tx: Prisma.TransactionClient,
  event: OutboxEventInput,
): Promise<void> {
  await tx.outboxEvent.create({ data: event });
}

export const MemberEvents = {
  CREATED: 'member.created',
  UPDATED: 'member.updated',
  DEACTIVATED: 'member.deactivated',
  REACTIVATED: 'member.reactivated',
} as const;
