<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { Rocket, RefreshCw } from "@lucide/vue";
import {
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogOverlay,
  DialogPortal,
  DialogRoot,
  DialogTitle,
} from "reka-ui";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import { getSubjectPublishCheck, runSubjectValidations } from "~/api/validation-case";
import type { PublishCheck, ValidationRunSummary } from "~/api/validation-case";
import type { StatusTone } from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import type { summarizeValidations } from "~/composables/useSubjectWorkbench";

const props = defineProps<{
  subjectId: string;
  publishing?: { changes: number; services: McpServiceVO[] };
  validation?: ReturnType<typeof summarizeValidations>;
  loading: boolean;
  incomplete: boolean;
  updatedAt?: string | null;
}>();
const emit = defineEmits<{ refresh: []; regression: [summary: ValidationRunSummary] }>();
const { t } = useI18n();
const router = useRouter();
const updatedText = computed(() =>
  t("common.lastModifiedAt", {
    time: props.updatedAt ? formatDateTime(props.updatedAt) : "-",
  }),
);
const chooserOpen = ref(false);
const checking = ref(false);
const running = ref(false);
const error = ref<"check" | "run">();
const report = ref<PublishCheck>();
const runSummary = ref<ValidationRunSummary>();
let request: AbortController | undefined;

const validationTone = computed<StatusTone>(() => {
  const rate = props.validation?.rate;
  if (rate === null || rate === undefined) return "neutral";
  return rate === 100 ? "success" : "warning";
});

watch([chooserOpen, () => props.subjectId], ([open, subject], previous, onCleanup) => {
  const initialSubject = previous?.[1];
  if (!open || (initialSubject && subject !== initialSubject)) {
    chooserOpen.value = false;
    return;
  }
  request = new AbortController();
  const current = request;
  onCleanup(() => current.abort());
  report.value = undefined;
  runSummary.value = undefined;
  running.value = false;
  void reloadCheck(current.signal);
});

async function openService(service: McpServiceVO) {
  const failure = await router.push({
    path: `/mcp-services/${encodeURIComponent(service.id)}`,
    query: { publish: "1" },
  });
  if (!failure) chooserOpen.value = false;
}

async function reloadCheck(signal: AbortSignal) {
  checking.value = true;
  error.value = undefined;
  try {
    const result = await getSubjectPublishCheck(props.subjectId, signal);
    if (!signal.aborted) report.value = result;
  } catch {
    if (!signal.aborted) {
      report.value = undefined;
      error.value = "check";
    }
  } finally {
    if (!signal.aborted) checking.value = false;
  }
}

async function runRegression() {
  const signal = request?.signal;
  if (!signal || signal.aborted) return;
  running.value = true;
  error.value = undefined;
  try {
    const summary = await runSubjectValidations(props.subjectId, signal);
    if (signal.aborted) return;
    runSummary.value = summary;
    emit("regression", summary);
    await reloadCheck(signal);
  } catch {
    if (!signal.aborted) error.value = "run";
  } finally {
    if (!signal.aborted) running.value = false;
  }
}
</script>

<template>
  <section class="workbench-status" :aria-label="t('subjectWorkbench.publishState')">
    <div class="status-info" aria-live="polite">
      <StatusBadge v-if="publishing" :tone="publishing.changes ? 'warning' : 'neutral'">
        {{ t("subjectWorkbench.changes", { count: publishing.changes }) }}
      </StatusBadge>
      <span v-else>
        {{ t(loading ? "subjectWorkbench.loading" : "subjectWorkbench.changesUnavailable") }}
      </span>
      <template v-if="validation">
        <StatusBadge :tone="validationTone">
          {{
            validation.rate === null
              ? t("subjectWorkbench.noResults")
              : t("subjectWorkbench.validationRate", validation)
          }}
        </StatusBadge>
        <StatusBadge v-if="validation.pending">
          {{ t("subjectWorkbench.pending", { count: validation.pending }) }}
        </StatusBadge>
      </template>
      <span v-else-if="!loading">{{ t("subjectWorkbench.validationUnavailable") }}</span>
      <span v-if="!loading && publishing && !publishing.services.length && publishing.changes">
        {{ t("subjectWorkbench.noPublishableService") }}
      </span>
    </div>
    <div class="status-actions">
      <span v-if="updatedAt !== undefined" class="status-updated" :title="updatedText">
        {{ updatedText }}
      </span>
      <el-button
        :icon="RefreshCw"
        :aria-label="t('common.refresh')"
        :title="t(incomplete ? 'subjectWorkbench.incomplete' : 'common.refresh')"
        :loading="loading"
        @click="emit('refresh')"
      />
      <el-button type="primary" :icon="Rocket" @click="chooserOpen = true">
        {{ t("subjectWorkbench.precheck") }}
      </el-button>
    </div>
  </section>

  <DialogRoot v-model:open="chooserOpen">
    <DialogPortal>
      <DialogOverlay class="service-chooser-overlay" />
      <DialogContent class="service-chooser">
        <DialogTitle class="font-semibold">{{ t("subjectWorkbench.precheck") }}</DialogTitle>
        <DialogDescription class="text-[var(--ep-text-color-secondary)]">
          {{ t("subjectWorkbench.precheckDescription") }}
        </DialogDescription>
        <p v-if="checking" role="status">{{ t("subjectWorkbench.checking") }}</p>
        <p v-if="error" role="alert" class="text-[var(--ep-color-danger)]">
          {{ t(error === "run" ? "subjectWorkbench.runFailed" : "subjectWorkbench.checkFailed") }}
        </p>
        <template v-if="report && !checking">
          <PageSection
            v-if="report.blockers.length"
            :level="3"
            :title="t('subjectWorkbench.blockers')"
            aria-live="polite"
          >
            <template #actions>
              <StatusBadge tone="danger">{{ report.blockers.length }}</StatusBadge>
            </template>
            <ul class="list-disc ps-5 break-words">
              <li v-for="(item, index) in report.blockers" :key="index">{{ item.message }}</li>
            </ul>
          </PageSection>
          <p v-else role="status">{{ t("subjectWorkbench.noBlockers") }}</p>
          <PageSection
            v-if="report.warnings.length"
            :level="3"
            :title="t('subjectWorkbench.warnings')"
          >
            <template #actions>
              <StatusBadge tone="warning">{{ report.warnings.length }}</StatusBadge>
            </template>
            <ul class="list-disc ps-5 break-words">
              <li v-for="(item, index) in report.warnings" :key="index">{{ item.message }}</li>
            </ul>
          </PageSection>
          <template v-if="!report.blockers.length && !running">
            <PageSection
              v-if="publishing?.services.length"
              :level="3"
              :title="t('subjectWorkbench.chooseService')"
            >
              <ul class="space-y-2">
                <li v-for="service in publishing.services" :key="service.id">
                  <el-button class="max-w-full" @click="openService(service)">
                    <span class="truncate leading-5" :title="service.name">{{ service.name }}</span>
                  </el-button>
                </li>
              </ul>
            </PageSection>
            <p v-else>{{ t("subjectWorkbench.noPublishableService") }}</p>
          </template>
        </template>
        <section v-if="runSummary" aria-live="polite">
          <p>{{ t("subjectWorkbench.regressionSummary", { ...runSummary }) }}</p>
          <ul v-if="runSummary.failures.length" class="list-disc ps-5 break-words">
            <li v-for="failure in runSummary.failures" :key="failure.case_id">
              {{ failure.case_name
              }}<template v-if="failure.message">: {{ failure.message }}</template>
            </li>
          </ul>
        </section>
        <div class="flex flex-wrap justify-end gap-2">
          <el-button :loading="running" :disabled="checking" @click="runRegression">{{
            t("subjectWorkbench.runRegression")
          }}</el-button>
          <DialogClose as-child>
            <el-button>{{ t("common.cancel") }}</el-button>
          </DialogClose>
        </div>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>

<style scoped>
.workbench-status {
  position: sticky;
  z-index: 3;
  top: 0;
  display: flex;
  min-height: 40px;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 12px;
  border-block: 1px solid var(--stroke-default);
  background: var(--surface-canvas);
}

.status-info,
.status-actions {
  display: flex;
  align-items: center;
}

.status-info {
  min-width: 0;
  flex-wrap: wrap;
  gap: 2px 12px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.status-actions {
  min-width: 0;
  gap: 8px;
}

.status-actions :deep(.ep-button) {
  flex-shrink: 0;
}

.status-actions :deep(.ep-button + .ep-button) {
  margin-inline-start: 0;
}

.status-updated {
  min-width: 0;
  overflow: hidden;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.service-chooser-overlay {
  position: fixed;
  z-index: 50;
  inset: 0;
  background: var(--ep-overlay-color-lighter);
}

.service-chooser {
  position: fixed;
  z-index: 51;
  top: 50%;
  left: 50%;
  display: grid;
  width: min(440px, calc(100vw - 24px));
  max-height: 80dvh;
  gap: 12px;
  overflow: auto;
  padding: 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--ep-bg-color);
  box-shadow: var(--shadow-overlay);
  translate: -50% -50%;
}

@media (width < 768px) {
  .workbench-status {
    flex-wrap: wrap;
    padding-block: 6px;
  }

  .status-actions {
    margin-inline-start: auto;
  }
}
</style>
