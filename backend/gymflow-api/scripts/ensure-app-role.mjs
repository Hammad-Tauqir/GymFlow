/**
 * Gives the `gymflow_app` role (created by migrations) LOGIN and the password from APP_DB_PASSWORD.
 * Runs as the database owner (MIGRATION_DATABASE_URL, falling back to DATABASE_URL). Idempotent.
 *
 *   npm run db:app-role            (after `npm run db:deploy`)
 *
 * The password is sent as an escaped literal and never printed.
 */
import path from 'node:path';
import { config as loadEnv } from 'dotenv';
import pg from 'pg';

loadEnv({ path: path.resolve(import.meta.dirname, '../../../.env'), quiet: true });

const ROLE = 'gymflow_app';
const ownerUrl = process.env.MIGRATION_DATABASE_URL || process.env.DATABASE_URL;
const password = process.env.APP_DB_PASSWORD;

if (!ownerUrl) throw new Error('MIGRATION_DATABASE_URL (or DATABASE_URL) is not set');
if (!password || password.length < 16 || password.startsWith('change-me')) {
  throw new Error('APP_DB_PASSWORD must be set to a real value of at least 16 characters');
}
if (new URL(ownerUrl).username === ROLE) {
  throw new Error(`MIGRATION_DATABASE_URL must use the owner account, not ${ROLE}`);
}

const client = new pg.Client({ connectionString: ownerUrl });
await client.connect();
try {
  const { rowCount } = await client.query('SELECT 1 FROM pg_roles WHERE rolname = $1', [ROLE]);
  if (!rowCount) {
    throw new Error(`Role ${ROLE} does not exist yet. Run the migrations first (npm run db:deploy).`);
  }
  await client.query(
    `ALTER ROLE ${client.escapeIdentifier(ROLE)} WITH LOGIN PASSWORD ${client.escapeLiteral(password)}`,
  );
  console.log(`Role ${ROLE}: LOGIN enabled, password set from APP_DB_PASSWORD.`);
} finally {
  await client.end();
}
