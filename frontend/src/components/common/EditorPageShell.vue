<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription, EmptyContent } from "~/components/ui/empty";
import { toRef } from "vue";
import { useI18n } from "vue-i18n";
import { useRouter, type RouteLocationRaw } from "vue-router";
import type { WorkspaceBreadcrumb } from "~/composables/workspaceBreadcrumbs";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import { Button } from "~/components/ui/button";
import { LoaderCircle } from "@lucide/vue";

/**
 * Full-page editor for one object that lives under a parent page (a metric of a
 * subject, a tool of a service). Cancel returns to `back`; unsaved edits are
 * confirmed before any navigation away.
 */
const props = withDefaults(
  defineProps<{
    breadcrumbs: WorkspaceBreadcrumb[];
    title: string;
    footerActions?: boolean;
    back: RouteLocationRaw;
    dirty: boolean;
    saving?: boolean;
    loading?: boolean;
    loadFailed?: boolean;
    saveDisabled?: boolean;
    /** Creating a new object: cancel replaces the history entry so Back does not reopen a blank form. */
    creating?: boolean;
  }>(),
  {
    saving: false,
    loading: false,
    loadFailed: false,
    saveDisabled: false,
    creating: false,
  },
);
const emit = defineEmits<{ save: []; retry: [] }>();

const { t } = useI18n();
const router = useRouter();
useLeaveGuard(toRef(props, "dirty"));

const cancel = () => (props.creating ? router.replace(props.back) : router.push(props.back));
</script>

<template>
  <ListPageShell class="editor-page" :class="{ 'editor-page-document': footerActions }">
    <template #heading>
      <DetailPageShell :breadcrumbs="breadcrumbs" :title="title">
        <template v-if="$slots.meta" #meta>
          <slot name="meta" />
        </template>
        <template v-if="!footerActions" #actions>
          <Button type="button" variant="outline" @click="cancel">{{ t("common.cancel") }}</Button>
          <Button
            type="button"
            :disabled="saving || loading || loadFailed || saveDisabled"
            @click="emit('save')"
            ><LoaderCircle
              v-if="saving"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("common.save") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>

    <section v-loading="loading" class="editor-workbench">
      <Empty v-if="loadFailed" class="editor-state"
        ><EmptyHeader
          ><EmptyDescription>{{ t("common.loadFailed") }}</EmptyDescription></EmptyHeader
        ><EmptyContent>
          <Button type="button" variant="outline" @click="emit('retry')">{{
            t("common.refresh")
          }}</Button>
        </EmptyContent></Empty
      >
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
    <div v-if="footerActions" class="editor-footer">
      <div class="editor-footer-meta">
        <FormActionBar :dirty="dirty">
          <slot name="footer-status" />
        </FormActionBar>
      </div>
      <div class="editor-footer-actions">
        <Button type="button" variant="outline" :disabled="saving" @click="cancel">{{
          t("common.cancel")
        }}</Button>
        <Button
          type="button"
          :disabled="saving || loading || loadFailed || saveDisabled"
          :aria-busy="saving || undefined"
          @click="emit('save')"
        >
          <LoaderCircle v-if="saving" :size="15" class="animate-spin" aria-hidden="true" />
          {{ t("common.save") }}
        </Button>
      </div>
    </div>
  </ListPageShell>
</template>

<style scoped>
.editor-page {
  height: 100%;
}

.editor-workbench {
  display: flex;
  flex: 1;
  min-height: 480px;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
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
  min-width: 0;
  min-height: 0;
  padding: 24px;
  overflow-y: auto;
}

@media (width >= 1024px) {
  .editor-aside {
    background: var(--surface-subtle);
  }
}

.editor-divider {
  background: var(--stroke-default);
}

.editor-state {
  flex: 1;
}

.editor-page-document {
  height: auto;
}

.editor-page-document .editor-workbench {
  flex: none;
  min-height: 280px;
  overflow: visible;
}

.editor-page-document .editor-grid:has(.editor-aside) {
  grid-template-columns: minmax(0, 1fr) 1px minmax(220px, 290px);
}

.editor-page-document .editor-main,
.editor-page-document .editor-aside {
  overflow: visible;
}

.editor-footer {
  z-index: 2;
  position: sticky;
  bottom: 0;
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 12px;
  padding: 8px 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}
.editor-footer-meta {
  min-width: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.editor-footer-meta :deep(.form-action-bar) {
  margin: 0;
}
.editor-footer-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  margin-inline-start: auto;
}

@media (width < 1024px) {
  .editor-page-document .editor-grid:has(.editor-aside) {
    grid-template-columns: minmax(0, 1fr);
  }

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
  .editor-footer {
    padding-block-end: max(8px, env(safe-area-inset-bottom));
  }
  .editor-footer-actions :deep(button) {
    min-height: 40px;
  }

  .editor-main,
  .editor-aside {
    padding: 16px;
  }
}
</style>
