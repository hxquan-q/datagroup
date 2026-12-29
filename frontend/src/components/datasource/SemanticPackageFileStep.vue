<script setup lang="ts">
import { FileUp, LoaderCircle } from "@lucide/vue";
import { computed, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import {
  categoryLabel,
  countSemanticPackage,
  parseSemanticPackage,
  type SemanticPackage,
  type SemanticPackageCounts,
} from "~/api/semantic-package";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { Button } from "~/components/ui/button";
import { formatDateTime } from "~/composables/datetime";
import { useSystemStore } from "~/stores/system";

export interface SemanticPackageFileInfo {
  name: string;
  size: number;
}

const props = defineProps<{ pkg?: SemanticPackage; file?: SemanticPackageFileInfo }>();
const emit = defineEmits<{
  loaded: [pkg: SemanticPackage, file: SemanticPackageFileInfo];
  next: [];
}>();

const { t, locale } = useI18n();
const systemStore = useSystemStore();
const input = useTemplateRef<HTMLInputElement>("input");
const reading = ref(false);
const error = ref("");
const dragDepth = ref(0);

const formatCount = (value: number) => value.toLocaleString(locale.value);

function formatSize(bytes: number) {
  const units = ["B", "KB", "MB", "GB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit++;
  }
  return `${unit === 0 ? value : value.toFixed(1)} ${units[unit]}`;
}

async function read(file: File | undefined) {
  if (!file || reading.value) return;
  reading.value = true;
  error.value = "";
  try {
    const parsed = parseSemanticPackage(await file.text());
    if (parsed.ok) emit("loaded", parsed.value, { name: file.name, size: file.size });
    else error.value = t(`semanticPackage.file.errors.${parsed.error}`);
  } catch {
    error.value = t("semanticPackage.file.errors.READ_FAILED");
  } finally {
    reading.value = false;
  }
}

function pick(event: Event) {
  const target = event.target as HTMLInputElement;
  const file = target.files?.[0];
  target.value = "";
  void read(file);
}

function drop(event: DragEvent) {
  dragDepth.value = 0;
  void read(event.dataTransfer?.files?.[0]);
}

const facts = computed<InfoListItem[]>(() => {
  const pkg = props.pkg;
  if (!pkg || !props.file) return [];
  const source = pkg.data_source;
  return [
    {
      key: "file",
      label: t("semanticPackage.file.file"),
      value: props.file.name,
    },
    {
      key: "size",
      label: t("semanticPackage.file.size"),
      value: formatSize(props.file.size),
    },
    { key: "source", label: t("semanticPackage.file.source"), value: source.name },
    {
      key: "type",
      label: t("semanticPackage.file.type"),
      value:
        systemStore.supportedDatabaseTypes.find((item) => item.type === source.type)?.label ||
        source.type,
    },
    {
      key: "exported",
      label: t("semanticPackage.file.exportedAt"),
      value: pkg.exported_at ? formatDateTime(pkg.exported_at) : null,
    },
  ];
});

const countItems = computed<InfoListItem[]>(() => {
  if (!props.pkg) return [];
  const counts = countSemanticPackage(props.pkg);
  return (Object.keys(counts) as (keyof SemanticPackageCounts)[]).map((key) => ({
    key,
    label: categoryLabel(key, t),
    value: formatCount(counts[key]),
  }));
});
</script>

<template>
  <WorkSurface
    :title="t('semanticPackage.steps.file')"
    :description="t('semanticPackage.file.description')"
    focusable-title
  >
    <div
      class="package-drop"
      :data-dragging="dragDepth > 0 || undefined"
      @dragenter.prevent="dragDepth++"
      @dragover.prevent
      @dragleave.prevent="dragDepth = Math.max(0, dragDepth - 1)"
      @drop.prevent="drop"
    >
      <FileUp :size="20" :stroke-width="1.75" class="package-drop-icon" aria-hidden="true" />
      <p class="m-0">{{ t("semanticPackage.file.dropHint") }}</p>
      <Button type="button" variant="outline" :disabled="reading" @click="input?.click()">
        {{ t("semanticPackage.file.choose") }}
      </Button>
      <input
        ref="input"
        type="file"
        accept=".json,application/json"
        class="sr-only"
        tabindex="-1"
        aria-hidden="true"
        @change="pick"
      />
      <p v-if="reading" role="status" class="package-drop-status">
        <LoaderCircle
          :size="15"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t("semanticPackage.file.reading") }}
      </p>
    </div>
    <p v-if="error" role="alert" class="m-0 text-xs text-destructive">{{ error }}</p>

    <template v-if="pkg && file && !reading">
      <InfoList :items="facts" />
      <PageSection :level="3" :title="t('semanticPackage.file.contents')">
        <InfoList layout="inline" :items="countItems" />
      </PageSection>
    </template>

    <FormActionBar>
      <Button type="button" :disabled="!pkg || reading" @click="emit('next')">
        {{ t("semanticPackage.actions.next") }}
      </Button>
    </FormActionBar>
  </WorkSurface>
</template>

<style scoped>
.package-drop {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 28px 16px;
  border: 1px dashed var(--stroke-strong);
  border-radius: var(--radius-panel);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  text-align: center;
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.package-drop[data-dragging] {
  border-color: var(--brand-primary);
  background: var(--brand-soft);
}

.package-drop-icon {
  color: var(--ink-secondary);
}

.package-drop-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: var(--font-size-support);
}

@media (prefers-reduced-motion: reduce) {
  .package-drop {
    transition: none;
  }
}
</style>
