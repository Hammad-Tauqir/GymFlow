import { JwtService } from '@nestjs/jwt';
import {
  API,
  createTestApp,
  login,
  PASSWORD,
  resetState,
  seedTwoTenants,
  type TestContext,
} from './helpers.js';

describe('Authentication (e2e)', () => {
  let ctx: TestContext;
  let data: Awaited<ReturnType<typeof seedTwoTenants>>;

  beforeAll(async () => {
    ctx = await createTestApp();
  });
  beforeEach(async () => {
    await resetState(ctx);
    data = await seedTwoTenants(ctx.prisma);
  });
  afterAll(async () => {
    await ctx.app.close();
  });

  describe('login', () => {
    it('returns tokens, gym context and permissions for valid credentials', async () => {
      const res = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({
          email: 'OWNER.A@test.local',
          password: PASSWORD,
          deviceName: 'e2e',
        })
        .expect(200);
      expect(res.body).toMatchObject({
        tokenType: 'Bearer',
        user: { email: 'owner.a@test.local' },
        gym: { slug: 'alpha' },
        role: { key: 'owner' },
        allBranches: true,
      });
      expect(res.body.accessToken).toMatch(/^ey/);
      expect(res.body.refreshToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
      expect(res.body.permissions).toContain('users.read');
      expect(
        res.body.branches.map((b: { code: string }) => b.code).sort(),
      ).toEqual(['A1', 'A2']);
    });

    it('stores only a hash of the refresh token and an Argon2id password hash', async () => {
      const body = await login(ctx, 'owner.a@test.local');
      const tokens = await ctx.prisma.refreshToken.findMany({
        where: { sessionId: body.sessionId },
      });
      expect(tokens).toHaveLength(1);
      expect(tokens[0].tokenHash).not.toEqual(body.refreshToken);
      expect(tokens[0].tokenHash).toMatch(/^[0-9a-f]{64}$/);
      const user = await ctx.prisma.user.findUniqueOrThrow({
        where: { email: 'owner.a@test.local' },
      });
      expect(user.passwordHash.startsWith('$argon2id$')).toBe(true);
    });

    it('rejects a wrong password and an unknown email identically', async () => {
      const wrong = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'owner.a@test.local', password: 'nope-nope-nope' })
        .expect(401);
      const unknown = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'ghost@test.local', password: 'nope-nope-nope' })
        .expect(401);
      expect(wrong.body.code).toBe('INVALID_CREDENTIALS');
      expect(unknown.body.code).toBe('INVALID_CREDENTIALS');
      expect(wrong.body.message).toEqual(unknown.body.message);
      const failures = await ctx.prisma.auditLog.count({
        where: { action: 'auth.login_failed' },
      });
      expect(failures).toBe(2);
    });

    it('rejects disabled users', async () => {
      await ctx.prisma.user.update({
        where: { id: data.users.ownerA.id },
        data: { status: 'DISABLED' },
      });
      const res = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'owner.a@test.local', password: PASSWORD })
        .expect(401);
      expect(res.body.code).toBe('INVALID_CREDENTIALS');
    });

    it('validates input and rejects client-supplied tenant fields', async () => {
      const bad = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'not-an-email', password: '' })
        .expect(400);
      expect(bad.body.code).toBe('VALIDATION_FAILED');

      const injected = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({
          email: 'owner.a@test.local',
          password: PASSWORD,
          gymId: data.gymB.id,
          role: 'owner',
        })
        .expect(400);
      expect(JSON.stringify(injected.body.details)).toMatch(/gymId|role/);
    });

    it('requires gym selection for multi-gym users and binds the session to the chosen gym', async () => {
      const ambiguous = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'multi@test.local', password: PASSWORD })
        .expect(409);
      expect(ambiguous.body.code).toBe('GYM_SELECTION_REQUIRED');
      expect(
        ambiguous.body.details.gyms.map((g: { slug: string }) => g.slug).sort(),
      ).toEqual(['alpha', 'beta']);

      const inB = await login(ctx, 'multi@test.local', { gymSlug: 'beta' });
      expect(inB).toMatchObject({
        gym: { slug: 'beta' },
        role: { key: 'trainer' },
      });
      expect(inB.permissions).not.toContain('users.read');
    });

    it('refuses a gym the user does not belong to', async () => {
      const res = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({
          email: 'owner.a@test.local',
          password: PASSWORD,
          gymSlug: 'beta',
        })
        .expect(403);
      expect(res.body.code).toBe('GYM_ACCESS_DENIED');
    });

    it('refuses login when the gym is suspended', async () => {
      await ctx.prisma.gym.update({
        where: { id: data.gymA.id },
        data: { status: 'SUSPENDED' },
      });
      const res = await ctx
        .http()
        .post(`${API}/auth/login`)
        .send({ email: 'owner.a@test.local', password: PASSWORD })
        .expect(403);
      expect(res.body.code).toBe('NO_GYM_ACCESS');
    });
  });

  describe('access tokens', () => {
    it('GET /auth/me requires a token', async () => {
      const res = await ctx.http().get(`${API}/auth/me`).expect(401);
      expect(res.body.code).toBe('UNAUTHORIZED');
    });

    it('GET /auth/me returns server-side context', async () => {
      const { accessToken } = await login(ctx, 'reception.a@test.local');
      const res = await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${accessToken}`)
        .expect(200);
      expect(res.body).toMatchObject({
        role: { key: 'receptionist' },
        allBranches: false,
        gym: { slug: 'alpha' },
      });
      expect(res.body.branches.map((b: { code: string }) => b.code)).toEqual([
        'A1',
      ]);
    });

    it('rejects expired, tampered and wrongly-signed tokens', async () => {
      const { accessToken, sessionId } = await login(ctx, 'owner.a@test.local');
      const jwt = new JwtService({});
      const opts = {
        issuer: process.env.JWT_ISSUER,
        audience: process.env.JWT_AUDIENCE,
      };
      const expired = await jwt.signAsync(
        {
          sub: data.users.ownerA.id,
          sid: sessionId,
          typ: 'access',
          exp: Math.floor(Date.now() / 1000) - 5,
        },
        { secret: process.env.JWT_ACCESS_SECRET!, ...opts },
      );
      const forged = await jwt.signAsync(
        { sub: data.users.ownerA.id, sid: sessionId, typ: 'access' },
        {
          secret: 'attacker-secret-attacker-secret-attacker',
          expiresIn: 300,
          ...opts,
        },
      );
      const [h, p, s] = accessToken.split('.');
      const tampered = `${h}.${p.slice(0, -2)}xx.${s}`;

      for (const t of [expired, forged, tampered]) {
        const res = await ctx
          .http()
          .get(`${API}/auth/me`)
          .set('authorization', `Bearer ${t}`)
          .expect(401);
        expect(res.body.code).toBe('INVALID_ACCESS_TOKEN');
      }
    });

    it('rejects a valid token whose session user does not match (token for another user)', async () => {
      const a = await login(ctx, 'owner.a@test.local');
      const jwt = new JwtService({});
      const mixed = await jwt.signAsync(
        { sub: data.users.ownerB.id, sid: a.sessionId, typ: 'access' },
        {
          secret: process.env.JWT_ACCESS_SECRET!,
          issuer: process.env.JWT_ISSUER,
          audience: process.env.JWT_AUDIENCE,
          expiresIn: 300,
        },
      );
      await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${mixed}`)
        .expect(401);
    });

    it('takes effect immediately when gym access is suspended', async () => {
      const { accessToken } = await login(ctx, 'reception.a@test.local');
      await ctx.prisma.gymUser.updateMany({
        where: { userId: data.users.receptionistA.id },
        data: { status: 'SUSPENDED' },
      });
      const res = await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${accessToken}`)
        .expect(401);
      expect(res.body.code).toBe('GYM_ACCESS_REVOKED');
    });
  });

  describe('refresh rotation', () => {
    it('issues a new pair and invalidates the presented refresh token', async () => {
      const first = await login(ctx, 'owner.a@test.local');
      const second = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: first.refreshToken })
        .expect(200);
      expect(second.body.refreshToken).not.toEqual(first.refreshToken);
      expect(second.body.sessionId).toEqual(first.sessionId);

      const third = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: second.body.refreshToken })
        .expect(200);
      await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${third.body.accessToken}`)
        .expect(200);

      const rows = await ctx.prisma.refreshToken.findMany({
        where: { sessionId: first.sessionId },
        orderBy: { createdAt: 'asc' },
      });
      expect(rows).toHaveLength(3);
      expect(rows[0].usedAt).not.toBeNull();
      expect(rows[0].replacedById).toEqual(rows[1].id);
    });

    it('detects reuse of a rotated token and revokes the whole session', async () => {
      const first = await login(ctx, 'owner.a@test.local');
      const second = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: first.refreshToken })
        .expect(200);

      const reuse = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: first.refreshToken })
        .expect(401);
      expect(reuse.body.code).toBe('REFRESH_TOKEN_REUSED');

      // The legitimate newest token is now dead too, as is the access token.
      const after = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: second.body.refreshToken })
        .expect(401);
      expect(after.body.code).toBe('REFRESH_TOKEN_REUSED');
      await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${second.body.accessToken}`)
        .expect(401);

      const session = await ctx.prisma.userSession.findUniqueOrThrow({
        where: { id: first.sessionId },
      });
      expect(session.revokedReason).toBe('refresh_token_reuse');
      expect(
        await ctx.prisma.auditLog.count({
          where: { action: 'auth.refresh_token_reuse_detected' },
        }),
      ).toBeGreaterThan(0);
    });

    it('allows only one winner when the same token is refreshed concurrently', async () => {
      const first = await login(ctx, 'owner.a@test.local');
      const results = await Promise.all(
        Array.from({ length: 5 }, () =>
          ctx
            .http()
            .post(`${API}/auth/refresh`)
            .send({ refreshToken: first.refreshToken }),
        ),
      );
      const ok = results.filter((r) => r.status === 200);
      expect(ok.length).toBeLessThanOrEqual(1);
      expect(
        results.filter((r) => r.status === 401).length,
      ).toBeGreaterThanOrEqual(4);
    });

    it('rejects expired refresh tokens', async () => {
      const first = await login(ctx, 'owner.a@test.local');
      await ctx.prisma.refreshToken.updateMany({
        where: { sessionId: first.sessionId },
        data: { expiresAt: new Date(Date.now() - 1000) },
      });
      const res = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: first.refreshToken })
        .expect(401);
      expect(res.body.code).toBe('REFRESH_TOKEN_EXPIRED');
    });

    it('rejects refresh after the absolute session lifetime', async () => {
      const first = await login(ctx, 'owner.a@test.local');
      await ctx.prisma.userSession.update({
        where: { id: first.sessionId },
        data: { expiresAt: new Date(Date.now() - 1000) },
      });
      const res = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: first.refreshToken })
        .expect(401);
      expect(res.body.code).toBe('SESSION_EXPIRED');
    });

    it('rejects unknown refresh tokens', async () => {
      const res = await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: 'x'.repeat(43) })
        .expect(401);
      expect(res.body.code).toBe('INVALID_REFRESH_TOKEN');
    });
  });

  describe('logout', () => {
    it('revokes the session: access and refresh tokens stop working', async () => {
      const s = await login(ctx, 'owner.a@test.local');
      await ctx
        .http()
        .post(`${API}/auth/logout`)
        .set('authorization', `Bearer ${s.accessToken}`)
        .expect(204);

      const me = await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${s.accessToken}`)
        .expect(401);
      expect(me.body.code).toBe('SESSION_REVOKED');
      await ctx
        .http()
        .post(`${API}/auth/refresh`)
        .send({ refreshToken: s.refreshToken })
        .expect(401);
    });

    it('only ends the current device session', async () => {
      const phone = await login(ctx, 'owner.a@test.local', {
        deviceName: 'phone',
      });
      const tablet = await login(ctx, 'owner.a@test.local', {
        deviceName: 'tablet',
      });
      await ctx
        .http()
        .post(`${API}/auth/logout`)
        .set('authorization', `Bearer ${phone.accessToken}`)
        .expect(204);
      await ctx
        .http()
        .get(`${API}/auth/me`)
        .set('authorization', `Bearer ${tablet.accessToken}`)
        .expect(200);
    });
  });
});
