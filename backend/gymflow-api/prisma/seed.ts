/**
 * Development seed: one gym, one branch, system roles/permissions and an owner account.
 * All values come from the environment (see /.env.example). Safe to run repeatedly.
 *
 *   npm run db:seed
 */
import path from 'node:path';
import { config as loadEnv } from 'dotenv';
import { PrismaPg } from '@prisma/adapter-pg';
import { PrismaClient } from '../src/generated/prisma/client.js';
import { PasswordService } from '../src/auth/password.service.js';
import {
  bootstrapGym,
  grantGymAccess,
} from '../src/database/tenant-bootstrap.js';

loadEnv({
  path: path.resolve(import.meta.dirname, '../../../.env'),
  quiet: true,
});

function required(name: string): string {
  const v = process.env[name]?.trim();
  if (!v) throw new Error(`Missing required environment variable ${name}`);
  return v;
}

async function main(): Promise<void> {
  if (process.env.NODE_ENV === 'production') {
    throw new Error(
      'Refusing to run the development seed with NODE_ENV=production',
    );
  }

  const ownerEmail = required('SEED_OWNER_EMAIL').toLowerCase();
  const ownerPassword = required('SEED_OWNER_PASSWORD');
  if (ownerPassword.length < 12)
    throw new Error('SEED_OWNER_PASSWORD must be at least 12 characters');
  if (ownerPassword.startsWith('change-me'))
    throw new Error('SEED_OWNER_PASSWORD still has the placeholder value');

  const prisma = new PrismaClient({
    // Seeding is an administrative task: use the owner connection when available.
    adapter: new PrismaPg({
      connectionString:
        process.env.MIGRATION_DATABASE_URL || required('DATABASE_URL'),
    }),
  });

  try {
    const { gym, branch, roles } = await prisma.$transaction(
      (tx) =>
        bootstrapGym(tx, {
          name: process.env.SEED_GYM_NAME ?? 'GymFlow Dev Gym',
          slug: process.env.SEED_GYM_SLUG ?? 'dev-gym',
          timezone: process.env.SEED_GYM_TIMEZONE ?? 'Asia/Karachi',
          defaultCurrency: process.env.SEED_GYM_CURRENCY ?? 'PKR',
          branch: {
            name: process.env.SEED_BRANCH_NAME ?? 'Main Branch',
            code: 'MAIN',
          },
        }),
      { timeout: 30_000 },
    );

    let owner = await prisma.user.findUnique({ where: { email: ownerEmail } });
    if (!owner) {
      owner = await prisma.user.create({
        data: {
          email: ownerEmail,
          passwordHash: await new PasswordService().hash(ownerPassword),
          fullName: process.env.SEED_OWNER_NAME ?? 'Dev Owner',
        },
      });
      console.log(`Created owner user ${ownerEmail}`);
    } else {
      // Never silently overwrite an existing password.
      console.log(
        `Owner user ${ownerEmail} already exists; password left unchanged`,
      );
    }

    await grantGymAccess(prisma, {
      gymId: gym.id,
      userId: owner.id,
      roleId: roles.get('owner')!.id,
      allBranches: true,
    });

    console.log(
      `Seeded gym "${gym.name}" (slug: ${gym.slug}) with branch ${branch.code} and ${roles.size} roles`,
    );
  } finally {
    await prisma.$disconnect();
  }
}

main().catch((err: unknown) => {
  console.error(err instanceof Error ? err.message : err);
  process.exit(1);
});
