import { toRaw } from "vue";

/** An exact decimal: `sign * 0.digits * 10^exponent`, without leading or trailing zero digits. */
export interface Decimal {
  sign: -1 | 0 | 1;
  digits: string;
  exponent: number;
}

export function parseDecimal(text: string): Decimal | undefined {
  const match = /^([+-]?)(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d+))?$/.exec(text);
  if (!match) return;
  const [, sign, integer, fraction = "", power = "0"] = match;
  const all = integer + fraction;
  const significant = all.replace(/^0+/, "");
  if (!significant) return { sign: 0, digits: "", exponent: 0 };
  return {
    sign: sign === "-" ? -1 : 1,
    digits: significant.replace(/0+$/, ""),
    exponent: integer.length - (all.length - significant.length) + Number(power),
  };
}

export function compareDecimals(left: Decimal, right: Decimal): number {
  if (left.sign !== right.sign) return left.sign - right.sign;
  if (left.exponent !== right.exponent) return left.sign * (left.exponent - right.exponent);
  if (left.digits === right.digits) return 0;
  return left.digits < right.digits ? -left.sign : left.sign;
}

const exactTexts = new WeakMap<object, Map<string, string>>();

/**
 * Parses JSON like `JSON.parse` and remembers the source text of every number that a double
 * cannot hold, such as a 19-digit ID. Read it back with `exactNumberText`.
 */
export function parseExactJson<T>(text: string): T {
  return JSON.parse(text, function (this: object, key, value, context?: { source?: string }) {
    const source = context?.source;
    if (typeof value === "number" && source !== undefined) {
      const exact = parseDecimal(source);
      const held = parseDecimal(String(value));
      if (exact && (!held || compareDecimals(exact, held) !== 0)) {
        const texts = exactTexts.get(this) ?? new Map<string, string>();
        exactTexts.set(this, texts.set(key, source));
      }
    }
    return value;
  }) as T;
}

/** The source text of a number that lost digits when `holder` was parsed by `parseExactJson`. */
export function exactNumberText(holder: object, key: string | number): string | undefined {
  return exactTexts.get(toRaw(holder))?.get(String(key));
}
