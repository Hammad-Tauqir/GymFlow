import { isSwaggerEnabled, validateEnv } from './env.js';

const valid = {
  DATABASE_URL: 'postgresql://u:p@localhost:5433/db',
  REDIS_URL: 'redis://:p@localhost:6379/0',
  JWT_ACCESS_SECRET: 'x'.repeat(32),
};

describe('validateEnv', () => {
  it('applies defaults and coerces numbers', () => {
    const env = validateEnv({ ...valid, PORT: '4000' });
    expect(env.PORT).toBe(4000);
    expect(env.JWT_ACCESS_TTL_SECONDS).toBe(900);
    expect(env.NODE_ENV).toBe('development');
  });

  it('rejects a short JWT secret without echoing it', () => {
    expect(() =>
      validateEnv({ ...valid, JWT_ACCESS_SECRET: 'short-secret' }),
    ).toThrow(
      /JWT_ACCESS_SECRET: JWT_ACCESS_SECRET must be at least 32 characters/,
    );
    try {
      validateEnv({ ...valid, JWT_ACCESS_SECRET: 'short-secret' });
    } catch (e) {
      expect((e as Error).message).not.toContain('short-secret');
    }
  });

  it('rejects a non-postgres DATABASE_URL and missing REDIS_URL', () => {
    expect(() => validateEnv({ ...valid, DATABASE_URL: 'mysql://x' })).toThrow(
      /DATABASE_URL/,
    );
    expect(() => validateEnv({ ...valid, REDIS_URL: undefined })).toThrow(
      /REDIS_URL/,
    );
  });

  it('caps access token lifetime at one hour', () => {
    expect(() =>
      validateEnv({ ...valid, JWT_ACCESS_TTL_SECONDS: '86400' }),
    ).toThrow(/JWT_ACCESS_TTL_SECONDS/);
  });

  it('parses SWAGGER_ENABLED as a boolean string', () => {
    expect(
      validateEnv({ ...valid, SWAGGER_ENABLED: 'false' }).SWAGGER_ENABLED,
    ).toBe(false);
  });
});

describe('isSwaggerEnabled', () => {
  it('defaults on in development, off in production, and honours an explicit flag', () => {
    expect(isSwaggerEnabled('development', undefined)).toBe(true);
    expect(isSwaggerEnabled('production', undefined)).toBe(false);
    expect(isSwaggerEnabled('production', true)).toBe(true);
    expect(isSwaggerEnabled('development', false)).toBe(false);
  });
});
