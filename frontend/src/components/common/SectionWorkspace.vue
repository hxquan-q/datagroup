<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";
import { useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";

defineProps<{ contentClass?: string }>();
const { t } = useI18n();
const route = useRoute();
const content = useTemplateRef<HTMLElement>("content");
const ownsContentScroll = useMediaQuery("(width >= 768px) and (height >= 32rem)");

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
  <div class="section-layout">
    <slot name="navigation" />
    <div
      ref="content"
      class="section-workspace-content"
      :class="contentClass"
      :data-section-scroll="ownsContentScroll || undefined"
      :role="ownsContentScroll ? 'region' : undefined"
      :aria-label="ownsContentScroll ? t('common.workspaceSectionContent') : undefined"
      :tabindex="ownsContentScroll ? 0 : undefined"
    >
      <slot />
    </div>
  </div>
</template>
