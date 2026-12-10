import { createTestApp, type TestContext } from './helpers.js';

describe('Health & docs (e2e)', () => {
  let ctx: TestContext;

  beforeAll(async () => {
    ctx = await createTestApp();
  });
  afterAll(async () => {
    await ctx.app.close();
  });

  it('GET /health/live is public and 200', async () => {
    const res = await ctx.http().get('/health/live').expect(200);
    expect(res.body).toEqual({ status: 'ok' });
  });

  it('GET /health/ready reports database and redis up', async () => {
    const res = await ctx.http().get('/health/ready').expect(200);
    expect(res.body).toEqual({
      status: 'ok',
      checks: { database: 'up', redis: 'up' },
    });
  });

  it('echoes a well-formed X-Request-Id and generates one otherwise', async () => {
    const mine = 'req-12345678-abcd';
    const a = await ctx.http().get('/health/live').set('x-request-id', mine);
    expect(a.headers['x-request-id']).toBe(mine);
    const b = await ctx
      .http()
      .get('/health/live')
      .set('x-request-id', 'bad id with spaces');
    expect(b.headers['x-request-id']).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('serves the OpenAPI document in development/test', async () => {
    const res = await ctx.http().get('/docs-json').expect(200);
    expect(Object.keys(res.body.paths)).toEqual(
      expect.arrayContaining([
        '/api/v1/auth/login',
        '/api/v1/auth/refresh',
        '/api/v1/auth/me',
        '/health/ready',
      ]),
    );
  });

  it('returns the consistent error envelope for unknown routes', async () => {
    const res = await ctx.http().get('/api/v1/does-not-exist').expect(404);
    expect(res.body).toMatchObject({
      statusCode: 404,
      code: 'NOT_FOUND',
      path: '/api/v1/does-not-exist',
    });
    expect(res.body.requestId).toBeTruthy();
    expect(res.body.timestamp).toBeTruthy();
  });
});
