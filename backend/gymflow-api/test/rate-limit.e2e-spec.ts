import {
  API,
  createTestApp,
  resetState,
  seedTwoTenants,
  type TestContext,
} from './helpers.js';

describe('Rate limiting (e2e)', () => {
  let ctx: TestContext;
  const original = process.env.RATE_LIMIT_LOGIN_PER_MINUTE;

  beforeAll(async () => {
    process.env.RATE_LIMIT_LOGIN_PER_MINUTE = '3';
    ctx = await createTestApp();
    await resetState(ctx);
    await seedTwoTenants(ctx.prisma);
  });
  afterAll(async () => {
    process.env.RATE_LIMIT_LOGIN_PER_MINUTE = original;
    await ctx.app.close();
  });

  it('blocks repeated login attempts with 429 and a Retry-After header (Redis-backed)', async () => {
    const attempt = () =>
      ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'owner.a@test.local', password: 'wrong-wrong-wrong' });

    for (let i = 0; i < 3; i++) expect((await attempt()).status).toBe(401);
    const blocked = await attempt();
    expect(blocked.status).toBe(429);
    expect(blocked.body.code).toBe('RATE_LIMITED');
    expect(Number(blocked.headers['retry-after'])).toBeGreaterThan(0);

    const keys = await ctx.redis.keys('gymflow:throttle:*');
    expect(keys.length).toBeGreaterThan(0);
  });

  it('does not rate-limit health checks', async () => {
    for (let i = 0; i < 20; i++)
      await ctx.http().get('/health/live').expect(200);
  });
});
