#!/usr/bin/env node
// Manual smoke test against a running API (dev only).
// Usage (from repo root): node infrastructure/scripts/smoke-test.mjs [baseUrl]
// Reads SEED_OWNER_EMAIL / SEED_OWNER_PASSWORD from the root .env. Never prints secrets.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const base = process.argv[2] ?? 'http://localhost:3000';
const env = Object.fromEntries(
  readFileSync(resolve(import.meta.dirname, '../../.env'), 'utf8')
    .split(/\r?\n/)
    .filter((l) => l && !l.startsWith('#') && l.includes('='))
    .map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]),
);

let failures = 0;
async function call(method, path, { body, token } = {}) {
  const res = await fetch(base + path, {
    method,
    headers: {
      'content-type': 'application/json',
      ...(token ? { authorization: `Bearer ${token}` } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  return { status: res.status, json: text ? JSON.parse(text) : null };
}
function check(name, cond, extra = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'}  ${name}${extra ? `  (${extra})` : ''}`);
  if (!cond) failures++;
}

const live = await call('GET', '/health/live');
check('GET /health/live -> 200', live.status === 200);
const ready = await call('GET', '/health/ready');
check('GET /health/ready -> 200', ready.status === 200, JSON.stringify(ready.json?.checks));

const bad = await call('POST', '/api/v1/auth/login', {
  body: { email: env.SEED_OWNER_EMAIL, password: 'definitely-wrong-password' },
});
check('login wrong password -> 401 INVALID_CREDENTIALS', bad.status === 401 && bad.json?.code === 'INVALID_CREDENTIALS');

const login = await call('POST', '/api/v1/auth/login', {
  body: { email: env.SEED_OWNER_EMAIL, password: env.SEED_OWNER_PASSWORD, deviceName: 'smoke-test' },
});
check('login owner -> 200', login.status === 200, `role=${login.json?.role?.key} perms=${login.json?.permissions?.length}`);

const me = await call('GET', '/api/v1/auth/me', { token: login.json?.accessToken });
check('GET /auth/me -> 200', me.status === 200, me.json?.gym?.slug);
const branches = await call('GET', '/api/v1/branches', { token: login.json?.accessToken });
check('GET /branches -> 200', branches.status === 200, `count=${branches.json?.length}`);

// Members (Stage 2). A fixed Idempotency-Key means re-running the smoke test replays the first
// registration instead of creating another member.
const token = login.json?.accessToken;
const stats = await call('GET', '/api/v1/members/stats', { token });
check('GET /members/stats -> 200', stats.status === 200, JSON.stringify(stats.json));
const firstBranch = branches.json?.[0]?.id;
const memberRes = await fetch(`${base}/api/v1/members`, {
  method: 'POST',
  headers: {
    'content-type': 'application/json',
    authorization: `Bearer ${token}`,
    'idempotency-key': 'smoke-test-member-registration-0001',
  },
  body: JSON.stringify({
    firstName: 'Smoke',
    lastName: 'Test',
    phone: '03000000001',
    branchId: firstBranch,
    confirmDuplicate: true,
  }),
});
const member = await memberRes.json();
check(
  'POST /members (idempotent) -> 201',
  memberRes.status === 201 && /^M\d{5,}$/.test(member?.memberCode ?? ''),
  `${member?.memberCode} replayed=${memberRes.headers.get('idempotent-replayed') ?? 'false'}`,
);
const found = await call('GET', `/api/v1/members?q=${encodeURIComponent(member?.memberCode ?? '')}`, { token });
check('GET /members?q=<code> finds it', found.status === 200 && found.json?.items?.some((m) => m.id === member?.id));
const tenantSpoof = await call('GET', `/api/v1/members?gymId=${member?.id}`, { token });
check('client-supplied gymId -> 400', tenantSpoof.status === 400, tenantSpoof.json?.code);

const refreshed = await call('POST', '/api/v1/auth/refresh', { body: { refreshToken: login.json?.refreshToken } });
check('refresh -> 200 with new token', refreshed.status === 200 && refreshed.json?.refreshToken !== login.json?.refreshToken);
const reused = await call('POST', '/api/v1/auth/refresh', { body: { refreshToken: login.json?.refreshToken } });
check('reuse old refresh -> 401 REFRESH_TOKEN_REUSED', reused.status === 401 && reused.json?.code === 'REFRESH_TOKEN_REUSED');
const afterReuse = await call('GET', '/api/v1/auth/me', { token: refreshed.json?.accessToken });
check('session revoked after reuse -> 401', afterReuse.status === 401, afterReuse.json?.code);

const docs = await call('GET', '/docs-json');
check('Swagger /docs-json -> 200', docs.status === 200, `${Object.keys(docs.json?.paths ?? {}).length} paths`);

console.log(failures ? `\n${failures} check(s) FAILED` : '\nAll smoke checks passed');
process.exit(failures ? 1 : 0);
