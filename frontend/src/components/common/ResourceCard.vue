<script setup lang="ts">
import { ArrowUpRight } from "@lucide/vue";
import type { RouteLocationRaw } from "vue-router";

/**
 * A collection card that opens one object. It is a link, so it keeps middle-click,
 * copy-link and keyboard activation; the body carries the two-line identity and the
 * trailing arrow marks where the card goes.
 */
defineProps<{
  /** Destination of the card. */
  to: RouteLocationRaw;
}>();
</script>

<template>
  <RouterLink :to="to" class="resource-card">
    <div class="card-topline">
      <span class="card-icon">
        <slot name="icon" />
      </span>
      <span class="card-arrow" aria-hidden="true">
        <ArrowUpRight :size="17" :stroke-width="1.75" aria-hidden="true" />
      </span>
    </div>
    <slot />
  </RouterLink>
</template>
