<script setup lang="ts">
import { useSlots } from "vue";
import PageSection from "./PageSection.vue";

/**
 * The shell of a content panel: its frame, its heading and its description.
 *
 * A panel is one frame plus one `PageSection` heading, so pages never hand-style a title row.
 * Without a title or an actions slot the shell only frames the content, for a panel that owns
 * its own head.
 */
const props = defineProps<{
  /** Panel heading; omit it when the content brings its own head. */
  title?: string;
  /** Supporting line under the heading. */
  description?: string;
  /** Heading level of the panel title. */
  level?: 2 | 3;
  /** `card` is a collection card with the card radius and shadow, `surface` a work panel. */
  variant?: "surface" | "card";
  /** Root element; `div` when the panel sits in a list or a grid track of its own. */
  as?: "section" | "div";
}>();

const slots = useSlots();
const headed = () => Boolean(props.title || props.description || slots.actions);
</script>

<template>
  <component
    :is="props.as ?? 'section'"
    :class="variant === 'card' ? 'object-card' : 'work-surface'"
  >
    <PageSection
      v-if="headed()"
      :title="props.title"
      :description="props.description"
      :level="props.level"
    >
      <template v-if="$slots.actions" #actions>
        <slot name="actions" />
      </template>
      <slot />
    </PageSection>
    <slot v-else />
  </component>
</template>
