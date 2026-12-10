import { PasswordService } from './password.service.js';

describe('PasswordService', () => {
  const service = new PasswordService();

  it('hashes with Argon2id and never stores the plain password', async () => {
    const hash = await service.hash('S3cure-Passw0rd!');
    expect(hash.startsWith('$argon2id$')).toBe(true);
    expect(hash).toContain('m=19456,t=2,p=1');
    expect(hash).not.toContain('S3cure-Passw0rd!');
  });

  it('verifies correct and rejects wrong passwords', async () => {
    const hash = await service.hash('correct-password-123');
    expect(await service.verify(hash, 'correct-password-123')).toBe(true);
    expect(await service.verify(hash, 'wrong-password-123')).toBe(false);
  });

  it('returns false (not throw) for a malformed hash', async () => {
    expect(await service.verify('not-a-hash', 'anything')).toBe(false);
  });

  it('dummy verification always fails', async () => {
    expect(
      await service.verifyAgainstDummy('gymflow-dummy-password-for-timing'),
    ).toBe(false);
  });
});
