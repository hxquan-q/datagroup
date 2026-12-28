<script setup lang="ts">
import { LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Checkbox } from "~/components/ui/checkbox";
import { computed, onScopeDispose, reactive, ref, watch } from "vue";
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { relationColumnKeys, tableInfoKeys } from "~/api/query-keys";
import { syncColumns, type TableInfoVO } from "~/api/tableinfo";

const props = defineProps<{ datasourceId: string }>();

const { t } = useI18n();
const queryClient = useQueryClient();
const visible = ref(false);
const pending = reactive(new Set<string>());
const targetKey = (sourceId: string, tableId: string) => JSON.stringify([sourceId, tableId]);
let dialogRevision = 0;
let disposed = false;
onScopeDispose(() => (disposed = true));
let opener: HTMLElement | null;
const overwrite = ref(true);
const table = ref<TableInfoVO | null>(null);
const syncing = computed(
  () => table.value !== null && pending.has(targetKey(props.datasourceId, table.value.id)),
);

watch(visible, () => dialogRevision++, { flush: "sync" });
watch(
  () => props.datasourceId,
  () => (visible.value = false),
  { flush: "sync" },
);

function open(target: TableInfoVO) {
  dialogRevision++;
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  table.value = target;
  visible.value = true;
}

async function confirmSync() {
  if (!visible.value || !table.value || syncing.value) return;
  const sourceId = props.datasourceId;
  const tableId = table.value.id;
  const revision = dialogRevision;
  const overwriteExisting = overwrite.value;
  const key = targetKey(sourceId, tableId);
  const ownsDialog = () => !disposed && visible.value && dialogRevision === revision;

  pending.add(key);
  try {
    // A metadata write may complete after its initiating dialog closes.
    await syncColumns(sourceId, tableId, overwriteExisting);
    void queryClient.invalidateQueries({ queryKey: tableInfoKeys.list(sourceId), exact: true });
    void queryClient.invalidateQueries({ queryKey: tableInfoKeys.table(sourceId, tableId) });
    void queryClient.invalidateQueries(relationColumnKeys.forTable(tableId));

    if (ownsDialog()) {
      ElMessage.success(t("tableInfo.syncSuccess"));
      visible.value = false;
    }
  } catch (error) {
    if (ownsDialog()) notifyError(error, t("tableInfo.syncFailed"));
  } finally {
    pending.delete(key);
  }
}

defineExpose({ open });
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      class="max-h-[92dvh] w-[94vw] max-w-[480px] overflow-y-auto"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("tableInfo.syncColumns") }}</DialogTitle>
        <DialogDescription>
          <span v-if="table" class="mb-2 block break-all font-mono text-foreground">
            {{ table.schema ? `${table.schema}.${table.name}` : table.name }}
          </span>
          {{ t("tableInfo.syncColumnsConfirm") }}
        </DialogDescription>
      </DialogHeader>
      <label class="flex items-center gap-2 text-body">
        <Checkbox v-model="overwrite" :disabled="syncing" />
        {{ t("tableInfo.syncColumnsOverwrite") }}
      </label>
      <DialogFooter>
        <Button type="button" variant="outline" @click="visible = false">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="syncing" @click="confirmSync">
          <LoaderCircle
            v-if="syncing"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.confirmSync") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
