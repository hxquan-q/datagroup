<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { LoaderCircle } from "@lucide/vue";
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { McpToolVO } from "~/api/mcp-tool";
import type { ToolTestResponse } from "~/api/mcp-tool-test";
import { testTool } from "~/api/mcp-tool-test";
import { notifyError } from "~/api/http";
import { getDataScope } from "~/api/mcp-service";
import { resetTablePickerCache } from "~/composables/useTablePicker";

const { t } = useI18n();

const props = defineProps<{
  serviceId: string;
  tool: McpToolVO;
  /** Parameters above the result, for narrow columns such as an editor side panel. */
  stacked?: boolean;
}>();

const loading = ref(false);
const response = ref<ToolTestResponse | null>(null);

/** Contract between the panel and tool-specific param forms. */
interface ToolTestParamsExpose {
  getArgs: () => Record<string, unknown>;
  validate?: () => Promise<boolean>;
}
const paramRef = ref<ToolTestParamsExpose | null>(null);
// The parameterized-SQL form seeds its values once; remount it when a save changes the definitions.
const parameterKey = computed(() =>
  JSON.stringify((props.tool.config as { parameters?: unknown } | undefined)?.parameters ?? []),
);

// Data source options for param forms that pick one
const dataSources = ref<{ id: string; name: string }[]>([]);
// SUBJECT-scope items of this service (UPSERT_TERM subject picker)
const scopeSubjects = ref<{ id: string; name: string }[]>([]);
watch(
  () => [props.serviceId, props.tool.id],
  async () => {
    // Fresh state per tool: result + table/column option caches
    response.value = null;
    resetTablePickerCache();
    try {
      const resp = await getDataScope(props.serviceId);
      dataSources.value = (resp.resolved_data_sources || []).map((ds) => ({
        id: ds.id,
        name: ds.name,
      }));
      scopeSubjects.value = (resp.items || [])
        .filter((s) => s.scope_type === "SUBJECT")
        .map((s) => ({ id: s.reference_id, name: s.reference_name || s.reference_id }));
    } catch (error) {
      notifyError(error, t("mcpService.toolTest.scopeLoadFailed"));
    }
  },
  { immediate: true },
);
// A saved edit replaces the tool object; a result from the previous definition no longer applies.
watch(
  () => props.tool,
  () => {
    response.value = null;
  },
);

const doExecute = async () => {
  loading.value = true;
  response.value = null;
  try {
    const args = paramRef.value?.getArgs() ?? {};
    response.value = await testTool(props.serviceId, props.tool.id, {
      arguments: args,
    });
  } catch (e) {
    notifyError(e, t("common.operationFailed"));
  } finally {
    loading.value = false;
  }
};

const validateParams = async () => {
  try {
    return (await paramRef.value?.validate?.()) ?? true;
  } catch {
    return false;
  }
};

const handleTestClick = async () => {
  if (!(await validateParams())) return;
  await doExecute();
};
</script>

<template>
  <div class="test-layout" :class="{ 'test-layout--stacked': stacked }">
    <!-- ====== Parameter Form ====== -->
    <div class="left-panel">
      <h3 class="m-0 mb-3 text-sm font-semibold text-[var(--ep-text-color-primary)]">
        {{ t("mcpService.toolTest.parameters") }}
      </h3>

      <ExecuteSqlParams
        v-if="tool.tool_type === 'EXECUTE_SQL'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <ExecuteQueryBatchParams
        v-else-if="tool.tool_type === 'EXECUTE_QUERY_BATCH'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <GetSampleDataParams
        v-else-if="tool.tool_type === 'GET_SAMPLE_DATA'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <SearchObjectsParams
        v-else-if="tool.tool_type === 'SEARCH_OBJECTS'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <ParameterizedSqlParams
        v-else-if="tool.tool_type === 'PARAMETERIZED_SQL'"
        :key="parameterKey"
        ref="paramRef"
        :tool="tool"
        :data-sources="dataSources"
      />
      <GetTableInfoParams
        v-else-if="tool.tool_type === 'GET_TABLE_INFO'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <UpdateTableInfoParams
        v-else-if="tool.tool_type === 'UPDATE_TABLE_INFO'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <UpdateColumnInfoParams
        v-else-if="tool.tool_type === 'UPDATE_COLUMN_INFO'"
        ref="paramRef"
        :data-sources="dataSources"
      />
      <UpsertTermParams
        v-else-if="tool.tool_type === 'UPSERT_TERM'"
        ref="paramRef"
        :subjects="scopeSubjects"
      />
      <SearchMetadataParams
        v-else-if="tool.tool_type === 'SEARCH_METADATA' || tool.tool_type === 'SEARCH_SEMANTICS'"
        ref="paramRef"
        :require-keywords="tool.tool_type === 'SEARCH_METADATA'"
      />
      <QueryMetricParams v-else-if="tool.tool_type === 'QUERY_METRIC'" ref="paramRef" />
      <InspectMetricParams v-else-if="tool.tool_type === 'INSPECT_METRIC'" ref="paramRef" />
      <ListTablesParams v-else-if="tool.tool_type === 'LIST_TABLES'" ref="paramRef" />
      <ReportQuerySessionParams
        v-else-if="tool.tool_type === 'REPORT_QUERY_SESSION'"
        ref="paramRef"
      />

      <div class="execute-area">
        <Button
          type="button"
          :variant="stacked ? 'outline' : 'default'"
          class="w-full"
          :disabled="loading"
          @click="handleTestClick"
          ><LoaderCircle
            v-if="loading"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("mcpService.toolTest.runTest") }}
        </Button>
      </div>
    </div>

    <!-- ====== Result Area ====== -->
    <ToolTestResult :loading="loading" :response="response" />
  </div>
</template>

<style scoped>
.test-layout {
  position: relative;
  display: flex;
  height: 520px;
}

.left-panel {
  display: flex;
  width: 320px;
  flex-shrink: 0;
  flex-direction: column;
  padding-inline-end: 20px;
  overflow-y: auto;
  border-inline-end: 1px solid var(--stroke-default);
}

.execute-area {
  margin-top: auto;
  padding-top: 16px;
  border-top: 1px solid var(--stroke-default);
}

.test-layout--stacked {
  height: auto;
  flex-direction: column;
}

.test-layout--stacked .left-panel {
  width: 100%;
  padding-inline-end: 0;
  padding-bottom: 16px;
  overflow: visible;
  border-inline-end: 0;
}

.test-layout--stacked .execute-area {
  margin-top: 16px;
  padding-top: 0;
  border-top: 0;
}

.test-layout--stacked :deep(.right-panel) {
  min-height: 240px;
  padding-top: 16px;
  padding-inline-start: 0;
  overflow: visible;
  border-top: 1px solid var(--stroke-default);
}

@media (width < 768px) {
  .test-layout {
    height: auto;
    max-height: calc(100dvh - 150px);
    flex-direction: column;
    overflow-y: auto;
  }

  .left-panel {
    width: 100%;
    flex: 0 0 auto;
    padding-inline-end: 0;
    padding-bottom: 16px;
    border-inline-end: 0;
    border-bottom: 1px solid var(--stroke-default);
    overflow: visible;
  }

  .execute-area {
    position: sticky;
    bottom: 0;
    background: var(--ep-bg-color-overlay);
  }

  :deep(.right-panel) {
    flex: 0 0 auto;
    min-height: 240px;
    padding-left: 0;
    padding-top: 16px;
    overflow: visible;
  }

  .test-layout--stacked {
    max-height: none;
    overflow: visible;
  }
}
</style>
