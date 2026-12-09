<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { SearchX } from "@lucide/vue";
import {
  Empty,
  EmptyDescription,
  EmptyHeader,
  EmptyMedia,
  EmptyTitle,
} from "~/components/ui/empty";

const { t } = useI18n();
</script>

<template>
  <Empty class="py-6">
    <EmptyHeader>
      <EmptyMedia>
        <SearchX :size="20" :stroke-width="1.5" aria-hidden="true" />
      </EmptyMedia>
      <EmptyTitle>{{ t("mcpService.tool.emptySearch") }}</EmptyTitle>
      <EmptyDescription>{{ t("mcpService.tool.filters.emptyHint") }}</EmptyDescription>
    </EmptyHeader>
  </Empty>
</template>
