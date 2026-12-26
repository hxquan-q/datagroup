import { computed, getCurrentScope, onScopeDispose, shallowRef } from "vue";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import {
  USER_IMPORT_TEMPLATE_FILENAME,
  importRejectionRows,
  previewImportRows,
  validateImportFile,
  type ImportFileIssue,
  type UserImportPreview,
  type UserImportResult,
  type UserImportRowError,
} from "~/api/people";

export interface UserImportDialogOptions {
  downloadTemplate: (signal?: AbortSignal) => Promise<Blob>;
  preview: (file: File, signal?: AbortSignal) => Promise<UserImportPreview>;
  importFile: (file: File, signal?: AbortSignal) => Promise<UserImportResult>;
  download: (blob: Blob, filename: string) => void;
  notifyError: (error: unknown, fallback: string) => void;
  translate: (key: string, params?: Record<string, unknown>) => string;
  onImported?: (result: UserImportResult) => void;
}

/**
 * Owns the three-step user import dialog: template download, file preview and confirmed import.
 * Choosing a file starts the preview; a file with invalid rows can never be imported.
 */
export function createUserImportDialog(options: UserImportDialogOptions) {
  const file = shallowRef<File>();
  const fileError = shallowRef<ImportFileIssue | null>(null);
  const preview = shallowRef<UserImportPreview>();
  const rejectedRows = shallowRef<UserImportRowError[]>([]);
  const rejectedMessage = shallowRef("");
  const previewing = shallowRef(false);
  const importing = shallowRef(false);
  const downloading = shallowRef(false);
  const templateDownloaded = shallowRef(false);

  let previewAbort: AbortController | undefined;
  let importAbort: AbortController | undefined;
  let templateAbort: AbortController | undefined;

  const busy = computed(() => previewing.value || importing.value || downloading.value);
  const previewErrors = computed(() =>
    rejectedRows.value.length ? rejectedRows.value : previewImportRows(preview.value),
  );
  const canImport = computed(
    () =>
      Boolean(file.value) &&
      Boolean(preview.value) &&
      !busy.value &&
      (preview.value?.invalid ?? 0) === 0 &&
      (preview.value?.valid ?? 0) > 0 &&
      rejectedRows.value.length === 0,
  );
  const step = computed<"download" | "preview" | "confirm">(() => {
    if (preview.value && canImport.value) return "confirm";
    if (file.value) return "preview";
    return "download";
  });

  function cancelPreview() {
    previewAbort?.abort();
    previewAbort = undefined;
    previewing.value = false;
  }

  function discardPreview() {
    preview.value = undefined;
    rejectedRows.value = [];
    rejectedMessage.value = "";
    cancelPreview();
  }

  async function downloadTemplate() {
    if (downloading.value) return;
    const controller = new AbortController();
    templateAbort?.abort();
    templateAbort = controller;
    downloading.value = true;
    try {
      const blob = await options.downloadTemplate(controller.signal);
      if (templateAbort !== controller) return;
      options.download(blob, USER_IMPORT_TEMPLATE_FILENAME);
      templateDownloaded.value = true;
    } catch (error) {
      if (templateAbort !== controller) return;
      options.notifyError(error, options.translate("people.import.templateFailed"));
    } finally {
      if (templateAbort === controller) {
        templateAbort = undefined;
        downloading.value = false;
      }
    }
  }

  async function runPreview() {
    const currentFile = file.value;
    if (!currentFile || previewing.value || importing.value) return;
    const controller = new AbortController();
    cancelPreview();
    previewAbort = controller;
    previewing.value = true;
    preview.value = undefined;
    rejectedRows.value = [];
    rejectedMessage.value = "";
    try {
      const result = await options.preview(currentFile, controller.signal);
      if (previewAbort !== controller || file.value !== currentFile) return;
      preview.value = result;
    } catch (error) {
      if (previewAbort !== controller || file.value !== currentFile) return;
      if (normalizeError(error).kind === "canceled") return;
      options.notifyError(error, options.translate("people.import.previewFailed"));
    } finally {
      if (previewAbort === controller) {
        previewAbort = undefined;
        previewing.value = false;
      }
    }
  }

  async function selectFile(next: File | null | undefined) {
    if (importing.value) return;
    discardPreview();
    fileError.value = null;
    file.value = undefined;
    if (!next) return;
    const issue = validateImportFile(next);
    if (issue) {
      fileError.value = issue;
      return;
    }
    file.value = next;
    await runPreview();
  }

  function clearFile() {
    if (importing.value) return;
    discardPreview();
    fileError.value = null;
    file.value = undefined;
  }

  async function runImport() {
    const currentFile = file.value;
    const currentPreview = preview.value;
    if (!currentFile || !currentPreview || !canImport.value) return;
    const controller = new AbortController();
    importAbort?.abort();
    importAbort = controller;
    importing.value = true;
    rejectedRows.value = [];
    rejectedMessage.value = "";
    try {
      const result = await options.importFile(currentFile, controller.signal);
      if (importAbort !== controller || file.value !== currentFile) return;
      options.onImported?.(result);
      reset();
      return result;
    } catch (error) {
      if (importAbort !== controller || file.value !== currentFile) return;
      const rows = importRejectionRows(error);
      if (rows.length) {
        rejectedRows.value = rows;
        rejectedMessage.value = resolveErrorMessage(
          normalizeError(error),
          options.translate("people.import.importFailed"),
        );
      } else if (normalizeError(error).kind !== "canceled") {
        options.notifyError(error, options.translate("people.import.importFailed"));
      }
    } finally {
      if (importAbort === controller) {
        importAbort = undefined;
        importing.value = false;
      }
    }
  }

  function reset() {
    previewAbort?.abort();
    previewAbort = undefined;
    importAbort?.abort();
    importAbort = undefined;
    templateAbort?.abort();
    templateAbort = undefined;
    previewing.value = false;
    importing.value = false;
    downloading.value = false;
    templateDownloaded.value = false;
    file.value = undefined;
    fileError.value = null;
    preview.value = undefined;
    rejectedRows.value = [];
    rejectedMessage.value = "";
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      previewAbort?.abort();
      importAbort?.abort();
      templateAbort?.abort();
    });
  }

  return {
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
    step,
    downloadTemplate,
    selectFile,
    clearFile,
    runPreview,
    runImport,
    reset,
  };
}

export type UserImportDialogController = ReturnType<typeof createUserImportDialog>;
