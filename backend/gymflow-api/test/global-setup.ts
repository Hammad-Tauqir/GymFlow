import { execSync } from 'node:child_process';
import path from 'node:path';
import { applyTestEnv } from './test-env.js';

/**
 * Runs once before all e2e files: drops and re-applies every migration on the test DB
 * (as the owner), then gives the restricted gymflow_app role its login password.
 * This doubles as the "migrations are reproducible from scratch" check.
 */
export default function setup(): void {
  const { ownerUrl } = applyTestEnv();
  const cwd = path.resolve(import.meta.dirname, '..');
  const env = {
    ...process.env,
    MIGRATION_DATABASE_URL: ownerUrl,
  };
  execSync('npx prisma migrate reset --force', { cwd, env, stdio: 'pipe' });
  execSync('node scripts/ensure-app-role.mjs', { cwd, env, stdio: 'pipe' });
}
