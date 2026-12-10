import {
  type INestApplication,
  RequestMethod,
  ValidationPipe,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { DocumentBuilder, SwaggerModule } from '@nestjs/swagger';
import helmet from 'helmet';
import { Logger } from 'nestjs-pino';
import { AllExceptionsFilter } from './common/errors/all-exceptions.filter.js';
import { type AppEnv, isSwaggerEnabled } from './config/env.js';

export const API_PREFIX = 'api/v1';

/** Shared by main.ts and the e2e tests so tests exercise the real HTTP pipeline. */
export function configureApp(app: INestApplication): void {
  const config = app.get(ConfigService<AppEnv, true>);
  const express = app as NestExpressApplication;

  app.useLogger(app.get(Logger));
  express.disable('x-powered-by');
  express.set('trust proxy', config.get('TRUST_PROXY_HOPS', { infer: true }));
  express.useBodyParser('json', { limit: '100kb' });
  app.use(helmet());

  app.setGlobalPrefix(API_PREFIX, {
    exclude: [
      { path: 'health/live', method: RequestMethod.GET },
      { path: 'health/ready', method: RequestMethod.GET },
    ],
  });

  app.useGlobalPipes(
    new ValidationPipe({
      whitelist: true,
      // Reject unknown fields (e.g. a client-supplied gymId or role) instead of silently dropping them.
      forbidNonWhitelisted: true,
      transform: true,
      stopAtFirstError: false,
    }),
  );
  app.useGlobalFilters(new AllExceptionsFilter());
  app.enableShutdownHooks();

  const swaggerEnabled = isSwaggerEnabled(
    config.get('NODE_ENV', { infer: true }),
    config.get('SWAGGER_ENABLED', { infer: true }),
  );
  if (swaggerEnabled) {
    const doc = new DocumentBuilder()
      .setTitle('GymFlow API')
      .setDescription(
        'Stage 1: authentication, tenancy and health. Stage 2: member management.',
      )
      .setVersion('0.2.0')
      .addBearerAuth()
      .build();
    SwaggerModule.setup(
      'docs',
      app,
      () => SwaggerModule.createDocument(app, doc),
      {
        jsonDocumentUrl: 'docs-json',
      },
    );
  }
}
