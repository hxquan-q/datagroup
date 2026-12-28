<script setup lang="ts">
import { LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { useQueryClient } from "@tanstack/vue-query";
import { computed, onScopeDispose, reactive, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { saveColumnMetadata, type TableColumnVO } from "~/api/column";
import { notifyError } from "~/api/http";
import { relationColumnKeys, tableInfoKeys } from "~/api/query-keys";
import { Switch } from "~/components/ui/switch";

import { isValueMatchingSupported, confirmValueMatchingToggle } from "~/composables/valueMatching";
import { Textarea } from "~/components/ui/textarea";
import type { InfoListItem } from "~/components/common/InfoList.vue";

const props = defineProps<{
  datasourceId: string;
  datasourceName: string;
  tableId: string;
  tableName: string;
}>();
const emit = defineEmits<{
  saved: [target: { datasourceId: string; tableId: string; session: number }];
  closed: [session: number];
}>();
const { t } = useI18n();
const queryClient = useQueryClient();
const visible = ref(false);
let openedSession = 0;
let closedSession = 0;
const column = ref<(TableColumnVO & { aliases: string[] }) | null>(null);
const detailContext = ref<{ datasourceName: string; tableName: string }>();
const pending = reactive(new Set<string>());
const targetKey = (sourceId: string, tableId: string, columnId: string) =>
  JSON.stringify([sourceId, tableId, columnId]);
const saving = computed(() =>
  Boolean(
    column.value?.id && pending.has(targetKey(props.datasourceId, props.tableId, column.value.id)),
  ),
);
let disposed = false;
onScopeDispose(() => (disposed = true));
const facts = computed<InfoListItem[]>(() => [
  {
    key: "source",
    label: t("common.dataSource"),
    value: detailContext.value?.datasourceName,
    wrap: true,
  },
  {
    key: "table",
    label: t("common.tableName"),
    value: detailContext.value?.tableName,
    mono: true,
    wrap: true,
  },
  {
    key: "name",
    label: t("column.columnName"),
    value: column.value?.name,
    mono: true,
    copyable: true,
    wrap: true,
  },
]);

function open(target: TableColumnVO, session: number) {
  openedSession = session;
  detailContext.value = { datasourceName: props.datasourceName, tableName: props.tableName };
  column.value = { ...target, aliases: [...(target.aliases ?? [])] };
  visible.value = true;
}

function closeDialog() {
  closedSession = openedSession;
  visible.value = false;
}

watch([() => props.datasourceId, () => props.tableId], () => closeDialog(), { flush: "sync" });

async function setValueMatching(enabled: boolean) {
  const draft = column.value;
  if (!draft) return;
  if (!enabled) {
    const confirmed = await confirmValueMatchingToggle(draft);
    if (!confirmed || !visible.value || column.value !== draft) return;
  }
  draft.extract_value_enabled = enabled;
}

async function save() {
  const draft = column.value;
  if (!visible.value || !draft?.id || saving.value) return;

  const { datasourceId, tableId } = props;
  const session = openedSession;
  const key = targetKey(datasourceId, tableId, draft.id);
  const ownsDialog = () =>
    !disposed &&
    visible.value &&
    column.value === draft &&
    props.datasourceId === datasourceId &&
    props.tableId === tableId;

  pending.add(key);
  try {
    // The write and its cache refresh belong to the field captured at submission.
    await saveColumnMetadata(datasourceId, tableId, { ...draft, aliases: [...draft.aliases] });
    void queryClient.invalidateQueries({
      queryKey: tableInfoKeys.columns(datasourceId, tableId),
      exact: true,
    });
    void queryClient.invalidateQueries(relationColumnKeys.forTable(tableId));
    if (ownsDialog()) {
      ElMessage.success(t("common.saveSuccess"));
      emit("saved", { datasourceId, tableId, session });
      closeDialog();
    }
  } catch (error) {
    if (ownsDialog()) notifyError(error, t("common.operationFailed"));
  } finally {
    pending.delete(key);
  }
}

defineExpose({ open });
</script>

<template>
  <Dialog :open="visible" @update:open="!$event && closeDialog()">
    <DialogContent
      :aria-describedby="undefined"
      class="max-h-[92dvh] w-[94vw] max-w-[600px] overflow-y-auto p-5 sm:p-6"
      @close-auto-focus.prevent="emit('closed', closedSession)"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("column.editTitle") }}</DialogTitle>
      </DialogHeader>
      <template v-if="column">
        <InfoList :items="facts" />
        <FormFieldRows>
          <FormFieldRow :label="t('common.aliases')" group>
            <AliasTagEditor v-model="column.aliases" />
          </FormFieldRow>
          <FormFieldRow v-slot="{ id }" :label="t('column.description')">
            <Textarea
              :id="id"
              v-model="column.description"
              :placeholder="t('column.enterDescription')"
              :rows="3"
              class="max-h-[calc(10lh+1rem)] min-h-[calc(3lh+1rem)] [field-sizing:content]"
            />
          </FormFieldRow>
          <FormFieldRow v-slot="{ id }" :label="t('column.valueMatching')">
            <Switch
              v-if="isValueMatchingSupported(column.column_type)"
              :id="id"
              :model-value="Boolean(column.extract_value_enabled)"
              @update:model-value="setValueMatching"
            />
            <span v-else class="text-xs text-muted-foreground">
              {{ t("column.valueMatchingUnsupported") }}
            </span>
          </FormFieldRow>
        </FormFieldRows>
      </template>
      <DialogFooter>
        <Button type="button" variant="outline" @click="closeDialog">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="!column?.id || saving" @click="save">
          <LoaderCircle
            v-if="saving"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.save") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
