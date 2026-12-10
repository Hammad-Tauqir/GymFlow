import {
  canDeactivate,
  canonicalJson,
  canReactivate,
  deactivatableFrom,
  formatMemberCode,
  IDEMPOTENCY_KEY_PATTERN,
  requestHash,
} from './member-rules.js';

describe('formatMemberCode', () => {
  it('pads to five digits', () => {
    expect(formatMemberCode(1)).toBe('M00001');
    expect(formatMemberCode(42n)).toBe('M00042');
    expect(formatMemberCode(99999)).toBe('M99999');
  });

  it('grows instead of wrapping', () => {
    expect(formatMemberCode(100000)).toBe('M100000');
  });

  it('rejects non-positive sequences', () => {
    expect(() => formatMemberCode(0)).toThrow();
  });
});

describe('status transitions', () => {
  it('allows deactivating or suspending an active member', () => {
    expect(canDeactivate('ACTIVE', 'INACTIVE')).toBe(true);
    expect(canDeactivate('ACTIVE', 'SUSPENDED')).toBe(true);
  });

  it('allows a suspended member to become inactive but not re-suspended', () => {
    expect(canDeactivate('SUSPENDED', 'INACTIVE')).toBe(true);
    expect(canDeactivate('SUSPENDED', 'SUSPENDED')).toBe(false);
  });

  it('never deactivates an inactive member again or to ACTIVE', () => {
    expect(canDeactivate('INACTIVE', 'INACTIVE')).toBe(false);
    expect(canDeactivate('INACTIVE', 'SUSPENDED')).toBe(false);
    expect(canDeactivate('ACTIVE', 'ACTIVE')).toBe(false);
  });

  it('lists the source statuses for each target', () => {
    expect(deactivatableFrom('INACTIVE').sort()).toEqual([
      'ACTIVE',
      'SUSPENDED',
    ]);
    expect(deactivatableFrom('SUSPENDED')).toEqual(['ACTIVE']);
  });

  it('reactivates only inactive or suspended members', () => {
    expect(canReactivate('INACTIVE')).toBe(true);
    expect(canReactivate('SUSPENDED')).toBe(true);
    expect(canReactivate('ACTIVE')).toBe(false);
  });
});

describe('idempotency request hash', () => {
  it('ignores key order and undefined values', () => {
    expect(canonicalJson({ b: 1, a: 'x', c: undefined })).toBe(
      '{"a":"x","b":1}',
    );
    expect(requestHash({ a: 1, b: [1, { d: 2, c: 3 }] })).toBe(
      requestHash({ b: [1, { c: 3, d: 2 }], a: 1 }),
    );
  });

  it('differs when a value differs', () => {
    expect(requestHash({ phone: '0300' })).not.toBe(
      requestHash({ phone: '0301' }),
    );
  });

  it('is a 64-char hex digest', () => {
    expect(requestHash({})).toMatch(/^[0-9a-f]{64}$/);
  });

  it('accepts UUID keys and rejects short or unsafe ones', () => {
    expect(
      IDEMPOTENCY_KEY_PATTERN.test('3f0c8b0e-6f5b-4b8e-9a51-2a1f9f6c1d22'),
    ).toBe(true);
    expect(IDEMPOTENCY_KEY_PATTERN.test('short')).toBe(false);
    expect(IDEMPOTENCY_KEY_PATTERN.test('has spaces in it')).toBe(false);
  });
});
