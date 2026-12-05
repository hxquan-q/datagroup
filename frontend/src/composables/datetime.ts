import { useI18n } from "vue-i18n";
import { i18n } from "~/plugins/i18n";

/** Formats in the console language, which can differ from the browser language. */
export function formatDateTime(rawDate: string, fallback = rawDate) {
  const date = new Date(rawDate);
  if (Number.isNaN(date.getTime())) return fallback;
  return date.toLocaleString(i18n.global.locale.value, {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  });
}

export interface RelativeDayWords {
  today: (time: string) => string;
  yesterday: (time: string) => string;
}

function startOfDay(date: Date) {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
}

/** Formats a timestamp as "today 14:32", "yesterday 17:05" or a short date such as "11月28日". */
export function formatRelativeDay(
  raw: string | number | Date,
  locale: string,
  words: RelativeDayWords,
  now = new Date(),
) {
  const date = new Date(raw);
  if (Number.isNaN(date.getTime())) return "";
  const time = date.toLocaleTimeString(locale, {
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });
  const days = Math.round((startOfDay(now) - startOfDay(date)) / 86_400_000);
  if (days === 0) return words.today(time);
  if (days === 1) return words.yesterday(time);
  return date.toLocaleDateString(locale, {
    year: date.getFullYear() === now.getFullYear() ? undefined : "numeric",
    month: "short",
    day: "numeric",
  });
}

export function useRelativeDay() {
  const { t, locale } = useI18n();
  const words: RelativeDayWords = {
    today: (time) => t("common.todayAt", { time }),
    yesterday: (time) => t("common.yesterdayAt", { time }),
  };
  return (raw?: string | number | null) =>
    raw == null || raw === "" ? "" : formatRelativeDay(raw, locale.value, words);
}
