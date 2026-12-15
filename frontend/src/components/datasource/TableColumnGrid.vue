<script setup lang="ts">
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { onScopeDispose, reactive, watch } from "vue";
import { useI18n } from "vue-i18n";
import { saveColumnMetadata, type TableColumnVO } from "~/api/column";
import { notifyError } from "~/api/http";
import { tableInfoKeys } from "~/api/query-keys";
import { formatDateTime } from "~/composables/datetime";
import { confirmValueMatchingToggle, isValueMatchingSupported } from "~/composables/valueMatching";

const props = defineProps<{
  datasourceId: string;
  tableId: string;
  tableName: string;
  section: string;
  descriptionField: string;
  /** Name of the column a shared link points at; its row is highlighted. */
  linkedColumn: string;
  rows: TableColumnVO[];
  emptyText: string;
}>();
const emit = defineEmits<{
  openMetadata: [column: TableColumnVO];
  openValues: [column: TableColumnVO];
  toggleDescription: [column: TableColumnVO, open: boolean];
}>();

const { t } = useI18n();
const queryClient = useQueryClient();

const switchOverrides = reactive(new Map<string, boolean>());
const togglingKeys = reactive(new Set<string>());
const targetKey = (source: string, table: string, column: string) =>
  JSON.stringify([source, table, column]);
const rowKey = (column: TableColumnVO) =>
  targetKey(props.datasourceId, props.tableId, column.id ?? "");
let viewRevision = 0;
let disposed = false;
watch([() => props.datasourceId, () => props.tableId, () => props.section], () => viewRevision++, {
  flush: "sync",
});
onScopeDispose(() => (disposed = true));

function switchValue(column: TableColumnVO) {
  return switchOverrides.get(rowKey(column)) ?? Boolean(column.extract_value_enabled);
}

function togglePending(column: TableColumnVO) {
  return togglingKeys.has(rowKey(column));
}

async function requestValueMatchingChange(column: TableColumnVO): Promise<false> {
  if (!column.id || togglePending(column)) return false;
  const id = column.id;
  const { datasourceId, tableId } = props;
  const revision = viewRevision;
  const previous = switchValue(column);
  const enabled = !previous;
  const key = targetKey(datasourceId, tableId, id);
  const ownsView = () => !disposed && revision === viewRevision;
  togglingKeys.add(key);

  try {
    const confirmed = await confirmValueMatchingToggle({ extract_value_enabled: previous }).catch(
      () => false,
    );
    if (!confirmed || !ownsView()) return false;
    const current = props.rows.find((row) => row.id === id);
    if (
      !current ||
      !isValueMatchingSupported(current.column_type) ||
      switchValue(current) !== previous
    )
      return false;

    switchOverrides.set(key, enabled);
    await saveColumnMetadata(datasourceId, tableId, {
      ...current,
      aliases: [...(current.aliases ?? [])],
      extract_value_enabled: enabled,
    });
    if (ownsView()) {
      ElMessage.success(
        t(enabled ? "column.valueMatchingEnabled" : "column.valueMatchingDisabled"),
      );
    }
    await queryClient.invalidateQueries({
      queryKey: tableInfoKeys.columns(datasourceId, tableId),
      exact: true,
    });
  } catch (error) {
    if (ownsView()) notifyError(error, t("common.operationFailed"));
  } finally {
    switchOverrides.delete(key);
    togglingKeys.delete(key);
  }

  // The controlled model reflects this write; the switch has no separate change action.
  return false;
}
</script>

<template>
  <el-table
    :key="section"
    :data="rows"
    :row-class-name="({ row }) => (row.name === linkedColumn ? 'column-link-target' : '')"
    class="console-responsive-table console-list-table"
  >
    <!-- @vue-generic {TableColumnVO} -->
    <el-table-column prop="name" :label="t('column.columnName')" min-width="180">
      <template #default="{ row }">
        <ListIdentityCell
          :label="row.name"
          wrap-label-on-mobile
          @open="emit('openMetadata', row)"
        />
      </template>
    </el-table-column>
    <template v-if="section === 'structure'">
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column prop="column_type" :label="t('column.type')" width="160">
        <template #default="{ row }">
          <ListCellText :value="row.column_type" mono wrap-on-mobile class="column-type" />
        </template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column prop="description" :label="t('column.description')" min-width="280">
        <template #default="{ row }">
          <ColumnDescriptionCell
            :description="row.description"
            :column-name="row.name"
            :table-name="tableName"
            :open="descriptionField === (row.id ?? row.name)"
            @update:open="emit('toggleDescription', row, $event)"
          />
        </template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column :label="t('column.sections.primaryKey')" width="96">
        <template #default="{ row }">{{
          row.primary_key == null
            ? "—"
            : t(row.primary_key ? "column.sections.yes" : "column.sections.no")
        }}</template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column :label="t('column.sections.uniqueKey')" width="96">
        <template #default="{ row }">{{
          row.unique_key == null
            ? "—"
            : t(row.unique_key ? "column.sections.yes" : "column.sections.no")
        }}</template>
      </el-table-column>
    </template>
    <template v-else-if="section === 'governance'">
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column :label="t('common.aliases')" min-width="170">
        <template #default="{ row }">
          <AliasOverflowCell :aliases="row.aliases" :owner-name="row.name" />
        </template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column prop="description" :label="t('column.description')" min-width="160">
        <template #default="{ row }">
          <ColumnDescriptionCell
            :description="row.description"
            :column-name="row.name"
            :table-name="tableName"
            :open="descriptionField === (row.id ?? row.name)"
            @update:open="emit('toggleDescription', row, $event)"
          />
        </template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column prop="updated_at" :label="t('common.updatedAt')" width="168">
        <template #default="{ row }">
          <span class="font-mono tabular-nums">{{
            row.updated_at ? formatDateTime(row.updated_at) : "—"
          }}</span>
        </template>
      </el-table-column>
    </template>
    <!-- @vue-generic {TableColumnVO} -->
    <el-table-column v-else :label="t('column.valueMatching')" min-width="160">
      <template #default="{ row }">
        <el-switch
          v-if="isValueMatchingSupported(row.column_type)"
          :model-value="switchValue(row)"
          :loading="togglePending(row)"
          :disabled="!row.id || togglePending(row)"
          :aria-label="`${t('column.valueMatching')} ${row.name}`"
          :before-change="() => requestValueMatchingChange(row)"
        />
        <el-tooltip v-else :content="t('column.valueMatchingUnsupported')" placement="top">
          <span class="cursor-help text-[var(--ep-text-color-placeholder)]">—</span>
        </el-tooltip>
      </template>
    </el-table-column>
    <!-- @vue-generic {TableColumnVO} -->
    <el-table-column
      v-if="section !== 'structure'"
      class-name="console-action-column"
      :label="t('common.actions')"
      width="104"
      fixed="right"
      align="right"
    >
      <template #default="{ row }">
        <div class="table-actions">
          <el-button
            v-if="section === 'governance'"
            link
            type="primary"
            @click="emit('openMetadata', row)"
          >
            {{ t("common.edit") }}
          </el-button>
          <el-button
            v-else-if="switchValue(row) && isValueMatchingSupported(row.column_type)"
            link
            type="primary"
            @click="emit('openValues', row)"
          >
            {{ t("column.manageValues") }}
          </el-button>
        </div>
      </template>
    </el-table-column>
    <template #empty>
      <el-empty v-if="emptyText" :description="emptyText" :image-size="72" />
      <!-- 插槽只剩注释节点时 Element 会回退到“暂无数据”，加载中用空占位保持空白 -->
      <span v-else aria-hidden="true"></span>
    </template>
  </el-table>
</template>
