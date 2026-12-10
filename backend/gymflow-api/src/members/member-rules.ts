import { createHash } from 'node:crypto';
import { MemberStatus } from '../generated/prisma/enums.js';

export const MEMBER_CODE_COUNTER_KEY = 'member_code';

/** 1 -> "M00001". Grows past five digits instead of wrapping. */
export function formatMemberCode(sequence: bigint | number): string {
  const n = BigInt(sequence);
  if (n < 1n) throw new Error('Member code sequence must be positive');
  return `M${n.toString().padStart(5, '0')}`;
}

/** Statuses a member may move to with "deactivate" from each current status. */
const DEACTIVATE_FROM: Record<MemberStatus, readonly MemberStatus[]> = {
  ACTIVE: [MemberStatus.INACTIVE, MemberStatus.SUSPENDED],
  SUSPENDED: [MemberStatus.INACTIVE],
  INACTIVE: [],
};

export function canDeactivate(from: MemberStatus, to: MemberStatus): boolean {
  return DEACTIVATE_FROM[from].includes(to);
}

/** Current statuses from which a member can be moved to `to` via deactivate. */
export function deactivatableFrom(to: MemberStatus): MemberStatus[] {
  return (Object.keys(DEACTIVATE_FROM) as MemberStatus[]).filter((from) =>
    DEACTIVATE_FROM[from].includes(to),
  );
}

export const REACTIVATABLE_FROM: readonly MemberStatus[] = [
  MemberStatus.INACTIVE,
  MemberStatus.SUSPENDED,
];

export function canReactivate(from: MemberStatus): boolean {
  return REACTIVATABLE_FROM.includes(from);
}

/** Deterministic JSON (sorted keys) so the same logical body always hashes the same. */
export function canonicalJson(value: unknown): string {
  if (value === undefined) return 'null';
  if (value === null || typeof value !== 'object') return JSON.stringify(value);
  if (value instanceof Date) return JSON.stringify(value.toISOString());
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(',')}]`;
  const obj = value as Record<string, unknown>;
  const entries = Object.keys(obj)
    .filter((k) => obj[k] !== undefined)
    .sort()
    .map((k) => `${JSON.stringify(k)}:${canonicalJson(obj[k])}`);
  return `{${entries.join(',')}}`;
}

export function requestHash(body: unknown): string {
  return createHash('sha256').update(canonicalJson(body)).digest('hex');
}

export const IDEMPOTENCY_KEY_PATTERN = /^[A-Za-z0-9._:-]{8,100}$/;
