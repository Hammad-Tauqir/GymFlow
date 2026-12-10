import { Injectable } from '@nestjs/common';
import { AuditActions, AuditService } from '../audit/audit.service.js';
import {
  type AuthContext,
  branchScope,
} from '../authorization/auth-context.js';
import { ApiError } from '../common/errors/api-error.js';
import type { RequestMeta } from '../common/http/request-meta.js';
import { normalizePhone, phoneSearchDigits } from '../common/phone.js';
import { TenantDb, type TenantTx } from '../database/tenant-db.js';
import type { Prisma } from '../generated/prisma/client.js';
import { MemberStatus } from '../generated/prisma/enums.js';
import { enqueueOutboxEvent, MemberEvents } from '../outbox/outbox.js';
import type {
  CreateMemberDto,
  DeactivateMemberDto,
  DuplicateMatchDto,
  ListMembersQueryDto,
  MemberDto,
  MemberPageDto,
  MemberStatsDto,
  MemberStatsQueryDto,
  ReactivateMemberDto,
  UpdateMemberDto,
} from './dto/member.dto.js';
import {
  canDeactivate,
  canReactivate,
  formatMemberCode,
  IDEMPOTENCY_KEY_PATTERN,
  MEMBER_CODE_COUNTER_KEY,
  requestHash,
} from './member-rules.js';

const MEMBER_SELECT = {
  id: true,
  memberCode: true,
  firstName: true,
  lastName: true,
  phone: true,
  email: true,
  gender: true,
  dateOfBirth: true,
  profileImageUrl: true,
  addressLine: true,
  city: true,
  emergencyContactName: true,
  emergencyContactPhone: true,
  emergencyContactRelation: true,
  notes: true,
  status: true,
  statusReason: true,
  statusChangedAt: true,
  branchId: true,
  createdAt: true,
  updatedAt: true,
  branch: { select: { id: true, name: true, code: true } },
} satisfies Prisma.MemberSelect;

type MemberRow = Prisma.MemberGetPayload<{ select: typeof MEMBER_SELECT }>;

/** Fields copied 1:1 from the request (after trimming) when they change. */
const PLAIN_FIELDS = [
  'firstName',
  'lastName',
  'email',
  'gender',
  'profileImageUrl',
  'addressLine',
  'city',
  'emergencyContactName',
  'emergencyContactRelation',
  'notes',
] as const;

const CREATE_OPERATION = 'POST /members';

export interface CreateResult {
  status: number;
  body: MemberDto;
  replayed: boolean;
}

interface GymSettings {
  countryCode: string;
  timezone: string;
}

@Injectable()
export class MembersService {
  constructor(
    private readonly tenantDb: TenantDb,
    private readonly audit: AuditService,
  ) {}

  // ------------------------------------------------------------- create

  async create(
    auth: AuthContext,
    dto: CreateMemberDto,
    meta: RequestMeta,
    idempotencyKey?: string,
  ): Promise<CreateResult> {
    const key = idempotencyKey?.trim() || undefined;
    if (key !== undefined && !IDEMPOTENCY_KEY_PATTERN.test(key)) {
      throw ApiError.badRequest(
        'INVALID_IDEMPOTENCY_KEY',
        'Idempotency-Key must be 8-100 characters: letters, digits, . _ : -',
      );
    }
    const hash = requestHash(dto);

    try {
      return await this.tenantDb.run(auth.gymId, async (tx) => {
        if (key) {
          // Serialise requests that share a key: a concurrent retry waits here until the first
          // one commits, then replays its stored result instead of racing it (and, for example,
          // seeing the first request's member as a "possible duplicate").
          await tx.$executeRaw`SELECT pg_advisory_xact_lock(hashtextextended(${`idem:${auth.gymId}:${auth.userId}:${key}`}, 0))`;
          const previous = await this.findIdempotent(tx, auth, key);
          if (previous) return this.replay(previous, hash);
        }

        const gym = await this.gymSettings(tx, auth.gymId);
        const branchId = await this.resolveBranchForCreate(
          tx,
          auth,
          dto.branchId,
        );
        const phone = this.requirePhone(dto.phone, gym, 'phone');
        const emergencyContactPhone = this.optionalPhone(
          dto.emergencyContactPhone,
          gym,
        );
        const dateOfBirth = parseDateOfBirth(dto.dateOfBirth);
        const email = dto.email ?? null;

        if (!dto.confirmDuplicate) {
          await this.assertNoDuplicate(tx, auth, { phone, email });
        }

        const memberCode = formatMemberCode(
          await this.nextCounter(tx, auth.gymId, MEMBER_CODE_COUNTER_KEY),
        );

        const created = await tx.member.create({
          data: {
            gymId: auth.gymId,
            branchId,
            memberCode,
            firstName: dto.firstName,
            lastName: dto.lastName,
            phone,
            email,
            gender: dto.gender ?? null,
            dateOfBirth,
            profileImageUrl: dto.profileImageUrl ?? null,
            addressLine: dto.addressLine ?? null,
            city: dto.city ?? null,
            emergencyContactName: dto.emergencyContactName ?? null,
            emergencyContactPhone,
            emergencyContactRelation: dto.emergencyContactRelation ?? null,
            notes: dto.notes ?? null,
            status: MemberStatus.ACTIVE,
            statusChangedAt: new Date(),
            createdByUserId: auth.userId,
            updatedByUserId: auth.userId,
          },
          select: MEMBER_SELECT,
        });

        await this.audit.record(
          {
            action: AuditActions.MEMBER_CREATED,
            gymId: auth.gymId,
            actorUserId: auth.userId,
            entityType: 'Member',
            entityId: created.id,
            metadata: {
              memberCode,
              branchId,
              duplicateConfirmed: dto.confirmDuplicate === true,
            },
            meta,
          },
          tx,
        );
        await enqueueOutboxEvent(tx, {
          gymId: auth.gymId,
          aggregateType: 'Member',
          aggregateId: created.id,
          eventType: MemberEvents.CREATED,
          payload: { memberId: created.id, branchId, memberCode },
        });

        const body = toMemberDto(created);
        if (key) {
          await tx.idempotencyRecord.create({
            data: {
              gymId: auth.gymId,
              userId: auth.userId,
              key,
              operation: CREATE_OPERATION,
              requestHash: hash,
              responseStatus: 201,
              responseBody: body as unknown as Prisma.InputJsonValue,
            },
          });
        }
        return { status: 201, body, replayed: false };
      });
    } catch (err) {
      // A concurrent request with the same key committed first (unique violation on the
      // idempotency record rolled this transaction back): answer with its stored result.
      if (key && !(err instanceof ApiError)) {
        const previous = await this.tenantDb.run(auth.gymId, (tx) =>
          this.findIdempotent(tx, auth, key),
        );
        if (previous) return this.replay(previous, hash);
      }
      throw err;
    }
  }

  // --------------------------------------------------------------- read

  get(auth: AuthContext, id: string): Promise<MemberDto> {
    return this.tenantDb.run(auth.gymId, async (tx) =>
      toMemberDto(await this.loadMember(tx, auth, id)),
    );
  }

  list(auth: AuthContext, query: ListMembersQueryDto): Promise<MemberPageDto> {
    return this.tenantDb.run(auth.gymId, async (tx) => {
      const and: Prisma.MemberWhereInput[] = [memberScope(auth)];

      if (query.branchId) {
        await this.assertBranchAccessible(tx, auth, query.branchId, false);
        and.push({ branchId: query.branchId });
      }
      if (query.status) and.push({ status: query.status });

      if (query.joinedFrom || query.joinedTo) {
        const { timezone } = await this.gymSettings(tx, auth.gymId);
        const createdAt: Prisma.DateTimeFilter = {};
        if (query.joinedFrom) {
          createdAt.gte = await localDateStart(tx, query.joinedFrom, timezone);
        }
        if (query.joinedTo) {
          createdAt.lt = await localDateStart(tx, query.joinedTo, timezone, 1);
        }
        and.push({ createdAt });
      }

      if (query.q) and.push(...searchFilters(query.q));

      const where: Prisma.MemberWhereInput = { AND: and };
      const [total, rows] = await Promise.all([
        tx.member.count({ where }),
        tx.member.findMany({
          where,
          select: MEMBER_SELECT,
          orderBy: [{ [query.sortBy]: query.sortOrder }, { id: 'asc' }],
          skip: (query.page - 1) * query.pageSize,
          take: query.pageSize,
        }),
      ]);

      return {
        items: rows.map(toMemberDto),
        page: query.page,
        pageSize: query.pageSize,
        total,
        totalPages: Math.ceil(total / query.pageSize),
      };
    });
  }

  stats(
    auth: AuthContext,
    query: MemberStatsQueryDto,
  ): Promise<MemberStatsDto> {
    return this.tenantDb.run(auth.gymId, async (tx) => {
      const and: Prisma.MemberWhereInput[] = [memberScope(auth)];
      if (query.branchId) {
        await this.assertBranchAccessible(tx, auth, query.branchId, false);
        and.push({ branchId: query.branchId });
      }
      const where: Prisma.MemberWhereInput = { AND: and };

      const { timezone } = await this.gymSettings(tx, auth.gymId);
      const [monthStart] = await tx.$queryRaw<{ start: Date }[]>`
        SELECT (date_trunc('month', now() AT TIME ZONE ${timezone}) AT TIME ZONE ${timezone}) AS start`;

      const [groups, newThisMonth] = await Promise.all([
        tx.member.groupBy({ by: ['status'], where, _count: { _all: true } }),
        tx.member.count({
          where: { AND: [where, { createdAt: { gte: monthStart.start } }] },
        }),
      ]);

      const byStatus = (s: MemberStatus) =>
        groups.find((g) => g.status === s)?._count._all ?? 0;
      const active = byStatus(MemberStatus.ACTIVE);
      const inactive = byStatus(MemberStatus.INACTIVE);
      const suspended = byStatus(MemberStatus.SUSPENDED);
      return {
        total: active + inactive + suspended,
        active,
        inactive,
        suspended,
        newThisMonth,
      };
    });
  }

  // ------------------------------------------------------------- update

  update(
    auth: AuthContext,
    id: string,
    dto: UpdateMemberDto,
    meta: RequestMeta,
  ): Promise<MemberDto> {
    return this.tenantDb.run(auth.gymId, async (tx) => {
      const current = await this.loadMember(tx, auth, id);
      const gym = await this.gymSettings(tx, auth.gymId);
      const data: Prisma.MemberUncheckedUpdateInput = {};
      const changed: string[] = [];

      const set = <K extends keyof MemberRow>(
        field: K,
        value: MemberRow[K],
        same = current[field] === value,
      ) => {
        if (same) return;
        (data as Record<string, unknown>)[field] = value;
        changed.push(field);
      };

      for (const field of PLAIN_FIELDS) {
        const value = dto[field];
        if (value !== undefined) set(field, value as MemberRow[typeof field]);
      }
      if (dto.phone !== undefined) {
        set('phone', this.requirePhone(dto.phone, gym, 'phone'));
      }
      if (dto.emergencyContactPhone !== undefined) {
        set(
          'emergencyContactPhone',
          this.optionalPhone(dto.emergencyContactPhone, gym),
        );
      }
      if (dto.dateOfBirth !== undefined) {
        const dob = parseDateOfBirth(dto.dateOfBirth);
        set('dateOfBirth', dob, isoDate(dob) === isoDate(current.dateOfBirth));
      }
      if (dto.branchId !== undefined && dto.branchId !== current.branchId) {
        await this.assertBranchAccessible(tx, auth, dto.branchId, true);
        set('branchId', dto.branchId);
      }

      if (changed.length === 0) return toMemberDto(current);

      if (
        !dto.confirmDuplicate &&
        (changed.includes('phone') || changed.includes('email'))
      ) {
        await this.assertNoDuplicate(
          tx,
          auth,
          {
            phone: changed.includes('phone') ? (data.phone as string) : null,
            email: changed.includes('email')
              ? ((data.email as string | null) ?? null)
              : null,
          },
          id,
        );
      }

      data.updatedByUserId = auth.userId;
      const updated = await tx.member.update({
        where: { id },
        data,
        select: MEMBER_SELECT,
      });

      await this.audit.record(
        {
          action: AuditActions.MEMBER_UPDATED,
          gymId: auth.gymId,
          actorUserId: auth.userId,
          entityType: 'Member',
          entityId: id,
          metadata: { changedFields: changed },
          meta,
        },
        tx,
      );
      await enqueueOutboxEvent(tx, {
        gymId: auth.gymId,
        aggregateType: 'Member',
        aggregateId: id,
        eventType: MemberEvents.UPDATED,
        payload: { memberId: id, changedFields: changed },
      });
      return toMemberDto(updated);
    });
  }

  // --------------------------------------------------------- lifecycle

  deactivate(
    auth: AuthContext,
    id: string,
    dto: DeactivateMemberDto,
    meta: RequestMeta,
  ): Promise<MemberDto> {
    const to = dto.status ?? MemberStatus.INACTIVE;
    return this.changeStatus(auth, id, meta, {
      to,
      reason: dto.reason ?? null,
      allowed: (from) => canDeactivate(from, to),
      auditAction: AuditActions.MEMBER_DEACTIVATED,
      eventType: MemberEvents.DEACTIVATED,
    });
  }

  reactivate(
    auth: AuthContext,
    id: string,
    dto: ReactivateMemberDto,
    meta: RequestMeta,
  ): Promise<MemberDto> {
    return this.changeStatus(auth, id, meta, {
      to: MemberStatus.ACTIVE,
      reason: dto.reason ?? null,
      allowed: canReactivate,
      auditAction: AuditActions.MEMBER_REACTIVATED,
      eventType: MemberEvents.REACTIVATED,
    });
  }

  private changeStatus(
    auth: AuthContext,
    id: string,
    meta: RequestMeta,
    change: {
      to: MemberStatus;
      reason: string | null;
      allowed: (from: MemberStatus) => boolean;
      auditAction: string;
      eventType: string;
    },
  ): Promise<MemberDto> {
    return this.tenantDb.run(auth.gymId, async (tx) => {
      const current = await this.loadMember(tx, auth, id);
      const from = current.status;
      if (!change.allowed(from)) {
        throw ApiError.conflict(
          'INVALID_STATUS_TRANSITION',
          `A ${from.toLowerCase()} member cannot be changed to ${change.to.toLowerCase()}`,
          { from, to: change.to },
        );
      }

      // Conditional on the status we read, so two concurrent changes cannot both apply.
      const { count } = await tx.member.updateMany({
        where: { id, gymId: auth.gymId, status: from },
        data: {
          status: change.to,
          statusReason: change.reason,
          statusChangedAt: new Date(),
          updatedByUserId: auth.userId,
        },
      });
      if (count === 0) {
        throw ApiError.conflict(
          'MEMBER_CHANGED',
          'This member was changed by someone else. Reload and try again.',
        );
      }

      await this.audit.record(
        {
          action: change.auditAction,
          gymId: auth.gymId,
          actorUserId: auth.userId,
          entityType: 'Member',
          entityId: id,
          metadata: { from, to: change.to, reason: change.reason },
          meta,
        },
        tx,
      );
      await enqueueOutboxEvent(tx, {
        gymId: auth.gymId,
        aggregateType: 'Member',
        aggregateId: id,
        eventType: change.eventType,
        payload: { memberId: id, from, to: change.to },
      });
      return toMemberDto(await this.loadMember(tx, auth, id));
    });
  }

  // ------------------------------------------------------------ helpers

  private async loadMember(
    tx: TenantTx,
    auth: AuthContext,
    id: string,
  ): Promise<MemberRow> {
    const member = await tx.member.findFirst({
      where: { AND: [memberScope(auth), { id }] },
      select: MEMBER_SELECT,
    });
    if (!member)
      throw ApiError.notFound('MEMBER_NOT_FOUND', 'Member not found');
    return member;
  }

  private gymSettings(tx: TenantTx, gymId: string): Promise<GymSettings> {
    return tx.gym.findUniqueOrThrow({
      where: { id: gymId },
      select: { countryCode: true, timezone: true },
    });
  }

  /** The branch must belong to the caller's gym, be accessible to the caller and (for writes) active. */
  private async assertBranchAccessible(
    tx: TenantTx,
    auth: AuthContext,
    branchId: string,
    forWrite: boolean,
  ): Promise<void> {
    const scope = branchScope(auth);
    const branch = await tx.branch.findFirst({
      where: {
        AND: [
          { id: branchId, gymId: scope.gymId, deletedAt: null },
          scope.id ? { id: scope.id } : {},
          forWrite ? { isActive: true } : {},
        ],
      },
      select: { id: true },
    });
    if (!branch)
      throw ApiError.notFound('BRANCH_NOT_FOUND', 'Branch not found');
  }

  private async resolveBranchForCreate(
    tx: TenantTx,
    auth: AuthContext,
    branchId: string | undefined | null,
  ): Promise<string> {
    if (branchId) {
      await this.assertBranchAccessible(tx, auth, branchId, true);
      return branchId;
    }
    const branches = await tx.branch.findMany({
      where: { ...branchScope(auth), deletedAt: null, isActive: true },
      select: { id: true },
      take: 2,
    });
    if (branches.length === 1) return branches[0].id;
    throw ApiError.badRequest(
      'BRANCH_REQUIRED',
      'Choose the branch this member belongs to',
      { field: 'branchId' },
    );
  }

  private requirePhone(raw: string, gym: GymSettings, field: string): string {
    const phone = normalizePhone(raw, gym.countryCode);
    if (!phone) {
      throw ApiError.badRequest('INVALID_PHONE', 'Phone number is not valid', {
        field,
      });
    }
    return phone;
  }

  private optionalPhone(
    raw: string | null | undefined,
    gym: GymSettings,
  ): string | null {
    return raw ? this.requirePhone(raw, gym, 'emergencyContactPhone') : null;
  }

  /**
   * Same phone or email anywhere in the gym (any branch, any status) is a likely duplicate.
   * Names are only revealed for members in branches the caller can access.
   */
  private async assertNoDuplicate(
    tx: TenantTx,
    auth: AuthContext,
    values: { phone: string | null; email: string | null },
    excludeId?: string,
  ): Promise<void> {
    const or: Prisma.MemberWhereInput[] = [];
    if (values.phone) or.push({ phone: values.phone });
    if (values.email) or.push({ email: values.email });
    if (or.length === 0) return;

    const matches = await tx.member.findMany({
      where: {
        gymId: auth.gymId,
        deletedAt: null,
        OR: or,
        ...(excludeId ? { NOT: { id: excludeId } } : {}),
      },
      select: {
        id: true,
        memberCode: true,
        firstName: true,
        lastName: true,
        phone: true,
        email: true,
        branchId: true,
      },
      orderBy: { createdAt: 'asc' },
      take: 5,
    });
    if (matches.length === 0) return;

    const details: DuplicateMatchDto[] = matches.map((m) => ({
      id: m.id,
      memberCode: m.memberCode,
      name:
        auth.allBranches || auth.branchIds.includes(m.branchId)
          ? `${m.firstName} ${m.lastName}`
          : null,
      matchedOn: [
        ...(values.phone && m.phone === values.phone ? ['phone' as const] : []),
        ...(values.email && m.email === values.email ? ['email' as const] : []),
      ],
    }));
    throw ApiError.conflict(
      'POSSIBLE_DUPLICATE',
      'A member with the same phone number or email already exists. Send confirmDuplicate=true to register anyway.',
      { matches: details },
    );
  }

  /** Atomically increments a per-gym counter; concurrent callers serialise on the row lock. */
  private async nextCounter(
    tx: TenantTx,
    gymId: string,
    key: string,
  ): Promise<bigint> {
    const [row] = await tx.$queryRaw<{ value: bigint }[]>`
      INSERT INTO "GymCounter" ("gymId", "key", "value", "updatedAt")
      VALUES (${gymId}::uuid, ${key}, 1, now())
      ON CONFLICT ("gymId", "key")
      DO UPDATE SET "value" = "GymCounter"."value" + 1, "updatedAt" = now()
      RETURNING "value"`;
    return BigInt(row.value);
  }

  private findIdempotent(tx: TenantTx, auth: AuthContext, key: string) {
    return tx.idempotencyRecord.findUnique({
      where: {
        gymId_userId_key: { gymId: auth.gymId, userId: auth.userId, key },
      },
      select: {
        operation: true,
        requestHash: true,
        responseStatus: true,
        responseBody: true,
      },
    });
  }

  private replay(
    previous: {
      operation: string;
      requestHash: string;
      responseStatus: number;
      responseBody: Prisma.JsonValue;
    },
    hash: string,
  ): CreateResult {
    if (
      previous.operation !== CREATE_OPERATION ||
      previous.requestHash !== hash
    ) {
      throw ApiError.unprocessable(
        'IDEMPOTENCY_KEY_REUSED',
        'This Idempotency-Key was already used for a different request',
      );
    }
    return {
      status: previous.responseStatus,
      body: previous.responseBody as unknown as MemberDto,
      replayed: true,
    };
  }
}

// ------------------------------------------------------------- pure helpers

function memberScope(auth: AuthContext): Prisma.MemberWhereInput {
  return auth.allBranches
    ? { gymId: auth.gymId, deletedAt: null }
    : {
        gymId: auth.gymId,
        deletedAt: null,
        branchId: { in: [...auth.branchIds] },
      };
}

/** Every search word must match the name, code, email or phone (AND of ORs). */
function searchFilters(q: string): Prisma.MemberWhereInput[] {
  return q
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 5)
    .map((term) => {
      const or: Prisma.MemberWhereInput[] = [
        { firstName: { contains: term, mode: 'insensitive' } },
        { lastName: { contains: term, mode: 'insensitive' } },
        { memberCode: { contains: term, mode: 'insensitive' } },
        { email: { contains: term, mode: 'insensitive' } },
      ];
      const digits = phoneSearchDigits(term);
      if (digits) or.push({ phone: { contains: digits } });
      return { OR: or };
    });
}

/** Start of a local calendar day (plus `addDays`) in the gym's timezone, as an instant. */
async function localDateStart(
  tx: TenantTx,
  date: string,
  timezone: string,
  addDays = 0,
): Promise<Date> {
  if (!isValidDate(date)) {
    throw ApiError.badRequest('INVALID_DATE', `${date} is not a valid date`);
  }
  const [row] = await tx.$queryRaw<{ t: Date }[]>`
    SELECT ((${date}::date + ${addDays}::int)::timestamp AT TIME ZONE ${timezone}) AS t`;
  return row.t;
}

function isValidDate(value: string): boolean {
  const d = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(d.getTime()) && d.toISOString().slice(0, 10) === value;
}

function parseDateOfBirth(value: string | null | undefined): Date | null {
  if (!value) return null;
  if (!isValidDate(value)) {
    throw ApiError.badRequest(
      'INVALID_DATE_OF_BIRTH',
      'Date of birth is not a valid date',
      { field: 'dateOfBirth' },
    );
  }
  const d = new Date(`${value}T00:00:00Z`);
  const now = new Date();
  if (d > now || d.getUTCFullYear() < now.getUTCFullYear() - 120) {
    throw ApiError.badRequest(
      'INVALID_DATE_OF_BIRTH',
      'Date of birth must be in the past and within 120 years',
      { field: 'dateOfBirth' },
    );
  }
  return d;
}

function isoDate(d: Date | null): string | null {
  return d ? d.toISOString().slice(0, 10) : null;
}

export function toMemberDto(m: MemberRow): MemberDto {
  return {
    id: m.id,
    memberCode: m.memberCode,
    firstName: m.firstName,
    lastName: m.lastName,
    phone: m.phone,
    email: m.email,
    gender: m.gender,
    dateOfBirth: isoDate(m.dateOfBirth),
    profileImageUrl: m.profileImageUrl,
    addressLine: m.addressLine,
    city: m.city,
    emergencyContactName: m.emergencyContactName,
    emergencyContactPhone: m.emergencyContactPhone,
    emergencyContactRelation: m.emergencyContactRelation,
    notes: m.notes,
    status: m.status,
    statusReason: m.statusReason,
    statusChangedAt: m.statusChangedAt?.toISOString() ?? null,
    branch: m.branch,
    createdAt: m.createdAt.toISOString(),
    updatedAt: m.updatedAt.toISOString(),
  };
}
