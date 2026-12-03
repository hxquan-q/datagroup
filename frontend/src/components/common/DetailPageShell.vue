<script setup lang="ts">
import { inject, onBeforeUnmount, watchEffect } from "vue";
import { workspaceBreadcrumbs, type WorkspaceBreadcrumb } from "~/composables/workspaceBreadcrumbs";

export type DetailBreadcrumbItem = WorkspaceBreadcrumb;

const props = defineProps<{
  breadcrumbs: DetailBreadcrumbItem[];
  title?: string;
  description?: string;
}>();

const headerBreadcrumbs = inject(workspaceBreadcrumbs);
watchEffect(() => {
  if (headerBreadcrumbs) headerBreadcrumbs.value = props.breadcrumbs;
});
onBeforeUnmount(() => {
  if (headerBreadcrumbs?.value === props.breadcrumbs) headerBreadcrumbs.value = [];
});
</script>

<template>
  <header class="detail-shell">
    <div class="detail-shell-main">
      <el-breadcrumb separator="/" class="detail-shell-breadcrumb">
        <el-breadcrumb-item
          v-for="(item, index) in breadcrumbs"
          :key="`${item.label}-${index}`"
          :to="item.to"
        >
          {{ item.label }}
        </el-breadcrumb-item>
      </el-breadcrumb>

      <div v-if="title || $slots.badges" class="detail-shell-title-row">
        <h1 v-if="title">{{ title }}</h1>
        <slot name="badges" />
      </div>

      <p v-if="description" class="detail-shell-description">{{ description }}</p>
      <div v-if="$slots.meta" class="detail-shell-meta">
        <slot name="meta" />
      </div>
    </div>

    <div v-if="$slots.actions" class="detail-shell-actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.detail-shell {
  display: flex;
  flex-shrink: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 2px 2px 0;
  border: 0;
  background: transparent;
  box-shadow: none;
}

.detail-shell-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.detail-shell-breadcrumb {
  max-width: 100%;
  font-size: 12px;
}

@media (width >= 768px) {
  .detail-shell-breadcrumb {
    display: none;
  }
}

.detail-shell-breadcrumb :deep(.ep-breadcrumb__inner) {
  display: inline-block;
  /* el-breadcrumb 的 line-height 是 1，截断时会裁掉下划线等下伸部分 */
  line-height: 20px;
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: bottom;
  white-space: nowrap;
}

.detail-shell-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.detail-shell-title-row h1 {
  margin: 0;
  color: var(--ep-text-color-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.03em;
  line-height: 1.25;
  overflow-wrap: anywhere;
}

.detail-shell-description {
  margin: 0;
  color: var(--ep-text-color-secondary);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.detail-shell-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  min-width: 0;
  gap: 8px 14px;
  color: var(--ep-text-color-secondary);
  font-size: 12px;
}

.detail-shell-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;

  :deep(.ep-button + .ep-button) {
    margin-inline-start: 0;
  }
}

@media (max-width: 768px) {
  .detail-shell {
    flex-direction: column;
    padding: 2px 2px 0;
  }

  .detail-shell-main {
    width: 100%;
  }

  .detail-shell-actions {
    width: 100%;
    justify-content: flex-start;
  }
}
</style>
