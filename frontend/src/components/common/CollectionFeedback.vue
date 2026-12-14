<script setup lang="ts">
import { CircleAlert, PackageOpen, SearchX, Table2 } from "@lucide/vue";
import {
  Empty,
  EmptyContent,
  EmptyDescription,
  EmptyHeader,
  EmptyMedia,
  EmptyTitle,
} from "~/components/ui/empty";

defineProps<{
  kind: "empty" | "filtered" | "match" | "error";
  title: string;
  description: string;
  announce?: boolean;
}>();
const icons = { empty: PackageOpen, filtered: SearchX, match: Table2, error: CircleAlert };
</script>

<template>
  <Empty class="collection-feedback">
    <EmptyHeader :role="announce ? 'alert' : undefined">
      <EmptyMedia>
        <component
          :is="icons[kind]"
          class="collection-feedback-icon"
          :data-kind="kind"
          :size="24"
          :stroke-width="1.5"
          aria-hidden="true"
        />
      </EmptyMedia>
      <EmptyTitle class="collection-feedback-title" role="heading" aria-level="2">{{
        title
      }}</EmptyTitle>
      <EmptyDescription>{{ description }}</EmptyDescription>
    </EmptyHeader>
    <EmptyContent v-if="$slots.default"><slot /></EmptyContent>
  </Empty>
</template>

<style scoped>
.collection-feedback {
  min-height: 204px;
  padding: 24px 16px;
}
.collection-feedback-icon {
  color: var(--ink-secondary);
}
.collection-feedback-icon[data-kind="error"] {
  color: var(--status-danger);
}
.collection-feedback-title {
  font-weight: 600;
}
</style>
