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
import { ApiError } from '../common/errors/api-error.js';
import { PrismaService } from '../database/prisma.service.js';

class GymDto {
  @ApiProperty() id!: string;
  @ApiProperty() name!: string;
  @ApiProperty() slug!: string;
  @ApiProperty() status!: string;
  @ApiProperty() timezone!: string;
  @ApiProperty() defaultCurrency!: string;
  @ApiProperty({ type: Object }) settings!: unknown;
}

@ApiTags('gyms')
@ApiBearerAuth()
@Controller('gyms')
export class GymsController {
  constructor(private readonly prisma: PrismaService) {}

  /** There is deliberately no /gyms/:id — the gym always comes from the session. */
  @Get('current')
  @RequirePermissions(Permissions.GYM_READ)
  @ApiOkResponse({ type: GymDto })
  async current(@CurrentAuth() auth: AuthContext): Promise<GymDto> {
    const gym = await this.prisma.gym.findFirst({
      where: { id: auth.gymId, deletedAt: null },
      select: {
        id: true,
        name: true,
        slug: true,
        status: true,
        timezone: true,
        defaultCurrency: true,
        settings: true,
      },
    });
    if (!gym) throw ApiError.notFound();
    return gym;
  }
}

@Module({ controllers: [GymsController] })
export class GymsModule {}
