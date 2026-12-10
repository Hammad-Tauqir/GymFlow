-- Stage 2: members, counters, outbox, idempotency, application role and row-level security.

-- Trigram indexes for member search (pg_trgm is a trusted extension since PostgreSQL 13).
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- CreateEnum
CREATE TYPE "MemberStatus" AS ENUM ('ACTIVE', 'INACTIVE', 'SUSPENDED');

-- CreateEnum
CREATE TYPE "Gender" AS ENUM ('MALE', 'FEMALE', 'OTHER', 'UNDISCLOSED');

-- AlterTable
ALTER TABLE "Gym" ADD COLUMN     "countryCode" CHAR(2) NOT NULL DEFAULT 'PK';

-- CreateTable
CREATE TABLE "Member" (
    "id" UUID NOT NULL,
    "gymId" UUID NOT NULL,
    "branchId" UUID NOT NULL,
    "memberCode" VARCHAR(20) NOT NULL,
    "firstName" VARCHAR(80) NOT NULL,
    "lastName" VARCHAR(80) NOT NULL,
    "phone" VARCHAR(20) NOT NULL,
    "email" VARCHAR(254),
    "gender" "Gender",
    "dateOfBirth" DATE,
    "profileImageUrl" VARCHAR(500),
    "addressLine" VARCHAR(300),
    "city" VARCHAR(100),
    "emergencyContactName" VARCHAR(120),
    "emergencyContactPhone" VARCHAR(20),
    "emergencyContactRelation" VARCHAR(60),
    "notes" VARCHAR(2000),
    "status" "MemberStatus" NOT NULL DEFAULT 'ACTIVE',
    "statusReason" VARCHAR(300),
    "statusChangedAt" TIMESTAMPTZ(3),
    "createdByUserId" UUID,
    "updatedByUserId" UUID,
    "createdAt" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updatedAt" TIMESTAMPTZ(3) NOT NULL,
    "deletedAt" TIMESTAMPTZ(3),

    CONSTRAINT "Member_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "GymCounter" (
    "gymId" UUID NOT NULL,
    "key" VARCHAR(40) NOT NULL,
    "value" BIGINT NOT NULL,
    "updatedAt" TIMESTAMPTZ(3) NOT NULL,

    CONSTRAINT "GymCounter_pkey" PRIMARY KEY ("gymId","key")
);

-- CreateTable
CREATE TABLE "OutboxEvent" (
    "id" UUID NOT NULL,
    "gymId" UUID NOT NULL,
    "aggregateType" VARCHAR(60) NOT NULL,
    "aggregateId" UUID NOT NULL,
    "eventType" VARCHAR(100) NOT NULL,
    "payload" JSONB NOT NULL,
    "occurredAt" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "publishedAt" TIMESTAMPTZ(3),
    "attempts" INTEGER NOT NULL DEFAULT 0,
    "lastError" VARCHAR(1000),

    CONSTRAINT "OutboxEvent_pkey" PRIMARY KEY ("id")
);

-- CreateTable
CREATE TABLE "IdempotencyRecord" (
    "id" UUID NOT NULL,
    "gymId" UUID NOT NULL,
    "userId" UUID NOT NULL,
    "key" VARCHAR(100) NOT NULL,
    "operation" VARCHAR(100) NOT NULL,
    "requestHash" CHAR(64) NOT NULL,
    "responseStatus" INTEGER NOT NULL,
    "responseBody" JSONB NOT NULL,
    "createdAt" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "IdempotencyRecord_pkey" PRIMARY KEY ("id")
);

-- CreateIndex
CREATE INDEX "Member_gymId_status_idx" ON "Member"("gymId", "status");

-- CreateIndex
CREATE INDEX "Member_gymId_branchId_idx" ON "Member"("gymId", "branchId");

-- CreateIndex
CREATE INDEX "Member_gymId_phone_idx" ON "Member"("gymId", "phone");

-- CreateIndex
CREATE INDEX "Member_gymId_email_idx" ON "Member"("gymId", "email");

-- CreateIndex
CREATE INDEX "Member_gymId_createdAt_idx" ON "Member"("gymId", "createdAt");

-- CreateIndex
CREATE INDEX "Member_firstName_trgm_idx" ON "Member" USING GIN ("firstName" gin_trgm_ops);

-- CreateIndex
CREATE INDEX "Member_lastName_trgm_idx" ON "Member" USING GIN ("lastName" gin_trgm_ops);

-- CreateIndex
CREATE INDEX "Member_email_trgm_idx" ON "Member" USING GIN ("email" gin_trgm_ops);

-- CreateIndex
CREATE INDEX "Member_phone_trgm_idx" ON "Member" USING GIN ("phone" gin_trgm_ops);

-- CreateIndex
CREATE UNIQUE INDEX "Member_gymId_memberCode_key" ON "Member"("gymId", "memberCode");

-- CreateIndex
CREATE UNIQUE INDEX "Member_id_gymId_key" ON "Member"("id", "gymId");

-- CreateIndex
CREATE INDEX "OutboxEvent_publishedAt_occurredAt_idx" ON "OutboxEvent"("publishedAt", "occurredAt");

-- CreateIndex
CREATE INDEX "OutboxEvent_gymId_aggregateType_aggregateId_idx" ON "OutboxEvent"("gymId", "aggregateType", "aggregateId");

-- CreateIndex
CREATE INDEX "IdempotencyRecord_createdAt_idx" ON "IdempotencyRecord"("createdAt");

-- CreateIndex
CREATE UNIQUE INDEX "IdempotencyRecord_gymId_userId_key_key" ON "IdempotencyRecord"("gymId", "userId", "key");

-- AddForeignKey
ALTER TABLE "Member" ADD CONSTRAINT "Member_gymId_fkey" FOREIGN KEY ("gymId") REFERENCES "Gym"("id") ON DELETE RESTRICT ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "Member" ADD CONSTRAINT "Member_branchId_gymId_fkey" FOREIGN KEY ("branchId", "gymId") REFERENCES "Branch"("id", "gymId") ON DELETE RESTRICT ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "GymCounter" ADD CONSTRAINT "GymCounter_gymId_fkey" FOREIGN KEY ("gymId") REFERENCES "Gym"("id") ON DELETE RESTRICT ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "OutboxEvent" ADD CONSTRAINT "OutboxEvent_gymId_fkey" FOREIGN KEY ("gymId") REFERENCES "Gym"("id") ON DELETE RESTRICT ON UPDATE CASCADE;

-- =====================================================================================
-- Application database role (defense in depth).
-- The API connects as gymflow_app: not a superuser, not the table owner, cannot bypass RLS.
-- Migrations keep running as the owner. The LOGIN password is set outside migrations by
-- `npm run db:app-role` (from APP_DB_PASSWORD), so no secret is ever stored here.
-- =====================================================================================
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'gymflow_app') THEN
    CREATE ROLE gymflow_app NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
  END IF;
END $$;

DO $$
BEGIN
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO gymflow_app', current_database());
END $$;

GRANT USAGE ON SCHEMA public TO gymflow_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO gymflow_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO gymflow_app;
-- Tables created by later migrations (same owner) get the same grants automatically.
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO gymflow_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO gymflow_app;

-- The app never touches migration bookkeeping (the table is absent in Prisma's shadow database).
DO $$
BEGIN
  IF to_regclass('public._prisma_migrations') IS NOT NULL THEN
    REVOKE ALL ON public."_prisma_migrations" FROM gymflow_app;
  END IF;
END $$;
-- Members are archived, never deleted. The audit log is append-only.
REVOKE DELETE ON "Member" FROM gymflow_app;
REVOKE UPDATE, DELETE ON "AuditLog" FROM gymflow_app;

-- =====================================================================================
-- Row-level security. Every query on these tables must run inside a transaction that
-- called set_config('app.gym_id', <gym uuid>, true) (see TenantDb.run). Without it no
-- row is visible or writable. FORCE applies the policy to the table owner too.
-- =====================================================================================
ALTER TABLE "Member" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "Member" FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON "Member"
  USING ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid)
  WITH CHECK ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid);

ALTER TABLE "GymCounter" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "GymCounter" FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON "GymCounter"
  USING ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid)
  WITH CHECK ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid);

ALTER TABLE "OutboxEvent" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "OutboxEvent" FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON "OutboxEvent"
  USING ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid)
  WITH CHECK ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid);

ALTER TABLE "IdempotencyRecord" ENABLE ROW LEVEL SECURITY;
ALTER TABLE "IdempotencyRecord" FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON "IdempotencyRecord"
  USING ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid)
  WITH CHECK ("gymId" = NULLIF(current_setting('app.gym_id', true), '')::uuid);

-- =====================================================================================
-- Member permissions for existing gyms' system roles (new gyms get them from ROLE_TEMPLATES).
-- =====================================================================================
INSERT INTO "Permission" ("id", "key", "description", "createdAt") VALUES
  (gen_random_uuid(), 'members.view', 'View members and member statistics', CURRENT_TIMESTAMP),
  (gen_random_uuid(), 'members.create', 'Register new members', CURRENT_TIMESTAMP),
  (gen_random_uuid(), 'members.update', 'Edit member details', CURRENT_TIMESTAMP),
  (gen_random_uuid(), 'members.deactivate', 'Deactivate or suspend members', CURRENT_TIMESTAMP),
  (gen_random_uuid(), 'members.reactivate', 'Reactivate inactive or suspended members', CURRENT_TIMESTAMP)
ON CONFLICT ("key") DO UPDATE SET "description" = EXCLUDED."description";

INSERT INTO "RolePermission" ("roleId", "permissionId", "createdAt")
SELECT r."id", p."id", CURRENT_TIMESTAMP
FROM "Role" r
JOIN "Permission" p ON p."key" LIKE 'members.%'
WHERE r."isSystem"
  AND (
    r."key" IN ('owner', 'manager')
    OR (r."key" = 'receptionist' AND p."key" IN ('members.view', 'members.create', 'members.update'))
    OR (r."key" = 'trainer' AND p."key" = 'members.view')
  )
ON CONFLICT DO NOTHING;
