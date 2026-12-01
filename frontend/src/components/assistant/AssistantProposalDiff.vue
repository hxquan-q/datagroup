<script setup lang="ts">
import { computed } from "vue";
import { useQuery } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import { getMetric } from "~/api/metric";
import { getTermDetail } from "~/api/subject";
import { mapAssistantDiff, readCurrentDiffField, type ReviewProposal } from "./assistantDiff";

const props = defineProps<{
  proposal: ReviewProposal;
  selected: boolean;
  busy: boolean;
  conflict: boolean;
}>();
const emit = defineEmits<{ select: [checked: boolean] }>();
const { t } = useI18n();
const change = computed(() => props.proposal.change);
const { data: current } = useQuery({
  queryKey: computed(() => ["assistant-diff-source", change.value.kind, change.value.target_id]),
  enabled: computed(
    () =>
      change.value.current_value == null &&
      !!change.value.target_id &&
      props.proposal.status === "PENDING",
  ),
  retry: false,
  queryFn: async ({ signal }) => {
    const { kind, target_id: id } = change.value;
    if (!id || (kind !== "metric" && kind !== "term")) return null;
    return kind === "metric" ? getMetric(id, signal) : getTermDetail(id, signal);
  },
});
const diff = computed(() =>
  mapAssistantDiff(
    change.value,
    readCurrentDiffField(current.value ?? undefined, change.value.field),
  ),
);
const showBefore = computed(() => diff.value.fields.some((field) => field.before !== undefined));
const actionLabel = computed(() =>
  diff.value.action === "create"
    ? "common.add"
    : diff.value.action === "delete"
      ? "common.delete"
      : "common.edit",
);
</script>

<template>
  <section
    class="assistant-diff"
    :aria-label="t('assistantChat.changeTarget', { target: diff.target })"
  >
    <header class="diff-heading">
      <label v-if="proposal.status === 'PENDING'" class="diff-target">
        <input
          type="checkbox"
          :checked="selected"
          :disabled="busy"
          :aria-label="
            t('assistantChat.selectChange', {
              target: diff.target,
              field: diff.fields[0]?.label ? t(diff.fields[0].label) : diff.fields[0]?.field,
            })
          "
          @change="emit('select', ($event.target as HTMLInputElement).checked)"
        />
        <strong>{{ diff.target }}</strong>
      </label>
      <strong v-else>{{ diff.target }}</strong>
      <span class="diff-kind">
        {{ t(actionLabel) }}
        · {{ t(`assistantChat.${diff.kind}`) }}
      </span>
    </header>
    <table>
      <thead>
        <tr>
          <th scope="col">{{ t("assistant.field") }}</th>
          <th v-if="showBefore" scope="col">{{ t("assistantChat.before") }}</th>
          <th scope="col">{{ t("assistantChat.after") }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="field in diff.fields" :key="field.field">
          <th scope="row">{{ field.label ? t(field.label) : field.field }}</th>
          <td v-if="showBefore" class="diff-before">{{ field.before || "—" }}</td>
          <td class="diff-after">{{ field.after || "—" }}</td>
        </tr>
      </tbody>
    </table>
    <p v-if="diff.reason" class="diff-note">{{ diff.reason }}</p>
    <p v-if="conflict" role="alert" class="diff-note text-[var(--ep-color-danger)]">
      {{ t("assistantChat.conflict") }}
    </p>
    <p v-else-if="proposal.status !== 'PENDING'" class="diff-note">
      {{ t(`assistantChat.status.${proposal.status}`) }}
    </p>
  </section>
</template>

<style scoped>
.assistant-diff {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  font-size: var(--font-size-support);
}

.diff-heading,
.diff-target {
  display: flex;
  align-items: center;
  gap: 8px;
}

.diff-heading {
  flex-wrap: wrap;
  padding: 8px;
}

.diff-target {
  min-width: 0;
  cursor: pointer;
}

.diff-target input {
  flex-shrink: 0;
  accent-color: var(--brand-primary);
}

.diff-kind,
.diff-note {
  color: var(--ink-secondary);
}

.diff-note {
  padding: 6px 8px;
}

table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
}

th,
td {
  padding: 6px 8px;
  border-block-start: 1px solid var(--stroke-default);
  text-align: start;
  vertical-align: top;
  overflow-wrap: anywhere;
}

th:first-child {
  width: 25%;
}

thead {
  background: var(--surface-subtle);
}

td {
  white-space: pre-wrap;
}

.diff-before {
  background: var(--ep-color-danger-light-9);
}

.diff-after {
  background: var(--ep-color-success-light-9);
}
</style>
