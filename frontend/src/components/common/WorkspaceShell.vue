<script setup lang="ts">
import { useTemplateRef, type ComponentPublicInstance } from "vue";
import ListPageShell from "./ListPageShell.vue";
import SectionWorkspace from "./SectionWorkspace.vue";

withDefaults(
  defineProps<{
    /** Reuse the standard compact list heading instead of a supplied detail header. */
    catalogTitle?: string;
    /** Loading/failed resource stays visible without reserving a non-existent navigation pane. */
    ready?: boolean;
    contentClass?: string;
    navigationCollapsed?: boolean;
  }>(),
  { ready: true, catalogTitle: undefined, contentClass: undefined },
);
defineSlots<{
  header?(): unknown;
  state?(): unknown;
  navigation(): unknown;
  default(): unknown;
}>();

const root = useTemplateRef<HTMLElement | ComponentPublicInstance>("root");
function focusHeading() {
  const instance = root.value;
  const node =
    instance instanceof HTMLElement ? instance : (instance?.$el as HTMLElement | undefined);
  node?.querySelector<HTMLElement>('h1[tabindex="-1"]')?.focus();
}
defineExpose({ focusHeading });
</script>

<template>
  <component
    :is="catalogTitle === undefined ? 'div' : ListPageShell"
    ref="root"
    :title="catalogTitle"
    :dock-heading="catalogTitle !== undefined"
    class="sectioned-workspace"
    :class="{ 'workspace-page flex-1': catalogTitle === undefined }"
    data-workspace-shell
  >
    <slot name="header" />
    <SectionWorkspace
      v-if="ready"
      :content-class="contentClass"
      :navigation-collapsed="navigationCollapsed"
    >
      <template #navigation><slot name="navigation" /></template>
      <slot />
    </SectionWorkspace>
    <slot v-else name="state" />
  </component>
</template>
