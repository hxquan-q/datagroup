<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { createReusableTemplate, useMediaQuery } from "@vueuse/core";
import { useQuery } from "@tanstack/vue-query";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { TriangleAlert } from "@lucide/vue";
import type { McpQaLogQuery, McpQaLogVO, McpQaOutcome } from "~/api/mcp-qa-log";
import { listMcpQaLogs } from "~/api/mcp-qa-log";
import { mcpQaLogKeys } from "~/api/query-keys";
import { maxCatalogPage } from "~/utils/catalog-query";
import { normalizeError } from "~/api/http";
import type { PageResponse } from "~/api/types.ts";
import { formatDateTime } from "~/composables/datetime";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { Button } from "~/components/ui/button";
import { Checkbox } from "~/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Input } from "~/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { Skeleton } from "~/components/ui/skeleton";

// The detail page passes service props to every tab; this tab reads the route instead.
defineOptions({ inheritAttrs: false });
const route = useRoute("/mcp-services/[id]/qa-logs");
const { t, te } = useI18n();

const serviceId = computed(() => route.params.id);
const pageSize = 10;
const total = ref(0);
const page = ref(1);
const OUTCOMES: McpQaOutcome[] = ["answered", "partial", "clarification", "failed"];

/** Applied filter values; the `*Draft` refs hold unsubmitted text typed in a filter. */
const keyword = ref("");
const keywordDraft = ref("");
const clientApp = ref("");
const clientAppDraft = ref("");
const outcome = ref<"all" | McpQaOutcome>("all");
const gapsOnly = ref(false);
const time = ref<[Date, Date]>();
const selected = ref<McpQaLogVO | null>(null);

const [DefineDetails, ReuseDetails] = createReusableTemplate<{ row: McpQaLogVO }>();

const formId = useId();
const keywordId = `${formId}-keyword`;
const clientAppId = `${formId}-app`;
const outcomeId = `${formId}-outcome`;
const gapsId = `${formId}-gaps`;
const dateStartId = `${formId}-start`;
const dateEndId = `${formId}-end`;
const panel = ref<HTMLElement>();
const compact = useMediaQuery("(width < 768px)");
const bounded = useMediaQuery("(min-width: 768px) and (min-height: 30rem)");

const from = computed(() => time.value?.[0]?.toISOString());
const to = computed(() => time.value?.[1]?.toISOString());
const filtered = computed(() =>
  Boolean(
    keyword.value || clientApp.value || outcome.value !== "all" || gapsOnly.value || from.value,
  ),
);
/** Submitted filter values; changing one of these restarts from the first page. */
const filters = computed<Omit<McpQaLogQuery, "page">>(() => ({
  size: pageSize,
  keyword: keyword.value || undefined,
  client_app: clientApp.value || undefined,
  outcome: outcome.value === "all" ? undefined : outcome.value,
  has_gaps: gapsOnly.value ? true : undefined,
  from: from.value,
  to: to.value,
}));
const request = computed<McpQaLogQuery>(() => ({ ...filters.value, page: page.value }));
const queryKey = computed(() => mcpQaLogKeys.list(serviceId.value, request.value));
/** The applied query, so the list scrolls back up on a submitted change and not on typed text. */
const viewportKey = computed(() => JSON.stringify(request.value));

function applyTextFilters() {
  keyword.value = keywordDraft.value.trim();
  clientApp.value = clientAppDraft.value.trim();
}
function clearFilters() {
  keywordDraft.value = "";
  keyword.value = "";
  clientAppDraft.value = "";
  clientApp.value = "";
  outcome.value = "all";
  gapsOnly.value = false;
  time.value = undefined;
  document.getElementById(keywordId)?.focus();
}
function updateOutcome(value: unknown) {
  outcome.value = OUTCOMES.includes(value as McpQaOutcome) ? (value as McpQaOutcome) : "all";
}

const OUTCOME_TONES: Record<McpQaOutcome, StatusTone> = {
  answered: "success",
  partial: "warning",
  clarification: "warning",
  failed: "danger",
};
/** A value the server adds later still gets a badge, with its raw code as the label. */
function outcomeTone(value?: string | null): StatusTone {
  return (value && OUTCOME_TONES[value as McpQaOutcome]) || "neutral";
}
function outcomeLabel(value?: string | null) {
  if (!value) return "—";
  const key = `mcpService.qaLogs.outcomes.${value}`;
  return te(key) ? t(key) : value;
}
function gapsText(row: McpQaLogVO) {
  return row.knowledge_gaps?.trim() || "";
}
/** Secondary fields of one session, shown above its full question and answer. */
function detailItems(row: McpQaLogVO): InfoListItem[] {
  return [
    { key: "time", label: t("mcpService.qaLogs.time"), value: formatDateTime(row.created_at) },
    { key: "clientIp", label: t("mcpService.qaLogs.clientIp"), value: row.client_ip, mono: true },
    { key: "clientApp", label: t("mcpService.qaLogs.clientApp"), value: row.client_app },
    {
      key: "snapshot",
      label: t("mcpService.qaLogs.snapshotVersion"),
      value: row.snapshot_version == null ? null : `v${row.snapshot_version}`,
    },
    {
      key: "userAgent",
      label: t("mcpService.qaLogs.userAgent"),
      value: row.user_agent,
      wrap: true,
    },
  ];
}

watch([filters, serviceId], () => {
  page.value = 1;
  total.value = 0;
});

const { data, isPending, isFetching, isError, error, refetch } = useQuery<
  PageResponse<McpQaLogVO>,
  Error,
  PageResponse<McpQaLogVO>,
  typeof queryKey.value
>({
  meta: { inlineError: true },
  queryKey,
  queryFn: ({ signal, queryKey: [, id, filters] }) => listMcpQaLogs(id, filters, signal),
});

watch(
  [data, isFetching, error],
  ([result, fetching, failure]) => {
    if (failure) {
      const { status, kind } = normalizeError(failure);
      const temporary =
        kind === "network" ||
        kind === "timeout" ||
        status === 408 ||
        status === 429 ||
        status >= 500;
      if (!temporary) {
        total.value = 0;
        return;
      }
    }
    if (!result) return;
    total.value = result.total ?? 0;
    if (fetching || failure) return;
    const lastPage = maxCatalogPage(total.value, pageSize);
    if (page.value > lastPage) page.value = lastPage;
  },
  { immediate: true },
);

function retry() {
  panel.value?.focus({ preventScroll: true });
  void refetch();
}

/** Opens one session in the detail dialog from a row or its action link. */
function openDetail(row: McpQaLogVO) {
  selected.value = row;
}
</script>

<template>
  <DefineDetails v-slot="{ row }">
    <InfoList :items="detailItems(row)" class="qa-detail-meta" />
    <section class="qa-detail-section">
      <h3 class="qa-detail-title">{{ t("mcpService.qaLogs.question") }}</h3>
      <p class="qa-detail-body">{{ row.question }}</p>
    </section>
    <section class="qa-detail-section">
      <h3 class="qa-detail-title">{{ t("mcpService.qaLogs.answer") }}</h3>
      <p class="qa-detail-body">{{ row.answer_summary }}</p>
    </section>
    <section v-if="gapsText(row)" class="qa-detail-section">
      <h3 class="qa-detail-title">{{ t("mcpService.qaLogs.knowledgeGaps") }}</h3>
      <p class="qa-detail-body qa-detail-gaps">{{ gapsText(row) }}</p>
    </section>
  </DefineDetails>

  <ListPageShell :fill-available="bounded" class="qa-workspace !p-0">
    <template #heading>
      <PageSection
        :title="t('mcpService.tab.qaLogs')"
        :description="t('mcpService.qaLogs.scopeNote')"
      />
    </template>
    <DataTableShell
      :loading="isFetching && !isPending && !isError"
      :total="total"
      :show-range="!!data && !isError"
      :page="page"
      :page-size="pageSize"
      :page-sizes="[pageSize]"
      :viewport-label="t('mcpService.qaLogs.recordsLabel')"
      :viewport-key="viewportKey"
      catalog
      @page-change="page = $event"
    >
      <template #toolbar>
        <ConsoleToolbar>
          <div class="qa-filters" role="group" :aria-label="t('mcpService.qaLogs.filtersLabel')">
            <div class="qa-text-filter">
              <label :for="keywordId" class="qa-filter-label">{{
                t("mcpService.qaLogs.keyword")
              }}</label>
              <Input
                :id="keywordId"
                v-model="keywordDraft"
                type="search"
                :placeholder="t('mcpService.qaLogs.keywordPlaceholder')"
                @change="applyTextFilters"
                @keydown.enter="applyTextFilters"
              />
            </div>
            <div class="qa-text-filter">
              <label :for="clientAppId" class="qa-filter-label">{{
                t("mcpService.qaLogs.clientApp")
              }}</label>
              <Input
                :id="clientAppId"
                v-model="clientAppDraft"
                type="search"
                :placeholder="t('mcpService.qaLogs.clientAppPlaceholder')"
                @change="applyTextFilters"
                @keydown.enter="applyTextFilters"
              />
            </div>
            <div class="qa-outcome-filter">
              <span :id="outcomeId" class="qa-filter-label">{{
                t("mcpService.qaLogs.outcome")
              }}</span>
              <Select :model-value="outcome" @update:model-value="updateOutcome">
                <SelectTrigger :aria-labelledby="outcomeId" class="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">{{ t("mcpService.qaLogs.outcomeAll") }}</SelectItem>
                  <SelectItem value="answered">
                    {{ t("mcpService.qaLogs.outcomes.answered") }}
                  </SelectItem>
                  <SelectItem value="partial">
                    {{ t("mcpService.qaLogs.outcomes.partial") }}
                  </SelectItem>
                  <SelectItem value="clarification">
                    {{ t("mcpService.qaLogs.outcomes.clarification") }}
                  </SelectItem>
                  <SelectItem value="failed">
                    {{ t("mcpService.qaLogs.outcomes.failed") }}
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>
            <div class="qa-date-filter">
              <span class="qa-filter-label">{{ t("mcpService.qaLogs.dateRange") }}</span>
              <label class="sr-only" :for="dateStartId">{{ t("mcpService.qaLogs.from") }}</label>
              <label class="sr-only" :for="dateEndId">{{ t("mcpService.qaLogs.to") }}</label>
              <el-date-picker
                :id="[dateStartId, dateEndId]"
                v-model="time"
                class="qa-date-editor"
                type="datetimerange"
                :single-panel="compact"
                range-separator="–"
                :start-placeholder="t('mcpService.qaLogs.from')"
                :end-placeholder="t('mcpService.qaLogs.to')"
              />
            </div>
            <label class="qa-gap-filter" :for="gapsId">
              <Checkbox
                :id="gapsId"
                :model-value="gapsOnly"
                @update:model-value="gapsOnly = $event === true"
              />
              {{ t("mcpService.qaLogs.gapsOnly") }}
            </label>
          </div>
        </ConsoleToolbar>
      </template>
      <template #toolbarActions>
        <Button class="max-md:min-h-10" variant="outline" @click="applyTextFilters">
          {{ t("common.search") }}
        </Button>
        <Button
          v-if="filtered || keywordDraft || clientAppDraft"
          class="max-md:min-h-10"
          variant="ghost"
          @click="clearFilters"
        >
          {{ t("mcpService.qaLogs.clearFilters") }}
        </Button>
      </template>

      <div ref="panel" tabindex="-1" class="outline-offset-[-2px]">
        <div
          v-if="isPending || (!data && isFetching && !isError)"
          role="status"
          class="grid gap-2 p-3"
        >
          <p class="text-xs text-[var(--ink-secondary)]">{{ t("mcpService.qaLogs.loading") }}</p>
          <Skeleton class="h-16 w-full" aria-hidden="true" />
        </div>
        <CollectionFeedback
          v-else-if="isError"
          kind="error"
          announce
          :title="t('mcpService.qaLogs.loadError')"
          :description="t('mcpService.qaLogs.loadHint')"
        >
          <Button variant="outline" class="max-md:min-h-10" @click="retry">
            {{ t("mcpService.qaLogs.retry") }}
          </Button>
        </CollectionFeedback>
        <CollectionFeedback
          v-else-if="!data?.data?.length"
          :kind="filtered ? 'filtered' : 'empty'"
          :title="t(filtered ? 'mcpService.qaLogs.empty' : 'mcpService.qaLogs.noRecords')"
          :description="
            t(filtered ? 'mcpService.qaLogs.emptyHint' : 'mcpService.qaLogs.noRecordsHint')
          "
        />
        <ul v-else-if="compact" class="min-w-0" :aria-label="t('mcpService.qaLogs.recordsLabel')">
          <li v-for="row in data.data" :key="row.id" class="qa-mobile-row">
            <div class="flex min-w-0 items-center gap-2">
              <StatusBadge :tone="outcomeTone(row.outcome)">
                {{ outcomeLabel(row.outcome) }}
              </StatusBadge>
              <span class="min-w-0 truncate font-semibold">{{ row.question }}</span>
            </div>
            <div class="qa-mobile-meta">
              <span>{{ formatDateTime(row.created_at ?? "", "—") }}</span>
              <span>{{ row.client_app || "—" }}</span>
              <span class="tabular-nums">{{ row.client_ip || "—" }}</span>
            </div>
            <p v-if="gapsText(row)" class="qa-mobile-gaps">{{ gapsText(row) }}</p>
            <Button variant="link" class="qa-mobile-open" @click="selected = row">
              {{ t("common.detail") }}
              <span class="sr-only"
                >{{ row.question }} {{ formatDateTime(row.created_at ?? "", "—") }}</span
              >
            </Button>
          </li>
        </ul>
        <el-table
          v-else
          :data="data.data"
          class="qa-table"
          row-key="id"
          :aria-label="t('mcpService.qaLogs.recordsLabel')"
          :scrollbar-tabindex="0"
          scrollbar-always-on
          @row-click="openDetail"
        >
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.time')" width="160">
            <template #default="{ row }">{{ formatDateTime(row.created_at) }}</template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.clientIp')" width="130">
            <template #default="{ row }"><ListCellText :value="row.client_ip" mono /></template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.clientApp')" min-width="120">
            <template #default="{ row }"><ListCellText :value="row.client_app" /></template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.question')" min-width="220">
            <template #default="{ row }"><ListCellText :value="row.question" /></template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.answer')" min-width="220">
            <template #default="{ row }"><ListCellText :value="row.answer_summary" /></template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.outcome')" width="110">
            <template #default="{ row }">
              <StatusBadge :tone="outcomeTone(row.outcome)">
                {{ outcomeLabel(row.outcome) }}
              </StatusBadge>
            </template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column :label="t('mcpService.qaLogs.knowledgeGaps')" min-width="180">
            <template #default="{ row }">
              <div v-if="gapsText(row)" class="flex min-w-0 items-center gap-1.5">
                <TriangleAlert
                  :size="14"
                  :stroke-width="1.75"
                  class="qa-gap-icon shrink-0"
                  aria-hidden="true"
                />
                <ListCellText :value="gapsText(row)" />
              </div>
              <span v-else class="qa-gap-empty">—</span>
            </template>
          </el-table-column>
          <!-- @vue-generic {McpQaLogVO} -->
          <el-table-column
            class-name="console-action-column"
            fixed="right"
            :label="t('common.actions')"
            width="90"
          >
            <template #default="{ row }">
              <el-button type="primary" link @click.stop="openDetail(row)">
                {{ t("common.detail") }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </DataTableShell>
  </ListPageShell>

  <Dialog :open="!!selected" @update:open="(open) => !open && (selected = null)">
    <DialogContent
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-3xl gap-3 overflow-y-auto p-4 sm:p-5"
    >
      <DialogHeader class="pr-5">
        <DialogTitle>{{ t("mcpService.qaLogs.detailTitle") }}</DialogTitle>
        <DialogDescription v-if="selected">
          {{ formatDateTime(selected.created_at, "—") }}
          <span v-if="selected.client_app"> · {{ selected.client_app }}</span>
        </DialogDescription>
      </DialogHeader>
      <ReuseDetails v-if="selected" :row="selected" />
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.qa-workspace {
  gap: 0;
}

.qa-filters {
  display: flex;
  min-inline-size: 0;
  flex-wrap: wrap;
  align-items: end;
  gap: 8px 12px;
}

.qa-text-filter,
.qa-outcome-filter,
.qa-date-filter {
  display: grid;
  min-inline-size: 0;
  gap: 4px;
}

.qa-text-filter {
  flex: 1 1 10rem;
}

.qa-outcome-filter {
  flex: 1 1 8rem;
}

.qa-date-filter {
  flex: 2 1 19rem;
}

.qa-filter-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.qa-gap-filter {
  display: flex;
  min-block-size: 30px;
  align-items: center;
  gap: 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  white-space: nowrap;
}

.qa-date-filter :deep(.qa-date-editor) {
  inline-size: 100%;
  min-inline-size: 0;
}

.qa-date-filter :deep(.ep-range-input) {
  min-inline-size: 0;
}

.qa-table :deep(tbody tr) {
  cursor: pointer;
}

.qa-gap-icon {
  color: var(--status-warning);
}

.qa-gap-empty {
  color: var(--ink-muted);
}

.qa-detail-meta {
  padding-block-end: 12px;
  border-block-end: 1px solid var(--stroke-default);
}

.qa-detail-section {
  min-inline-size: 0;
}

.qa-detail-section + .qa-detail-section {
  margin-block-start: 16px;
}

.qa-detail-title {
  margin: 0 0 4px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.qa-detail-body {
  margin: 0;
  color: var(--ink-primary);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.qa-detail-gaps {
  color: var(--status-warning);
}

.qa-mobile-row {
  display: grid;
  min-inline-size: 0;
  gap: 4px;
  padding: 10px 12px;
}

.qa-mobile-row + .qa-mobile-row {
  border-block-start: 1px solid var(--stroke-default);
}

.qa-mobile-meta {
  display: flex;
  min-inline-size: 0;
  flex-wrap: wrap;
  gap: 4px 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.qa-mobile-gaps {
  margin: 0;
  overflow-wrap: anywhere;
  color: var(--status-warning);
  font-size: var(--font-size-support);
}

.qa-mobile-open {
  justify-self: start;
  padding: 0;
}

.qa-mobile-open:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
}

@media (width < 768px) {
  .qa-filters {
    display: grid;
    grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
  }

  .qa-date-filter {
    grid-column: 1 / -1;
  }

  .qa-gap-filter {
    min-block-size: 40px;
  }

  .qa-filters :deep(input[data-slot="input"]),
  .qa-filters :deep([role="combobox"]),
  .qa-date-filter :deep(.qa-date-editor) {
    min-block-size: 40px;
  }
}
</style>
