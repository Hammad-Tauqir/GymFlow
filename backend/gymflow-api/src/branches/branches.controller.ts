import { Controller, Get, Module, Param, ParseUUIDPipe } from '@nestjs/common';
import {
  ApiBearerAuth,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiProperty,
  ApiTags,
} from '@nestjs/swagger';
import {
  type AuthContext,
  branchScope,
  CurrentAuth,
  RequirePermissions,
} from '../authorization/auth-context.js';
import { Permissions } from '../authorization/permission-catalog.js';
import { ApiError } from '../common/errors/api-error.js';
import { PrismaService } from '../database/prisma.service.js';

class BranchDto {
  @ApiProperty() id!: string;
  @ApiProperty() name!: string;
  @ApiProperty() code!: string;
  @ApiProperty({ nullable: true, type: String }) address!: string | null;
  @ApiProperty({ nullable: true, type: String }) phone!: string | null;
  @ApiProperty({ nullable: true, type: String }) timezone!: string | null;
  @ApiProperty() isActive!: boolean;
}

const BRANCH_SELECT = {
  id: true,
  name: true,
  code: true,
  address: true,
  phone: true,
  timezone: true,
  isActive: true,
} as const;

@ApiTags('branches')
@ApiBearerAuth()
@Controller('branches')
export class BranchesController {
  constructor(private readonly prisma: PrismaService) {}

  @Get()
  @RequirePermissions(Permissions.BRANCHES_READ)
  @ApiOkResponse({ type: [BranchDto] })
  list(@CurrentAuth() auth: AuthContext): Promise<BranchDto[]> {
    return this.prisma.branch.findMany({
      where: { ...branchScope(auth), deletedAt: null },
      select: BRANCH_SELECT,
      orderBy: { name: 'asc' },
    });
  }

  @Get(':id')
  @RequirePermissions(Permissions.BRANCHES_READ)
  @ApiOkResponse({ type: BranchDto })
  @ApiNotFoundResponse({
    description:
      'Also returned for branches of other gyms (no existence leak).',
  })
  async get(
    @CurrentAuth() auth: AuthContext,
    @Param('id', new ParseUUIDPipe()) id: string,
  ): Promise<BranchDto> {
    const scope = branchScope(auth);
    const branch = await this.prisma.branch.findFirst({
      where: {
        AND: [
          { id },
          { gymId: scope.gymId },
          scope.id ? { id: scope.id } : {},
          { deletedAt: null },
        ],
      },
      select: BRANCH_SELECT,
    });
    if (!branch)
      throw ApiError.notFound('BRANCH_NOT_FOUND', 'Branch not found');
    return branch;
  }
}

@Module({ controllers: [BranchesController] })
export class BranchesModule {}
