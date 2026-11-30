<script setup lang="ts">
defineProps<{ label: string; identifier?: string }>();
defineEmits<{ open: [] }>();
</script>

<template>
  <div class="flex min-w-0 items-center gap-2" @click.stop>
    <el-button
      link
      type="primary"
      class="identity-label !justify-start !p-0 cursor-pointer font-medium"
      :title="label"
      @click="$emit('open')"
    >
      <span class="block truncate">{{ label }}</span>
    </el-button>
    <span
      v-if="identifier"
      class="min-w-0 truncate font-mono text-xs text-[var(--ep-text-color-placeholder)]"
      :title="identifier"
    >
      {{ identifier }}
    </span>
  </div>
</template>

<style scoped>
.identity-label {
  flex-shrink: 0;
  min-width: 0;
  max-width: 80%;
}

.identity-label:only-child {
  max-width: 100%;
}

.identity-label > :deep(span) {
  display: block;
  min-width: 0;
}
</style>
