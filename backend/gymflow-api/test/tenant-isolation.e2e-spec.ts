import {
  API,
  createTestApp,
  login,
  resetState,
  seedTwoTenants,
  type TestContext,
} from './helpers.js';

describe('Tenant isolation & permissions (e2e)', () => {
  let ctx: TestContext;
  let data: Awaited<ReturnType<typeof seedTwoTenants>>;
  const auth = (t: string) => ({ authorization: `Bearer ${t}` });

  beforeAll(async () => {
    ctx = await createTestApp();
    await resetState(ctx);
    data = await seedTwoTenants(ctx.prisma);
  });
  afterAll(async () => {
    await ctx.app.close();
  });

  it('GET /gyms/current returns only the session gym', async () => {
    const a = await login(ctx, 'owner.a@test.local');
    const b = await login(ctx, 'owner.b@test.local');
    expect(
      (
        await ctx
          .http()
          .get(`${API}/gyms/current`)
          .set(auth(a.accessToken))
          .expect(200)
      ).body.slug,
    ).toBe('alpha');
    expect(
      (
        await ctx
          .http()
          .get(`${API}/gyms/current`)
          .set(auth(b.accessToken))
          .expect(200)
      ).body.slug,
    ).toBe('beta');
  });

  it('ignores gymId in the query string', async () => {
    const a = await login(ctx, 'owner.a@test.local');
    const res = await ctx
      .http()
      .get(`${API}/branches?gymId=${data.gymB.id}`)
      .set(auth(a.accessToken))
      .expect(200);
    expect(res.body.map((b: { code: string }) => b.code).sort()).toEqual([
      'A1',
      'A2',
    ]);
  });

  it('lists only the caller gym branches', async () => {
    const b = await login(ctx, 'owner.b@test.local');
    const res = await ctx
      .http()
      .get(`${API}/branches`)
      .set(auth(b.accessToken))
      .expect(200);
    expect(res.body.map((x: { code: string }) => x.code)).toEqual(['B1']);
  });

  it('returns 404 (not 403) for another gym branch so existence is not leaked', async () => {
    const a = await login(ctx, 'owner.a@test.local');
    const res = await ctx
      .http()
      .get(`${API}/branches/${data.branchB1.id}`)
      .set(auth(a.accessToken))
      .expect(404);
    expect(res.body.code).toBe('BRANCH_NOT_FOUND');
    await ctx
      .http()
      .get(`${API}/branches/${data.branchA2.id}`)
      .set(auth(a.accessToken))
      .expect(200);
  });

  it('restricts branch-scoped staff to their assigned branches', async () => {
    const r = await login(ctx, 'reception.a@test.local');
    const list = await ctx
      .http()
      .get(`${API}/branches`)
      .set(auth(r.accessToken))
      .expect(200);
    expect(list.body.map((x: { code: string }) => x.code)).toEqual(['A1']);
    await ctx
      .http()
      .get(`${API}/branches/${data.branchA1.id}`)
      .set(auth(r.accessToken))
      .expect(200);
    await ctx
      .http()
      .get(`${API}/branches/${data.branchA2.id}`)
      .set(auth(r.accessToken))
      .expect(404);
  });

  it('enforces permissions: receptionist cannot list staff', async () => {
    const r = await login(ctx, 'reception.a@test.local');
    const res = await ctx
      .http()
      .get(`${API}/users`)
      .set(auth(r.accessToken))
      .expect(403);
    expect(res.body.code).toBe('PERMISSION_DENIED');
  });

  it('owner sees only their own gym staff and never password hashes', async () => {
    const a = await login(ctx, 'owner.a@test.local');
    const res = await ctx
      .http()
      .get(`${API}/users`)
      .set(auth(a.accessToken))
      .expect(200);
    const emails = res.body.map((u: { email: string }) => u.email).sort();
    expect(emails).toEqual([
      'multi@test.local',
      'owner.a@test.local',
      'reception.a@test.local',
    ]);
    expect(JSON.stringify(res.body)).not.toMatch(/passwordHash|argon2/);
  });

  it('a multi-gym user sees different data and permissions per gym session', async () => {
    const inA = await login(ctx, 'multi@test.local', { gymSlug: 'alpha' });
    const inB = await login(ctx, 'multi@test.local', { gymSlug: 'beta' });

    await ctx.http().get(`${API}/users`).set(auth(inA.accessToken)).expect(200); // manager in A
    await ctx.http().get(`${API}/users`).set(auth(inB.accessToken)).expect(403); // trainer in B

    const branchesB = await ctx
      .http()
      .get(`${API}/branches`)
      .set(auth(inB.accessToken))
      .expect(200);
    expect(branchesB.body.map((x: { code: string }) => x.code)).toEqual(['B1']);
    await ctx
      .http()
      .get(`${API}/branches/${data.branchA1.id}`)
      .set(auth(inB.accessToken))
      .expect(404);
  });

  it('rejects malformed ids before hitting the database', async () => {
    const a = await login(ctx, 'owner.a@test.local');
    await ctx
      .http()
      .get(`${API}/branches/not-a-uuid`)
      .set(auth(a.accessToken))
      .expect(400);
  });

  it('database rejects a branch grant pointing at another gym (composite FK)', async () => {
    const gu = await ctx.prisma.gymUser.findFirstOrThrow({
      where: { userId: data.users.receptionistA.id },
    });
    await expect(
      ctx.prisma.gymUserBranch.create({
        data: {
          gymUserId: gu.id,
          branchId: data.branchB1.id,
          gymId: data.gymA.id,
        },
      }),
    ).rejects.toThrow();
  });
});
