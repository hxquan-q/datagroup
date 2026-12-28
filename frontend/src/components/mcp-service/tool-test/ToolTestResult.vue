<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { Skeleton } from "~/components/ui/skeleton";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { CircleX } from "@lucide/vue";
import type {
  ToolTestResponse,
  SqlExecution,
  TableMetadata,
  SearchHit,
  MetadataUpdateData,
  TableListData,
  SemanticCatalog,
  MetricExecution,
  MetricInspection,
  SampleData,
  BatchExecution,
  DbObjectSearch,
  SessionReportData,
} from "~/api/mcp-tool-test";

const props = defineProps<{
  loading: boolean;
  response: ToolTestResponse | null;
}>();

const { t } = useI18n();

// --- Error advice ---
const errorAdvice = computed(() => {
  const cat = props.response?.error?.error_category;
  switch (cat) {
    case "PARAM_ERROR":
      return t("mcpService.toolTest.adviceParamError");
    case "SCOPE_ERROR":
      return t("mcpService.toolTest.adviceScopeError");
    case "PERMISSION_DENIED":
      return t("mcpService.toolTest.advicePermissionDenied");
    case "SQL_ERROR":
      return t("mcpService.toolTest.adviceSqlError");
    case "TIMEOUT":
      return t("mcpService.toolTest.adviceTimeout");
    default:
      return "";
  }
});
</script>

<template>
  <div class="right-panel flex-1 pl-5 overflow-y-auto overflow-x-hidden relative min-w-0">
    <!-- Initial empty state -->
    <div v-if="!loading && !response" class="result-empty">
      <Empty
        ><EmptyHeader
          ><EmptyDescription>{{ t("mcpService.toolTest.hint") }}</EmptyDescription></EmptyHeader
        ></Empty
      >
    </div>

    <!-- Loading skeleton -->
    <div v-if="loading" class="result-loading">
      <Skeleton class="h-64 w-full" />
    </div>

    <!-- Result -->
    <template v-if="response">
      <div
        class="result-header flex justify-between items-center text-body font-semibold text-[var(--ep-text-color-primary)] mb-3"
      >
        <span>{{ t("mcpService.toolTest.result") }}</span>
        <span class="text-xs font-normal text-[var(--ep-text-color-placeholder)]">{{
          t("mcpService.toolTest.elapsed", {
            ms: response.execution_time_ms,
          })
        }}</span>
      </div>

      <!-- Top-level error -->
      <div v-if="!response.success && response.error" class="error-card">
        <div class="error-header">
          <CircleX :size="16" aria-hidden="true" />
          <span class="error-category">{{ response.error.error_category }}</span>
        </div>
        <pre class="error-message">{{ response.error.message }}</pre>
        <div v-if="errorAdvice" class="error-advice">{{ errorAdvice }}</div>
      </div>

      <SqlExecutionResult
        v-else-if="response.data?.type === 'SQL_EXECUTION'"
        :data="response.data as SqlExecution"
      />
      <TableMetadataResult
        v-else-if="response.data?.type === 'TABLE_METADATA'"
        :data="response.data as TableMetadata"
      />
      <SearchHitResult
        v-else-if="response.data?.type === 'SEARCH_HIT'"
        :data="response.data as SearchHit"
      />
      <MetadataUpdateResult
        v-else-if="response.data?.type === 'METADATA_UPDATE'"
        :data="response.data as MetadataUpdateData"
      />
      <TableListResult
        v-else-if="response.data?.type === 'TABLE_LIST'"
        :data="response.data as TableListData"
      />
      <SemanticCatalogResult
        v-else-if="response.data?.type === 'SEMANTIC_CATALOG'"
        :data="response.data as SemanticCatalog"
      />
      <MetricExecutionResult
        v-else-if="response.data?.type === 'METRIC_EXECUTION'"
        :data="response.data as MetricExecution"
      />
      <MetricInspectionResult
        v-else-if="response.data?.type === 'METRIC_INSPECTION'"
        :data="response.data as MetricInspection"
      />
      <SampleDataResult
        v-else-if="response.data?.type === 'SAMPLE_DATA'"
        :data="response.data as SampleData"
      />
      <BatchExecutionResult
        v-else-if="response.data?.type === 'BATCH_EXECUTION'"
        :data="response.data as BatchExecution"
      />
      <SearchObjectsResult
        v-else-if="response.data?.type === 'DB_OBJECT_SEARCH'"
        :data="response.data as DbObjectSearch"
      />
      <SessionReportResult
        v-else-if="response.data?.type === 'SESSION_REPORT'"
        :data="response.data as SessionReportData"
      />
    </template>
  </div>
</template>

<style scoped>
.error-card {
  border: 1px solid var(--ep-color-danger-light-7);
  border-left: 4px solid var(--ep-color-danger);
  border-radius: 0 var(--radius-control) var(--radius-control) 0;
  padding: 16px;
  background: var(--ep-color-danger-light-9);
}
.error-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--font-size-body);
  font-weight: 600;
  color: var(--ep-color-danger);
  margin-bottom: 10px;
}
.error-category {
  font-family: monospace;
  font-size: var(--font-size-support);
}
.error-message {
  font-family: monospace;
  font-size: var(--font-size-support);
  color: var(--ep-color-danger);
  background: var(--ep-bg-color);
  padding: 8px 12px;
  border-radius: var(--radius-control);
  margin: 0 0 10px;
  white-space: pre-wrap;
  word-break: break-word;
}
.error-advice {
  font-size: var(--font-size-body);
  color: var(--ep-text-color-secondary);
}
</style>
