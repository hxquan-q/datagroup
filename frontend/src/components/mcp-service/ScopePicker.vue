<script setup lang="ts">
import { ref, computed, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Checkbox } from "~/components/ui/checkbox";
import { Empty, EmptyDescription, EmptyHeader } from "~/components/ui/empty";
import ListToolbar from "~/components/common/ListToolbar.vue";
import type { DataScopeItem } from "~/api/mcp-service";
import { listDataSources } from "~/api/datasource";
import { listSubjects } from "~/api/subject";

const { t } = useI18n();
let opener: HTMLElement | null = null;

function rememberOpener() {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
}

const props = defineProps<{
  modelValue: boolean;
  existingItems: DataScopeItem[];
}>();

const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "confirm", items: DataScopeItem[]): void;
}>();

type ScopeType = DataScopeItem["scope_type"];
type ScopeOption = {
  label: string;
  value: string;
  description?: string;
};

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit("update:modelValue", v),
});

const tabs = computed(() => [
  { key: "DATA_SOURCE", label: t("common.dataSource") },
  { key: "SUBJECT", label: t("common.subject") },
]);
const addType = ref<ScopeType>("DATA_SOURCE");
// 按类型分别维护选中（数据源/主题可同时选，互不覆盖）
const selectedByType = ref<Record<ScopeType, string[]>>({ DATA_SOURCE: [], SUBJECT: [] });
// 按类型分别缓存选项（切 Tab 后仍能取到另一 Tab 的 reference_name）
const optionsByType = ref<Record<ScopeType, ScopeOption[]>>({ DATA_SOURCE: [], SUBJECT: [] });

const dialogOptions = computed(() => optionsByType.value[addType.value]);
const currentSelected = computed(() => selectedByType.value[addType.value]);
const dialogLoading = ref(false);
const dialogPage = ref(1);
const dialogTotalCount = ref(0);
const dialogKeyword = ref("");
const appliedKeyword = ref("");
let latestRead = 0;
const loadFailed = ref(false);
const PAGE_SIZE = 20;

// ── Dialog computed ──
const confirmCount = computed(
  () => selectedByType.value.DATA_SOURCE.length + selectedByType.value.SUBJECT.length,
);

const isAlreadyAdded = (refId: string) =>
  props.existingItems.some((i) => i.scope_type === addType.value && i.reference_id === refId);

function scopeRowClass({ row }: { row: ScopeOption }) {
  if (isAlreadyAdded(row.value)) return "scope-existing";
  return currentSelected.value.includes(row.value) ? "scope-row scope-selected" : "scope-row";
}

const selectableOnPage = computed(() =>
  dialogOptions.value.filter((opt) => !isAlreadyAdded(opt.value)),
);

const allSelectableSelected = computed(
  () =>
    selectableOnPage.value.length > 0 &&
    selectableOnPage.value.every((opt) => currentSelected.value.includes(opt.value)),
);

const searchPlaceholder = computed(() =>
  addType.value === "DATA_SOURCE"
    ? t("mcpService.dataScope.searchDataSource")
    : t("mcpService.dataScope.searchSubject"),
);

// ── Data loading ──
const loadDialogOptions = async (page: number, keyword?: string) => {
  const read = ++latestRead;
  loadFailed.value = false;
  const requestType = addType.value; // 捕获请求时的类型，防止响应迟到时写错 Tab
  appliedKeyword.value = keyword ?? "";
  dialogLoading.value = true;
  try {
    if (requestType === "DATA_SOURCE") {
      const res = await listDataSources(page, PAGE_SIZE, keyword || undefined);
      if (read !== latestRead) return;
      optionsByType.value.DATA_SOURCE = (res.data || []).map((ds) => ({
        label: ds.name,
        value: ds.id,
        description: ds.description || ds.type,
      }));
      dialogTotalCount.value = res.total;
    } else {
      const res = await listSubjects(page, PAGE_SIZE, keyword || undefined);
      if (read !== latestRead) return;
      optionsByType.value.SUBJECT = (res.data || []).map((s) => ({
        label: s.name,
        value: s.id,
        description: s.description || s.datasource_name || undefined,
      }));
      dialogTotalCount.value = res.total;
    }
  } catch {
    if (read === latestRead) {
      loadFailed.value = true;
      optionsByType.value[requestType] = [];
      dialogTotalCount.value = 0;
    }
  } finally {
    if (read === latestRead) dialogLoading.value = false;
  }
};

function handleSearch() {
  dialogPage.value = 1;
  void loadDialogOptions(1, dialogKeyword.value || undefined);
}

const handleDialogPageChange = (page: number) => {
  dialogPage.value = page;
  loadDialogOptions(page, appliedKeyword.value || undefined);
};

const handleSelectAllToggle = () => {
  const target = addType.value;
  if (allSelectableSelected.value) {
    selectedByType.value[target] = currentSelected.value.filter(
      (id) => !selectableOnPage.value.some((opt) => opt.value === id),
    );
  } else {
    const toAdd = selectableOnPage.value
      .map((opt) => opt.value)
      .filter((id) => !currentSelected.value.includes(id));
    selectableOnPage.value.forEach((opt) => {
      labelByType.value[target][opt.value] = opt.label;
    });
    selectedByType.value[target] = [...currentSelected.value, ...toAdd];
  }
};

// 选中即记录 id→label（跨页选中也能拿到名称，不依赖分页缓存）
const labelByType = ref<Record<ScopeType, Record<string, string>>>({
  DATA_SOURCE: {},
  SUBJECT: {},
});

const toggleSelection = (id: string) => {
  if (isAlreadyAdded(id)) return;
  const list = selectedByType.value[addType.value];
  const idx = list.indexOf(id);
  if (idx === -1) {
    const opt = dialogOptions.value.find((o) => o.value === id);
    if (opt) labelByType.value[addType.value][id] = opt.label;
    list.push(id);
  } else {
    list.splice(idx, 1);
  }
};

// ── Dialog actions ──
watch(visible, (v) => {
  latestRead++;
  if (v) {
    selectedByType.value = { DATA_SOURCE: [], SUBJECT: [] };
    labelByType.value = { DATA_SOURCE: {}, SUBJECT: {} };
    dialogKeyword.value = "";
    dialogPage.value = 1;
    loadDialogOptions(1);
  }
});

watch(addType, () => {
  // 不清空选中：数据源/主题可同时选，仅重置搜索与分页
  dialogKeyword.value = "";
  dialogPage.value = 1;
  loadDialogOptions(1);
});

const handleCancel = () => {
  visible.value = false;
};

const handleConfirm = () => {
  if (confirmCount.value === 0) return;
  // 合并两个 Tab 的选中，各自携带正确类型与名称
  const toItem = (type: ScopeType, id: string): DataScopeItem => {
    const label =
      labelByType.value[type][id] ?? optionsByType.value[type].find((o) => o.value === id)?.label;
    return label
      ? { scope_type: type, reference_id: id, reference_name: label }
      : { scope_type: type, reference_id: id };
  };
  const items: DataScopeItem[] = [
    ...selectedByType.value.DATA_SOURCE.map((id) => toItem("DATA_SOURCE", id)),
    ...selectedByType.value.SUBJECT.map((id) => toItem("SUBJECT", id)),
  ];
  emit("confirm", items);
  visible.value = false;
};
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-[780px] min-w-0 grid-cols-1 gap-4 overflow-y-auto p-4 sm:p-5"
      :aria-describedby="undefined"
      @pointer-down-outside.prevent
      @open-auto-focus="rememberOpener"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("mcpService.dataScope.addDialogTitle") }}</DialogTitle>
      </DialogHeader>

      <DataTableShell
        fixed-body
        :viewport-key="`${addType}:${appliedKeyword}`"
        class="scope-options"
        :loading="dialogLoading"
        :total="dialogTotalCount"
        :page="dialogPage"
        :page-size="PAGE_SIZE"
        :page-sizes="[]"
        @page-change="handleDialogPageChange"
      >
        <template #toolbar>
          <SegmentedTabs
            :model-value="addType"
            :tabs="tabs"
            :aria-label="t('mcpService.dataScope.addDialogTitle')"
            @update:model-value="addType = $event as ScopeType"
          />
        </template>
        <template #toolbarActions>
          <ListToolbar
            :key="addType"
            v-model="dialogKeyword"
            catalog
            class="w-64 max-w-full"
            :placeholder="searchPlaceholder"
            @search="handleSearch"
            @clear="handleSearch"
          />
        </template>

        <el-table
          :data="dialogOptions"
          row-key="value"
          class="console-responsive-table console-list-table"
          :row-class-name="scopeRowClass"
          @row-click="(row: ScopeOption) => toggleSelection(row.value)"
        >
          <el-table-column width="48" align="center">
            <template #header>
              <Checkbox
                :aria-label="t('workbench.attention.all')"
                :model-value="allSelectableSelected"
                :disabled="dialogLoading || selectableOnPage.length === 0"
                @update:model-value="handleSelectAllToggle"
              />
            </template>
            <template #default="{ row }">
              <Checkbox
                :aria-label="row.label"
                :model-value="isAlreadyAdded(row.value) || currentSelected.includes(row.value)"
                :disabled="isAlreadyAdded(row.value)"
                @click.stop
                @update:model-value="toggleSelection(row.value)"
              />
            </template>
          </el-table-column>
          <el-table-column :label="t('common.name')" min-width="150">
            <template #default="{ row }">
              <ListIdentityCell :label="row.label" @open="toggleSelection(row.value)">
                <template #meta>
                  <ListCellText :value="row.value" mono @click="toggleSelection(row.value)" />
                </template>
              </ListIdentityCell>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.description')" min-width="170">
            <template #default="{ row }">
              <ListCellText :value="row.description || ''" />
            </template>
          </el-table-column>
          <el-table-column :label="t('mcpService.stats.status')" width="100" align="right">
            <template #default="{ row }">
              <StatusBadge v-if="isAlreadyAdded(row.value)" variant="tag">
                {{ t("mcpService.dataScope.alreadyAdded") }}
              </StatusBadge>
              <StatusBadge v-else-if="currentSelected.includes(row.value)" variant="tag">
                {{ t("mcpService.dataScope.selected") }}
              </StatusBadge>
            </template>
          </el-table-column>
          <template #empty>
            <Empty v-if="!dialogLoading">
              <EmptyHeader>
                <EmptyDescription>{{
                  t(loadFailed ? "common.loadFailed" : "mcpService.dataScope.noResults")
                }}</EmptyDescription> </EmptyHeader
              ><Button
                v-if="loadFailed"
                type="button"
                variant="outline"
                @click="handleDialogPageChange(dialogPage)"
                >{{ t("common.refresh") }}</Button
              >
            </Empty>
          </template>
        </el-table>
      </DataTableShell>

      <DialogFooter class="sm:items-center">
        <span class="mr-auto text-sm text-muted-foreground" role="status">
          {{
            confirmCount > 0
              ? t("mcpService.dataScope.selectedCount", { count: confirmCount })
              : t("mcpService.dataScope.noSelection")
          }}
        </span>
        <Button type="button" variant="outline" @click="handleCancel">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="confirmCount === 0" @click="handleConfirm">
          {{ t("mcpService.dataScope.confirmAdd", { count: confirmCount }) }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
@media (width >= 768px) and (height >= 30rem) {
  .scope-options {
    height: min(56dvh, 30rem);
  }
}

.scope-options :deep(.scope-row) {
  cursor: pointer;
}

.scope-options :deep(.scope-existing) {
  opacity: 0.65;
  cursor: not-allowed;
}

.scope-options :deep(.scope-selected) {
  background: var(--brand-soft);
}
</style>
