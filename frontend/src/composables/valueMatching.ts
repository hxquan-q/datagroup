import { ElMessageBox } from "element-plus";
import type { TableColumnVO } from "~/api/column";
import { i18n } from "~/plugins/i18n";

// 值匹配只支持字符串类型的列（varchar、char、text、string）
export function isValueMatchingSupported(columnType?: string) {
  const type = columnType?.toLowerCase() ?? "";
  return ["char", "text", "string"].some((name) => type.includes(name));
}

// 关闭值匹配会清掉已抽取的值，先确认；开启不需要确认
export function confirmValueMatchingToggle(column: Pick<TableColumnVO, "extract_value_enabled">) {
  if (!column.extract_value_enabled) return Promise.resolve(true);
  const { t } = i18n.global;
  return ElMessageBox.confirm(t("column.disableValueMatchingConfirm"), t("common.warning"), {
    type: "warning",
    // Start focus on the dialog, not on the action that removes extracted values.
    autofocus: false,
    confirmButtonText: t("common.confirm"),
    cancelButtonText: t("common.cancel"),
  }).then(() => true);
}
