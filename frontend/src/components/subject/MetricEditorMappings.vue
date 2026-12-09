<script setup lang="ts">
import { nextTick, ref } from "vue";
import { useI18n } from "vue-i18n";
import { Plus, Trash2 } from "@lucide/vue";
import type { MetricDimension } from "~/api/metric";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";

const props = defineProps<{ invalid?: boolean }>();
const entries = defineModel<MetricDimension[]>({ required: true });
const { t } = useI18n();
const container = ref<HTMLElement>();
const fields = ["name", "schema", "table_name", "column"] as const;
const fieldLabel = (field: (typeof fields)[number]) => {
  switch (field) {
    case "name":
      return t("metric.dimensionName");
    case "schema":
      return t("metric.dimensionSchema");
    case "table_name":
      return t("metric.dimensionTable");
    case "column":
      return t("metric.dimensionColumn");
  }
};
const isIncomplete = (row: MetricDimension, field: (typeof fields)[number]) =>
  Boolean(props.invalid && field !== "schema" && !row[field]?.trim());

async function add() {
  entries.value = [
    ...entries.value,
    { name: "", schema: "", table_name: "", column: "", description: "" },
  ];
  await nextTick();
  container.value
    ?.querySelector<HTMLElement>(`#metric-mapping-${entries.value.length - 1}-name`)
    ?.focus();
}
async function remove(index: number) {
  entries.value = entries.value.filter((_, i) => i !== index);
  await nextTick();
  const row = Math.min(index, entries.value.length - 1);
  container.value
    ?.querySelector<HTMLElement>(row < 0 ? "#metric-mapping-add" : `#metric-mapping-${row}-name`)
    ?.focus();
}
</script>

<template>
  <div ref="container" class="mapping-controls">
    <div class="mapping-heading">
      <div class="min-w-0">
        <h3 class="mapping-title">{{ t("metric.editor.mappingTitle") }}</h3>
        <p class="mapping-hint">{{ t("metric.editor.mappingHint") }}</p>
      </div>
      <Button id="metric-mapping-add" type="button" variant="outline" @click="add">
        <Plus :size="15" :stroke-width="1.75" aria-hidden="true" />
        {{ t("metric.addDimensionMapping") }}
      </Button>
    </div>
    <p v-if="invalid" id="metric-mapping-error" class="mapping-error">
      {{ t("metric.dimensionMappingRequired") }}
    </p>
    <p v-if="!entries.length" class="mapping-empty">{{ t("metric.editor.mappingEmpty") }}</p>
    <div v-else class="mapping-list">
      <fieldset v-for="(row, index) in entries" :key="index" class="mapping-row">
        <legend class="sr-only">{{ t("metric.editor.mappingRow", { row: index + 1 }) }}</legend>
        <div v-for="field in fields" :key="field" class="mapping-field">
          <label :for="`metric-mapping-${index}-${field}`">{{ fieldLabel(field) }}</label>
          <Input
            :id="`metric-mapping-${index}-${field}`"
            v-model="row[field]"
            :aria-invalid="isIncomplete(row, field) || undefined"
            :aria-describedby="isIncomplete(row, field) ? 'metric-mapping-error' : undefined"
            spellcheck="false"
          />
        </div>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          class="mapping-remove"
          :aria-label="t('metric.editor.removeMapping', { row: index + 1 })"
          @click="remove(index)"
        >
          <Trash2 :size="15" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </fieldset>
    </div>
  </div>
</template>

<style scoped>
.mapping-controls {
  display: grid;
  gap: 12px;
  min-width: 0;
  container-type: inline-size;
}
.mapping-heading {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 8px 16px;
}
.mapping-title {
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.mapping-hint,
.mapping-empty {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
}
.mapping-empty {
  padding: 12px 0;
  border-block: 1px solid var(--stroke-default);
}
.mapping-error {
  color: var(--color-destructive);
  font-size: var(--font-size-support);
}
.mapping-row {
  display: grid;
  min-width: 0;
  grid-template-columns: repeat(4, minmax(0, 1fr)) auto;
  align-items: end;
  gap: 8px;
  padding-block: 12px;
  border-block: 1px solid var(--stroke-default);
}
.mapping-row + .mapping-row {
  border-block-start: 0;
}
.mapping-field {
  display: grid;
  min-width: 0;
  gap: 4px;
}
.mapping-field label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.mapping-field input {
  font-family: var(--font-mono);
}
.mapping-remove {
  color: var(--status-danger);
}
@container (width < 520px) {
  .mapping-row {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .mapping-remove {
    grid-column: -2 / -1;
    justify-self: end;
  }
}
@media (width < 768px) {
  .mapping-heading button,
  .mapping-remove {
    min-height: 40px;
  }
  .mapping-remove {
    min-width: 40px;
  }
}
</style>
