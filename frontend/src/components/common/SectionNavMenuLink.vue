<script setup lang="ts">
import { Check } from "@lucide/vue";
import { DropdownMenuItem } from "~/components/ui/dropdown-menu";
import type { SectionNavItem } from "./SectionNav.vue";

defineProps<{ item: SectionNavItem; active: boolean; compact?: boolean }>();
</script>

<template>
  <DropdownMenuItem as-child>
    <RouterLink
      :to="item.to"
      class="section-menu-link"
      :class="{ 'section-menu-link--compact': compact }"
      :aria-current="active ? 'page' : undefined"
    >
      <Check :class="{ invisible: !active }" :size="16" :stroke-width="1.75" aria-hidden="true" />
      <span class="section-menu-label">{{ item.label }}</span>
      <span v-if="item.badge !== undefined" class="section-menu-badge">{{ item.badge }}</span>
    </RouterLink>
  </DropdownMenuItem>
</template>

<style scoped>
.section-menu-link {
  min-block-size: var(--list-row-height);
  cursor: pointer;
  color: var(--ink-primary);
  text-decoration: none;
}
.section-menu-link--compact {
  min-block-size: 32px;
}
.section-menu-link[aria-current="page"] {
  font-weight: 600;
}
.section-menu-label {
  min-inline-size: 0;
  flex: 1;
  overflow-wrap: anywhere;
}
.section-menu-badge {
  flex: 0 0 auto;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}
</style>
