import { ref } from "vue";
import { useI18n } from "vue-i18n";
import { toast } from "vue-sonner";
import { notifyError } from "~/api/http";
import { exportSemanticPackage } from "~/api/semantic-package";
import { downloadBlob } from "~/utils/download";

/** File name used when the response names no attachment. */
export function semanticPackageFilename(name: string) {
  const base = name.trim().replaceAll(/[\\/:*?"<>|\s]+/g, "_") || "datasource";
  return `${base}-semantic-package.json`;
}

/** Downloads the semantic package of one data source at a time, with a progress toast. */
export function useSemanticPackageExport() {
  const { t } = useI18n();
  const exporting = ref<string | null>(null);

  async function exportPackage(source: { id: string; name: string }) {
    if (exporting.value) return;
    exporting.value = source.id;
    const progress = toast.loading(t("semanticPackage.export.running", { name: source.name }));
    try {
      const file = await exportSemanticPackage(source.id);
      downloadBlob(file.blob, file.filename || semanticPackageFilename(source.name));
      toast.success(t("semanticPackage.export.done", { name: source.name }), { id: progress });
    } catch (error) {
      toast.dismiss(progress);
      notifyError(error, t("semanticPackage.export.failed"));
    } finally {
      exporting.value = null;
    }
  }

  return { exporting, exportPackage };
}
