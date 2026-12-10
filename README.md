# GymFlow

Multi-tenant gym management system: one Android app (role-based) + NestJS API + PostgreSQL.
Project rules (`CLAUDE.md`), the stage brief and the progress log (`docs/PROGRESS.md`) are kept locally and are not
part of this repository.

```
app/                      Android app (Kotlin, Compose, Hilt, Room, WorkManager, Retrofit)
backend/gymflow-api/      NestJS API (Prisma 7, PostgreSQL, Redis)
infrastructure/           docker-compose, Postgres init SQL, smoke-test script
automation/workflows/     n8n workflow exports (none yet)
docs/                     progress log and stage brief
```

## Prerequisites
- Docker Desktop, Node.js 22+ (24 recommended), Android Studio (bundled JBR is used for Gradle).
- `java` does not need to be on PATH; set `JAVA_HOME` to the Android Studio JBR for terminal builds.

## 1. Configure environment
```powershell
Copy-Item .env.example .env
# Edit .env: replace every "change-me" value. Generate secrets e.g. with:
node -e "console.log(require('crypto').randomBytes(48).toString('base64url'))"
```
`.env` is git-ignored. Never commit real secrets.

Default host ports (all bound to 127.0.0.1, changeable in `.env`):

| Service | Host port |
|---|---|
| PostgreSQL | 5433 |
| Redis | 6379 |
| API | 3000 |
| n8n | 5679 |

## 2. Start Postgres + Redis
```powershell
docker compose -f infrastructure/docker-compose.yml --env-file .env up -d postgres redis
```
The init script also creates the `gymflow_test` database used by e2e tests.

## 3. Backend
```powershell
cd backend/gymflow-api
npm ci
npm run db:generate     # generate Prisma client (src/generated, git-ignored)
npm run db:deploy       # apply migrations (use db:migrate when authoring new ones)
npm run db:seed         # dev gym + branch + owner from SEED_* vars (idempotent, refuses in production)
npm run start:dev
```
- Swagger UI: http://localhost:3000/docs (disabled in production unless `SWAGGER_ENABLED=true`)
- Health: http://localhost:3000/health/live, http://localhost:3000/health/ready
- API prefix: `/api/v1`

Full stack in Docker (runs migrations in a one-off `migrate` container first):
```powershell
docker compose -f infrastructure/docker-compose.yml --env-file .env up -d --build
```

### Backend checks
```powershell
npm run lint; npm run format:check; npm run typecheck
npm test               # unit tests
npm run test:e2e       # needs Postgres + Redis running; resets the gymflow_test DB
node ../../infrastructure/scripts/smoke-test.mjs   # against a running API, uses SEED_* creds
```
Before committing, from the repo root: `node infrastructure/scripts/secret-scan.mjs`
(fails if any secret value from `.env` appears in a file git would commit).

## 4. Android
Open the repository root in Android Studio and run the `app` configuration.

- Debug API URL defaults to `http://10.0.2.2:3000/` (the host machine as seen from the emulator).
  Override for a physical device with a Gradle property, e.g. in `~/.gradle/gradle.properties`:
  `gymflow.apiBaseUrl.debug=http://192.168.1.10:3000/`
  (cleartext is only allowed in debug for 10.0.2.2/localhost/127.0.0.1, so a LAN IP also needs
  `app/src/debug/res/xml/network_security_config.xml` updated, or use `adb reverse tcp:3000 tcp:3000`
  with `http://127.0.0.1:3000/`).
- Release URL: `gymflow.apiBaseUrl.release` (HTTPS only).

Terminal build and tests:
```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```
On Windows user paths containing a space, Robolectric's jar cache is redirected to
`%PUBLIC%\robolectric-m2` automatically (override with `-Pgymflow.robolectricRepo=<dir>`).

## Security notes
- Access tokens: 15-minute JWT; refresh tokens: opaque, rotated on every use, stored hashed; reuse revokes the session.
- Passwords: Argon2id. Tenant (gym) and role come from the server-side session, never from the request body.
- On Android, tokens are encrypted with an Android Keystore AES-GCM key; backups are disabled.
