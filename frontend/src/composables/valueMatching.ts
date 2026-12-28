import { confirm } from "./confirm";
import type { TableColumnVO } from "~/api/column";
import { i18n } from "~/plugins/i18n";

export function isValueMatchingSupported(columnType?: string) {
  const type = columnType?.toLowerCase() ?? "";
  return ["char", "text", "string"].some((name) => type.includes(name));
}

export function confirmValueMatchingToggle(column: Pick<TableColumnVO, "extract_value_enabled">) {
  if (!column.extract_value_enabled) return Promise.resolve(true);
  const { t } = i18n.global;
  return confirm({
    title: t("common.warning"),
    description: t("column.disableValueMatchingConfirm"),
    tone: "danger",
  });
}
