import {
  ALL_PERMISSIONS,
  PERMISSION_DESCRIPTIONS,
  ROLE_TEMPLATES,
} from '../authorization/permission-catalog.js';
import type { Prisma, PrismaClient } from '../generated/prisma/client.js';

type Db = PrismaClient | Prisma.TransactionClient;

/** Idempotently upserts the global permission catalogue. Returns key -> id. */
export async function syncPermissionCatalog(
  db: Db,
): Promise<Map<string, string>> {
  const ids = new Map<string, string>();
  for (const key of ALL_PERMISSIONS) {
    const p = await db.permission.upsert({
      where: { key },
      update: { description: PERMISSION_DESCRIPTIONS[key] },
      create: { key, description: PERMISSION_DESCRIPTIONS[key] },
    });
    ids.set(key, p.id);
  }
  return ids;
}

export interface GymInput {
  name: string;
  slug: string;
  timezone: string;
  defaultCurrency: string;
  branch: { name: string; code: string };
}

/**
 * Idempotently creates a gym, its first branch and its system roles (from ROLE_TEMPLATES),
 * keeping system role permissions in sync with the catalogue.
 */
export async function bootstrapGym(db: Db, input: GymInput) {
  const permissionIds = await syncPermissionCatalog(db);

  const gym = await db.gym.upsert({
    where: { slug: input.slug },
    update: {},
    create: {
      name: input.name,
      slug: input.slug,
      timezone: input.timezone,
      defaultCurrency: input.defaultCurrency,
    },
  });

  const branch = await db.branch.upsert({
    where: { gymId_code: { gymId: gym.id, code: input.branch.code } },
    update: {},
    create: { gymId: gym.id, name: input.branch.name, code: input.branch.code },
  });

  const roles = new Map<
    string,
    { id: string; allBranchesByDefault: boolean }
  >();
  for (const t of ROLE_TEMPLATES) {
    const role = await db.role.upsert({
      where: { gymId_key: { gymId: gym.id, key: t.key } },
      update: { name: t.name, description: t.description },
      create: {
        gymId: gym.id,
        key: t.key,
        name: t.name,
        description: t.description,
        isSystem: true,
      },
    });
    if (role.isSystem) {
      await db.rolePermission.deleteMany({ where: { roleId: role.id } });
      await db.rolePermission.createMany({
        data: t.permissions.map((k) => ({
          roleId: role.id,
          permissionId: permissionIds.get(k)!,
        })),
      });
    }
    roles.set(t.key, {
      id: role.id,
      allBranchesByDefault: t.allBranchesByDefault,
    });
  }

  return { gym, branch, roles };
}

/** Links a user to a gym with a role. Branch grants apply only when allBranches is false. */
export async function grantGymAccess(
  db: Db,
  args: {
    gymId: string;
    userId: string;
    roleId: string;
    allBranches: boolean;
    branchIds?: string[];
  },
) {
  const gymUser = await db.gymUser.upsert({
    where: { gymId_userId: { gymId: args.gymId, userId: args.userId } },
    update: {
      roleId: args.roleId,
      allBranches: args.allBranches,
      status: 'ACTIVE',
      deletedAt: null,
    },
    create: {
      gymId: args.gymId,
      userId: args.userId,
      roleId: args.roleId,
      allBranches: args.allBranches,
    },
  });
  if (args.branchIds?.length) {
    await db.gymUserBranch.createMany({
      data: args.branchIds.map((branchId) => ({
        gymUserId: gymUser.id,
        branchId,
        gymId: args.gymId,
      })),
      skipDuplicates: true,
    });
  }
  return gymUser;
}
