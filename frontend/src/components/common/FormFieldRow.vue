<script setup lang="ts">
import { computed, useId } from "vue";
import { Label } from "~/components/ui/label";

const props = defineProps<{
  label: string;
  controlId?: string;
  required?: boolean;
  help?: string;
  error?: string;
  /** A group such as aliases or radio buttons is named by the row, not a single input. */
  group?: boolean;
}>();

const generated = useId();
const id = computed(() => props.controlId ?? generated);
const labelId = computed(() => `${id.value}-label`);
const helpId = computed(() => `${id.value}-help`);
const errorId = computed(() => `${id.value}-error`);
const describedBy = computed(
  () =>
    [props.help ? helpId.value : "", props.error ? errorId.value : ""].filter(Boolean).join(" ") ||
    undefined,
);
</script>

<template>
  <div class="form-field-row">
    <span v-if="group" :id="labelId" class="form-field-row-label">{{ label }}</span>
    <Label v-else :for="id" class="form-field-row-label">
      {{ label }}
      <span v-if="required" class="form-field-row-required" aria-hidden="true">*</span>
    </Label>
    <div
      class="form-field-row-content"
      :role="group ? 'group' : undefined"
      :aria-labelledby="group ? labelId : undefined"
      :aria-describedby="group ? describedBy : undefined"
    >
      <slot :id="id" :described-by="describedBy" :invalid="Boolean(error)" />
      <p v-if="help" :id="helpId" class="form-field-row-help">{{ help }}</p>
      <p v-if="error" :id="errorId" class="form-field-row-error" role="alert">{{ error }}</p>
    </div>
  </div>
</template>

<style scoped>
.form-field-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 6px 16px;
  align-items: start;
  padding-block: var(--form-field-row-spacing, 12px);
}

.form-field-row + .form-field-row {
  border-block-start: 1px solid var(--stroke-default);
}

.form-field-row-label {
  display: flex;
  align-items: baseline;
  gap: 4px;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 1.4;
}

.form-field-row-content {
  min-inline-size: 0;
}

.form-field-row-help,
.form-field-row-error {
  margin: 6px 0 0;
  font-size: var(--font-size-support);
}

.form-field-row-help {
  color: var(--ink-secondary);
}

.form-field-row-required,
.form-field-row-error {
  color: var(--status-danger);
}

@container form-fields (width >= 32rem) {
  .form-field-row {
    grid-template-columns: minmax(7rem, var(--form-field-label-inline-size, 9rem)) minmax(0, 1fr);
  }

  .form-field-row-label {
    padding-block-start: 5px;
  }
}
</style>
