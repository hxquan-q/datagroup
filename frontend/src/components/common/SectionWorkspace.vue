<script setup lang="ts">
import { provide, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { claimSectionWorkspaceBodies } from "./sectionWorkspaceBodies";

defineProps<{ contentClass?: string; navigationCollapsed?: boolean }>();
const { t } = useI18n();
const route = useRoute();
const content = useTemplateRef<HTMLElement>("content");
const claims = ref(0);
provide(claimSectionWorkspaceBodies, () => {
  claims.value++;
  let active = true;
  return () => {
    if (active) claims.value--;
    active = false;
  };
});

// History traversal can clear a heading's focus after the route renders. Recover only an
// explicit anchor inside this workspace while focus is still in the document background.
watch(
  [() => route.path, () => route.hash, content],
  ([path, hash, pane], _previous, onCleanup) => {
    if (!hash || !pane) return;
    const frame = requestAnimationFrame(() => {
      if (route.path !== path || route.hash !== hash || document.activeElement !== document.body)
        return;
      const anchor = document.getElementById(hash.slice(1));
      if (!anchor || !pane.contains(anchor)) return;
      const target = anchor.matches("h2, h3, [tabindex]")
        ? anchor
        : anchor.querySelector<HTMLElement>("h2, h3");
      if (!target || !target.getClientRects().length) return;
      if (!target.hasAttribute("tabindex")) target.tabIndex = -1;
      target.focus({ preventScroll: true });
      target.scrollIntoView({ block: "nearest" });
    });
    onCleanup(() => cancelAnimationFrame(frame));
  },
  { flush: "post", immediate: true },
);
</script>

<template>
  <div class="section-layout" :class="{ 'navigation-collapsed': navigationCollapsed }">
    <slot name="navigation" />
    <div
      ref="content"
      class="section-workspace-content"
      :class="contentClass"
      :data-section-scroll="claims === 0 || undefined"
      :data-section-bounded-content="claims > 0 || undefined"
      :role="claims === 0 ? 'region' : undefined"
      :aria-label="claims === 0 ? t('common.workspaceSectionContent') : undefined"
      :tabindex="claims === 0 ? 0 : undefined"
    >
      <slot />
    </div>
  </div>
</template>

<style scoped>
@media (width >= 768px) {
  .section-layout.navigation-collapsed {
    grid-template-columns: minmax(0, 1fr);
  }

  .section-layout.navigation-collapsed > :deep([data-section-navigation-frame]) {
    display: none;
  }
}
</style>
