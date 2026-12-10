import {
  Controller,
  Get,
  HttpStatus,
  Inject,
  Module,
  Res,
} from '@nestjs/common';
import {
  ApiOkResponse,
  ApiServiceUnavailableResponse,
  ApiTags,
} from '@nestjs/swagger';
import { SkipThrottle } from '@nestjs/throttler';
import type { Response } from 'express';
import type { Redis } from 'ioredis';
import { Public } from '../authorization/auth-context.js';
import { PrismaService } from '../database/prisma.service.js';
import { REDIS } from '../redis/redis.module.js';

type CheckStatus = 'up' | 'down';

async function timed(
  check: () => Promise<unknown>,
  timeoutMs = 2000,
): Promise<CheckStatus> {
  try {
    await Promise.race([
      check(),
      new Promise((_, reject) =>
        setTimeout(() => reject(new Error('timeout')), timeoutMs),
      ),
    ]);
    return 'up';
  } catch {
    return 'down';
  }
}

@ApiTags('health')
@Public()
@SkipThrottle()
@Controller('health')
export class HealthController {
  constructor(
    private readonly prisma: PrismaService,
    @Inject(REDIS) private readonly redis: Redis,
  ) {}

  /** Liveness: the process is running. No dependency checks. */
  @Get('live')
  @ApiOkResponse({ description: 'Process is alive' })
  live() {
    return { status: 'ok' };
  }

  /** Readiness: PostgreSQL and Redis are reachable. Returns 503 otherwise. */
  @Get('ready')
  @ApiOkResponse({ description: 'All dependencies reachable' })
  @ApiServiceUnavailableResponse({
    description: 'At least one dependency is down',
  })
  async ready(@Res({ passthrough: true }) res: Response) {
    const [database, redis] = await Promise.all([
      timed(() => this.prisma.$queryRaw`SELECT 1`),
      timed(() => this.redis.ping()),
    ]);
    const ok = database === 'up' && redis === 'up';
    res.status(ok ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE);
    return { status: ok ? 'ok' : 'error', checks: { database, redis } };
  }
}

@Module({ controllers: [HealthController] })
export class HealthModule {}
