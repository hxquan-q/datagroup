<script setup lang="ts">
import { ElMessage } from "element-plus";
import { Copy as DocumentCopy } from "@lucide/vue";
import type { McpServiceVO } from "~/api/mcp-service";
import { formatDateTime } from "~/composables";
import { copyToClipboard } from "~/utils/clipboard";
import { useI18n } from "vue-i18n";
import { createReusableTemplate, useElementSize, useMediaQuery } from "@vueuse/core";
import { computed, ref } from "vue";
import ListRowActions from "~/components/common/ListRowActions.vue";
import { getMcpListColumns } from "~/utils/mcp-list-columns";

const { t } = useI18n();
const mobile = useMediaQuery("(max-width: 768px)");
const tableContainer = ref<HTMLElement>();
const { width: tableWidth } = useElementSize(tableContainer);
const columns = computed(() => getMcpListColumns(tableWidth.value));
const [DefineEndpoint, ReuseEndpoint] = createReusableTemplate<{ endpoint?: string }>();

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
  <DefineEndpoint v-slot="{ endpoint }">
    <div v-if="endpoint" class="flex min-w-0 items-center gap-1.5">
      <code
        class="service-endpoint block min-w-0 flex-1 truncate font-mono text-xs"
        :title="endpoint"
        >{{ endpoint }}</code
      >
      <el-button
        link
        type="primary"
        class="shrink-0 cursor-pointer"
        :icon="DocumentCopy"
        :aria-label="`${t('mcpService.accessConfig.copyEndpoint')}: ${endpoint}`"
        @click="handleCopy(endpoint)"
      />
    </div>
  </DefineEndpoint>
  <div ref="tableContainer" class="min-h-0 min-w-0 flex-1">
    <el-table :data="data" stripe style="width: 100%">
      <!-- @vue-generic {McpServiceVO} -->
      <el-table-column
        prop="name"
        :label="t('mcpService.serviceName')"
        :min-width="columns.inlineEndpoint ? 148 : 200"
      >
        <template #default="{ row }">
          <div class="flex flex-col gap-0.5 min-w-0">
            <el-button
              link
              type="primary"
              class="service-name !justify-start !p-0 cursor-pointer font-medium"
              @click="$emit('detail', row)"
            >
              <span class="whitespace-normal [overflow-wrap:anywhere]">{{ row.name }}</span>
            </el-button>
            <span
              class="truncate font-mono text-xs text-[var(--ep-text-color-placeholder)]"
              :title="row.code"
            >
              {{ row.code }}
            </span>
            <ReuseEndpoint v-if="columns.inlineEndpoint" :endpoint="row.endpoint_path" />
          </div>
        </template>
      </el-table-column>
      <el-table-column
        prop="status"
        :label="t('mcpService.status.label')"
        :width="columns.inlineEndpoint ? 76 : 84"
      >
        <template #default="{ row }">
          <el-tag :type="statusType(row.status)" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        v-if="!columns.inlineEndpoint"
        prop="endpoint_path"
        :label="t('mcpService.endpointPath')"
        min-width="224"
      >
        <template #default="{ row }">
          <ReuseEndpoint v-if="row.endpoint_path" :endpoint="row.endpoint_path" />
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
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ row.description || "-" }}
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
        :label="t('common.actions')"
        :width="mobile ? 64 : 110"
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

<style scoped>
.service-endpoint {
  padding: 2px 6px;
  border-radius: 4px;
  background-color: var(--ep-fill-color-light);
  color: var(--ep-text-color-secondary);
}

.service-name {
  height: auto;
  min-width: 0;
  line-height: 1.4;
  text-align: left;
}

.service-name > :deep(span) {
  min-width: 0;
}
</style>
