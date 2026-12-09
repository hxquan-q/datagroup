<script setup lang="ts">
import { useElementSize } from "@vueuse/core";
import { computed, useTemplateRef } from "vue";
import type { FormItemProps } from "element-plus";

const props = defineProps<{
  /** Use Element Plus' native label positioning when the children are ElFormItems. */
  elementPlus?: boolean;
}>();
const rows = useTemplateRef<HTMLElement>("rows");
const { width } = useElementSize(rows);
const formItemProps = computed<Pick<FormItemProps, "labelPosition" | "labelWidth">>(() => ({
  labelPosition: !props.elementPlus ? "" : width.value >= 512 ? "left" : "top",
  labelWidth:
    props.elementPlus && width.value >= 512 ? "var(--form-field-label-inline-size)" : undefined,
}));
</script>

<template>
  <div ref="rows" class="form-field-rows" :class="{ 'form-field-rows--element-plus': elementPlus }">
    <slot :form-item-props="formItemProps" />
  </div>
</template>

<style scoped>
.form-field-rows {
  --form-field-label-inline-size: 9rem;
  --form-field-row-spacing: 12px;

  min-inline-size: 0;
  container: form-fields / inline-size;
}

.form-field-rows--element-plus > :deep(.ep-form-item) {
  margin: 0;
  padding-block: var(--form-field-row-spacing);
}

.form-field-rows--element-plus > :deep(.ep-form-item + .ep-form-item) {
  border-block-start: 1px solid var(--stroke-default);
}

/* A translated label can wrap; reserve that text's actual height within its own row. */
.form-field-rows--element-plus :deep(.ep-form-item--label-left .ep-form-item__label) {
  display: block;
  block-size: auto;
  min-block-size: 32px;
  padding-block: 6px;
  overflow-wrap: anywhere;
  line-height: 1.4;
  text-align: start;
}

/* Keep Element Plus' own message in the row's flow, even when the translated error wraps. */
.form-field-rows--element-plus :deep(.ep-form-item__error) {
  position: static;
  flex-basis: 100%;
  line-height: 1.4;
}
</style>
