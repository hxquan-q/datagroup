<script setup lang="ts">
import { computed } from "vue";
import { useQuery } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import { getMetric } from "~/api/metric";
import { getTermDetail } from "~/api/subject";
import { Input } from "~/components/ui/input";
import {
  lastErrorIsConflict,
  lastErrorText,
  mapAssistantDiff,
  readCurrentDiffField,
  secretLabel,
  type DiffItem,
  type ProposalCascade,
  type ReviewProposal,
} from "./assistantDiff";

const props = defineProps<{
  proposal: ReviewProposal;
  selected: boolean;
  busy: boolean;
  conflict: boolean;
}>();
const emit = defineEmits<{ select: [checked: boolean] }>();
/** The entered secret lives with the review so a failed apply can retry with it. */
const secret = defineModel<string>("secret", { default: "" });
const { t, te } = useI18n();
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
const showBefore = computed(
  () => !diff.value.remove && diff.value.fields.some((field) => field.before !== undefined),
);
const secretKey = computed(() => secretLabel(props.proposal.secret));
const kindLabel = computed(() => {
  const key = `assistantChat.kinds.${diff.value.kind}`;
  return te(key) ? t(key) : diff.value.kind;
});

function itemsText(items: DiffItem[]) {
  return items
    .map((item) => (te(item.key) ? t(item.key) : item.text))
    .join(t("assistantChat.cascadeSeparator"));
}

function cascadeItem({ label, field, count }: ProposalCascade) {
  return t("assistantChat.cascadeItem", { label: label ? t(label) : field, count });
}

const lastError = computed(() =>
  props.proposal.status === "PENDING" ? lastErrorText(props.proposal.last_error) : null,
);
// A conflict found by an earlier apply stays visible after the conversation is reloaded.
const conflicted = computed(
  () =>
    props.conflict ||
    (props.proposal.status === "PENDING" && lastErrorIsConflict(props.proposal.last_error)),
);
</script>

<template>
  <section
    class="assistant-diff"
    :class="{ 'is-selected': selected, 'is-conflicted': conflicted }"
    :aria-label="t('assistantChat.changeTarget', { target: diff.target })"
  >
    <header class="diff-heading">
      <label v-if="proposal.status === 'PENDING'" class="diff-target">
        <input
          type="checkbox"
          :checked="selected"
          :disabled="busy"
          :aria-label="t('assistantChat.selectChange', { target: diff.target })"
          @change="emit('select', ($event.target as HTMLInputElement).checked)"
        />
        <strong>{{ diff.target }}</strong>
      </label>
      <strong v-else>{{ diff.target }}</strong>
      <span class="diff-kind">{{ kindLabel }}</span>
    </header>
    <p v-if="diff.remove" class="diff-note">
      {{ t("assistantChat.willDelete", { target: diff.target }) }}
    </p>
    <table v-if="diff.fields.length">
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
          <td v-if="showBefore" class="diff-before">
            {{ field.beforeKey ? t(field.beforeKey) : field.before || "—" }}
          </td>
          <td class="diff-after">
            <template v-if="field.afterItems?.length">{{ itemsText(field.afterItems) }}</template>
            <template v-else>{{
              field.afterKey ? t(field.afterKey) : field.after || "—"
            }}</template>
          </td>
        </tr>
      </tbody>
    </table>
    <ul v-if="diff.warnings.length" class="diff-warnings">
      <li v-for="warning in diff.warnings" :key="warning">{{ warning }}</li>
    </ul>
    <p v-for="notice in diff.notices" :key="notice" class="diff-note">{{ t(notice) }}</p>
    <p v-if="diff.cascade.length" class="diff-note">
      {{
        t("assistantChat.cascadeDelete", {
          items: diff.cascade.map(cascadeItem).join(t("assistantChat.cascadeSeparator")),
        })
      }}
    </p>
    <div v-if="secretKey && proposal.status === 'PENDING'" class="diff-secret">
      <label :for="`secret-${proposal.id}`">{{ t(secretKey) }}</label>
      <Input
        :id="`secret-${proposal.id}`"
        v-model="secret"
        type="password"
        autocomplete="new-password"
        :disabled="busy"
      />
    </div>
    <p v-if="diff.reason" class="diff-note">{{ diff.reason }}</p>
    <p v-if="conflicted" role="alert" class="diff-note diff-alert">
      {{ t("assistantChat.conflict") }}
    </p>
    <p v-else-if="lastError" role="alert" class="diff-note diff-alert">
      {{ t("assistantChat.lastError", { message: lastError }) }}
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
  box-shadow: var(--shadow-card);
  font-size: var(--font-size-support);
  transition: border-color var(--xiaoai-motion);
}

.assistant-diff.is-selected {
  border-color: var(--selection-border);
}

.assistant-diff.is-conflicted {
  border-color: var(--status-danger);
}

.diff-heading,
.diff-target {
  display: flex;
  align-items: center;
  gap: 8px;
}

.diff-heading {
  flex-wrap: wrap;
  padding: 10px 12px;
  background: var(--surface-subtle);
}

.diff-target {
  min-width: 0;
  cursor: pointer;
}

.diff-target input {
  flex-shrink: 0;
  accent-color: var(--brand-primary);
}

.diff-kind {
  margin-inline-start: auto;
  padding: 1px 8px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-pill);
  background: var(--surface-default);
  color: var(--ink-secondary);
  font-weight: 500;
}

.diff-note {
  padding: 7px 12px;
  color: var(--ink-secondary);
}

.diff-note.diff-alert {
  border-block-start: 1px solid var(--stroke-default);
  background: var(--ep-color-danger-light-9);
  color: var(--status-danger);
  font-weight: 500;
}

.diff-secret {
  display: grid;
  gap: 4px;
  padding: 8px 12px;
  border-block-start: 1px solid var(--stroke-default);
}

.diff-warnings {
  display: grid;
  gap: 2px;
  padding: 7px 12px;
  border-block-start: 1px solid var(--stroke-default);
  color: var(--ep-color-warning);
}

.diff-warnings li::before {
  content: "• ";
}

.diff-secret label {
  color: var(--ink-secondary);
}

table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
}

th,
td {
  padding: 7px 12px;
  border-block-start: 1px solid var(--stroke-default);
  text-align: start;
  vertical-align: top;
  overflow-wrap: anywhere;
}

thead th {
  font-weight: 600;
  color: var(--ink-secondary);
}

tbody th {
  font-weight: 500;
  color: var(--ink-secondary);
}

th:first-child {
  width: 25%;
}

thead {
  background: var(--surface-subtle);
}

td {
  white-space: pre-wrap;
  font-family: var(--font-mono);
  line-height: 1.5;
}

.diff-before {
  border-inline-start: 1px solid var(--stroke-default);
  background: var(--ep-color-danger-light-9);
  color: var(--ink-primary);
}

.diff-after {
  border-inline-start: 1px solid var(--stroke-default);
  background: var(--ep-color-success-light-9);
  color: var(--ink-primary);
}
</style>
