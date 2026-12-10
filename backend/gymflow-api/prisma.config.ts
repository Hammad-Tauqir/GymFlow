import path from 'node:path';
import { config as loadEnv } from 'dotenv';
import { defineConfig } from 'prisma/config';

// Single source of configuration: the repository-root .env (see /.env.example).
// Variables already set in the process environment (CI, Docker) take precedence.
loadEnv({ path: path.resolve(import.meta.dirname, '../../.env'), quiet: true });

// The Prisma CLI (migrate, reset) must run as the schema owner. The API itself connects
// with DATABASE_URL as the restricted gymflow_app role (see migration stage2_members).
const url = process.env.MIGRATION_DATABASE_URL || process.env.DATABASE_URL;
if (!url) throw new Error('Set MIGRATION_DATABASE_URL (or DATABASE_URL)');

export default defineConfig({
  schema: 'prisma/schema.prisma',
  migrations: {
    path: 'prisma/migrations',
    seed: 'tsx prisma/seed.ts',
  },
  datasource: { url },
});
