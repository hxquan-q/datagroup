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
import { notifyError } from "~/api/http";
import { tableInfoKeys } from "~/api/query-keys";
import { updateTable, type TableInfoVO } from "~/api/tableinfo";
import { Textarea } from "~/components/ui/textarea";
import type { InfoListItem } from "~/components/common/InfoList.vue";

const props = defineProps<{ datasourceId: string }>();
const { t } = useI18n();
const queryClient = useQueryClient();
const visible = ref(false);
let opener: HTMLElement | null;
const table = ref<(TableInfoVO & { aliases: string[]; description: string }) | null>(null);
const pending = reactive(new Set<string>());
const targetKey = (sourceId: string, tableId: string) => JSON.stringify([sourceId, tableId]);
const saving = computed(
  () => table.value !== null && pending.has(targetKey(props.datasourceId, table.value.id)),
);
let disposed = false;
onScopeDispose(() => (disposed = true));
const facts = computed<InfoListItem[]>(() => [
  {
    key: "name",
    label: t("common.tableName"),
    value: table.value?.name,
    mono: true,
    copyable: true,
  },
]);

function open(target: TableInfoVO) {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  table.value = {
    ...target,
    description: target.description ?? "",
    aliases: [...(target.aliases ?? [])],
  };
  visible.value = true;
}

function closeDialog() {
  visible.value = false;
}

watch(
  () => props.datasourceId,
  () => closeDialog(),
  { flush: "sync" },
);

async function save() {
  const draft = table.value;
  if (!visible.value || !draft || saving.value) return;

  const { datasourceId } = props;
  const tableId = draft.id;
  const key = targetKey(datasourceId, tableId);
  const ownsDialog = () =>
    !disposed && visible.value && table.value === draft && props.datasourceId === datasourceId;

  pending.add(key);
  try {
    // The write and its cache refresh belong to the source captured at submission.
    await updateTable(datasourceId, tableId, { ...draft, aliases: [...draft.aliases] });
    void queryClient.invalidateQueries({ queryKey: tableInfoKeys.list(datasourceId), exact: true });
    if (ownsDialog()) {
      ElMessage.success(t("common.saveSuccess"));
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
  <Dialog v-model:open="visible">
    <DialogContent
      :aria-describedby="undefined"
      class="max-h-[92dvh] w-[94vw] max-w-[600px] overflow-y-auto p-5 sm:p-6"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("common.edit") }}</DialogTitle>
      </DialogHeader>
      <template v-if="table">
        <InfoList layout="inline" :items="facts" />
        <FormFieldRows>
          <FormFieldRow :label="t('common.aliases')" group>
            <AliasTagEditor v-model="table.aliases" />
          </FormFieldRow>
          <FormFieldRow v-slot="{ id }" :label="t('common.description')">
            <Textarea
              :id="id"
              v-model="table.description"
              :placeholder="t('common.placeholder.description')"
              :rows="3"
              class="max-h-[calc(10lh+1rem)] min-h-[calc(3lh+1rem)] [field-sizing:content]"
            />
          </FormFieldRow>
        </FormFieldRows>
      </template>
      <DialogFooter>
        <Button type="button" variant="outline" @click="closeDialog">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="saving" @click="save">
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
