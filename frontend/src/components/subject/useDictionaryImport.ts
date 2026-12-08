import { toValue, type MaybeRefOrGetter } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import { applyAssistantItem, previewAssistant, type AssistantDraftItem } from "~/api/assistant";
import { notifyError } from "~/api/http";
import { relationColumnKeys, subjectKeys, tableInfoKeys } from "~/api/query-keys";
import { dictionaryAfter } from "~/components/assistant/assistantDiff";
import { confirm } from "~/composables/confirm";

/** Reads a dictionary file as the base64 payload the preview endpoint expects. */
function encodeDictionary(source: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",", 2)[1] ?? "");
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(source);
  });
}

/**
 * Pending suggestions for the field just written now start from its new value. A description
 * replaces the stored value, so a ready suggestion for the same column becomes an overwrite.
 */
function rebaseSiblings(written: AssistantDraftItem, items: AssistantDraftItem[]) {
  for (const sibling of items) {
    if (
      sibling === written ||
      sibling.status === "already_applied" ||
      sibling.target_key !== written.target_key ||
      sibling.field !== written.field
    ) {
      continue;
    }
    sibling.current_value = dictionaryAfter(written);
    if (written.field === "description" && sibling.status === "ready") {
      sibling.status = "needs_confirmation";
    }
  }
}

/**
 * Previews data dictionary suggestions for one subject and applies the chosen ones. Applied
 * items get the `already_applied` status; column readers of each written table and the subject
 * workspace are refreshed afterwards.
 */
export function useDictionaryImport(subjectId: MaybeRefOrGetter<string>) {
  const { t } = useI18n();
  const queryClient = useQueryClient();

  async function preview(file: File | undefined, instructions: string) {
    return previewAssistant(
      toValue(subjectId),
      file ? await encodeDictionary(file) : null,
      instructions.trim(),
    );
  }

  function confirmOverwrite(count: number) {
    return confirm({
      title: count === 1 ? t("assistant.confirmChange") : t("assistant.confirmChanges", { count }),
    });
  }

  function invalidate(subject: string, written: AssistantDraftItem[]) {
    const tables = new Map<string, string>();
    for (const { target } of written) {
      tables.set(String(target.table_id), String(target.datasource_id));
    }
    return Promise.all([
      queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subject) }),
      ...[...tables].flatMap(([tableId, datasourceId]) => [
        queryClient.invalidateQueries({ queryKey: tableInfoKeys.table(datasourceId, tableId) }),
        queryClient.invalidateQueries(relationColumnKeys.forTable(tableId)),
      ]),
    ]);
  }

  /**
   * Applies `selected` in order. Overwrites of an existing value are confirmed once up front;
   * declining applies nothing. Applied items get the `already_applied` status, failed ones are
   * reported and keep theirs. `items` is the whole preview, used to rebase suggestions for the
   * same field.
   */
  async function apply(selected: AssistantDraftItem[], items: AssistantDraftItem[]) {
    const overwrites = selected.filter((item) => item.status === "needs_confirmation").length;
    if (overwrites && !(await confirmOverwrite(overwrites))) return;
    const subject = toValue(subjectId);
    const written: AssistantDraftItem[] = [];
    for (const item of selected) {
      try {
        await applyAssistantItem(subject, item);
        item.status = "already_applied";
        rebaseSiblings(item, items);
        written.push(item);
      } catch (error) {
        notifyError(error, t("common.operationFailed"));
      }
    }
    if (written.length) await invalidate(subject, written);
  }

  return { preview, apply };
}
