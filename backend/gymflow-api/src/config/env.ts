import path from 'node:path';
import { z } from 'zod';

/** Repository-root .env, resolved relative to this file (works from both src/ and dist/). */
export const ROOT_ENV_FILE = path.resolve(
  import.meta.dirname,
  '../../../../.env',
);

const positiveInt = (def: number, max?: number) => {
  let s = z.coerce.number().int().positive();
  if (max !== undefined) s = s.max(max);
  return s.default(def);
};

export const EnvSchema = z.object({
  NODE_ENV: z
    .enum(['development', 'test', 'production'])
    .default('development'),
  PORT: positiveInt(3000, 65535),
  TRUST_PROXY_HOPS: z.coerce.number().int().min(0).max(10).default(0),
  LOG_LEVEL: z
    .enum(['fatal', 'error', 'warn', 'info', 'debug', 'trace', 'silent'])
    .default('info'),
  SWAGGER_ENABLED: z.stringbool().optional(),

  DATABASE_URL: z
    .string()
    .regex(/^postgres(ql)?:\/\//, 'DATABASE_URL must be a postgresql:// URL'),
  REDIS_URL: z
    .string()
    .regex(/^rediss?:\/\//, 'REDIS_URL must be a redis:// URL'),

  JWT_ACCESS_SECRET: z
    .string()
    .min(32, 'JWT_ACCESS_SECRET must be at least 32 characters'),
  JWT_ACCESS_TTL_SECONDS: z.coerce
    .number()
    .int()
    .min(60)
    .max(3600)
    .default(900),
  JWT_ISSUER: z.string().min(1).default('gymflow-api'),
  JWT_AUDIENCE: z.string().min(1).default('gymflow-clients'),
  REFRESH_TOKEN_TTL_DAYS: positiveInt(30, 90),
  SESSION_MAX_AGE_DAYS: positiveInt(90, 365),

  RATE_LIMIT_DEFAULT_PER_MINUTE: positiveInt(300),
  RATE_LIMIT_LOGIN_PER_MINUTE: positiveInt(10),
  RATE_LIMIT_REFRESH_PER_MINUTE: positiveInt(30),
});

export type AppEnv = z.infer<typeof EnvSchema>;

/** Used by ConfigModule. Fails fast with a readable message and never echoes secret values. */
export function validateEnv(raw: Record<string, unknown>): AppEnv {
  const result = EnvSchema.safeParse(raw);
  if (!result.success) {
    const issues = result.error.issues
      .map((i) => `  - ${i.path.join('.')}: ${i.message}`)
      .join('\n');
    throw new Error(`Invalid environment configuration:\n${issues}`);
  }
  return result.data;
}

/** Swagger defaults to on outside production; SWAGGER_ENABLED overrides either way. */
export function isSwaggerEnabled(
  nodeEnv: AppEnv['NODE_ENV'],
  flag: boolean | undefined,
): boolean {
  return flag ?? nodeEnv !== 'production';
}
