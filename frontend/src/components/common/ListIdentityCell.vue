<script setup lang="ts">
import { useI18n } from "vue-i18n";
import CopyButton from "./CopyButton.vue";

defineProps<{ label: string; identifier?: string; copyableLabel?: boolean }>();
defineEmits<{ open: [] }>();

const { t } = useI18n();
</script>

<template>
  <div class="identity-cell" @click.stop>
    <div class="identity-name">
      <el-button
        link
        type="primary"
        class="identity-label !justify-start !p-0 cursor-pointer font-medium"
        :title="label"
        @click="$emit('open')"
      >
        <span class="block truncate">{{ label }}</span>
      </el-button>
      <CopyButton
        v-if="copyableLabel"
        class="identity-name-copy"
        :text="label"
        :label="t('common.copyNamed', { name: label })"
      />
    </div>
    <div v-if="identifier || $slots.meta" class="identity-meta">
      <slot name="meta" />
      <template v-if="identifier">
        <span class="min-w-0 truncate font-mono" :title="identifier">{{ identifier }}</span>
        <CopyButton :text="identifier" />
      </template>
    </div>
  </div>
</template>

<style scoped>
.identity-cell {
  display: flex;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
}

.identity-name {
  display: flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 4px;
}

.identity-label {
  max-width: 100%;
  min-width: 0;
  height: auto;
}

.identity-label > :deep(span) {
  display: block;
  min-width: 0;
}

.identity-name-copy {
  opacity: 0;
  transition: opacity var(--xiaoai-motion);
}

.identity-cell:hover .identity-name-copy,
.identity-name-copy:focus-visible,
.identity-name-copy[data-copied] {
  opacity: 1;
}

.identity-meta {
  display: flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 4px;
  color: var(--ep-text-color-placeholder);
  font-size: 12px;
  line-height: 18px;
}
</style>
