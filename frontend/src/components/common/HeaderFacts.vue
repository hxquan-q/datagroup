<script setup lang="ts">
export interface HeaderFact {
  key: string;
  label: string;
  value: string | number;
  mono?: boolean;
}

withDefaults(defineProps<{ items: HeaderFact[]; size?: "default" | "large" }>(), {
  size: "default",
});
</script>

<template>
  <dl class="header-facts" :data-size="size">
    <div v-for="item in items" :key="item.key" class="header-fact">
      <dt>{{ item.label }}</dt>
      <dd :class="{ 'is-mono': item.mono }" :title="String(item.value)">{{ item.value }}</dd>
    </div>
  </dl>
</template>

<style scoped>
.header-facts {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 32px;
  margin: 0;
}

.header-fact {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 10px;
}

.header-fact dt {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.header-fact dd {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-fact dd.is-mono {
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
}

.header-facts[data-size="large"] .header-fact dt {
  font-size: var(--font-size-body);
}

.header-facts[data-size="large"] .header-fact dd {
  font-size: var(--font-size-section);
  font-weight: 600;
}
</style>
