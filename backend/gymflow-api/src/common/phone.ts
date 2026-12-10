import {
  type CountryCode,
  parsePhoneNumberFromString,
} from 'libphonenumber-js/max';

/**
 * Normalises a user-entered phone number to E.164 (e.g. "0300 1234567" -> "+923001234567").
 * Local numbers are interpreted in the gym's country. Returns null when the number is not valid.
 */
export function normalizePhone(
  raw: string,
  defaultCountry: string,
): string | null {
  const input = raw.trim();
  if (input.length === 0 || input.length > 32) return null;
  const parsed = parsePhoneNumberFromString(
    input,
    defaultCountry.toUpperCase() as CountryCode,
  );
  if (!parsed || !parsed.isValid()) return null;
  return parsed.number;
}

/**
 * Digits a phone search term should match inside a stored E.164 number.
 * "0300-123" matches "+92300123...": the national trunk prefix 0 is dropped.
 */
export function phoneSearchDigits(term: string): string | null {
  if (!/^[+\d\s().-]+$/.test(term)) return null;
  let digits = term.replace(/\D/g, '');
  if (digits.startsWith('0')) digits = digits.replace(/^0+/, '');
  return digits.length >= 3 ? digits : null;
}
