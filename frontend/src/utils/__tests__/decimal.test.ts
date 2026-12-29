import { reactive } from "vue";
import { describe, expect, it } from "vitest";
import { compareDecimals, exactNumberText, parseDecimal, parseExactJson } from "../decimal";

const compare = (left: string, right: string) =>
  Math.sign(compareDecimals(parseDecimal(left)!, parseDecimal(right)!));

describe("decimal comparison", () => {
  it.each([
    ["9", "10", -1],
    ["-9", "-10", 1],
    ["-1", "1", -1],
    ["0", "-0.00", 0],
    ["1.50", "1.5", 0],
    ["0.05", "0.5", -1],
    ["1e3", "999.99", 1],
    ["9007199254740993", "9007199254740992", 1],
    ["0.12345678901234567891", "0.12345678901234567890", 1],
  ])("orders %s against %s exactly", (left, right, expected) => {
    expect(compare(left, right)).toBe(expected);
  });

  it("rejects text that is not a decimal number", () => {
    for (const text of ["", "1,000", "12%", "abc", "1.2.3"]) {
      expect(parseDecimal(text)).toBeUndefined();
    }
  });
});

describe("exact JSON numbers", () => {
  it("keeps the source text of numbers a double cannot hold", () => {
    const { rows } = parseExactJson<{ rows: number[][] }>(
      '{"rows":[[9007199254740993,0.12345678901234567891,12.50,1E+3,7]]}',
    );
    expect(exactNumberText(rows[0], 0)).toBe("9007199254740993");
    expect(exactNumberText(rows[0], 1)).toBe("0.12345678901234567891");
    for (const index of [2, 3, 4]) expect(exactNumberText(rows[0], index)).toBeUndefined();
    expect(typeof rows[0][0]).toBe("number");
    expect(exactNumberText(reactive({ rows }).rows[0], 0)).toBe("9007199254740993");
  });
});
