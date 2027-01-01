import type { AssistantCell, AssistantResult } from "~/api/assistantChat";
import { compareDecimals, exactNumberText, parseDecimal, type Decimal } from "~/utils/decimal";

export type ResultTable = Pick<AssistantResult, "columns" | "rows">;
export interface ResultSort {
  column: number;
  direction: "asc" | "desc";
}
export interface ResultColumn {
  /** Every value is a number and the column does not hold identifiers or codes. */
  numeric: boolean;
  /** Every value is a date, which reads badly when it wraps. */
  temporal: boolean;
  /** The values are clearly quantities, so thousands separators cannot misrepresent them. */
  grouped: boolean;
}

/** The raw value as text, with every digit the server sent; null reads as empty text. */
export function cellText(row: AssistantCell[], index: number): string {
  const value = row[index];
  if (value === null || value === undefined) return "";
  return exactNumberText(row, index) ?? String(value);
}

/** Match raw values and the numbers readers can copy from the rendered table. */
export function filterRows(
  rows: AssistantCell[][],
  profiles: ResultColumn[],
  keyword: string,
  locale: string,
): AssistantCell[][] {
  const needle = keyword.trim().toLowerCase();
  if (!needle) return rows;
  return rows.filter((row) =>
    profiles.some(
      (profile, index) =>
        cellText(row, index).toLowerCase().includes(needle) ||
        (profile.grouped && formatCell(row, index, profile, locale).includes(needle)),
    ),
  );
}

export function nextSort(current: ResultSort | undefined, column: number): ResultSort | undefined {
  if (current?.column !== column) return { column, direction: "asc" };
  return current.direction === "asc" ? { column, direction: "desc" } : undefined;
}

type SortKey =
  | { rank: 0; number: Decimal }
  | { rank: 1; seconds: number; fraction: string }
  | { rank: 2; text: string }
  | { rank: 3 };

/** Returns the rows in display order: numbers, then dates, then text; empty values always last. */
export function sortRows(
  { rows }: ResultTable,
  sort: ResultSort | undefined,
  locale: string,
): AssistantCell[][] {
  if (!sort) return [...rows];
  const collator = new Intl.Collator(locale, { numeric: true });
  const direction = sort.direction === "asc" ? 1 : -1;
  return rows
    .map((row) => ({ row, key: sortKey(cellText(row, sort.column)) }))
    .sort((a, b) => {
      if (a.key.rank === 3 || b.key.rank === 3)
        return a.key.rank === b.key.rank ? 0 : a.key.rank - b.key.rank;
      return direction * compareKeys(a.key, b.key, collator);
    })
    .map(({ row }) => row);
}

function sortKey(raw: string): SortKey {
  const text = raw.trim();
  if (!text) return { rank: 3 };
  const number = parseDecimal(text);
  if (number) return { rank: 0, number };
  const time = parseTime(text);
  return time ? { rank: 1, ...time } : { rank: 2, text };
}

function compareKeys(a: SortKey, b: SortKey, collator: Intl.Collator): number {
  if (a.rank === 0 && b.rank === 0) return compareDecimals(a.number, b.number);
  if (a.rank === 1 && b.rank === 1) {
    return (
      a.seconds - b.seconds || Number(a.fraction > b.fraction) - Number(a.fraction < b.fraction)
    );
  }
  if (a.rank === 2 && b.rank === 2) return collator.compare(a.text, b.text);
  return a.rank - b.rank;
}

const DATE_TIME =
  /^(\d{4})[-/](\d{1,2})(?:[-/](\d{1,2})(?:[ T](\d{1,2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?\s*(Z|[+-]\d{2}:?\d{2})?)?)?$/i;
const CHINESE_DATE = /^(\d{4})年(\d{1,2})月(?:(\d{1,2})日)?$/;

/** Reads a date on the UTC time line; a value without an offset counts as UTC. */
function parseTime(text: string) {
  const match = DATE_TIME.exec(text) ?? CHINESE_DATE.exec(text);
  if (!match) return;
  const [year, month, day, hour, minute, second] = [1, 2, 3, 4, 5, 6].map((group) =>
    Number(match[group] ?? (group === 3 ? 1 : 0)),
  );
  const date = new Date(Date.UTC(year, month - 1, day));
  const valid = date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
  if (!valid || hour > 23 || minute > 59 || second > 59) return;
  const zone = /^([+-])(\d{2}):?(\d{2})$/.exec(match[8] ?? "");
  const offset = zone ? Number(`${zone[1]}1`) * (Number(zone[2]) * 60 + Number(zone[3])) : 0;
  return {
    seconds: date.getTime() / 1000 + hour * 3600 + (minute - offset) * 60 + second,
    fraction: (match[7] ?? "").padEnd(9, "0"),
  };
}

const PLAIN_NUMBER = /^-?\d+(?:\.\d+)?$/;
const LEADING_ZERO = /^[+-]?0\d/;

const IDENTIFIER_WORDS = new Set(
  (
    "id ids uid uuid guid code codes no nos nbr number key sn serial sku barcode version " +
    "phone mobile tel telephone fax zip zipcode postcode postal " +
    "account card material order batch lot"
  ).split(" "),
);
const IDENTIFIER_ZH = /(?:号|码|工单|订单|批次|物料|手机|电话|邮编|版本|标识|主键)$/;
const PERIOD_WORDS = new Set("year yr month day date week quarter hour period".split(" "));
const PERIOD_ZH = /(?:年|年份|年度|月|月份|日|日期|周|周次|季度|期间|时间|时段)$/;
const QUANTITY_WORDS = new Set(
  (
    "amount amt count cnt qty quantity total sum subtotal avg average mean median min max value " +
    "output sales revenue income cost price profit fee balance budget stock inventory volume weight " +
    "area length distance duration seconds minutes hours days rate ratio yield score usage capacity " +
    "defects units pieces"
  ).split(" "),
);
/** Leading words that make the whole name a quantity, as in "total orders". */
const AGGREGATE_WORDS = new Set("total sum avg average count cnt".split(" "));
const QUANTITY_ZH =
  /(?:数|量|额|价|值|率|合计|总计|小计|成本|费用|收入|支出|利润|库存|工时|时长|小时|分钟|天数|得分|面积|长度)$/;

/** Decides from the name and all values; anything uncertain stays ungrouped. */
export function profileColumn({ columns, rows }: ResultTable, index: number): ResultColumn {
  const name = columns[index].replace(/[（([][^）)\]]*[）)\]]\s*$/, "").trim();
  const words = name
    .replaceAll(/([a-z\d])([A-Z])/g, "$1 $2")
    .replaceAll(/([A-Z])([A-Z][a-z])/g, "$1 $2")
    .toLowerCase()
    .split(/[^\p{L}\p{N}]+/u)
    .filter(Boolean);
  const last = (words.at(-1) ?? "").replace(/(\D)\d+$/, "$1");
  const texts = rows.map((row) => cellText(row, index)).filter((text) => text.trim());
  const numeric =
    texts.length > 0 &&
    rows.every((row) => typeof row[index] !== "boolean") &&
    !IDENTIFIER_WORDS.has(last) &&
    !IDENTIFIER_ZH.test(name) &&
    texts.every((text) => parseDecimal(text) && !LEADING_ZERO.test(text));
  const period = PERIOD_WORDS.has(last) || PERIOD_ZH.test(name);
  const quantity =
    QUANTITY_WORDS.has(last) ||
    AGGREGATE_WORDS.has(words[0]) ||
    QUANTITY_ZH.test(name) ||
    texts.some((text) => /^-|\./.test(text));
  const temporal = texts.length > 0 && texts.every((text) => parseTime(text.trim()));
  return { numeric, temporal, grouped: numeric && !period && quantity };
}

const numberFormats = new Map<string, { integer: Intl.NumberFormat; separator: string }>();

function numberFormat(locale: string) {
  let format = numberFormats.get(locale);
  if (!format) {
    const parts = new Intl.NumberFormat(locale).formatToParts(1.5);
    format = {
      integer: new Intl.NumberFormat(locale, { useGrouping: true }),
      separator: parts.find(({ type }) => type === "decimal")?.value ?? ".",
    };
    numberFormats.set(locale, format);
  }
  return format;
}

/** The cell as shown; only thousands separators and the decimal mark ever differ from the raw value. */
export function formatCell(
  row: AssistantCell[],
  index: number,
  { grouped }: ResultColumn,
  locale: string,
): string {
  const text = cellText(row, index);
  if (!grouped || !PLAIN_NUMBER.test(text)) return text;
  const { integer, separator } = numberFormat(locale);
  const [whole, fraction] = text.replace("-", "").split(".");
  const sign = text.startsWith("-") ? "-" : "";
  return `${sign}${integer.format(BigInt(whole))}${fraction ? separator + fraction : ""}`;
}
