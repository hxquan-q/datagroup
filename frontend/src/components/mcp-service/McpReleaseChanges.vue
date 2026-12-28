<script setup lang="ts">
import { ref, watch } from "vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { mcpDirectoryLocation } from "~/utils/mcp-directory";
import { formatDateTime } from "~/composables/datetime";
import type { DraftChange } from "~/composables/useServiceRelease";
import {
  changeDetailFields,
  changeFieldLabelKey,
  formatChangeValue,
  type ChangeField,
} from "./releaseChangeDiff";

const props = defineProps<{
  serviceId: string;
  changes: DraftChange[];
}>();
const { t, te } = useI18n();
const route = useRoute();
const expanded = ref<string | null>(null);

watch([() => props.serviceId, () => props.changes], ([serviceId, changes], previous) => {
  if (serviceId !== previous?.[0] || !changes.some((change) => change.key === expanded.value)) {
    expanded.value = null;
  }
});

const toggle = (key: string) => {
  expanded.value = expanded.value === key ? null : key;
};
const detailId = (index: number) => `release-change-detail-${index}`;
const componentLabel = (component: string) => t(`mcpService.release.components.${component}`);
const objectText = (change: DraftChange) => {
  const toolType = (change.after ?? change.before)?.tool_type;
  if (typeof toolType === "string" && toolType !== "PARAMETERIZED_SQL") {
    const key = `mcpService.tool.type.${toolType}`;
    if (te(key)) return t(key);
  }
  return change.name ?? t("mcpService.release.wholeComponent");
};
const kindLabel = (change: DraftChange) => t(`mcpService.release.kinds.${change.kind}`);
const linkFor = (change: DraftChange) =>
  change.tab && change.kind !== "deleted"
    ? mcpDirectoryLocation(
        route.query,
        `/mcp-services/${encodeURIComponent(props.serviceId)}/${change.tab}`,
      )
    : undefined;

const fieldLabel = (field: string) => {
  const key = changeFieldLabelKey(field);
  return key ? t(key) : field;
};
const fieldsFor = (change: DraftChange) =>
  changeDetailFields(change.before, change.after).filter((field) => field.key !== "revision");
const hasBefore = (field: ChangeField) => field.before !== undefined;
const hasAfter = (field: ChangeField) => field.after !== undefined;
const isStructured = (value: unknown) => value !== null && typeof value === "object";

const VALUE_KEYS: Record<string, Record<string, string>> = {
  scope_type: {
    SUBJECT: "mcpService.release.values.scopeSubject",
    DATA_SOURCE: "mcpService.release.values.scopeDataSource",
  },
  access_mode: {
    IMPORTED_TABLES: "mcpService.release.values.importedTables",
    SCHEMA_SCOPE: "mcpService.release.values.schemaScope",
  },
};

function valueText(field: string, value: unknown) {
  if (typeof value === "boolean") {
    if (field === "enabled") {
      return t(value ? "mcpService.release.values.enabled" : "mcpService.release.values.disabled");
    }
    return t(value ? "mcpService.release.values.yes" : "mcpService.release.values.no");
  }
  const mapped = typeof value === "string" ? VALUE_KEYS[field]?.[value] : undefined;
  if (mapped) return t(mapped);
  if (typeof value === "string" && (field === "tool_type" || field === "cardinality")) {
    const ns = field === "tool_type" ? "mcpService.tool.type" : "ontology.cardinalities";
    const key = `${ns}.${value}`;
    if (te(key)) return t(key);
  }
  return formatChangeValue(value);
}
</script>

<template>
  <div class="release-changes-scroll">
    <table class="summary-table release-changes-table">
      <colgroup>
        <col class="release-col-type" />
        <col />
        <col class="release-col-action" />
        <col class="release-col-actor" />
        <col class="release-col-time" />
        <col class="release-col-toggle" />
      </colgroup>
      <thead>
        <tr>
          <th scope="col">{{ t("mcpService.release.type") }}</th>
          <th scope="col">{{ t("mcpService.release.object") }}</th>
          <th scope="col">{{ t("mcpService.release.action") }}</th>
          <th scope="col">{{ t("mcpService.release.modifiedBy") }}</th>
          <th scope="col">{{ t("mcpService.release.modifiedAt") }}</th>
          <th scope="col">
            <span class="sr-only">{{ t("mcpService.release.compare") }}</span>
          </th>
        </tr>
      </thead>
      <tbody>
        <template v-for="(change, index) in changes" :key="change.key">
          <tr>
            <td :title="componentLabel(change.component)">
              {{ componentLabel(change.component) }}
            </td>
            <td :title="objectText(change)">
              <RouterLink v-if="linkFor(change)" :to="linkFor(change)!" class="release-object-link">
                {{ objectText(change) }}
              </RouterLink>
              <template v-else>{{ objectText(change) }}</template>
            </td>
            <td>{{ kindLabel(change) }}</td>
            <td :title="change.actorName ?? undefined">{{ change.actorName || "—" }}</td>
            <td class="release-time-cell">
              <time
                v-if="change.modifiedAt"
                :datetime="change.modifiedAt"
                :title="formatDateTime(change.modifiedAt)"
              >
                {{ formatDateTime(change.modifiedAt) }}
              </time>
              <template v-else>—</template>
            </td>
            <td class="release-toggle-cell">
              <button
                type="button"
                class="release-change-toggle"
                :aria-expanded="expanded === change.key"
                :aria-controls="detailId(index)"
                @click="toggle(change.key)"
              >
                {{
                  expanded === change.key
                    ? t("mcpService.release.hideCompare")
                    : t("mcpService.release.showCompare")
                }}
              </button>
            </td>
          </tr>
          <tr v-if="expanded === change.key" :id="detailId(index)" class="release-change-detail">
            <td colspan="6">
              <div v-if="fieldsFor(change).length" class="release-diff">
                <div v-for="field in fieldsFor(change)" :key="field.key" class="release-diff-field">
                  <div class="release-diff-label">{{ fieldLabel(field.key) }}</div>
                  <div
                    class="release-diff-values"
                    :class="{ 'is-single': !(hasBefore(field) && hasAfter(field)) }"
                  >
                    <div v-if="hasBefore(field)" class="release-diff-side">
                      <span class="release-diff-side-label">
                        {{ t("mcpService.release.before") }}
                      </span>
                      <span
                        class="release-diff-value"
                        :class="{ 'is-code': isStructured(field.before) }"
                      >
                        {{ valueText(field.key, field.before) }}
                      </span>
                    </div>
                    <div v-if="hasAfter(field)" class="release-diff-side">
                      <span class="release-diff-side-label">
                        {{ t("mcpService.release.after") }}
                      </span>
                      <span
                        class="release-diff-value"
                        :class="{ 'is-code': isStructured(field.after) }"
                      >
                        {{ valueText(field.key, field.after) }}
                      </span>
                    </div>
                  </div>
                </div>
              </div>
              <p v-else class="surface-empty">{{ t("mcpService.release.noComparison") }}</p>
            </td>
          </tr>
        </template>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.release-changes-scroll {
  max-height: 648px;
  overflow: auto;
  overscroll-behavior: contain;
}

.release-changes-table {
  min-width: 440px;
}

.release-changes-table thead th {
  position: sticky;
  top: 0;
  z-index: 1;
  padding-inline-end: 8px;
  background: var(--surface-default);
}

.release-changes-table td {
  padding-inline-end: 8px;
}

.release-changes-table :is(th, td):last-child {
  padding-inline-end: 0;
}

.release-col-type {
  width: 64px;
}

.release-col-action {
  width: 40px;
}

.release-col-actor {
  width: 64px;
}

.release-col-time {
  width: 128px;
}

.release-col-toggle {
  width: 64px;
}

.release-object-link {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  vertical-align: bottom;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.release-time-cell {
  font-size: var(--font-size-support);
}

.release-toggle-cell {
  text-align: end;
}

.release-change-toggle {
  padding: 0;
  border: 0;
  background: none;
  color: var(--brand-link);
  font: inherit;
  font-size: var(--font-size-support);
  cursor: pointer;
  white-space: nowrap;
}

.release-change-toggle:hover {
  text-decoration: underline;
}

.release-change-toggle:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.release-change-detail td {
  height: auto;
  padding: 4px 0 16px;
  overflow: visible;
  border-bottom: 0;
  white-space: normal;
}

.release-diff {
  display: grid;
  gap: 12px;
  max-height: 320px;
  padding: 12px;
  overflow-y: auto;
  border-radius: var(--radius-panel);
  background: var(--surface-subtle);
}

.release-diff-field {
  display: grid;
  gap: 4px;
}

.release-diff-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.release-diff-values {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.release-diff-values.is-single {
  grid-template-columns: minmax(0, 1fr);
}

.release-diff-side {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.release-diff-side-label {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
}

.release-diff-value {
  color: var(--ink-primary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.release-diff-value.is-code {
  font-family: var(--font-mono);
}
</style>
