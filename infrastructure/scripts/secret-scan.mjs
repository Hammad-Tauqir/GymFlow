// Fails if any secret value from the local .env appears in a file git would commit.
// Usage (repo root): node infrastructure/scripts/secret-scan.mjs
// Prints only file names, never the secret values.
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';

const SECRET_KEYS = /^(POSTGRES_PASSWORD|REDIS_PASSWORD|JWT_ACCESS_SECRET|SEED_OWNER_PASSWORD|N8N_ENCRYPTION_KEY|APP_DB_PASSWORD)=(.+)$/;

if (!existsSync('.env')) {
  console.log('No .env found; nothing to compare against.');
  process.exit(0);
}
const secrets = readFileSync('.env', 'utf8')
  .split(/\r?\n/)
  .map((line) => SECRET_KEYS.exec(line.trim())?.[2]?.trim())
  .filter((v) => v && v.length >= 8 && !v.includes('change-me'));

const files = execFileSync('git', ['ls-files', '--cached', '--others', '--exclude-standard'], { encoding: 'utf8' })
  .split('\n')
  .filter((f) => f && existsSync(f) && statSync(f).isFile());

let hits = 0;
for (const file of files) {
  const content = readFileSync(file, 'latin1');
  if (secrets.some((s) => content.includes(s))) {
    console.log(`SECRET VALUE FOUND IN: ${file}`);
    hits++;
  }
}
console.log(`Scanned ${files.length} files against ${secrets.length} secret values: ${hits} hit(s).`);
process.exit(hits ? 1 : 0);
