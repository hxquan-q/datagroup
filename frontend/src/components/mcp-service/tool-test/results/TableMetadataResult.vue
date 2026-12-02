<script setup lang="ts">
import { CircleCheck as CircleCheckFilled } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { TableMetadata } from "~/api/mcp-tool-test";

defineProps<{ data: TableMetadata }>();
const { t } = useI18n();
</script>

<template>
  <template v-for="entry in data.tables" :key="entry.table">
    <div
      class="result-card border border-[var(--ep-border-color-lighter)] rounded-lg overflow-hidden mb-3"
    >
      <div
        class="result-card-header flex items-center gap-1.5 text-xs font-semibold text-[var(--ep-text-color-secondary)] bg-[var(--ep-fill-color)] py-2 px-3"
      >
        <el-icon class="text-[var(--ep-color-success)]"><CircleCheckFilled /></el-icon>
        <span>{{ entry.schema ? entry.schema + "." : "" }}{{ entry.table }}</span>
      </div>
      <div class="result-card-body p-0">
        <el-table
          v-if="entry.columns"
          :data="entry.columns"
          class="console-responsive-table console-list-table"
        >
          <el-table-column
            prop="name"
            :label="t('mcpService.toolTest.columnHeader')"
            min-width="120"
          >
            <template #default="{ row }"><ListCellText :value="row.name" /></template>
          </el-table-column>
          <el-table-column prop="type" :label="t('mcpService.toolTest.typeHeader')" width="100">
            <template #default="{ row }"><ListCellText :value="row.type" mono /></template>
          </el-table-column>
          <el-table-column
            prop="comment"
            :label="t('mcpService.toolTest.commentHeader')"
            min-width="100"
          >
            <template #default="{ row }"><ListCellText :value="row.comment" /></template>
          </el-table-column>
          <el-table-column :label="t('mcpService.toolTest.aliasesHeader')" min-width="120">
            <template #default="{ row }">
              <div class="console-result-tags">
                <el-tag v-for="value in row.aliases" :key="value" size="small">
                  {{ value }}
                </el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('mcpService.toolTest.sampleValuesHeader')" min-width="120">
            <template #default="{ row }">
              <div class="console-result-tags">
                <el-tag v-for="value in row.sample_values" :key="value" size="small" type="info">
                  {{ value }}
                </el-tag>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>
  </template>
</template>
