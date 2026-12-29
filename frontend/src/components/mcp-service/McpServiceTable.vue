<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import type { RouteLocationRaw } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import { formatDateTime } from "~/composables/datetime";
import CopyButton from "~/components/common/CopyButton.vue";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";
import McpDirectoryActions from "./McpDirectoryActions.vue";
import McpDirectoryStatus from "./McpDirectoryStatus.vue";
import McpTableRowActions from "./McpTableRowActions.vue";
import { getMcpListColumns } from "~/utils/mcp-list-columns";

defineProps<{
  data: McpServiceVO[];
  to: (id: string) => RouteLocationRaw;
  personalConnectionTo?: (id: string) => RouteLocationRaw;
  manageable: boolean;
}>();

const emit = defineEmits<{
  delete: [service: McpServiceVO];
}>();

const { t } = useI18n();
const mobile = useMediaQuery("(width < 768px)");
const container = ref<HTMLElement>();
const { width } = useElementSize(container);
const columns = computed(() => getMcpListColumns(width.value));
</script>

<template>
  <div ref="container" class="min-w-0">
    <ul v-if="mobile" class="min-w-0" :aria-label="t('mcpService.title')">
      <li v-for="service in data" :key="service.id" class="mcp-mobile-row">
        <div class="min-w-0">
          <ListIdentityCell
            class="mcp-directory-identity"
            :label="service.name"
            :identifier="service.code"
            :to="to(service.id)"
          />
          <div class="mcp-mobile-meta">
            <McpDirectoryStatus :status="service.status" />
            <span v-if="!personalConnectionTo && service.tool_count != null">{{
              t("mcpService.directory.toolTotal", { count: service.tool_count })
            }}</span>
          </div>
          <div
            v-if="!personalConnectionTo && service.status === 'PUBLISHED' && service.endpoint_path"
            class="mcp-mobile-path"
          >
            <ListCellText :value="service.endpoint_path" mono />
            <CopyButton
              :text="service.endpoint_path"
              :label="t('mcpService.directory.copyEndpoint', { name: service.name })"
            />
          </div>
        </div>
        <RouterLink
          v-if="personalConnectionTo"
          class="surface-link"
          :to="personalConnectionTo(service.id)"
        >
          {{ t("mcpService.tab.connect") }}
        </RouterLink>
        <McpDirectoryActions
          v-else-if="manageable"
          :name="service.name"
          @delete="emit('delete', service)"
        />
      </li>
    </ul>
    <el-table v-else :data="data" row-key="id" class="console-list-table w-full">
      <el-table-column :label="t('mcpService.serviceName')" min-width="188">
        <template #default="{ row }">
          <ListIdentityCell
            class="mcp-directory-identity"
            :label="row.name"
            :identifier="row.code"
            :to="to(row.id)"
          />
        </template>
      </el-table-column>
      <el-table-column :label="t('mcpService.status.label')" width="104">
        <template #default="{ row }">
          <McpDirectoryStatus :status="row.status" />
        </template>
      </el-table-column>
      <el-table-column
        v-if="!personalConnectionTo"
        :label="t('mcpService.directory.endpoint')"
        :min-width="columns.showMetadata ? 360 : 220"
      >
        <template #default="{ row }">
          <div
            v-if="row.status === 'PUBLISHED' && row.endpoint_path"
            class="flex min-w-0 items-center gap-1"
          >
            <ListCellText :value="row.endpoint_path" mono />
            <CopyButton
              :text="row.endpoint_path"
              :label="t('mcpService.directory.copyEndpoint', { name: row.name })"
            />
          </div>
          <ListCellText v-else :value="null" />
        </template>
      </el-table-column>
      <el-table-column
        v-if="!personalConnectionTo && columns.showToolCount"
        :label="t('mcpService.directory.configuredTools')"
        width="124"
        align="right"
      >
        <template #default="{ row }">
          <span class="tabular-nums">{{ row.tool_count ?? "—" }}</span>
        </template>
      </el-table-column>
      <el-table-column
        v-if="!personalConnectionTo && columns.showMetadata"
        :label="t('common.createdBy')"
        width="96"
      >
        <template #default="{ row }"><ListCellText :value="row.created_user_name" /></template>
      </el-table-column>
      <el-table-column
        v-if="!personalConnectionTo && columns.showMetadata"
        :label="t('common.updatedAt')"
        width="156"
      >
        <template #default="{ row }">{{ formatDateTime(row.updated_at) }}</template>
      </el-table-column>
      <!-- @vue-generic {McpServiceVO} -->
      <el-table-column
        class-name="console-action-column"
        :label="t('common.actions')"
        :width="personalConnectionTo ? 144 : 64"
        fixed="right"
        align="right"
      >
        <template #default="{ row }">
          <RouterLink
            v-if="personalConnectionTo"
            class="surface-link"
            :to="personalConnectionTo(row.id)"
          >
            {{ t("mcpService.tab.connect") }}
          </RouterLink>
          <McpDirectoryActions
            v-else-if="manageable"
            :name="row.name"
            @delete="emit('delete', row)"
          />
          <McpTableRowActions v-else :id="row.id" :name="row.name" />
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.mcp-mobile-row {
  display: grid;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
  padding: 8px 8px 8px 12px;
}
.mcp-mobile-row + .mcp-mobile-row {
  border-block-start: 1px solid var(--stroke-default);
}
.mcp-mobile-row :deep(.identity-link) {
  font-weight: 600;
}
.mcp-directory-identity :deep(.identity-link:focus-visible) {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
}
.mcp-directory-identity :deep(.identity-link),
.mcp-directory-identity :deep(.identity-meta > .font-mono) {
  overflow-wrap: anywhere;
  text-overflow: clip;
  white-space: normal;
}
.mcp-directory-identity :deep(.identity-meta > .copy-button) {
  flex-shrink: 0;
}
.mcp-mobile-row :deep(.copy-button) {
  min-width: 28px;
  min-height: 28px;
}
.mcp-mobile-meta,
.mcp-mobile-path {
  display: flex;
  min-width: 0;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.mcp-mobile-meta {
  margin-block-start: 4px;
}
.mcp-mobile-path {
  flex-wrap: nowrap;
}
</style>
