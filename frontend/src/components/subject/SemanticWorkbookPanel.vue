<script lang="ts">
import {
  getCurrentScope,
  inject,
  onScopeDispose,
  shallowRef,
  toValue,
  watch,
  type InjectionKey,
  type MaybeRefOrGetter,
} from "vue";
import {
  buildMetricDraftPrompt,
  countWorkbookRows,
  isStaleWorkbookPreview,
  validateWorkbookFile,
  workbookFilename,
  type SemanticWorkbookApplyResult,
  type SemanticWorkbookNewMetricRequest,
  type SemanticWorkbookPreview,
  type WorkbookFileError,
} from "~/api/semantic-workbook";
import type { ConfirmOptions } from "~/composables/confirm";
import type { AssistantDockLaunchPayload } from "~/composables/useAssistantDock";

export interface CreateWorkbookPanelOptions {
  subjectId: MaybeRefOrGetter<string>;
  preview: (
    subjectId: string,
    file: File,
    signal?: AbortSignal,
  ) => Promise<SemanticWorkbookPreview>;
  apply: (
    subjectId: string,
    file: File,
    previewToken: string,
    signal?: AbortSignal,
  ) => Promise<SemanticWorkbookApplyResult>;
  exportWorkbook: (subjectId: string, signal?: AbortSignal) => Promise<Blob>;
  download: (blob: Blob, filename: string) => void;
  confirm: (options: ConfirmOptions) => Promise<boolean>;
  notifyError: (error: unknown, fallback: string) => void;
  translate: (key: string, params?: Record<string, unknown>) => string;
  onApplied?: (result: SemanticWorkbookApplyResult) => void;
}

/**
 * Owns the workbook panel state: the selected file, its preview, the confirmed import and
 * the export. Changing the file or subject discards the preview and ignores late responses.
 */
export function createWorkbookPanel(options: CreateWorkbookPanelOptions) {
  const file = shallowRef<File>();
  const fileError = shallowRef<WorkbookFileError | null>(null);
  const preview = shallowRef<SemanticWorkbookPreview>();
  const result = shallowRef<SemanticWorkbookApplyResult>();
  const previewing = shallowRef(false);
  const applying = shallowRef(false);
  const exporting = shallowRef(false);
  const stale = shallowRef(false);

  let previewAbort: AbortController | undefined;
  let applyAbort: AbortController | undefined;
  let exportAbort: AbortController | undefined;
  let exportEpoch = 0;

  function cancelPreview() {
    previewAbort?.abort();
    previewAbort = undefined;
    previewing.value = false;
  }

  function cancelApply() {
    applyAbort?.abort();
    applyAbort = undefined;
    applying.value = false;
  }

  function discardPreview() {
    preview.value = undefined;
    stale.value = false;
    cancelPreview();
    cancelApply();
  }

  function selectFile(next: File | null | undefined) {
    discardPreview();
    result.value = undefined;
    fileError.value = null;
    file.value = undefined;
    if (!next) return;
    const error = validateWorkbookFile(next);
    if (error) {
      fileError.value = error;
      return;
    }
    file.value = next;
  }

  function clearFile() {
    selectFile(null);
  }

  function resetForSubject() {
    exportEpoch += 1;
    exportAbort?.abort();
    exportAbort = undefined;
    exporting.value = false;
    file.value = undefined;
    fileError.value = null;
    result.value = undefined;
    discardPreview();
  }

  async function runPreview() {
    const currentFile = file.value;
    if (!currentFile || previewing.value || applying.value) return;
    const subject = toValue(options.subjectId);
    const controller = new AbortController();
    cancelPreview();
    previewAbort = controller;
    previewing.value = true;
    try {
      const plan = await options.preview(subject, currentFile, controller.signal);
      if (
        previewAbort !== controller ||
        file.value !== currentFile ||
        toValue(options.subjectId) !== subject
      ) {
        return;
      }
      preview.value = plan;
      result.value = undefined;
      stale.value = false;
    } catch (error) {
      if (
        previewAbort !== controller ||
        file.value !== currentFile ||
        toValue(options.subjectId) !== subject
      ) {
        return;
      }
      if (isStaleWorkbookPreview(error)) {
        preview.value = undefined;
        stale.value = true;
      } else {
        options.notifyError(error, options.translate("semanticWorkbook.preview.failed"));
      }
    } finally {
      if (previewAbort === controller) {
        previewAbort = undefined;
        previewing.value = false;
      }
    }
  }

  async function applyPreview() {
    const plan = preview.value;
    const currentFile = file.value;
    const subject = toValue(options.subjectId);
    if (!plan || !currentFile || previewing.value || applying.value || stale.value) return;
    const counts = countWorkbookRows(plan.rows);
    if (counts.writable === 0) return;
    const confirmed = await options.confirm({
      title: options.translate("semanticWorkbook.confirm.title"),
      description: options.translate("semanticWorkbook.confirm.description", {
        created: counts.created,
        updated: counts.updated,
        skipped: counts.skipped,
        conflicts: counts.conflicts,
      }),
      confirmText: options.translate("semanticWorkbook.confirm.confirm"),
      cancelText: options.translate("common.cancel"),
    });
    if (!confirmed) return;
    if (
      preview.value !== plan ||
      file.value !== currentFile ||
      toValue(options.subjectId) !== subject ||
      stale.value ||
      previewing.value ||
      applying.value
    ) {
      return;
    }
    const controller = new AbortController();
    applyAbort = controller;
    applying.value = true;
    try {
      const applied = await options.apply(
        subject,
        currentFile,
        plan.preview_token,
        controller.signal,
      );
      if (
        applyAbort !== controller ||
        file.value !== currentFile ||
        toValue(options.subjectId) !== subject
      ) {
        return;
      }
      result.value = applied;
      preview.value = undefined;
      stale.value = false;
      options.onApplied?.(applied);
    } catch (error) {
      if (
        applyAbort !== controller ||
        file.value !== currentFile ||
        toValue(options.subjectId) !== subject
      ) {
        return;
      }
      if (isStaleWorkbookPreview(error)) {
        preview.value = undefined;
        stale.value = true;
      } else {
        options.notifyError(error, options.translate("semanticWorkbook.apply.failed"));
      }
    } finally {
      if (applyAbort === controller) {
        applyAbort = undefined;
        applying.value = false;
      }
    }
  }

  async function exportWorkbook() {
    if (exporting.value) return;
    const subject = toValue(options.subjectId);
    const epoch = exportEpoch;
    const controller = new AbortController();
    exportAbort = controller;
    exporting.value = true;
    try {
      const blob = await options.exportWorkbook(subject, controller.signal);
      if (
        exportAbort !== controller ||
        epoch !== exportEpoch ||
        toValue(options.subjectId) !== subject
      ) {
        return;
      }
      options.download(blob, workbookFilename(subject));
    } catch (error) {
      if (exportAbort !== controller || epoch !== exportEpoch) return;
      options.notifyError(error, options.translate("semanticWorkbook.export.failed"));
    } finally {
      if (exportAbort === controller) {
        exportAbort = undefined;
        exporting.value = false;
      }
    }
  }

  watch(
    () => toValue(options.subjectId),
    (value, previous) => {
      if (value !== previous) resetForSubject();
    },
  );

  if (getCurrentScope()) {
    onScopeDispose(() => {
      previewAbort?.abort();
      applyAbort?.abort();
      exportAbort?.abort();
    });
  }

  return {
    file,
    fileError,
    preview,
    result,
    previewing,
    applying,
    exporting,
    stale,
    selectFile,
    clearFile,
    runPreview,
    applyPreview,
    exportWorkbook,
  };
}

export type WorkbookPanelController = ReturnType<typeof createWorkbookPanel>;

/** Lets a host provide an existing controller, for example to restore a pending preview. */
export const workbookPanelControllerKey: InjectionKey<WorkbookPanelController> =
  Symbol("semanticWorkbookPanel");

/** Builds the assistant handoff for one new metric request; the user sends it explicitly. */
export function metricDraftLaunch(
  subjectId: string,
  request: SemanticWorkbookNewMetricRequest,
): AssistantDockLaunchPayload {
  return { prompt: buildMetricDraftPrompt(subjectId, request), startNew: true };
}
</script>

<script setup lang="ts">
import { computed, useTemplateRef } from "vue";
import { useEventBus, useMediaQuery } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { Check, CircleAlert, Download, LoaderCircle, Sparkles, Upload } from "@lucide/vue";
import { notifyError } from "~/api/http";
import {
  WORKBOOK_ACTIONS,
  actionLabel,
  applySemanticWorkbook,
  exportSemanticWorkbook,
  fieldLabel,
  formatWorkbookFileSize,
  hasIndexSyncWarning,
  previewSemanticWorkbook,
  previewRowNumber,
  reasonLabel,
  sheetLabel,
  summarizeWorkbookRows,
  summaryActionCount,
  workbookActionTone,
  type SemanticWorkbookPreviewRow,
} from "~/api/semantic-workbook";
import FormActionBar from "~/components/common/FormActionBar.vue";
import PageSection from "~/components/common/PageSection.vue";
import StatusBadge from "~/components/common/StatusBadge.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import { Button } from "~/components/ui/button";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { confirm } from "~/composables/confirm";
import { assistantDockLaunch } from "~/composables/useAssistantDock";
import { downloadBlob } from "~/utils/download";

const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ applied: [result: SemanticWorkbookApplyResult] }>();

const { t, locale } = useI18n();
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);
const fileInput = useTemplateRef<HTMLInputElement>("fileInput");
const dockLaunches = useEventBus<AssistantDockLaunchPayload>(assistantDockLaunch);

const injectedController = inject(workbookPanelControllerKey, null);
const panel =
  injectedController ??
  createWorkbookPanel({
    subjectId: () => props.subjectId,
    preview: previewSemanticWorkbook,
    apply: applySemanticWorkbook,
    exportWorkbook: exportSemanticWorkbook,
    download: downloadBlob,
    confirm,
    notifyError,
    translate,
    onApplied: (applied) => emit("applied", applied),
  });
const {
  file,
  fileError,
  preview,
  result,
  previewing,
  applying,
  exporting,
  stale,
  selectFile,
  clearFile,
  runPreview,
  applyPreview,
  exportWorkbook,
} = panel;

type WorkbookStepId = "export" | "preview" | "apply";
type WorkbookStepState = "done" | "active" | "upcoming";

interface WorkbookStep {
  id: WorkbookStepId;
  index: number;
  title: string;
  description: string;
  state: WorkbookStepState;
}

const busy = computed(() => previewing.value || applying.value);
const steps = computed<WorkbookStep[]>(() => {
  const hasFile = Boolean(file.value);
  const hasPreview = Boolean(preview.value);
  const hasResult = Boolean(result.value);
  const exportState: WorkbookStepState = hasFile || hasPreview || hasResult ? "done" : "active";
  const previewState: WorkbookStepState = hasResult
    ? "done"
    : hasFile || hasPreview || stale.value
      ? "active"
      : "upcoming";
  const applyState: WorkbookStepState = hasResult
    ? "done"
    : hasPreview && !stale.value
      ? "active"
      : "upcoming";
  return [
    {
      id: "export",
      index: 1,
      title: t("semanticWorkbook.steps.exportTitle"),
      description: t("semanticWorkbook.steps.exportDesc"),
      state: exportState,
    },
    {
      id: "preview",
      index: 2,
      title: t("semanticWorkbook.steps.previewTitle"),
      description: t("semanticWorkbook.steps.previewDesc"),
      state: previewState,
    },
    {
      id: "apply",
      index: 3,
      title: t("semanticWorkbook.steps.applyTitle"),
      description: t("semanticWorkbook.steps.applyDesc"),
      state: applyState,
    },
  ];
});
const summary = computed(() => summarizeWorkbookRows(preview.value?.rows ?? []));
const counts = computed(() => countWorkbookRows(preview.value?.rows ?? []));
const compact = useMediaQuery("(max-width: 639px)");
const summaryActions = computed(() =>
  compact.value ? WORKBOOK_ACTIONS.filter((action) => action !== "UNCHANGED") : WORKBOOK_ACTIONS,
);
const canApply = computed(
  () => Boolean(preview.value) && !busy.value && !stale.value && counts.value.writable > 0,
);
const resultIndexWarning = computed(() =>
  hasIndexSyncWarning(result.value?.index_sync_warning ?? null),
);
const formatCount = (value: number) => value.toLocaleString(locale.value);
const summaryLabel = computed(() =>
  t("semanticWorkbook.preview.summaryLine", {
    total: counts.value.total,
    writable: counts.value.writable,
    created: counts.value.created,
    updated: counts.value.updated,
    skipped: counts.value.skipped,
    conflicts: counts.value.conflicts,
  }),
);

function pickFile(event: Event) {
  const target = event.target as HTMLInputElement;
  const selected = target.files?.[0];
  target.value = "";
  selectFile(selected);
}

function draftMetric(request: SemanticWorkbookNewMetricRequest) {
  dockLaunches.emit(metricDraftLaunch(props.subjectId, request));
}

function hasText(value: string | null | undefined): boolean {
  return typeof value === "string" && value.trim().length > 0;
}

function displayValue(value: string | null | undefined): string {
  return hasText(value) ? String(value) : t("semanticWorkbook.preview.emptyValue");
}

function rowKey(row: SemanticWorkbookPreviewRow, index: number) {
  return `${row.sheet}-${row.row_number}-${index}`;
}
</script>

<template>
  <WorkSurface
    fill-available
    :title="t('semanticWorkbook.title')"
    :description="t('semanticWorkbook.description')"
  >
    <template #actions>
      <Button
        type="button"
        variant="outline"
        :disabled="exporting || busy"
        :aria-busy="exporting || undefined"
        @click="exportWorkbook"
      >
        <LoaderCircle
          v-if="exporting"
          :size="16"
          :stroke-width="1.75"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        <Download v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
        {{ exporting ? t("semanticWorkbook.export.running") : t("semanticWorkbook.export.action") }}
      </Button>
    </template>

    <ol class="workbook-steps" :aria-label="t('semanticWorkbook.steps.label')">
      <li
        v-for="step in steps"
        :key="step.id"
        class="workbook-step"
        :class="`is-${step.state}`"
        :aria-current="step.state === 'active' ? 'step' : undefined"
      >
        <span class="workbook-step-index" aria-hidden="true">
          <Check v-if="step.state === 'done'" :size="14" :stroke-width="1.75" />
          <template v-else>{{ step.index }}</template>
        </span>
        <div class="workbook-step-copy">
          <span class="workbook-step-title">{{ step.title }}</span>
          <span class="workbook-step-desc">{{ step.description }}</span>
        </div>
      </li>
    </ol>

    <PageSection
      :level="3"
      :title="t('semanticWorkbook.import.title')"
      :description="t('semanticWorkbook.import.description')"
    >
      <div class="workbook-section-body">
        <div class="workbook-file-row" :class="{ 'has-file': Boolean(file) }">
          <input
            ref="fileInput"
            type="file"
            accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            class="sr-only"
            tabindex="-1"
            aria-hidden="true"
            @change="pickFile"
          />
          <Button
            type="button"
            variant="outline"
            :disabled="busy || exporting"
            @click="fileInput?.click()"
          >
            <Upload :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ file ? t("semanticWorkbook.import.replace") : t("semanticWorkbook.import.choose") }}
          </Button>
          <span v-if="file" class="workbook-file-name" :title="file.name">{{ file.name }}</span>
          <span v-else class="workbook-file-empty">{{ t("semanticWorkbook.import.noFile") }}</span>
          <span v-if="file" class="workbook-file-size">{{
            formatWorkbookFileSize(file.size)
          }}</span>
          <Button v-if="file" type="button" variant="link" :disabled="busy" @click="clearFile">
            {{ t("common.remove") }}
          </Button>
        </div>
        <p v-if="fileError" role="alert" class="workbook-error">
          <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
          <span>{{ t(`semanticWorkbook.import.errors.${fileError}`) }}</span>
        </p>
        <p v-else-if="!file" class="workbook-hint">
          {{ t("semanticWorkbook.import.sizeHint") }}
        </p>
        <FormActionBar v-if="!preview && !stale">
          <Button
            type="button"
            :disabled="!file || busy"
            :aria-busy="previewing || undefined"
            @click="runPreview"
          >
            <LoaderCircle
              v-if="previewing"
              :size="16"
              :stroke-width="1.75"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("semanticWorkbook.preview.action") }}
          </Button>
          <span v-if="previewing" role="status" class="workbook-progress">
            {{ t("semanticWorkbook.preview.running") }}
          </span>
        </FormActionBar>
      </div>
    </PageSection>

    <div v-if="stale" role="alert" class="workbook-notice">
      <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
      <span class="min-w-0 flex-1">{{ t("semanticWorkbook.preview.stale") }}</span>
      <Button
        type="button"
        :disabled="busy || !file"
        :aria-busy="previewing || undefined"
        @click="runPreview"
      >
        <LoaderCircle
          v-if="previewing"
          :size="16"
          :stroke-width="1.75"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t("semanticWorkbook.preview.again") }}
      </Button>
    </div>

    <PageSection
      v-if="preview"
      :level="3"
      :title="t('semanticWorkbook.preview.title')"
      :description="t('semanticWorkbook.preview.description')"
    >
      <div class="workbook-section-body">
        <div class="workbook-outcome-bar" role="group" :aria-label="summaryLabel">
          <div class="workbook-outcome is-writable" :class="{ 'has-count': counts.writable > 0 }">
            <span class="workbook-outcome-label">{{ t("semanticWorkbook.preview.writable") }}</span>
            <strong class="workbook-outcome-value">{{ formatCount(counts.writable) }}</strong>
            <span class="workbook-outcome-meta">
              {{
                t("semanticWorkbook.preview.writableMeta", {
                  created: formatCount(counts.created),
                  updated: formatCount(counts.updated),
                })
              }}
            </span>
          </div>
          <div class="workbook-outcome is-conflict" :class="{ 'has-count': counts.conflicts > 0 }">
            <span class="workbook-outcome-label">{{
              t("semanticWorkbook.preview.conflicts")
            }}</span>
            <strong class="workbook-outcome-value">{{ formatCount(counts.conflicts) }}</strong>
            <span class="workbook-outcome-meta">{{
              t("semanticWorkbook.preview.notWritten")
            }}</span>
          </div>
          <div class="workbook-outcome is-skipped" :class="{ 'has-count': counts.skipped > 0 }">
            <span class="workbook-outcome-label">{{ t("semanticWorkbook.preview.skipped") }}</span>
            <strong class="workbook-outcome-value">{{ formatCount(counts.skipped) }}</strong>
            <span class="workbook-outcome-meta">{{
              t("semanticWorkbook.preview.notWritten")
            }}</span>
          </div>
          <div class="workbook-outcome is-unchanged">
            <span class="workbook-outcome-label">{{
              t("semanticWorkbook.preview.unchanged")
            }}</span>
            <strong class="workbook-outcome-value">{{ formatCount(counts.unchanged) }}</strong>
            <span class="workbook-outcome-meta">{{
              t("semanticWorkbook.preview.matchesCurrent")
            }}</span>
          </div>
        </div>

        <p class="workbook-note">{{ t("semanticWorkbook.preview.sharedImpact") }}</p>

        <div v-if="preview.warnings.length" class="workbook-warnings" role="status">
          <div class="workbook-warnings-head">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            <h4 class="workbook-subtitle">{{ t("semanticWorkbook.preview.warningsTitle") }}</h4>
          </div>
          <ul class="workbook-warning-list">
            <li v-for="(warning, index) in preview.warnings" :key="index">{{ warning }}</li>
          </ul>
        </div>

        <p v-if="counts.writable === 0" role="status" class="workbook-no-writable">
          {{ t("semanticWorkbook.preview.nothingToApply") }}
        </p>
        <FormActionBar>
          <Button
            type="button"
            variant="outline"
            :disabled="busy"
            :aria-busy="previewing || undefined"
            @click="runPreview"
          >
            <LoaderCircle
              v-if="previewing"
              :size="16"
              :stroke-width="1.75"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("semanticWorkbook.preview.again") }}
          </Button>
          <Button
            type="button"
            :disabled="!canApply"
            :aria-busy="applying || undefined"
            @click="applyPreview"
          >
            <LoaderCircle
              v-if="applying"
              :size="16"
              :stroke-width="1.75"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("semanticWorkbook.apply.action") }}
          </Button>
          <span v-if="applying" role="status" class="workbook-progress">
            {{ t("semanticWorkbook.apply.running") }}
          </span>
        </FormActionBar>

        <Empty v-if="!preview.rows.length" class="p-6">
          <EmptyHeader>
            <EmptyDescription>{{ t("semanticWorkbook.preview.empty") }}</EmptyDescription>
          </EmptyHeader>
        </Empty>
        <template v-else>
          <div class="workbook-subsection">
            <h4 class="workbook-subtitle">{{ t("semanticWorkbook.preview.summaryTitle") }}</h4>
            <div class="workbook-table-scroll">
              <table class="summary-table workbook-summary">
                <caption class="sr-only">
                  {{
                    t("semanticWorkbook.preview.summaryCaption")
                  }}
                </caption>
                <colgroup>
                  <col />
                  <col
                    v-for="action in summaryActions"
                    :key="action"
                    class="workbook-summary-num"
                  />
                </colgroup>
                <thead>
                  <tr>
                    <th scope="col">{{ t("semanticWorkbook.columns.sheet") }}</th>
                    <th v-for="action in summaryActions" :key="action" scope="col" class="is-num">
                      {{ actionLabel(action, t) }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in summary" :key="row.sheet">
                    <th scope="row">{{ sheetLabel(row.sheet, t) }}</th>
                    <td
                      v-for="action in summaryActions"
                      :key="action"
                      class="is-num"
                      :class="{
                        'is-muted': summaryActionCount(row, action) === 0,
                      }"
                    >
                      {{ formatCount(summaryActionCount(row, action)) }}
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>

          <div class="workbook-subsection">
            <h4 class="workbook-subtitle">{{ t("semanticWorkbook.preview.detailsTitle") }}</h4>
            <div class="workbook-table-scroll workbook-table-scroll--details">
              <table class="workbook-details">
                <caption class="sr-only">
                  {{
                    t("semanticWorkbook.preview.detailsCaption")
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col">{{ t("semanticWorkbook.columns.sheet") }}</th>
                    <th scope="col" class="is-num">{{ t("semanticWorkbook.columns.row") }}</th>
                    <th scope="col">{{ t("semanticWorkbook.columns.object") }}</th>
                    <th scope="col">{{ t("semanticWorkbook.columns.action") }}</th>
                    <th scope="col">{{ t("semanticWorkbook.columns.field") }}</th>
                    <th scope="col">{{ t("semanticWorkbook.columns.change") }}</th>
                    <th scope="col">{{ t("semanticWorkbook.columns.reason") }}</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(row, index) in preview.rows" :key="rowKey(row, index)">
                    <td :data-label="t('semanticWorkbook.columns.sheet')">
                      {{ sheetLabel(row.sheet, t) }}
                    </td>
                    <td class="is-num tabular-nums" :data-label="t('semanticWorkbook.columns.row')">
                      {{ previewRowNumber(row) }}
                    </td>
                    <td
                      class="workbook-cell-object"
                      :data-label="t('semanticWorkbook.columns.object')"
                    >
                      <span class="workbook-object">{{ row.object_name }}</span>
                    </td>
                    <td
                      class="workbook-cell-action"
                      :data-label="t('semanticWorkbook.columns.action')"
                    >
                      <StatusBadge :tone="workbookActionTone(row.action)">{{
                        actionLabel(row.action, t)
                      }}</StatusBadge>
                    </td>
                    <td
                      class="workbook-cell-field"
                      :data-label="t('semanticWorkbook.columns.field')"
                    >
                      {{ fieldLabel(row.field, t) || "—" }}
                    </td>
                    <td
                      class="workbook-cell-change"
                      :data-label="t('semanticWorkbook.columns.change')"
                    >
                      <div class="workbook-change-value">
                        <template v-if="hasText(row.old_value) || hasText(row.new_value)">
                          <template v-if="hasText(row.old_value)">
                            <span class="workbook-old-value">{{ row.old_value }}</span>
                            <span aria-hidden="true"> → </span>
                          </template>
                          <span>{{ displayValue(row.new_value) }}</span>
                        </template>
                        <template v-else-if="row.action === 'CREATE'">
                          {{ t("semanticWorkbook.preview.created") }}
                        </template>
                        <template v-else-if="row.action === 'UNCHANGED'">
                          {{ t("semanticWorkbook.preview.noChange") }}
                        </template>
                        <template v-else>—</template>
                      </div>
                    </td>
                    <td
                      class="workbook-cell-reason"
                      :data-label="t('semanticWorkbook.columns.reason')"
                    >
                      {{ reasonLabel(row.reason, t) || "—" }}
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>
        </template>

        <div v-if="preview.new_metric_requests.length" class="workbook-subsection">
          <h4 class="workbook-subtitle">{{ t("semanticWorkbook.metricRequests.title") }}</h4>
          <p class="workbook-note">{{ t("semanticWorkbook.metricRequests.description") }}</p>
          <ul class="workbook-metric-list">
            <li
              v-for="request in preview.new_metric_requests"
              :key="request.code"
              class="workbook-metric-item"
            >
              <div class="workbook-metric-copy">
                <div class="workbook-metric-head">
                  <span class="workbook-metric-code">{{ request.code }}</span>
                  <span class="workbook-metric-name">{{ request.name }}</span>
                </div>
                <p v-if="hasText(request.description)" class="workbook-metric-desc">
                  {{ request.description }}
                </p>
              </div>
              <Button
                type="button"
                variant="outline"
                size="sm"
                :disabled="applying"
                @click="draftMetric(request)"
              >
                <Sparkles :size="14" :stroke-width="1.75" aria-hidden="true" />
                {{ t("semanticWorkbook.metricRequests.draft") }}
              </Button>
            </li>
          </ul>
        </div>
      </div>
    </PageSection>

    <PageSection v-if="result" :level="3" :title="t('semanticWorkbook.result.title')">
      <template #actions>
        <StatusBadge :tone="resultIndexWarning ? 'warning' : 'success'" dot>
          {{
            resultIndexWarning
              ? t("semanticWorkbook.result.indexPending")
              : t("semanticWorkbook.result.done")
          }}
        </StatusBadge>
      </template>
      <div class="workbook-section-body">
        <p class="workbook-result-summary">
          {{
            t("semanticWorkbook.result.summary", {
              created: result.created,
              updated: result.updated,
              skipped: result.skipped,
            })
          }}
        </p>
        <p v-if="resultIndexWarning" role="status" class="workbook-warning-line">
          <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
          <span>{{ t("semanticWorkbook.result.indexPendingGuidance") }}</span>
        </p>
        <p class="workbook-note">
          {{
            t(
              resultIndexWarning
                ? "semanticWorkbook.result.warningNextHint"
                : "semanticWorkbook.result.nextHint",
            )
          }}
        </p>
      </div>
    </PageSection>
  </WorkSurface>
</template>

<style scoped>
.workbook-steps {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.workbook-step {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.workbook-step.is-active {
  border-color: var(--selection-border);
  background: var(--surface-default);
}

.workbook-step.is-done,
.workbook-step.is-upcoming {
  border-color: var(--stroke-default);
  background: var(--surface-subtle);
}

.workbook-step-index {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  margin-top: 1px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1;
}

.workbook-step.is-active .workbook-step-index {
  background: var(--brand-primary);
  color: var(--brand-on-primary);
}

.workbook-step.is-done .workbook-step-index {
  background: var(--brand-soft);
  color: var(--brand-link);
}

.workbook-step.is-upcoming .workbook-step-index {
  border: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
}

.workbook-step-copy {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.workbook-step-title {
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 1.4;
}

.workbook-step.is-upcoming .workbook-step-title {
  color: var(--ink-secondary);
}

.workbook-step-desc {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workbook-section-body {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 12px;
}

.workbook-section-body > :deep(.form-action-bar) {
  margin-top: 0;
}

.workbook-outcome-bar {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.workbook-outcome {
  display: grid;
  min-width: 0;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.workbook-outcome.is-writable.has-count {
  border-color: var(--selection-border);
  background: var(--surface-default);
}

.workbook-outcome.is-conflict.has-count {
  border-color: color-mix(in srgb, var(--status-danger) 35%, var(--stroke-default));
  background: var(--surface-default);
}

.workbook-outcome.is-skipped.has-count {
  border-color: color-mix(in srgb, var(--status-warning) 35%, var(--stroke-default));
  background: var(--surface-default);
}

.workbook-outcome-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  line-height: 1.4;
}

.workbook-outcome-value {
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.25;
}

.workbook-outcome.is-writable.has-count .workbook-outcome-value {
  color: var(--brand-primary);
}

.workbook-outcome.is-conflict.has-count .workbook-outcome-value {
  color: var(--status-danger);
}

.workbook-outcome.is-skipped.has-count .workbook-outcome-value {
  color: var(--status-warning);
}

.workbook-outcome-meta {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.4;
}

.workbook-no-writable {
  margin: 0;
  padding: 8px 10px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.workbook-file-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px dashed var(--stroke-strong);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.workbook-file-row.has-file {
  border-style: solid;
  border-color: var(--selection-border);
  background: var(--surface-default);
}

.workbook-file-name {
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workbook-file-empty,
.workbook-file-size,
.workbook-hint,
.workbook-note,
.workbook-progress {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.workbook-hint,
.workbook-note {
  margin: 0;
}

.workbook-error,
.workbook-warning-line {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0;
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.workbook-error {
  color: var(--status-danger);
}

.workbook-warning-line {
  color: var(--status-warning);
}

.workbook-error > :deep(svg),
.workbook-warning-line > :deep(svg) {
  flex: none;
  margin-top: 1px;
}

.workbook-notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.5;
}

.workbook-notice > :deep(svg) {
  flex: none;
  color: var(--status-warning);
}

.workbook-warnings {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.workbook-warnings-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.workbook-warnings-head > :deep(svg) {
  flex: none;
  color: var(--status-warning);
}

.workbook-warning-list {
  display: grid;
  gap: 4px;
  margin: 0;
  padding-inline-start: 18px;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.5;
}

.workbook-subsection {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 8px;
}

.workbook-subtitle {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 1.4;
}

.workbook-table-scroll {
  min-width: 0;
  overflow-x: auto;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}

.workbook-summary {
  min-width: 28rem;
}

.workbook-summary-num {
  width: 3.75rem;
}

.workbook-summary thead th {
  padding: 10px 16px;
  background: var(--surface-subtle);
  border-bottom: 1px solid var(--stroke-default);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.workbook-summary tbody th {
  height: var(--list-row-height);
  padding: 0 16px;
  border-bottom: 1px solid var(--stroke-default);
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 400;
  text-align: start;
}

.workbook-summary tbody td {
  padding: 0 16px;
}

.workbook-summary :is(th, td):last-child {
  padding-inline-end: 16px;
}

.workbook-summary tbody tr:last-child th {
  border-bottom: 0;
}

.workbook-summary .is-muted {
  color: var(--ink-secondary);
}

.workbook-details {
  width: 100%;
  min-width: 58rem;
  border-collapse: collapse;
  font-size: var(--font-size-body);
}

.workbook-change-value {
  min-width: 0;
}

.workbook-details th {
  padding: 10px 12px;
  border-bottom: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  text-align: start;
  white-space: nowrap;
}

.workbook-details td {
  padding: 9px 12px;
  border-bottom: 1px solid var(--stroke-default);
  color: var(--ink-primary);
  line-height: 1.5;
  overflow-wrap: anywhere;
  vertical-align: top;
}

.workbook-details tbody tr:last-child td {
  border-bottom: 0;
}

.workbook-details :is(th, td):first-child {
  padding-inline-start: 14px;
}

.workbook-details :is(th, td):last-child {
  padding-inline-end: 14px;
}

.workbook-details .is-num {
  text-align: end;
}

.workbook-object {
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}

.workbook-old-value {
  color: var(--ink-secondary);
  text-decoration: line-through;
}

.workbook-metric-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.workbook-metric-item {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  transition: border-color var(--xiaoai-motion);
}

.workbook-metric-item:hover {
  border-color: var(--selection-border);
}

.workbook-metric-item > :deep(button) {
  flex: none;
  margin-inline-start: auto;
}

.workbook-metric-copy {
  display: flex;
  min-width: 0;
  flex: 1 1 16rem;
  flex-direction: column;
  gap: 2px;
}

.workbook-metric-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 8px;
}

.workbook-metric-code {
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}

.workbook-metric-name {
  color: var(--ink-heading);
  font-size: var(--font-size-body);
}

.workbook-metric-desc {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.workbook-result-summary {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.5;
}

@media (width >= 768px) {
  .workbook-details {
    table-layout: fixed;
  }

  .workbook-details :is(th, td):nth-child(1) {
    width: 4rem;
  }

  .workbook-details :is(th, td):nth-child(2) {
    width: 4.5rem;
  }

  .workbook-details :is(th, td):nth-child(3) {
    width: 15rem;
  }

  .workbook-details :is(th, td):nth-child(4) {
    width: 5rem;
  }

  .workbook-details :is(th, td):nth-child(5) {
    width: 5.5rem;
  }

  .workbook-details :is(th, td):nth-child(7) {
    width: 10.5rem;
  }
}

@media (width < 768px) {
  .workbook-steps {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }

  .workbook-step-desc {
    white-space: normal;
  }

  .workbook-table-scroll--details {
    overflow-x: visible;
  }

  .workbook-details {
    display: block;
    min-width: 0;
  }

  .workbook-details thead {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    margin: -1px;
    overflow: hidden;
    clip: rect(0, 0, 0, 0);
    white-space: nowrap;
    border: 0;
  }

  .workbook-details tbody {
    display: grid;
  }

  .workbook-details tbody tr {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px 12px;
    padding: 12px 14px;
    border-bottom: 1px solid var(--stroke-default);
  }

  .workbook-details tbody tr:last-child {
    border-bottom: 0;
  }

  .workbook-details td {
    display: grid;
    min-width: 0;
    gap: 2px;
    padding: 0;
    border: 0;
  }

  .workbook-details :is(th, td):first-child,
  .workbook-details :is(th, td):last-child {
    padding-inline: 0;
  }

  .workbook-details td::before {
    content: attr(data-label);
    color: var(--ink-secondary);
    font-size: var(--font-size-support);
    line-height: 1.4;
  }

  .workbook-details .is-num {
    text-align: start;
  }

  .workbook-details .workbook-cell-action :deep(.status-badge) {
    justify-self: start;
  }

  .workbook-details .workbook-cell-object,
  .workbook-details .workbook-cell-change,
  .workbook-details .workbook-cell-reason {
    grid-column: 1 / -1;
  }
}

@media (width < 640px) {
  .workbook-outcome-bar {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .workbook-summary {
    min-width: 0;
  }

  .workbook-summary-num {
    width: 3.5rem;
  }
}

@media (prefers-reduced-motion: reduce) {
  .workbook-step,
  .workbook-file-row,
  .workbook-metric-item {
    transition: none;
  }
}
</style>
