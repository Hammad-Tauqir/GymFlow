# gymflow-api

NestJS 12 (ESM) + Prisma 7 + PostgreSQL + Redis. See the [root README](../../README.md) for setup.

## Layout
```
prisma/            schema.prisma, migrations/, seed.ts
prisma.config.ts   Prisma CLI config (reads ../../.env)
src/
  auth/            login, refresh rotation, logout, /auth/me, JWT guard, Argon2id
  authorization/   permission catalog, role templates, @RequirePermissions + guard
  audit/           audit log writer
  branches/ gyms/ users/  tenant-scoped read endpoints
  common/          error envelope filter, request id, Redis throttler storage
  config/          zod env validation
  database/        PrismaService, tenant bootstrap helpers
  health/          /health/live, /health/ready
test/              e2e specs (real Postgres + Redis, gymflow_test DB)
```

## Conventions
- Global guard order: rate limit -> JWT (session reloaded from DB on every request) -> permissions.
- Routes are protected by default; use `@Public()` to opt out.
- Tenant context (`gymId`, branch scope, permissions) comes only from `@CurrentAuth()`. DTOs use
  `forbidNonWhitelisted`, so clients cannot send `gymId`/`role`.
- Errors: `{ statusCode, code, message, details?, requestId, timestamp, path }`.

## Endpoints (Stage 1)
| Method | Path | Auth |
|---|---|---|
| POST | /api/v1/auth/login | public, rate limited |
| POST | /api/v1/auth/refresh | public, rate limited |
| POST | /api/v1/auth/logout | bearer |
| GET | /api/v1/auth/me | bearer |
| GET | /api/v1/gyms/current | `gym.read` |
| GET | /api/v1/branches, /api/v1/branches/:id | `branches.read` (branch-scoped) |
| GET | /api/v1/users | `users.read` |
| GET | /health/live, /health/ready | public |

OpenAPI: `/docs` and `/docs-json`.

## Scripts
`build`, `start:dev`, `lint`, `format`, `format:check`, `typecheck`, `test`, `test:e2e`,
`db:generate`, `db:migrate`, `db:deploy`, `db:seed`, `db:status`.
