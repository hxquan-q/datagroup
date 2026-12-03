<script setup lang="ts">
import { toRef } from "vue";
import { useI18n } from "vue-i18n";
import { useRouter, type RouteLocationRaw } from "vue-router";
import type { WorkspaceBreadcrumb } from "~/composables/workspaceBreadcrumbs";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";

/**
 * Full-page editor for one object that lives under a parent page (a metric of a
 * subject, a tool of a service). Cancel returns to `back`; unsaved edits are
 * confirmed before any navigation away.
 */
const props = withDefaults(
  defineProps<{
    breadcrumbs: WorkspaceBreadcrumb[];
    title: string;
    back: RouteLocationRaw;
    dirty: boolean;
    saving?: boolean;
    loading?: boolean;
    loadFailed?: boolean;
    saveDisabled?: boolean;
    /** Creating a new object: cancel replaces the history entry so Back does not reopen a blank form. */
    creating?: boolean;
  }>(),
  { saving: false, loading: false, loadFailed: false, saveDisabled: false, creating: false },
);
const emit = defineEmits<{ save: []; retry: [] }>();

const { t } = useI18n();
const router = useRouter();
useLeaveGuard(toRef(props, "dirty"));

const cancel = () => (props.creating ? router.replace(props.back) : router.push(props.back));
</script>

<template>
  <ListPageShell class="editor-page">
    <template #heading>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="title">
        <template v-if="$slots.meta" #meta>
          <slot name="meta" />
        </template>
        <template #actions>
          <el-button round @click="cancel">{{ t("common.cancel") }}</el-button>
          <el-button
            round
            type="primary"
            :loading="saving"
            :disabled="loading || loadFailed || saveDisabled"
            @click="emit('save')"
          >
            {{ t("common.save") }}
          </el-button>
        </template>
      </DetailPageShell>
    </template>

    <section v-loading="loading" class="editor-workbench">
      <el-empty v-if="loadFailed" class="editor-state" :description="t('common.loadFailed')">
        <el-button round @click="emit('retry')">{{ t("common.refresh") }}</el-button>
      </el-empty>
      <div v-else-if="!loading" class="editor-grid">
        <div class="editor-main">
          <slot />
        </div>
        <div v-if="$slots.aside" class="editor-divider" aria-hidden="true" />
        <aside v-if="$slots.aside" class="editor-aside">
          <slot name="aside" />
        </aside>
      </div>
    </section>
  </ListPageShell>
</template>

<style scoped>
.editor-page {
  height: 100%;
}

.editor-page :deep(.detail-shell-title-row h1) {
  font-size: 24px;
  letter-spacing: -0.02em;
}

.editor-workbench {
  display: flex;
  flex: 1;
  min-height: 480px;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-workbench);
  background: var(--ep-bg-color);
}

.editor-grid {
  display: grid;
  flex: 1;
  min-height: 0;
  grid-template-columns: minmax(0, 8fr) 1px minmax(0, 4fr);
}

.editor-grid:not(:has(.editor-aside)) {
  grid-template-columns: minmax(0, 1fr);
}

.editor-main,
.editor-aside {
  min-height: 0;
  padding: 24px;
  overflow-y: auto;
}

.editor-divider {
  background: var(--stroke-default);
}

.editor-state {
  flex: 1;
}

@media (width < 1024px) {
  .editor-page {
    height: auto;
  }

  .editor-workbench {
    min-height: 0;
    overflow: visible;
  }

  .editor-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .editor-main,
  .editor-aside {
    overflow: visible;
  }

  .editor-divider {
    height: 1px;
  }
}

@media (width < 768px) {
  .editor-main,
  .editor-aside {
    padding: 16px;
  }
}
</style>
