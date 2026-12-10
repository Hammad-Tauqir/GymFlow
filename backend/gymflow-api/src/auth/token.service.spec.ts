import { ConfigService } from '@nestjs/config';
import { JwtService } from '@nestjs/jwt';
import { TokenService } from './token.service.js';

const env: Record<string, unknown> = {
  JWT_ACCESS_SECRET: 'unit-test-secret-that-is-long-enough-123456',
  JWT_ACCESS_TTL_SECONDS: 900,
  JWT_ISSUER: 'gymflow-api',
  JWT_AUDIENCE: 'gymflow-clients',
};
const config = { get: (k: string) => env[k] } as unknown as ConfigService<
  any,
  true
>;

describe('TokenService', () => {
  const service = new TokenService(new JwtService({}), config);

  it('generates unique 256-bit url-safe refresh tokens', () => {
    const a = TokenService.generateRefreshToken();
    const b = TokenService.generateRefreshToken();
    expect(a).not.toEqual(b);
    expect(a).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  it('hashes refresh tokens deterministically as sha256 hex', () => {
    const t = TokenService.generateRefreshToken();
    expect(TokenService.hashRefreshToken(t)).toEqual(
      TokenService.hashRefreshToken(t),
    );
    expect(TokenService.hashRefreshToken(t)).toMatch(/^[0-9a-f]{64}$/);
    expect(TokenService.hashRefreshToken(t)).not.toContain(t);
  });

  it('round-trips an access token', async () => {
    const { token, expiresAt } = await service.signAccessToken(
      'user-1',
      'session-1',
    );
    const payload = await service.verifyAccessToken(token);
    expect(payload).toMatchObject({
      sub: 'user-1',
      sid: 'session-1',
      typ: 'access',
    });
    expect(expiresAt.getTime()).toBeGreaterThan(Date.now() + 890_000);
  });

  it('rejects tokens signed with another secret', async () => {
    const other = new JwtService({});
    const forged = await other.signAsync(
      { sub: 'user-1', sid: 'session-1', typ: 'access' },
      {
        secret: 'a-completely-different-secret-value-0000',
        issuer: 'gymflow-api',
        audience: 'gymflow-clients',
      },
    );
    expect(await service.verifyAccessToken(forged)).toBeNull();
  });

  it('rejects expired tokens and wrong audience', async () => {
    const jwt = new JwtService({});
    const secret = env.JWT_ACCESS_SECRET as string;
    const expired = await jwt.signAsync(
      {
        sub: 'u',
        sid: 's',
        typ: 'access',
        exp: Math.floor(Date.now() / 1000) - 10,
      },
      { secret, issuer: 'gymflow-api', audience: 'gymflow-clients' },
    );
    const wrongAud = await jwt.signAsync(
      { sub: 'u', sid: 's', typ: 'access' },
      {
        secret,
        issuer: 'gymflow-api',
        audience: 'someone-else',
        expiresIn: 60,
      },
    );
    expect(await service.verifyAccessToken(expired)).toBeNull();
    expect(await service.verifyAccessToken(wrongAud)).toBeNull();
  });

  it('rejects a non-access token type', async () => {
    const jwt = new JwtService({});
    const t = await jwt.signAsync(
      { sub: 'u', sid: 's', typ: 'refresh' },
      {
        secret: env.JWT_ACCESS_SECRET as string,
        issuer: 'gymflow-api',
        audience: 'gymflow-clients',
        expiresIn: 60,
      },
    );
    expect(await service.verifyAccessToken(t)).toBeNull();
  });
});
