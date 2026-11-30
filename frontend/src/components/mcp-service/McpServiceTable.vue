<script setup lang="ts">
import { ElMessage } from "element-plus";
import { Copy as DocumentCopy } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { formatDateTime } from "~/composables/datetime";
import { useTableDensity } from "~/composables/responsiveTable";
import { copyToClipboard } from "~/utils/clipboard";
import { useI18n } from "vue-i18n";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import { computed, ref } from "vue";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";
import ListRowActions from "~/components/common/ListRowActions.vue";
import { getMcpListColumns } from "~/utils/mcp-list-columns";

const { t } = useI18n();
const mobile = useMediaQuery("(max-width: 768px)");
const { compactActions } = useTableDensity();
const tableContainer = ref<HTMLElement>();
const { width: tableWidth } = useElementSize(tableContainer);
const columns = computed(() => getMcpListColumns(tableWidth.value));

interface Props {
  data: McpServiceVO[];
  hasFilter?: boolean;
}

interface Emits {
  (e: "detail", service: McpServiceVO): void;
  (e: "delete", service: McpServiceVO): void;
  (e: "authorize", service: McpServiceVO): void;
}

const props = defineProps<Props>();
defineEmits<Emits>();

const statusType = (status: string) => {
  switch (status) {
    case "PUBLISHED":
      return "success";
    case "DISABLED":
      return "warning";
    default:
      return "info";
  }
};

const statusLabel = (status: string) => {
  switch (status) {
    case "DRAFT":
      return t("mcpService.status.draft");
    case "PUBLISHED":
      return t("mcpService.status.published");
    case "DISABLED":
      return t("mcpService.status.disabled");
    default:
      return status;
  }
};

const handleCopy = async (endpointPath: string) => {
  const success = await copyToClipboard(endpointPath);
  if (success) {
    ElMessage.success(t("common.copySuccess"));
  } else {
    ElMessage.error(t("common.copyFailed"));
  }
};
</script>

<template>
  <div ref="tableContainer" class="min-h-0 min-w-0 flex-1">
    <el-table :data="data" stripe class="console-responsive-table console-list-table w-full">
      <!-- @vue-generic {McpServiceVO} -->
      <el-table-column
        prop="name"
        :label="t('mcpService.serviceName')"
        :min-width="mobile ? 190 : 250"
      >
        <template #default="{ row }">
          <ListIdentityCell :label="row.name" :identifier="row.code" @open="$emit('detail', row)" />
        </template>
      </el-table-column>
      <el-table-column prop="status" :label="t('mcpService.status.label')" width="84">
        <template #default="{ row }">
          <el-tag :type="statusType(row.status)" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="endpoint_path" :label="t('mcpService.endpointPath')" min-width="224">
        <template #default="{ row }">
          <div v-if="row.endpoint_path" class="flex min-w-0 items-center gap-1.5">
            <code
              class="block min-w-0 flex-1 truncate font-mono text-xs !bg-transparent !p-0 !text-[var(--ep-text-color-secondary)]"
              :title="row.endpoint_path"
              >{{ row.endpoint_path }}</code
            >
            <el-button
              link
              type="primary"
              class="shrink-0 cursor-pointer"
              :icon="DocumentCopy"
              :aria-label="`${t('mcpService.accessConfig.copyEndpoint')}: ${row.endpoint_path}`"
              @click="handleCopy(row.endpoint_path)"
            />
          </div>
          <span v-else class="text-sm text-[var(--ep-text-color-placeholder)]">-</span>
        </template>
      </el-table-column>
      <el-table-column
        v-if="columns.showToolCount"
        prop="tool_count"
        :label="t('mcpService.toolCount')"
        min-width="65"
        align="right"
      >
        <template #default="{ row }">
          <span class="font-mono text-sm">{{ row.tool_count ?? 0 }}</span>
        </template>
      </el-table-column>
      <el-table-column
        v-if="columns.showMetadata"
        prop="description"
        :label="t('common.description')"
        min-width="120"
      >
        <template #default="{ row }">
          <ListCellText :value="row.description" />
        </template>
      </el-table-column>
      <el-table-column
        v-if="columns.showMetadata"
        prop="created_user_name"
        :label="t('common.createdBy')"
        min-width="90"
      />
      <el-table-column
        v-if="columns.showMetadata"
        prop="updated_at"
        :label="t('common.updatedAt')"
        min-width="160"
      >
        <template #default="{ row }">
          {{ formatDateTime(row.updated_at) }}
        </template>
      </el-table-column>
      <!-- @vue-generic {McpServiceVO} -->
      <el-table-column
        class-name="console-action-column"
        :label="t('common.actions')"
        :width="compactActions ? 76 : 124"
        fixed="right"
        align="right"
      >
        <template #default="{ row }">
          <ListRowActions
            :actions="[
              { label: t('common.detail'), run: () => $emit('detail', row), inline: true },
              { label: t('permission.button'), run: () => $emit('authorize', row) },
              { label: t('common.delete'), run: () => $emit('delete', row), danger: true },
            ]"
          />
        </template>
      </el-table-column>

      <template #empty>
        <el-empty
          :description="
            props.hasFilter ? t('mcpService.emptySearchResult') : t('mcpService.emptyList')
          "
        />
      </template>
    </el-table>
  </div>
</template>
