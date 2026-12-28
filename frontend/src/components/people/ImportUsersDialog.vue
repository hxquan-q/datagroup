<script setup lang="ts">
import { computed, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Check, CircleAlert, Download, LoaderCircle, Upload } from "@lucide/vue";
import { toast } from "vue-sonner";
import { notifyError } from "~/api/http";
import {
  downloadUserImportTemplate,
  importUsers,
  previewUserImport,
  type UserImportResult,
} from "~/api/people";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { downloadBlob } from "~/utils/download";
import { createDialogModel } from "./dialogModel";
import { createUserImportDialog } from "./useUserImport";

interface Props {
  modelValue: boolean;
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "imported", result: UserImportResult): void;
}>();

const { t } = useI18n();
const fileInput = useTemplateRef<HTMLInputElement>("fileInput");
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);

const {
  file,
  fileError,
  preview,
  previewErrors,
  rejectedMessage,
  previewing,
  importing,
  downloading,
  templateDownloaded,
  busy,
  canImport,
  downloadTemplate: runDownloadTemplate,
  selectFile,
  clearFile,
  runPreview,
  runImport: submitImport,
  reset,
} = createUserImportDialog({
  downloadTemplate: downloadUserImportTemplate,
  preview: previewUserImport,
  importFile: importUsers,
  download: downloadBlob,
  notifyError,
  translate,
  onImported: (result) => {
    toast.success(result.message || t("people.import.success", { count: result.created }));
    emit("imported", result);
    closeAfterSuccess();
  },
});

const { visible, closeAfterSuccess, close } = createDialogModel({
  open: () => props.modelValue,
  busy: () => busy.value,
  update: (value) => emit("update:modelValue", value),
});

watch(
  () => props.modelValue,
  (open) => {
    if (open) reset();
  },
);

const fileErrorMessage = computed(() =>
  fileError.value ? t(`people.import.errors.${fileError.value}`) : "",
);

async function pickFile(event: Event) {
  const input = event.target as HTMLInputElement;
  const chosen = input.files?.[0];
  input.value = "";
  await selectFile(chosen);
}

function clearChosenFile() {
  clearFile();
  if (fileInput.value) fileInput.value.value = "";
}
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      class="import-dialog max-h-[92dvh] w-[min(48rem,94vw)] gap-5 overflow-y-auto p-5 sm:p-6"
    >
      <DialogHeader class="gap-1.5 pr-6">
        <DialogTitle>{{ t("people.import.title") }}</DialogTitle>
        <DialogDescription>{{ t("people.import.description") }}</DialogDescription>
      </DialogHeader>

      <section class="import-panel" aria-labelledby="import-step-download">
        <div class="import-panel-head">
          <div>
            <h3 id="import-step-download">{{ t("people.import.download.title") }}</h3>
            <p>{{ t("people.import.download.description") }}</p>
          </div>
          <Button type="button" variant="outline" :disabled="busy" @click="runDownloadTemplate">
            <LoaderCircle
              v-if="downloading"
              :size="16"
              :stroke-width="1.75"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            <Download v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{
              downloading
                ? t("people.import.download.downloading")
                : t("people.import.download.action")
            }}
          </Button>
        </div>
        <span v-if="templateDownloaded" class="import-downloaded" role="status">
          <Check :size="14" :stroke-width="1.75" aria-hidden="true" />
          {{ t("people.import.download.done") }}
        </span>
      </section>

      <section class="import-panel" aria-labelledby="import-step-preview">
        <div class="import-panel-head">
          <div>
            <h3 id="import-step-preview">{{ t("people.import.choose.title") }}</h3>
            <p>{{ t("people.import.choose.description") }}</p>
          </div>
        </div>
        <div class="import-file-row" :class="{ 'has-file': Boolean(file) }">
          <input
            ref="fileInput"
            type="file"
            accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            class="sr-only"
            tabindex="-1"
            aria-hidden="true"
            @change="pickFile"
          />
          <Button type="button" variant="outline" :disabled="busy" @click="fileInput?.click()">
            <Upload :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ file ? t("people.import.choose.replace") : t("people.import.choose.file") }}
          </Button>
          <span v-if="file" class="import-file-name" :title="file.name">{{ file.name }}</span>
          <span v-else class="import-file-empty">{{ t("people.import.choose.noFile") }}</span>
          <Button v-if="file && !busy" type="button" variant="link" @click="clearChosenFile">
            {{ t("people.import.choose.remove") }}
          </Button>
        </div>
        <p v-if="fileError" role="alert" class="import-error-line">
          <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
          <span>{{ fileErrorMessage }}</span>
        </p>
        <p v-if="previewing" role="status" class="import-status-line">
          <LoaderCircle
            :size="16"
            :stroke-width="1.75"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          <span>{{ t("people.import.choose.prechecking") }}</span>
        </p>
        <div v-else-if="file && !preview" class="import-retry-row">
          <Button type="button" variant="outline" size="sm" :disabled="busy" @click="runPreview">
            {{ t("people.import.choose.precheck") }}
          </Button>
        </div>

        <div v-if="rejectedMessage" role="alert" class="import-rejected">
          <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
          <div>
            <p>{{ rejectedMessage }}</p>
            <p class="import-rejected-hint">{{ t("people.import.preview.rejectedHint") }}</p>
          </div>
        </div>

        <template v-if="preview && !rejectedMessage">
          <p class="import-summary">
            {{
              t("people.import.preview.summary", {
                total: preview.total,
                valid: preview.valid,
                invalid: preview.invalid,
              })
            }}
          </p>
          <p v-if="preview.notice" class="import-note">{{ preview.notice }}</p>
        </template>

        <div v-if="previewErrors.length" class="import-error-block">
          <p class="import-error-title">{{ t("people.import.preview.errorsTitle") }}</p>
          <div class="import-error-scroll">
            <table
              class="import-error-table"
              :aria-label="t('people.import.preview.errorTableLabel')"
            >
              <thead>
                <tr>
                  <th scope="col">{{ t("people.import.preview.columns.row") }}</th>
                  <th scope="col">{{ t("people.import.preview.columns.column") }}</th>
                  <th scope="col">{{ t("people.import.preview.columns.message") }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(error, index) in previewErrors" :key="`${error.row_number}-${index}`">
                  <td class="is-num">{{ error.row_number }}</td>
                  <td>{{ error.column }}</td>
                  <td>{{ error.message }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </section>

      <section class="import-panel" aria-labelledby="import-step-confirm">
        <div class="import-panel-head">
          <div>
            <h3 id="import-step-confirm">{{ t("people.import.confirm.title") }}</h3>
            <p v-if="preview && canImport">
              {{
                t("people.import.confirm.description", {
                  count: preview.valid,
                })
              }}
            </p>
            <p v-else-if="preview">
              {{ t("people.import.confirm.blocked") }}
            </p>
            <p v-else>{{ t("people.import.confirm.waiting") }}</p>
          </div>
        </div>
      </section>

      <DialogFooter class="gap-2 pt-1">
        <Button type="button" variant="outline" :disabled="busy" @click="close">
          {{ t("people.import.close") }}
        </Button>
        <Button
          type="button"
          :disabled="!canImport"
          :aria-busy="importing || undefined"
          @click="submitImport"
        >
          <LoaderCircle
            v-if="importing"
            :size="16"
            :stroke-width="1.75"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ importing ? t("people.import.confirm.importing") : t("people.import.confirm.action") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.import-panel {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.import-panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px 12px;
}

.import-panel h3 {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 1.4;
}

.import-panel p {
  margin: 4px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.import-downloaded {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  align-self: flex-start;
  color: var(--brand-link);
  font-size: var(--font-size-support);
}

.import-file-row {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border: 1px dashed var(--stroke-strong);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}

.import-file-row.has-file {
  border-style: solid;
}

.import-file-name {
  min-width: 0;
  flex: 1 1 12rem;
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.import-file-empty {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
}

.import-error-line,
.import-status-line,
.import-retry-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.import-error-line {
  color: var(--status-danger);
}

.import-status-line {
  color: var(--ink-secondary);
}

.import-error-line + .import-error-line,
.import-error-line + .import-retry-row {
  margin-top: 0;
}

.import-error-line p,
.import-status-line p {
  margin: 0;
}

.import-summary {
  color: var(--ink-heading) !important;
  font-weight: 500;
}

.import-note {
  color: var(--ink-secondary);
}

.import-rejected {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--status-danger);
  border-radius: var(--radius-control);
  background: var(--surface-default);
  color: var(--status-danger);
}

.import-rejected p {
  margin: 0;
  color: inherit;
}

.import-rejected .import-rejected-hint {
  margin-top: 2px;
  color: var(--ink-secondary);
}

.import-error-block {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 6px;
}

.import-error-title {
  margin: 0;
  color: var(--ink-heading) !important;
  font-weight: 500;
}

.import-error-scroll {
  max-height: 260px;
  overflow: auto;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}

.import-error-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--font-size-support);
}

.import-error-table th,
.import-error-table td {
  padding: 6px 10px;
  border-block-end: 1px solid var(--stroke-default);
  text-align: start;
  vertical-align: top;
}

.import-error-table th {
  position: sticky;
  top: 0;
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-weight: 500;
  white-space: nowrap;
}

.import-error-table tbody tr:last-child td {
  border-block-end: 0;
}

.import-error-table .is-num {
  width: 64px;
  text-align: end;
  font-variant-numeric: tabular-nums;
}
</style>
