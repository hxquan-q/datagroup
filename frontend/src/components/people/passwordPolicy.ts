export const PASSWORD_MIN_CHARACTERS = 8;
export const PASSWORD_MAX_UTF8_BYTES = 72;

export type PasswordIssue = "required" | "too_short" | "too_long";

function utf8Length(value: string): number {
  return new TextEncoder().encode(value).length;
}

/** Mirrors the backend password rule: at least 8 characters and at most 72 UTF-8 bytes. */
export function passwordIssue(value: string): PasswordIssue | null {
  if (!value.trim()) return "required";
  if (Array.from(value).length < PASSWORD_MIN_CHARACTERS) return "too_short";
  if (utf8Length(value) > PASSWORD_MAX_UTF8_BYTES) return "too_long";
  return null;
}
