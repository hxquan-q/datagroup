<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { keepPreviousData, useQuery } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { get } from "~/api/http";
import type { components } from "~/api/openapi.types";
import { formatDateTime } from "~/composables/datetime";
import SqlViewer from "~/components/common/editors/SqlViewer.vue";
import { Dialog, DialogContent, DialogTitle } from "~/components/ui/dialog";

// The detail page passes service props to every tab; this tab reads the route instead.
defineOptions({ inheritAttrs: false });
const route = useRoute("/mcp-services/[id]/audit");
const { t, te } = useI18n();
const page = ref(1);
const tool = ref("");
const status = ref("");
const time = ref<[Date, Date]>();
const selectedSql = ref<string>();
type AuditPage = components["schemas"]["PageResponseMcpAuditEvent"];
const serviceId = computed(() => route.params.id);
function channelLabel(channel?: string) {
  if (!channel) return "—";
  const key = `mcpService.audit.channels.${channel}`;
  return te(key) ? t(key) : channel;
}
watch([tool, status, time, serviceId], () => {
  page.value = 1;
});
const { data, isFetching, isError } = useQuery<AuditPage>({
  placeholderData: (previousData, previousQuery) =>
    previousQuery?.queryKey[1] === serviceId.value ? keepPreviousData(previousData) : undefined,
  queryKey: computed(() => [
    "mcp-audit",
    serviceId.value,
    page.value,
    tool.value,
    status.value,
    time.value,
  ]),
  queryFn: ({ signal }) =>
    get<AuditPage>(
      `/v1/mcp-services/${encodeURIComponent(serviceId.value)}/audit-logs`,
      {
        page: page.value,
        size: 10,
        tool_name: tool.value || undefined,
        status: status.value || undefined,
        from: time.value?.[0].toISOString(),
        to: time.value?.[1].toISOString(),
      },
      signal,
    ),
});
</script>

<template>
  <DataTableShell
    :loading="isFetching"
    :total="data?.total ?? 0"
    :page="page"
    :page-sizes="[10]"
    @page-change="page = $event"
  >
    <template #toolbar>
      <div class="flex flex-wrap gap-2">
        <el-input
          v-model.lazy="tool"
          :placeholder="t('mcpService.audit.tool')"
          clearable
          class="!w-48"
        />
        <el-select
          v-model="status"
          :placeholder="t('mcpService.audit.status')"
          clearable
          class="!w-36"
        >
          <el-option :label="t('mcpService.audit.SUCCESS')" value="SUCCESS" />
          <el-option :label="t('mcpService.audit.ERROR')" value="ERROR" />
        </el-select>
        <el-date-picker
          v-model="time"
          class="!flex-none"
          type="datetimerange"
          :start-placeholder="t('mcpService.audit.from')"
          :end-placeholder="t('mcpService.audit.to')"
        />
        <p class="basis-full text-xs text-[var(--ep-text-color-secondary)]">
          {{ t("mcpService.audit.scopeNote") }}
        </p>
      </div>
    </template>
    <el-alert
      v-if="isError"
      type="error"
      :title="t('mcpService.audit.loadError')"
      :closable="false"
    />
    <el-table
      v-else
      v-loading="isFetching"
      :data="data?.data ?? []"
      :empty-text="t('mcpService.audit.empty')"
    >
      <el-table-column :label="t('mcpService.audit.time')" min-width="160">
        <template #default="{ row }">{{ formatDateTime(row.created_at) }}</template>
      </el-table-column>
      <el-table-column
        prop="tool_name"
        :label="t('mcpService.audit.tool')"
        min-width="150"
        show-overflow-tooltip
      />
      <el-table-column
        prop="arguments"
        :label="t('mcpService.audit.arguments')"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column :label="t('mcpService.audit.channel')" min-width="120">
        <template #default="{ row }">{{ channelLabel(row.channel) }}</template>
      </el-table-column>
      <el-table-column :label="t('mcpService.audit.caller')" min-width="130" show-overflow-tooltip>
        <template #default="{ row }"
          >{{ row.principal_id || "—" }} · {{ row.principal_type }}</template
        >
      </el-table-column>
      <el-table-column :label="t('mcpService.audit.status')" min-width="110">
        <template #default="{ row }">
          <StatusBadge :tone="row.status === 'SUCCESS' ? 'success' : 'danger'">
            {{ t(`mcpService.audit.${row.status}`) }}
          </StatusBadge>
          <div
            v-if="row.error_code"
            class="mt-1 font-mono text-xs text-[var(--ep-text-color-secondary)]"
          >
            {{ row.error_code }}
          </div>
        </template>
      </el-table-column>
      <el-table-column
        prop="error_message"
        :label="t('mcpService.audit.errorMessage')"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column :label="t('mcpService.audit.duration')" prop="duration_ms" width="105" />
      <el-table-column :label="t('mcpService.audit.cache')" prop="cache_level" width="90" />
      <el-table-column
        :label="t('mcpService.audit.guardrail')"
        min-width="130"
        show-overflow-tooltip
      >
        <template #default="{ row }">{{ row.guardrail_reason || row.guardrail_status }}</template>
      </el-table-column>
      <el-table-column label="SQL" width="72">
        <template #default="{ row }">
          <el-button
            v-if="row.generated_sql"
            type="primary"
            link
            @click="selectedSql = row.generated_sql"
            >SQL</el-button
          >
        </template>
      </el-table-column>
    </el-table>
  </DataTableShell>
  <Dialog
    :open="!!selectedSql"
    @update:open="
      (open) => {
        if (!open) selectedSql = undefined;
      }
    "
  >
    <DialogContent :aria-describedby="undefined" class="max-w-[calc(100%-2rem)] sm:max-w-2xl">
      <DialogTitle>SQL</DialogTitle>
      <SqlViewer v-if="selectedSql" :value="selectedSql" label="SQL" />
    </DialogContent>
  </Dialog>
</template>
