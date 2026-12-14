<script setup lang="ts">
import { useTemplateRef, type ComponentPublicInstance } from "vue";
import { responsiveTable as vResponsiveTable } from "~/composables/responsiveTable";

defineProps<{
  rail?: boolean;
  /** The assistant currently owns the reading surface. Keep the workspace at the same position. */
  contentPaused?: boolean;
}>();
defineSlots<{
  header(): unknown;
  navigation?(): unknown;
  default(): unknown;
  auxiliary?(): unknown;
}>();

const mainComponent = useTemplateRef<ComponentPublicInstance>("mainComponent");

function resetContent({ preserveAnchor = false } = {}) {
  const main = mainComponent.value?.$el as HTMLElement | undefined;
  main?.scrollTo({ top: 0 });
  if (!preserveAnchor) {
    main?.querySelector<HTMLElement>("[data-section-scroll]")?.scrollTo({ top: 0 });
  }
}

defineExpose({ resetContent });
</script>

<template>
  <el-container
    v-responsive-table
    direction="vertical"
    class="app-shell"
    :class="{ 'console-rail': rail, 'assistant-content-active': contentPaused }"
    data-app-shell
  >
    <slot name="header" />
    <el-container class="app-body" direction="horizontal">
      <slot name="navigation" />
      <el-main
        id="main-content"
        ref="mainComponent"
        tabindex="-1"
        class="app-main"
        :inert="contentPaused || undefined"
      >
        <slot />
      </el-main>
      <slot name="auxiliary" />
    </el-container>
  </el-container>
</template>

<style>
.app-shell {
  --console-sidebar-size: var(--console-sidebar-expanded);
  display: flex;
  height: 100dvh;
  flex-direction: column;
  overflow: clip;
  background: var(--xiaoai-canvas);
}

.app-body {
  display: flex;
  flex: 1;
  min-height: 0;
  overflow: clip;
}

.app-shell.console-rail {
  --console-sidebar-size: var(--console-sidebar-rail);
}

.app-shell:has([data-docked-history]) {
  --console-sidebar-size: 272px;
}

.app-shell:has(#workspace-title > .page-heading) {
  --console-topbar-size: 64px;
}

#workspace-title > .page-heading {
  flex: 1 1 auto;
  min-width: 0;
  align-items: center;
  padding-inline-end: 16px;
  border-inline-end: 1px solid var(--stroke-default);
}

#workspace-title > .page-heading h1 {
  font-size: var(--font-size-page);
  line-height: 1.25;
}

.app-main.ep-main {
  padding: 0;
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  background: var(--xiaoai-canvas);
  outline: none;
}
/* Section workspaces provide their own content lane; the outer landmark never scrolls too. */
.app-main.ep-main:has(> .sectioned-workspace > .section-layout) {
  overflow: clip;
}

/* An object workbench supplies its own existing catalog and detail data lanes on desktop.
   Without a usable catalog (or on a phone), the app main keeps natural document flow. */
@media (width >= 768px) {
  .app-main.ep-main:has(> [data-object-workbench][data-workbench-filled]) {
    overflow: clip;
  }
}

/* Keep the current page's position while the assistant is the only active reading pane. */
.assistant-content-active .app-main:not(:has(> .sectioned-workspace > .section-layout)),
.assistant-content-active .section-workspace-content,
.assistant-content-active [data-catalog-content],
.assistant-content-active [data-master-detail-body] {
  overflow-y: hidden;
}
</style>
