/** Bounds of the per-call timeout a service may set, in seconds. */
export const CALL_TIMEOUT_MIN = 1;
export const CALL_TIMEOUT_MAX = 600;

const ipv4 = /^(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(?:\.(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$/;

function isIpv6(value: string): boolean {
  if (!value.includes(":") || /[^\da-f:.]/i.test(value)) return false;
  try {
    // The WHATWG host parser accepts exactly the RFC 4291 text forms, including embedded IPv4.
    return Boolean(new URL(`http://[${value}]/`).hostname);
  } catch {
    return false;
  }
}

/** One allowlist entry: an IPv4 or IPv6 address, optionally with a CIDR prefix length. */
export function isIpEntry(entry: string): boolean {
  const [address, prefix, extra] = entry.split("/");
  if (extra !== undefined || !address) return false;
  const v4 = ipv4.test(address);
  if (!v4 && !isIpv6(address)) return false;
  if (prefix === undefined) return true;
  if (!/^(?:0|[1-9]\d{0,2})$/.test(prefix)) return false;
  return Number(prefix) <= (v4 ? 32 : 128);
}

/** Splits the textarea value into trimmed, non-empty entries in their entered order. */
export function allowlistEntries(text: string): string[] {
  return text
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
}

/** Shows the first and last characters so a key can be recognised without being disclosed. */
export function maskServiceKey(key: string): string {
  if (key.length <= 12) return "•".repeat(key.length);
  return key.slice(0, 4) + "•".repeat(12) + key.slice(-4);
}
