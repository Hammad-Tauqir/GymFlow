import { execSync } from 'node:child_process';
import path from 'node:path';
import { applyTestEnv } from './test-env.js';

/**
 * Runs once before all e2e files: drops and re-applies every migration on the test DB.
 * This doubles as the "migrations are reproducible from scratch" check.
 */
export default function setup(): void {
  const { databaseUrl } = applyTestEnv();
  execSync('npx prisma migrate reset --force', {
    cwd: path.resolve(import.meta.dirname, '..'),
    env: { ...process.env, DATABASE_URL: databaseUrl },
    stdio: 'pipe',
  });
}
