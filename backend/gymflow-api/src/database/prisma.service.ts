import {
  Injectable,
  Logger,
  OnModuleDestroy,
  OnModuleInit,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { PrismaPg } from '@prisma/adapter-pg';
import { PrismaClient } from '../generated/prisma/client.js';
import type { AppEnv } from '../config/env.js';

@Injectable()
export class PrismaService
  extends PrismaClient
  implements OnModuleInit, OnModuleDestroy
{
  private readonly logger = new Logger(PrismaService.name);
  private readonly nodeEnv: AppEnv['NODE_ENV'];

  constructor(config: ConfigService<AppEnv, true>) {
    super({
      adapter: new PrismaPg({
        connectionString: config.get('DATABASE_URL', { infer: true }),
      }),
    });
    this.nodeEnv = config.get('NODE_ENV', { infer: true });
  }

  async onModuleInit(): Promise<void> {
    await this.$connect();
    await this.checkRole();
  }

  async onModuleDestroy(): Promise<void> {
    await this.$disconnect();
  }

  /**
   * Row-level security is silently bypassed by superusers and BYPASSRLS roles.
   * Production refuses to start with such a role; other environments log a warning.
   */
  private async checkRole(): Promise<void> {
    const [role] = await this.$queryRaw<
      { name: string; super: boolean; bypass: boolean }[]
    >`SELECT rolname AS name, rolsuper AS super, rolbypassrls AS bypass
      FROM pg_roles WHERE rolname = current_user`;
    if (!role || (!role.super && !role.bypass)) return;

    const message = `Database role "${role.name}" bypasses row-level security. Connect the API as gymflow_app (see .env.example).`;
    if (this.nodeEnv === 'production') throw new Error(message);
    this.logger.warn(message);
  }
}
