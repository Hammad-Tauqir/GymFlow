import { Controller, Get, Module } from '@nestjs/common';
import {
  ApiBearerAuth,
  ApiOkResponse,
  ApiProperty,
  ApiTags,
} from '@nestjs/swagger';
import {
  type AuthContext,
  CurrentAuth,
  RequirePermissions,
} from '../authorization/auth-context.js';
import { Permissions } from '../authorization/permission-catalog.js';
import { PrismaService } from '../database/prisma.service.js';

class StaffUserDto {
  @ApiProperty({ description: 'GymUser id (membership in this gym)' })
  id!: string;
  @ApiProperty() userId!: string;
  @ApiProperty() email!: string;
  @ApiProperty() fullName!: string;
  @ApiProperty() status!: string;
  @ApiProperty() roleKey!: string;
  @ApiProperty() roleName!: string;
  @ApiProperty() allBranches!: boolean;
  @ApiProperty({ type: [String] }) branchIds!: string[];
}

@ApiTags('users')
@ApiBearerAuth()
@Controller('users')
export class UsersController {
  constructor(private readonly prisma: PrismaService) {}

  /** Staff of the caller's gym only. Password hashes are never selected. */
  @Get()
  @RequirePermissions(Permissions.USERS_READ)
  @ApiOkResponse({ type: [StaffUserDto] })
  async list(@CurrentAuth() auth: AuthContext): Promise<StaffUserDto[]> {
    const rows = await this.prisma.gymUser.findMany({
      where: { gymId: auth.gymId, deletedAt: null, user: { deletedAt: null } },
      select: {
        id: true,
        status: true,
        allBranches: true,
        user: { select: { id: true, email: true, fullName: true } },
        role: { select: { key: true, name: true } },
        branches: { select: { branchId: true } },
      },
      orderBy: { createdAt: 'asc' },
    });
    return rows.map((r) => ({
      id: r.id,
      userId: r.user.id,
      email: r.user.email,
      fullName: r.user.fullName,
      status: r.status,
      roleKey: r.role.key,
      roleName: r.role.name,
      allBranches: r.allBranches,
      branchIds: r.branches.map((b) => b.branchId),
    }));
  }
}

@Module({ controllers: [UsersController] })
export class UsersModule {}
