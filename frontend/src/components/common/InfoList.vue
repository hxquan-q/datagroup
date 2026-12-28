<script setup lang="ts">
import { useI18n } from "vue-i18n";
import CopyButton from "./CopyButton.vue";

export interface InfoListItem {
  key: string;
  label: string;
  value?: string | number | null;
  mono?: boolean;
  copyable?: boolean;
  /** Show the full value over several lines instead of truncating it. */
  wrap?: boolean;
}

withDefaults(defineProps<{ items: InfoListItem[]; layout?: "stack" | "inline" }>(), {
  layout: "stack",
});

const { t } = useI18n();

function display(value: InfoListItem["value"]) {
  return value == null || value === "" ? "—" : String(value);
}
</script>

<template>
  <dl class="info-list" :data-layout="layout">
    <div v-for="item in items" :key="item.key" class="info-list-item">
      <dt>{{ item.label }}</dt>
      <dd>
        <slot :name="item.key" :item="item">
          <span
            class="info-list-value"
            :class="{ 'font-mono text-xs': item.mono, 'info-list-value-wrap': item.wrap }"
            :title="display(item.value)"
          >
            {{ display(item.value) }}
          </span>
          <CopyButton
            v-if="item.copyable && item.value != null && item.value !== ''"
            :text="String(item.value)"
            :label="t('common.copyNamed', { name: item.label })"
          />
        </slot>
      </dd>
    </div>
  </dl>
</template>

<style scoped>
.info-list {
  margin: 0;
}

.info-list[data-layout="stack"] {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 8px 16px;
}

.info-list[data-layout="stack"] .info-list-item {
  display: contents;
}

.info-list[data-layout="inline"] {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 32px;
}

.detail-shell-meta .info-list[data-layout="inline"] {
  gap: 4px 16px;
}
.info-list[data-layout="inline"] .info-list-item {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 10px;
}

.info-list dt {
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  line-height: 22px;
}

.info-list dd {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 4px;
  margin: 0;
  color: var(--ep-text-color-primary);
  line-height: 22px;
}

.info-list-value {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.info-list-value-wrap {
  overflow-wrap: anywhere;
  white-space: normal;
}
</style>
