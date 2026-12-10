/**
 * Single source of truth for permission keys and the role templates seeded into every gym.
 * Backend code checks permissions, never role names.
 */
export const Permissions = {
  GYM_READ: 'gym.read',
  GYM_UPDATE: 'gym.update',
  BRANCHES_READ: 'branches.read',
  BRANCHES_MANAGE: 'branches.manage',
  USERS_READ: 'users.read',
  USERS_MANAGE: 'users.manage',
  ROLES_READ: 'roles.read',
  AUDIT_READ: 'audit.read',
  MEMBERS_VIEW: 'members.view',
  MEMBERS_CREATE: 'members.create',
  MEMBERS_UPDATE: 'members.update',
  MEMBERS_DEACTIVATE: 'members.deactivate',
  MEMBERS_REACTIVATE: 'members.reactivate',
} as const;

export type PermissionKey = (typeof Permissions)[keyof typeof Permissions];

export const PERMISSION_DESCRIPTIONS: Record<PermissionKey, string> = {
  'gym.read': 'View the current gym profile and settings',
  'gym.update': 'Change the gym profile and settings',
  'branches.read': 'View branches the user can access',
  'branches.manage': 'Create, update and archive branches',
  'users.read': 'View staff users of the gym',
  'users.manage': 'Invite, update and suspend staff users',
  'roles.read': 'View roles and their permissions',
  'audit.read': 'View the audit log',
  // Keep these descriptions in sync with migration 20261210061042_stage2_members.
  'members.view': 'View members and member statistics',
  'members.create': 'Register new members',
  'members.update': 'Edit member details',
  'members.deactivate': 'Deactivate or suspend members',
  'members.reactivate': 'Reactivate inactive or suspended members',
};

const MEMBERS_ALL = [
  Permissions.MEMBERS_VIEW,
  Permissions.MEMBERS_CREATE,
  Permissions.MEMBERS_UPDATE,
  Permissions.MEMBERS_DEACTIVATE,
  Permissions.MEMBERS_REACTIVATE,
] as const;

export const ALL_PERMISSIONS = Object.values(Permissions) as PermissionKey[];

export interface RoleTemplate {
  key: string;
  name: string;
  description: string;
  /** Default branch scope for users created with this role. */
  allBranchesByDefault: boolean;
  permissions: readonly PermissionKey[];
}

export const ROLE_TEMPLATES: readonly RoleTemplate[] = [
  {
    key: 'owner',
    name: 'Owner',
    description: 'Full control of the gym',
    allBranchesByDefault: true,
    permissions: ALL_PERMISSIONS,
  },
  {
    key: 'manager',
    name: 'Manager',
    description: 'Manages branches, staff and daily operations',
    allBranchesByDefault: true,
    permissions: [
      Permissions.GYM_READ,
      Permissions.BRANCHES_READ,
      Permissions.BRANCHES_MANAGE,
      Permissions.USERS_READ,
      Permissions.USERS_MANAGE,
      Permissions.ROLES_READ,
      Permissions.AUDIT_READ,
      ...MEMBERS_ALL,
    ],
  },
  {
    key: 'receptionist',
    name: 'Receptionist',
    description: 'Front-desk operations at assigned branches',
    allBranchesByDefault: false,
    permissions: [
      Permissions.GYM_READ,
      Permissions.BRANCHES_READ,
      Permissions.MEMBERS_VIEW,
      Permissions.MEMBERS_CREATE,
      Permissions.MEMBERS_UPDATE,
    ],
  },
  {
    key: 'trainer',
    name: 'Trainer',
    description: 'Training staff at assigned branches',
    allBranchesByDefault: false,
    permissions: [
      Permissions.GYM_READ,
      Permissions.BRANCHES_READ,
      Permissions.MEMBERS_VIEW,
    ],
  },
  {
    key: 'member',
    name: 'Member',
    description: 'Gym member with self-service access only',
    allBranchesByDefault: false,
    permissions: [Permissions.GYM_READ],
  },
];
