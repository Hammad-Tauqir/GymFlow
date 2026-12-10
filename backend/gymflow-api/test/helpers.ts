import type { INestApplication } from '@nestjs/common';
import { Test } from '@nestjs/testing';
import { PrismaPg } from '@prisma/adapter-pg';
import type { Redis } from 'ioredis';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { AppModule } from '../src/app.module.js';
import { configureApp } from '../src/app.setup.js';
import { PasswordService } from '../src/auth/password.service.js';
import { PrismaService } from '../src/database/prisma.service.js';
import { PrismaClient } from '../src/generated/prisma/client.js';
import {
  bootstrapGym,
  grantGymAccess,
} from '../src/database/tenant-bootstrap.js';
import { REDIS } from '../src/redis/redis.module.js';

export const API = '/api/v1';
export const PASSWORD = 'Test-Password-123!';

export interface TestContext {
  app: INestApplication<App>;
  http: () => ReturnType<typeof request>;
  /** The API's own client: restricted gymflow_app role, subject to row-level security. */
  prisma: PrismaService;
  /** Owner connection for truncation and fixtures that must bypass RLS. Tests only. */
  admin: PrismaClient;
  redis: Redis;
  close: () => Promise<void>;
}

export function createAdminClient(): PrismaClient {
  const url = process.env.MIGRATION_DATABASE_URL;
  if (!url) throw new Error('MIGRATION_DATABASE_URL is not set by test-env');
  return new PrismaClient({ adapter: new PrismaPg({ connectionString: url }) });
}

export async function createTestApp(): Promise<TestContext> {
  const moduleRef = await Test.createTestingModule({
    imports: [AppModule],
  }).compile();
  const app = moduleRef.createNestApplication<INestApplication<App>>({
    bufferLogs: true,
  });
  configureApp(app);
  await app.init();
  const admin = createAdminClient();
  return {
    app,
    http: () => request(app.getHttpServer()),
    prisma: app.get(PrismaService),
    admin,
    redis: app.get<Redis>(REDIS),
    close: async () => {
      await admin.$disconnect();
      await app.close();
    },
  };
}

export async function resetState(ctx: TestContext): Promise<void> {
  await ctx.admin.$executeRawUnsafe(`
    TRUNCATE "IdempotencyRecord", "OutboxEvent", "GymCounter", "Member",
             "AuditLog", "RefreshToken", "UserSession", "GymUserBranch", "GymUser",
             "RolePermission", "Role", "Permission", "Branch", "User", "Gym" CASCADE`);
  await ctx.redis.flushdb();
}

/**
 * Two isolated tenants:
 *  - Gym A: branches A1, A2. ownerA (all branches), receptionistA (A1 only).
 *  - Gym B: branch B1. ownerB.
 *  - multi: manager in A and trainer in B (must choose a gym at login).
 */
export async function seedTwoTenants(prisma: PrismaClient) {
  const hash = await new PasswordService().hash(PASSWORD);
  const a = await bootstrapGym(prisma, {
    name: 'Alpha Gym',
    slug: 'alpha',
    timezone: 'Asia/Karachi',
    defaultCurrency: 'PKR',
    branch: { name: 'Alpha One', code: 'A1' },
  });
  const a2 = await prisma.branch.create({
    data: { gymId: a.gym.id, name: 'Alpha Two', code: 'A2' },
  });
  const b = await bootstrapGym(prisma, {
    name: 'Beta Gym',
    slug: 'beta',
    timezone: 'Asia/Karachi',
    defaultCurrency: 'PKR',
    branch: { name: 'Beta One', code: 'B1' },
  });

  const mkUser = (email: string, fullName: string) =>
    prisma.user.create({ data: { email, fullName, passwordHash: hash } });

  const ownerA = await mkUser('owner.a@test.local', 'Owner A');
  const receptionistA = await mkUser('reception.a@test.local', 'Reception A');
  const ownerB = await mkUser('owner.b@test.local', 'Owner B');
  const multi = await mkUser('multi@test.local', 'Multi Gym');

  await grantGymAccess(prisma, {
    gymId: a.gym.id,
    userId: ownerA.id,
    roleId: a.roles.get('owner')!.id,
    allBranches: true,
  });
  await grantGymAccess(prisma, {
    gymId: a.gym.id,
    userId: receptionistA.id,
    roleId: a.roles.get('receptionist')!.id,
    allBranches: false,
    branchIds: [a.branch.id],
  });
  await grantGymAccess(prisma, {
    gymId: b.gym.id,
    userId: ownerB.id,
    roleId: b.roles.get('owner')!.id,
    allBranches: true,
  });
  await grantGymAccess(prisma, {
    gymId: a.gym.id,
    userId: multi.id,
    roleId: a.roles.get('manager')!.id,
    allBranches: true,
  });
  await grantGymAccess(prisma, {
    gymId: b.gym.id,
    userId: multi.id,
    roleId: b.roles.get('trainer')!.id,
    allBranches: false,
    branchIds: [b.branch.id],
  });

  return {
    gymA: a.gym,
    gymB: b.gym,
    branchA1: a.branch,
    branchA2: a2,
    branchB1: b.branch,
    users: { ownerA, receptionistA, ownerB, multi },
  };
}

export async function login(
  ctx: TestContext,
  email: string,
  extra: Record<string, unknown> = {},
) {
  const res = await ctx
    .http()
    .post(`${API}/auth/login`)
    .send({ email, password: PASSWORD, ...extra });
  if (res.status !== 200)
    throw new Error(
      `login(${email}) failed: ${res.status} ${JSON.stringify(res.body)}`,
    );
  return res.body as {
    accessToken: string;
    refreshToken: string;
    sessionId: string;
    [k: string]: unknown;
  };
}
