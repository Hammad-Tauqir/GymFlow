import { randomUUID } from 'node:crypto';
import {
  API,
  createTestApp,
  login,
  resetState,
  seedTwoTenants,
  type TestContext,
} from './helpers.js';

type Seed = Awaited<ReturnType<typeof seedTwoTenants>>;

describe('Members (e2e)', () => {
  let ctx: TestContext;
  let data: Seed;
  let ownerA: string;
  let receptionA: string;
  let ownerB: string;

  const auth = (t: string) => ({ authorization: `Bearer ${t}` });
  const phone = (i: number) => `0300${String(1_000_000 + i)}`;

  const create = (
    token: string,
    body: Record<string, unknown>,
    headers: Record<string, string> = {},
  ) =>
    ctx
      .http()
      .post(`${API}/members`)
      .set({ ...auth(token), ...headers })
      .send(body);

  const createOk = async (
    token: string,
    body: Record<string, unknown>,
  ): Promise<Record<string, any>> => {
    const res = await create(token, body);
    if (res.status !== 201)
      throw new Error(
        `create failed ${res.status} ${JSON.stringify(res.body)}`,
      );
    return res.body;
  };

  const list = (token: string, query: Record<string, string | number> = {}) =>
    ctx.http().get(`${API}/members`).query(query).set(auth(token));

  beforeAll(async () => {
    ctx = await createTestApp();
  });
  beforeEach(async () => {
    await resetState(ctx);
    data = await seedTwoTenants(ctx.prisma);
    [ownerA, receptionA, ownerB] = (
      await Promise.all([
        login(ctx, 'owner.a@test.local'),
        login(ctx, 'reception.a@test.local'),
        login(ctx, 'owner.b@test.local'),
      ])
    ).map((t) => t.accessToken);
  });
  afterAll(async () => {
    await ctx.close();
  });

  describe('registration', () => {
    it('creates a member with a server-generated code and normalised contact data', async () => {
      const res = await create(ownerA, {
        firstName: '  Ali ',
        lastName: 'Khan',
        phone: '0300 123-4567',
        email: '  Ali.Khan@Example.COM ',
        gender: 'MALE',
        dateOfBirth: '1995-04-21',
        emergencyContactPhone: '03211234567',
        branchId: data.branchA2.id,
      }).expect(201);

      expect(res.body).toMatchObject({
        memberCode: 'M00001',
        firstName: 'Ali',
        lastName: 'Khan',
        phone: '+923001234567',
        email: 'ali.khan@example.com',
        gender: 'MALE',
        dateOfBirth: '1995-04-21',
        emergencyContactPhone: '+923211234567',
        status: 'ACTIVE',
        branch: { id: data.branchA2.id, code: 'A2' },
      });
      expect(res.body).not.toHaveProperty('gymId');

      const row = await ctx.admin.member.findUniqueOrThrow({
        where: { id: res.body.id },
      });
      expect(row.gymId).toBe(data.gymA.id);
      expect(row.createdByUserId).toBe(data.users.ownerA.id);

      const events = await ctx.admin.outboxEvent.findMany({
        where: { aggregateId: res.body.id },
      });
      expect(events).toHaveLength(1);
      expect(events[0]).toMatchObject({
        gymId: data.gymA.id,
        eventType: 'member.created',
        publishedAt: null,
      });
      // Outbox payloads carry identifiers only, never contact details.
      expect(JSON.stringify(events[0].payload)).not.toContain('923001234567');

      expect(
        await ctx.admin.auditLog.count({
          where: { action: 'member.created', entityId: res.body.id },
        }),
      ).toBe(1);
    });

    it('defaults the branch for a single-branch user and requires it otherwise', async () => {
      const r = await createOk(receptionA, {
        firstName: 'Sara',
        lastName: 'Ahmed',
        phone: phone(1),
      });
      expect(r.branch.id).toBe(data.branchA1.id);

      const res = await create(ownerA, {
        firstName: 'No',
        lastName: 'Branch',
        phone: phone(2),
      }).expect(400);
      expect(res.body.code).toBe('BRANCH_REQUIRED');
    });

    it('rejects branches the caller cannot access or that belong to another gym', async () => {
      const a2 = await create(receptionA, {
        firstName: 'X',
        lastName: 'Y',
        phone: phone(3),
        branchId: data.branchA2.id,
      }).expect(404);
      expect(a2.body.code).toBe('BRANCH_NOT_FOUND');

      const foreign = await create(ownerA, {
        firstName: 'X',
        lastName: 'Y',
        phone: phone(3),
        branchId: data.branchB1.id,
      }).expect(404);
      expect(foreign.body.code).toBe('BRANCH_NOT_FOUND');
      expect(await ctx.admin.member.count()).toBe(0);
    });

    it.each([
      [{ lastName: 'K', phone: '03001234567' }, 'VALIDATION_FAILED'],
      [
        { firstName: '   ', lastName: 'K', phone: '03001234567' },
        'VALIDATION_FAILED',
      ],
      [{ firstName: 'A', lastName: 'K', phone: '12345' }, 'INVALID_PHONE'],
      [
        { firstName: 'A', lastName: 'K', phone: '03001234567', email: 'nope' },
        'VALIDATION_FAILED',
      ],
      [
        {
          firstName: 'A',
          lastName: 'K',
          phone: '03001234567',
          dateOfBirth: '2999-01-01',
        },
        'INVALID_DATE_OF_BIRTH',
      ],
      [
        {
          firstName: 'A',
          lastName: 'K',
          phone: '03001234567',
          dateOfBirth: '2001-02-30',
        },
        'INVALID_DATE_OF_BIRTH',
      ],
      [
        {
          firstName: 'A',
          lastName: 'K',
          phone: '03001234567',
          profileImageUrl: 'http://x.test/a.png',
        },
        'VALIDATION_FAILED',
      ],
      [
        {
          firstName: 'A',
          lastName: 'K',
          phone: '03001234567',
          gymId: randomUUID(),
        },
        'VALIDATION_FAILED',
      ],
      [
        {
          firstName: 'A',
          lastName: 'K',
          phone: '03001234567',
          status: 'SUSPENDED',
        },
        'VALIDATION_FAILED',
      ],
      [
        {
          firstName: 'A',
          lastName: 'K',
          phone: '03001234567',
          memberCode: 'M99999',
        },
        'VALIDATION_FAILED',
      ],
    ])('rejects invalid payload %j', async (body, code) => {
      const res = await create(receptionA, body).expect(400);
      expect(res.body.code).toBe(code);
      expect(await ctx.admin.member.count()).toBe(0);
    });

    it('warns about a possible duplicate and registers only after confirmation', async () => {
      const first = await createOk(receptionA, {
        firstName: 'Bilal',
        lastName: 'Raza',
        phone: '03005556677',
        email: 'bilal@example.com',
      });

      const dup = await create(receptionA, {
        firstName: 'Bilal',
        lastName: 'R.',
        phone: '+92 300 5556677',
      }).expect(409);
      expect(dup.body.code).toBe('POSSIBLE_DUPLICATE');
      expect(dup.body.details.matches).toEqual([
        {
          id: first.id,
          memberCode: first.memberCode,
          name: 'Bilal Raza',
          matchedOn: ['phone'],
        },
      ]);

      const byEmail = await create(receptionA, {
        firstName: 'Other',
        lastName: 'Person',
        phone: phone(9),
        email: 'BILAL@example.com',
      }).expect(409);
      expect(byEmail.body.details.matches[0].matchedOn).toEqual(['email']);

      const confirmed = await create(receptionA, {
        firstName: 'Bilal',
        lastName: 'R.',
        phone: '+92 300 5556677',
        confirmDuplicate: true,
      }).expect(201);
      expect(confirmed.body.memberCode).toBe('M00002');
    });

    it('hides duplicate names that live in branches the caller cannot access', async () => {
      await createOk(ownerA, {
        firstName: 'Hidden',
        lastName: 'Person',
        phone: phone(4),
        branchId: data.branchA2.id,
      });
      const res = await create(receptionA, {
        firstName: 'New',
        lastName: 'Person',
        phone: phone(4),
      }).expect(409);
      expect(res.body.details.matches[0].name).toBeNull();
    });

    it('does not treat members of another gym as duplicates', async () => {
      await createOk(ownerB, {
        firstName: 'B',
        lastName: 'One',
        phone: phone(5),
      });
      const a = await createOk(receptionA, {
        firstName: 'A',
        lastName: 'One',
        phone: phone(5),
      });
      // Codes are per gym: both gyms start at M00001.
      expect(a.memberCode).toBe('M00001');
    });
  });

  describe('idempotency', () => {
    const body = { firstName: 'Idem', lastName: 'Potent', phone: phone(10) };

    it('replays the original result for a retried request', async () => {
      const key = randomUUID();
      const first = await create(receptionA, body, {
        'Idempotency-Key': key,
      }).expect(201);
      expect(first.headers['idempotent-replayed']).toBeUndefined();

      const retry = await create(receptionA, body, {
        'Idempotency-Key': key,
      }).expect(201);
      expect(retry.headers['idempotent-replayed']).toBe('true');
      expect(retry.body).toEqual(first.body);
      expect(await ctx.admin.member.count()).toBe(1);
      expect(await ctx.admin.outboxEvent.count()).toBe(1);
    });

    it('creates exactly one member when the same key is sent concurrently', async () => {
      // Several rounds: the race (lookup before the first commit, duplicate check after it)
      // only shows up with some interleavings.
      for (let round = 0; round < 3; round++) {
        const key = randomUUID();
        const roundBody = { ...body, phone: phone(20 + round) };
        const results = await Promise.all(
          Array.from({ length: 10 }, () =>
            create(receptionA, roundBody, { 'Idempotency-Key': key }),
          ),
        );
        expect(results.map((r) => r.status)).toEqual(Array(10).fill(201));
        expect(new Set(results.map((r) => r.body.id)).size).toBe(1);
      }
      expect(await ctx.admin.member.count()).toBe(3);
    });

    it('rejects reusing a key for a different body', async () => {
      const key = randomUUID();
      await create(receptionA, body, { 'Idempotency-Key': key }).expect(201);
      const res = await create(
        receptionA,
        { ...body, firstName: 'Changed' },
        { 'Idempotency-Key': key },
      ).expect(422);
      expect(res.body.code).toBe('IDEMPOTENCY_KEY_REUSED');
    });

    it('scopes keys per user', async () => {
      const key = randomUUID();
      await create(receptionA, body, { 'Idempotency-Key': key }).expect(201);
      const other = await create(
        ownerA,
        { ...body, phone: phone(11), branchId: data.branchA1.id },
        { 'Idempotency-Key': key },
      ).expect(201);
      expect(other.headers['idempotent-replayed']).toBeUndefined();
      expect(await ctx.admin.member.count()).toBe(2);
    });

    it('rejects malformed keys', async () => {
      const res = await create(receptionA, body, {
        'Idempotency-Key': 'bad key!',
      }).expect(400);
      expect(res.body.code).toBe('INVALID_IDEMPOTENCY_KEY');
    });
  });

  it('generates unique sequential codes under concurrent registration', async () => {
    const results = await Promise.all(
      Array.from({ length: 20 }, (_, i) =>
        create(receptionA, {
          firstName: `Concurrent${i}`,
          lastName: 'Member',
          phone: phone(100 + i),
        }),
      ),
    );
    expect(results.every((r) => r.status === 201)).toBe(true);
    const codes = results.map((r) => r.body.memberCode as string).sort();
    expect(codes).toEqual(
      Array.from(
        { length: 20 },
        (_, i) => `M${String(i + 1).padStart(5, '0')}`,
      ),
    );
  });

  describe('search, filters and pagination', () => {
    beforeEach(async () => {
      const people = [
        ['Ali', 'Khan', data.branchA1.id, 'ali@example.com'],
        ['Alina', 'Shah', data.branchA1.id, null],
        ['Bilal', 'Ahmed', data.branchA2.id, 'bilal@gym.pk'],
        ['Zara', 'Ali', data.branchA2.id, null],
        ['Omar', 'Farooq', data.branchA1.id, null],
      ] as const;
      for (const [
        i,
        [firstName, lastName, branchId, email],
      ] of people.entries()) {
        await createOk(ownerA, {
          firstName,
          lastName,
          branchId,
          phone: phone(200 + i),
          ...(email ? { email } : {}),
        });
      }
      await createOk(ownerB, {
        firstName: 'Ali',
        lastName: 'Beta',
        phone: phone(299),
      });
    });

    it('pages through results with stable totals', async () => {
      const p1 = await list(ownerA, { pageSize: 2, page: 1 }).expect(200);
      expect(p1.body).toMatchObject({
        page: 1,
        pageSize: 2,
        total: 5,
        totalPages: 3,
      });
      expect(p1.body.items).toHaveLength(2);
      const p3 = await list(ownerA, { pageSize: 2, page: 3 }).expect(200);
      expect(p3.body.items).toHaveLength(1);
      const ids = new Set(
        [...p1.body.items, ...p3.body.items].map((m: { id: string }) => m.id),
      );
      expect(ids.size).toBe(3);
    });

    it('searches by partial name across first and last name, case-insensitively', async () => {
      const res = await list(ownerA, { q: 'ALI' }).expect(200);
      const names = res.body.items
        .map((m: any) => `${m.firstName} ${m.lastName}`)
        .sort();
      expect(names).toEqual(['Ali Khan', 'Alina Shah', 'Zara Ali']);
    });

    it('matches every word of a multi-word search', async () => {
      const res = await list(ownerA, { q: 'ali khan' }).expect(200);
      expect(res.body.items.map((m: any) => m.firstName)).toEqual(['Ali']);
    });

    it('searches by member code, local phone format and email', async () => {
      expect(
        (await list(ownerA, { q: 'm00003' })).body.items[0].firstName,
      ).toBe('Bilal');
      const byPhone = await list(ownerA, { q: phone(204) }).expect(200);
      expect(byPhone.body.items.map((m: any) => m.firstName)).toEqual(['Omar']);
      expect(
        (await list(ownerA, { q: 'gym.pk' })).body.items[0].firstName,
      ).toBe('Bilal');
    });

    it('filters by branch and status and sorts', async () => {
      const a2 = await list(ownerA, {
        branchId: data.branchA2.id,
        sortBy: 'firstName',
        sortOrder: 'asc',
      });
      expect(a2.body.items.map((m: any) => m.firstName)).toEqual([
        'Bilal',
        'Zara',
      ]);

      const sorted = await list(ownerA, {
        sortBy: 'lastName',
        sortOrder: 'asc',
      });
      expect(sorted.body.items.map((m: any) => m.lastName)).toEqual([
        'Ahmed',
        'Ali',
        'Farooq',
        'Khan',
        'Shah',
      ]);

      const target = sorted.body.items[0];
      await ctx
        .http()
        .patch(`${API}/members/${target.id}/deactivate`)
        .set(auth(ownerA))
        .send({})
        .expect(200);
      const inactive = await list(ownerA, { status: 'INACTIVE' });
      expect(inactive.body.items.map((m: any) => m.id)).toEqual([target.id]);
      expect((await list(ownerA, { status: 'ACTIVE' })).body.total).toBe(4);
    });

    it('filters by join date in the gym timezone', async () => {
      const today = new Intl.DateTimeFormat('en-CA', {
        timeZone: 'Asia/Karachi',
      }).format(new Date());
      expect(
        (await list(ownerA, { joinedFrom: today, joinedTo: today })).body.total,
      ).toBe(5);
      expect((await list(ownerA, { joinedTo: '2000-01-01' })).body.total).toBe(
        0,
      );
      expect(
        (await list(ownerA, { joinedFrom: '2000-02-31' }).expect(400)).body
          .code,
      ).toBe('INVALID_DATE');
    });

    it('limits a branch-scoped user to their branches', async () => {
      const res = await list(receptionA).expect(200);
      expect(res.body.total).toBe(3);
      expect(
        res.body.items.every((m: any) => m.branch.id === data.branchA1.id),
      ).toBe(true);
      const other = await list(receptionA, {
        branchId: data.branchA2.id,
      }).expect(404);
      expect(other.body.code).toBe('BRANCH_NOT_FOUND');
    });

    it("never shows another gym's members", async () => {
      const b = await list(ownerB, { q: 'ali' }).expect(200);
      expect(b.body.items.map((m: any) => m.lastName)).toEqual(['Beta']);
      await list(ownerB, { branchId: data.branchA1.id }).expect(404);
    });

    it('validates query parameters', async () => {
      await list(ownerA, { pageSize: 101 }).expect(400);
      await list(ownerA, { page: 0 }).expect(400);
      await list(ownerA, { sortBy: 'phone' }).expect(400);
      await list(ownerA, { gymId: data.gymB.id }).expect(400);
    });

    it('returns dashboard stats for the accessible scope', async () => {
      const all = await ctx
        .http()
        .get(`${API}/members/stats`)
        .set(auth(ownerA))
        .expect(200);
      expect(all.body).toEqual({
        total: 5,
        active: 5,
        inactive: 0,
        suspended: 0,
        newThisMonth: 5,
      });

      const scoped = await ctx
        .http()
        .get(`${API}/members/stats`)
        .set(auth(receptionA))
        .expect(200);
      expect(scoped.body.total).toBe(3);

      const b = await ctx
        .http()
        .get(`${API}/members/stats`)
        .set(auth(ownerB))
        .expect(200);
      expect(b.body.total).toBe(1);
    });
  });

  describe('details and update', () => {
    let member: Record<string, any>;
    let memberA2: Record<string, any>;

    beforeEach(async () => {
      member = await createOk(receptionA, {
        firstName: 'Edit',
        lastName: 'Me',
        phone: phone(300),
        notes: 'Knee injury',
      });
      memberA2 = await createOk(ownerA, {
        firstName: 'Other',
        lastName: 'Branch',
        phone: phone(301),
        branchId: data.branchA2.id,
      });
    });

    it('returns details within scope and 404 outside it', async () => {
      const ok = await ctx
        .http()
        .get(`${API}/members/${member.id}`)
        .set(auth(receptionA))
        .expect(200);
      expect(ok.body.notes).toBe('Knee injury');

      const cross = await ctx
        .http()
        .get(`${API}/members/${member.id}`)
        .set(auth(ownerB))
        .expect(404);
      expect(cross.body.code).toBe('MEMBER_NOT_FOUND');
      await ctx
        .http()
        .get(`${API}/members/${memberA2.id}`)
        .set(auth(receptionA))
        .expect(404);
      await ctx
        .http()
        .get(`${API}/members/${randomUUID()}`)
        .set(auth(ownerA))
        .expect(404);
      await ctx
        .http()
        .get(`${API}/members/not-a-uuid`)
        .set(auth(ownerA))
        .expect(400);
    });

    it('updates fields, clears optional ones and records an outbox event', async () => {
      const res = await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(receptionA))
        .send({
          phone: '+92 300 7654321',
          email: 'NEW@Mail.com',
          notes: null,
          city: 'Lahore',
        })
        .expect(200);
      expect(res.body).toMatchObject({
        phone: '+923007654321',
        email: 'new@mail.com',
        notes: null,
        city: 'Lahore',
        memberCode: member.memberCode,
      });

      const events = await ctx.admin.outboxEvent.findMany({
        where: { aggregateId: member.id, eventType: 'member.updated' },
      });
      expect(events).toHaveLength(1);
      expect((events[0].payload as any).changedFields.sort()).toEqual([
        'city',
        'email',
        'notes',
        'phone',
      ]);
    });

    it('writes nothing when no field actually changes', async () => {
      await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(receptionA))
        .send({ firstName: 'Edit', phone: phone(300) })
        .expect(200);
      expect(
        await ctx.admin.outboxEvent.count({
          where: { eventType: 'member.updated' },
        }),
      ).toBe(0);
    });

    it('rejects nulling required fields, status changes and tenant fields', async () => {
      const patch = (body: Record<string, unknown>) =>
        ctx
          .http()
          .patch(`${API}/members/${member.id}`)
          .set(auth(receptionA))
          .send(body);
      await patch({ firstName: null }).expect(400);
      await patch({ phone: null }).expect(400);
      await patch({ status: 'INACTIVE' }).expect(400);
      await patch({ memberCode: 'M12345' }).expect(400);
      await patch({ gymId: data.gymB.id }).expect(400);
      expect((await patch({ phone: '99999' }).expect(400)).body.code).toBe(
        'INVALID_PHONE',
      );
    });

    it('warns about duplicates on update unless confirmed', async () => {
      const res = await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(ownerA))
        .send({ phone: phone(301) })
        .expect(409);
      expect(res.body.code).toBe('POSSIBLE_DUPLICATE');
      expect(res.body.details.matches[0].id).toBe(memberA2.id);
      await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(ownerA))
        .send({ phone: phone(301), confirmDuplicate: true })
        .expect(200);
    });

    it('moves a member between branches only when both are accessible', async () => {
      await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(receptionA))
        .send({ branchId: data.branchA2.id })
        .expect(404);
      const moved = await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(ownerA))
        .send({ branchId: data.branchA2.id })
        .expect(200);
      expect(moved.body.branch.code).toBe('A2');
      await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(ownerA))
        .send({ branchId: data.branchB1.id })
        .expect(404);
    });

    it("cannot update another gym's member", async () => {
      const res = await ctx
        .http()
        .patch(`${API}/members/${member.id}`)
        .set(auth(ownerB))
        .send({ firstName: 'Hacked' })
        .expect(404);
      expect(res.body.code).toBe('MEMBER_NOT_FOUND');
      const row = await ctx.admin.member.findUniqueOrThrow({
        where: { id: member.id },
      });
      expect(row.firstName).toBe('Edit');
    });
  });

  describe('status lifecycle', () => {
    let id: string;
    const deactivate = (token: string, body: Record<string, unknown> = {}) =>
      ctx
        .http()
        .patch(`${API}/members/${id}/deactivate`)
        .set(auth(token))
        .send(body);
    const reactivate = (token: string, body: Record<string, unknown> = {}) =>
      ctx
        .http()
        .patch(`${API}/members/${id}/reactivate`)
        .set(auth(token))
        .send(body);

    beforeEach(async () => {
      id = (
        await createOk(receptionA, {
          firstName: 'Life',
          lastName: 'Cycle',
          phone: phone(400),
        })
      ).id;
    });

    it('follows the allowed transitions and keeps history in the outbox', async () => {
      const off = await deactivate(ownerA, { reason: 'Moved city' }).expect(
        200,
      );
      expect(off.body).toMatchObject({
        status: 'INACTIVE',
        statusReason: 'Moved city',
      });
      expect((await deactivate(ownerA).expect(409)).body).toMatchObject({
        code: 'INVALID_STATUS_TRANSITION',
        details: { from: 'INACTIVE', to: 'INACTIVE' },
      });

      expect((await reactivate(ownerA).expect(200)).body.status).toBe('ACTIVE');
      expect((await reactivate(ownerA).expect(409)).body.code).toBe(
        'INVALID_STATUS_TRANSITION',
      );

      expect(
        (await deactivate(ownerA, { status: 'SUSPENDED' }).expect(200)).body
          .status,
      ).toBe('SUSPENDED');
      await deactivate(ownerA, { status: 'SUSPENDED' }).expect(409);
      expect((await deactivate(ownerA).expect(200)).body.status).toBe(
        'INACTIVE',
      );

      const events = await ctx.admin.outboxEvent.findMany({
        where: { aggregateId: id },
        orderBy: { occurredAt: 'asc' },
      });
      expect(events.map((e) => e.eventType)).toEqual([
        'member.created',
        'member.deactivated',
        'member.reactivated',
        'member.deactivated',
        'member.deactivated',
      ]);
      // The member row still exists: deactivation is not deletion.
      const row = await ctx.admin.member.findUniqueOrThrow({ where: { id } });
      expect(row.deletedAt).toBeNull();
    });

    it('rejects invalid deactivate payloads', async () => {
      await deactivate(ownerA, { status: 'ACTIVE' }).expect(400);
      await deactivate(ownerA, { status: 'DELETED' }).expect(400);
    });

    it('requires the lifecycle permissions', async () => {
      await deactivate(receptionA).expect(403);
      await deactivate(ownerA).expect(200);
      await reactivate(receptionA).expect(403);
    });

    it('does not let another gym change the status', async () => {
      expect((await deactivate(ownerB).expect(404)).body.code).toBe(
        'MEMBER_NOT_FOUND',
      );
    });
  });

  describe('permissions', () => {
    it('lets a trainer view but not register or edit members', async () => {
      const trainer = (
        await login(ctx, 'multi@test.local', { gymSlug: 'beta' })
      ).accessToken;
      const m = await createOk(ownerB, {
        firstName: 'T',
        lastName: 'Member',
        phone: phone(500),
      });

      await list(trainer).expect(200);
      await ctx
        .http()
        .get(`${API}/members/${m.id}`)
        .set(auth(trainer))
        .expect(200);
      await create(trainer, {
        firstName: 'X',
        lastName: 'Y',
        phone: phone(501),
      }).expect(403);
      await ctx
        .http()
        .patch(`${API}/members/${m.id}`)
        .set(auth(trainer))
        .send({ city: 'X' })
        .expect(403);
    });

    it('lets a manager use every member action', async () => {
      const manager = (
        await login(ctx, 'multi@test.local', { gymSlug: 'alpha' })
      ).accessToken;
      const m = await createOk(manager, {
        firstName: 'M',
        lastName: 'Gr',
        phone: phone(502),
        branchId: data.branchA2.id,
      });
      await ctx
        .http()
        .patch(`${API}/members/${m.id}/deactivate`)
        .set(auth(manager))
        .send({})
        .expect(200);
      await ctx
        .http()
        .patch(`${API}/members/${m.id}/reactivate`)
        .set(auth(manager))
        .send({})
        .expect(200);
    });

    it('requires authentication', async () => {
      await ctx.http().get(`${API}/members`).expect(401);
    });
  });

  describe('row-level security (defence in depth)', () => {
    beforeEach(async () => {
      await createOk(receptionA, {
        firstName: 'Rls',
        lastName: 'A',
        phone: phone(600),
      });
      await createOk(ownerB, {
        firstName: 'Rls',
        lastName: 'B',
        phone: phone(601),
      });
    });

    it('runs the API as a restricted role', async () => {
      const [role] = await ctx.prisma.$queryRaw<
        { name: string; super: boolean; bypass: boolean }[]
      >`SELECT current_user AS name, rolsuper AS super, rolbypassrls AS bypass
        FROM pg_roles WHERE rolname = current_user`;
      expect(role).toEqual({
        name: 'gymflow_app',
        super: false,
        bypass: false,
      });
    });

    it('hides every tenant row when no gym context is set', async () => {
      expect(await ctx.admin.member.count()).toBe(2);
      expect(await ctx.prisma.member.count()).toBe(0);
      expect(await ctx.prisma.outboxEvent.count()).toBe(0);
    });

    it('shows only the current gym inside a tenant transaction', async () => {
      const rows = await ctx.prisma.$transaction(async (tx) => {
        await tx.$executeRaw`SELECT set_config('app.gym_id', ${data.gymA.id}, true)`;
        return tx.member.findMany({ select: { gymId: true } });
      });
      expect(rows).toEqual([{ gymId: data.gymA.id }]);
    });

    it('rejects writing a row for another gym even if a query forgets the filter', async () => {
      await expect(
        ctx.prisma.$transaction(async (tx) => {
          await tx.$executeRaw`SELECT set_config('app.gym_id', ${data.gymA.id}, true)`;
          await tx.member.create({
            data: {
              gymId: data.gymB.id,
              branchId: data.branchB1.id,
              memberCode: 'M99999',
              firstName: 'Evil',
              lastName: 'Insert',
              phone: '+923009999999',
            },
          });
        }),
      ).rejects.toThrow();
      expect(
        await ctx.admin.member.count({ where: { memberCode: 'M99999' } }),
      ).toBe(0);
    });

    it('does not allow the app role to hard-delete members or rewrite audit logs', async () => {
      await expect(
        ctx.prisma.$transaction(async (tx) => {
          await tx.$executeRaw`SELECT set_config('app.gym_id', ${data.gymA.id}, true)`;
          await tx.member.deleteMany({});
        }),
      ).rejects.toThrow();
      await expect(ctx.prisma.auditLog.deleteMany({})).rejects.toThrow();
      expect(await ctx.admin.member.count()).toBe(2);
    });
  });
});
