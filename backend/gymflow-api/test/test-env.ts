import path from 'node:path';
import { config as loadEnv } from 'dotenv';

/**
 * Points the API at the disposable test database and a separate Redis DB index.
 * Refuses to run against anything that does not look like a test database.
 */
export function applyTestEnv(): { databaseUrl: string } {
  loadEnv({
    path: path.resolve(import.meta.dirname, '../../../.env'),
    quiet: true,
  });

  const databaseUrl = process.env.TEST_DATABASE_URL;
  if (!databaseUrl)
    throw new Error('TEST_DATABASE_URL is not set (see .env.example)');
  if (!new URL(databaseUrl).pathname.includes('_test')) {
    throw new Error(
      'TEST_DATABASE_URL must point at a database whose name contains "_test"',
    );
  }

  const redisUrl = new URL(process.env.REDIS_URL ?? 'redis://localhost:6379/0');
  redisUrl.pathname = '/15';

  Object.assign(process.env, {
    NODE_ENV: 'test',
    LOG_LEVEL: 'silent',
    SWAGGER_ENABLED: 'true',
    DATABASE_URL: databaseUrl,
    REDIS_URL: redisUrl.toString(),
    RATE_LIMIT_DEFAULT_PER_MINUTE: '10000',
    RATE_LIMIT_LOGIN_PER_MINUTE: '10000',
    RATE_LIMIT_REFRESH_PER_MINUTE: '10000',
  });
  return { databaseUrl };
}
