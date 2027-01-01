export interface ResultTime {
  seconds: number;
  fraction: string;
}

const DATE_TIME =
  /^(\d{4})[-/](\d{1,2})(?:[-/](\d{1,2})(?:[ T](\d{1,2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?\s*(Z|[+-]\d{2}:?\d{2})?)?)?$/i;
const CHINESE_DATE = /^(\d{4})年(\d{1,2})月(?:(\d{1,2})日)?$/;

/** Reads a date on the UTC time line; a value without an offset counts as UTC. */
export function parseTime(text: string): ResultTime | undefined {
  const match = DATE_TIME.exec(text) ?? CHINESE_DATE.exec(text);
  if (!match) return;
  const [year, month, day, hour, minute, second] = [1, 2, 3, 4, 5, 6].map((group) =>
    Number(match[group] ?? (group === 3 ? 1 : 0)),
  );
  const date = new Date(Date.UTC(year, month - 1, day));
  const valid = date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
  if (!valid || hour > 23 || minute > 59 || second > 59) return;
  const zone = /^([+-])(\d{2}):?(\d{2})$/.exec(match[8] ?? "");
  if (zone && (Number(zone[2]) > 23 || Number(zone[3]) > 59)) return;
  const offset = zone ? Number(`${zone[1]}1`) * (Number(zone[2]) * 60 + Number(zone[3])) : 0;
  return {
    seconds: date.getTime() / 1000 + hour * 3600 + (minute - offset) * 60 + second,
    fraction: (match[7] ?? "").padEnd(9, "0"),
  };
}

export function compareTimes(a: ResultTime, b: ResultTime): number {
  return a.seconds - b.seconds || Number(a.fraction > b.fraction) - Number(a.fraction < b.fraction);
}
