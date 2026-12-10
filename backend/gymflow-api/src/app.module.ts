import { createRequire } from 'node:module';
import { Module } from '@nestjs/common';
import { ConfigModule, ConfigService } from '@nestjs/config';
import { APP_GUARD } from '@nestjs/core';
import { ThrottlerGuard, ThrottlerModule } from '@nestjs/throttler';
import type { Redis } from 'ioredis';
import { LoggerModule } from 'nestjs-pino';
import { AuditModule } from './audit/audit.module.js';
import { AuthModule } from './auth/auth.module.js';
import { JwtAuthGuard } from './auth/jwt-auth.guard.js';
import { PermissionsGuard } from './authorization/permissions.guard.js';
import { BranchesModule } from './branches/branches.controller.js';
import { resolveRequestId } from './common/http/request-meta.js';
import { RedisThrottlerStorage } from './common/throttler/redis-throttler.storage.js';
import { type AppEnv, ROOT_ENV_FILE, validateEnv } from './config/env.js';
import { DatabaseModule } from './database/database.module.js';
import { GymsModule } from './gyms/gyms.controller.js';
import { HealthModule } from './health/health.controller.js';
import { MembersModule } from './members/members.controller.js';
import { REDIS, RedisModule } from './redis/redis.module.js';
import { UsersModule } from './users/users.controller.js';

/** pino-pretty is a dev dependency; production images do not ship it. */
function prettyTransportAvailable(): boolean {
  try {
    createRequire(import.meta.url).resolve('pino-pretty');
    return true;
  } catch {
    return false;
  }
}

/** Paths that must never reach logs. */
export const LOG_REDACT_PATHS = [
  'req.headers.authorization',
  'req.headers.cookie',
  'req.body.password',
  'req.body.refreshToken',
  'res.headers["set-cookie"]',
];

@Module({
  imports: [
    ConfigModule.forRoot({
      isGlobal: true,
      envFilePath: [ROOT_ENV_FILE],
      validate: validateEnv,
      cache: true,
    }),
    LoggerModule.forRootAsync({
      inject: [ConfigService],
      useFactory: (config: ConfigService<AppEnv, true>) => {
        const isDev =
          config.get('NODE_ENV', { infer: true }) === 'development' &&
          prettyTransportAvailable();
        return {
          pinoHttp: {
            level: config.get('LOG_LEVEL', { infer: true }),
            genReqId: (req, res) => {
              const id = resolveRequestId(req);
              res.setHeader('x-request-id', id);
              return id;
            },
            redact: { paths: LOG_REDACT_PATHS, censor: '[REDACTED]' },
            autoLogging: {
              ignore: (req) => (req.url ?? '').startsWith('/health'),
            },
            transport: isDev
              ? { target: 'pino-pretty', options: { singleLine: true } }
              : undefined,
          },
        };
      },
    }),
    ThrottlerModule.forRootAsync({
      inject: [ConfigService, REDIS],
      useFactory: (config: ConfigService<AppEnv, true>, redis: Redis) => ({
        throttlers: [
          {
            name: 'default',
            ttl: 60_000,
            limit: config.get('RATE_LIMIT_DEFAULT_PER_MINUTE', { infer: true }),
          },
        ],
        storage: new RedisThrottlerStorage(redis),
      }),
    }),
    RedisModule,
    DatabaseModule,
    AuditModule,
    AuthModule,
    HealthModule,
    GymsModule,
    BranchesModule,
    UsersModule,
    MembersModule,
  ],
  providers: [
    // Order matters: rate-limit first, then authenticate, then authorize.
    { provide: APP_GUARD, useClass: ThrottlerGuard },
    { provide: APP_GUARD, useExisting: JwtAuthGuard },
    { provide: APP_GUARD, useClass: PermissionsGuard },
  ],
})
export class AppModule {}
