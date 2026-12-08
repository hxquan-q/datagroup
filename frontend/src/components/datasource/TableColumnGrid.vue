<script setup lang="ts">
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { ref } from "vue";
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

// 开关切换后到列表重新取回之前，用本地值显示，避免开关先弹回旧状态
const switchOverrides = ref(new Map<string, boolean>());
const togglingIds = ref(new Set<string>());

function switchValue(column: TableColumnVO) {
  return switchOverrides.value.get(column.id ?? "") ?? Boolean(column.extract_value_enabled);
}

async function toggleValueMatching(column: TableColumnVO, enabled: boolean) {
  if (!column.id) return;
  const id = column.id;
  // 请求途中可能切到别的表，失效和提示都要落在发起请求的那张表上
  const { datasourceId, tableId } = props;
  switchOverrides.value.set(id, enabled);
  togglingIds.value.add(id);
  try {
    await saveColumnMetadata(datasourceId, tableId, {
      ...column,
      aliases: [...(column.aliases ?? [])],
      extract_value_enabled: enabled,
    });
    ElMessage.success(t(enabled ? "column.valueMatchingEnabled" : "column.valueMatchingDisabled"));
    await queryClient.invalidateQueries({
      queryKey: tableInfoKeys.table(datasourceId, tableId),
    });
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    switchOverrides.value.delete(id);
    togglingIds.value.delete(id);
  }
}
</script>

<template>
  <el-table :key="section" :data="rows" class="console-responsive-table console-list-table">
    <!-- @vue-generic {TableColumnVO} -->
    <el-table-column prop="name" :label="t('column.columnName')" min-width="180">
      <template #default="{ row }">
        <ListIdentityCell :label="row.name" @open="emit('openMetadata', row)" />
      </template>
    </el-table-column>
    <template v-if="section === 'structure'">
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column prop="column_type" :label="t('column.type')" width="160">
        <template #default="{ row }">
          <ListCellText :value="row.column_type" mono class="column-type" />
        </template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column prop="description" :label="t('column.description')" min-width="200">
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
      <el-table-column :label="t('column.sections.primaryKey')" width="80">
        <template #default="{ row }">{{
          row.primary_key == null
            ? "—"
            : t(row.primary_key ? "column.sections.yes" : "column.sections.no")
        }}</template>
      </el-table-column>
      <!-- @vue-generic {TableColumnVO} -->
      <el-table-column :label="t('column.sections.uniqueKey')" width="80">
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
          <span class="tabular-nums">{{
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
          :loading="togglingIds.has(row.id ?? '')"
          :disabled="togglingIds.has(row.id ?? '')"
          :aria-label="`${t('column.valueMatching')} ${row.name}`"
          :before-change="
            () => confirmValueMatchingToggle({ extract_value_enabled: switchValue(row) })
          "
          @change="(value: string | number | boolean) => toggleValueMatching(row, Boolean(value))"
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
