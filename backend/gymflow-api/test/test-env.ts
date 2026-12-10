import path from 'node:path';
import { config as loadEnv } from 'dotenv';

export const APP_DB_ROLE = 'gymflow_app';

/**
 * Points the API at the disposable test database and a separate Redis DB index.
 * Refuses to run against anything that does not look like a test database.
 *
 * TEST_DATABASE_URL is the owner connection (migrations, truncation, direct fixtures).
 * The API itself connects as the restricted gymflow_app role so tests exercise row-level security.
 */
export function applyTestEnv(): { ownerUrl: string; appUrl: string } {
  loadEnv({
    path: path.resolve(import.meta.dirname, '../../../.env'),
    quiet: true,
  });

  const ownerUrl = process.env.TEST_DATABASE_URL;
  if (!ownerUrl)
    throw new Error('TEST_DATABASE_URL is not set (see .env.example)');
  if (!new URL(ownerUrl).pathname.includes('_test')) {
    throw new Error(
      'TEST_DATABASE_URL must point at a database whose name contains "_test"',
    );
  }
  const appPassword = process.env.APP_DB_PASSWORD;
  if (!appPassword)
    throw new Error('APP_DB_PASSWORD is not set (see .env.example)');

  const app = new URL(ownerUrl);
  app.username = APP_DB_ROLE;
  app.password = encodeURIComponent(appPassword);
  const appUrl = app.toString();

  const redisUrl = new URL(process.env.REDIS_URL ?? 'redis://localhost:6379/0');
  redisUrl.pathname = '/15';

  Object.assign(process.env, {
    NODE_ENV: 'test',
    LOG_LEVEL: 'silent',
    SWAGGER_ENABLED: 'true',
    DATABASE_URL: appUrl,
    MIGRATION_DATABASE_URL: ownerUrl,
    REDIS_URL: redisUrl.toString(),
    RATE_LIMIT_DEFAULT_PER_MINUTE: '10000',
    RATE_LIMIT_LOGIN_PER_MINUTE: '10000',
    RATE_LIMIT_REFRESH_PER_MINUTE: '10000',
  });
  return { ownerUrl, appUrl };
}
