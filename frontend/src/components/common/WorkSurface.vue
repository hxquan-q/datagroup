<script setup lang="ts">
import { useSlots } from "vue";
import PageSection from "./PageSection.vue";

/**
 * The shell of a content panel: its frame, its heading and its description.
 *
 * A panel is one frame plus one `PageSection` heading, so pages never hand-style a title row.
 * A headed panel's frame is a `div` around the `PageSection`, which is the panel's one section,
 * and its content stacks in a body with the same gap as the frame's own children. Without a
 * title, a description or an actions slot the shell only frames the content, for a panel that
 * owns its own head.
 */
const props = defineProps<{
  /** Panel heading; omit it when the content brings its own head. */
  title?: string;
  /** Supporting line under the heading. */
  description?: string;
  /** Heading level of the panel title. */
  level?: 2 | 3;
  /** The title can take programmatic focus. */
  focusableTitle?: boolean;
  /** `card` is a collection card with the card radius and shadow, `surface` a work panel. */
  variant?: "surface" | "card";
  /** Tighter insets and intervals for short forms and operational sections. */
  density?: "compact";
  /** Occupies the full content lane of a section-based editor. */
  fillAvailable?: boolean;
  /** Root element of a headless panel; `div` when it sits in a list or a grid track of its own. */
  as?: "section" | "div";
}>();

const slots = useSlots();
const headed = () => Boolean(props.title || props.description || slots.actions);
</script>

<template>
  <component
    :is="headed() ? 'div' : (props.as ?? 'section')"
    :class="[
      variant === 'card' ? 'object-card' : 'work-surface',
      { 'work-surface--compact': density === 'compact', 'work-surface--fill': fillAvailable },
    ]"
  >
    <PageSection
      v-if="headed()"
      :title="props.title"
      :description="props.description"
      :level="props.level"
      :focusable-title="props.focusableTitle"
    >
      <template v-if="$slots.actions" #actions>
        <slot name="actions" />
      </template>
      <div class="work-surface-body">
        <slot />
      </div>
    </PageSection>
    <slot v-else />
  </component>
</template>

<style scoped>
/* Matches the 16px gap that `.work-surface` and `.object-card` put between their children. */
.work-surface-body {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 16px;
}

/* Compact callers keep the same surface and heading hierarchy. */
.work-surface--compact {
  gap: 12px;
  padding: 16px;
}

.work-surface--compact > :deep(.page-section > .page-section-header) {
  margin-bottom: 8px;
}

/* Headless work surfaces use dividers, not a second frame, between their sections. */
.work-surface--compact > :deep(.page-section + .page-section) {
  margin-top: 0;
  padding-top: 12px;
}

.work-surface--compact .work-surface-body {
  gap: 12px;
}

/* A link keeps the width of its label, and the action bar takes its spacing from the gap. */
.work-surface-body > :deep(.surface-link) {
  align-self: flex-start;
}

.work-surface-body > :deep(.form-action-bar) {
  margin-top: 0;
}
</style>
