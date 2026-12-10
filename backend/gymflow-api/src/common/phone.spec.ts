import { normalizePhone, phoneSearchDigits } from './phone.js';

describe('normalizePhone', () => {
  it.each([
    ['03001234567', '+923001234567'],
    ['0300 1234567', '+923001234567'],
    ['0300-123-4567', '+923001234567'],
    ['+92 300 1234567', '+923001234567'],
    ['00923001234567', '+923001234567'],
  ])('normalises Pakistani number %s', (input, expected) => {
    expect(normalizePhone(input, 'PK')).toBe(expected);
  });

  it('keeps foreign numbers in international format', () => {
    expect(normalizePhone('+44 20 7946 0958', 'PK')).toBe('+442079460958');
  });

  it('uses the gym country for local numbers', () => {
    expect(normalizePhone('(202) 555-0143', 'us')).toBe('+12025550143');
  });

  it.each(['', '   ', '12', 'abc', '0300', '+92 300 12', 'x'.repeat(40)])(
    'rejects invalid input %j',
    (input) => {
      expect(normalizePhone(input, 'PK')).toBeNull();
    },
  );
});

describe('phoneSearchDigits', () => {
  it('drops the trunk prefix so local searches match E.164', () => {
    expect(phoneSearchDigits('0300-123')).toBe('300123');
    expect(phoneSearchDigits('+92300')).toBe('92300');
  });

  it('ignores names and very short terms', () => {
    expect(phoneSearchDigits('ali')).toBeNull();
    expect(phoneSearchDigits('12')).toBeNull();
    expect(phoneSearchDigits('M00012')).toBeNull();
  });
});
