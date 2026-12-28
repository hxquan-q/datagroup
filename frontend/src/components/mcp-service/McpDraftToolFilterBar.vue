<script setup lang="ts">
import { computed, nextTick, useId } from "vue";
import { useI18n } from "vue-i18n";
import { Search } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { readDraftToolActivation, type DraftToolActivation } from "./mcp-draft-tool-filter";

const props = defineProps<{ matches: number; total: number }>();
const search = defineModel<string>("search", { required: true });
const activation = defineModel<DraftToolActivation>("activation", { required: true });
const { t } = useI18n();
const searchId = useId();
const changed = computed(() => Boolean(search.value) || activation.value !== "all");
const summary = computed(() =>
  t("mcpService.tool.filters.summary", { count: props.matches, total: props.total }),
);

async function clear() {
  search.value = "";
  activation.value = "all";
  await nextTick();
  document.getElementById(searchId)?.focus();
}
</script>

<template>
  <div class="draft-tool-filters">
    <div class="draft-tool-search">
      <label :for="searchId" class="sr-only">{{ t("mcpService.tool.filters.search") }}</label>
      <Search :size="15" :stroke-width="1.75" aria-hidden="true" />
      <Input
        :id="searchId"
        v-model="search"
        type="search"
        :placeholder="t('mcpService.tool.searchPlaceholder')"
      />
    </div>
    <Select
      :model-value="activation"
      @update:model-value="(value) => (activation = readDraftToolActivation(value))"
    >
      <SelectTrigger class="draft-tool-state" :aria-label="t('mcpService.tool.filters.activation')">
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value="all">{{ t("mcpService.tool.filters.all") }}</SelectItem>
        <SelectItem value="enabled">{{ t("mcpService.tool.filters.enabled") }}</SelectItem>
        <SelectItem value="disabled">{{ t("mcpService.tool.filters.disabled") }}</SelectItem>
      </SelectContent>
    </Select>
    <Button v-if="changed" variant="ghost" size="sm" class="draft-filter-clear" @click="clear">
      {{ t("mcpService.tool.filters.clear") }}
    </Button>
    <p v-if="changed" class="draft-tool-summary" role="status">{{ summary }}</p>
  </div>
</template>

<style scoped>
.draft-tool-filters {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
}
.draft-tool-search {
  position: relative;
  flex: 1 1 160px;
  min-width: 0;
}
.draft-tool-search svg {
  position: absolute;
  z-index: 1;
  top: 50%;
  inset-inline-start: 10px;
  transform: translateY(-50%);
  color: var(--ink-secondary);
  pointer-events: none;
}
.draft-tool-search :deep(input) {
  padding-inline-start: 31px;
}
.draft-tool-search :deep(input::-webkit-search-cancel-button) {
  appearance: none;
}
.draft-tool-state {
  width: auto;
  max-width: 100%;
}
.draft-tool-summary {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
@media (width < 768px) {
  .draft-tool-search {
    flex-basis: 100%;
  }
  .draft-tool-search :deep(input),
  .draft-tool-state,
  .draft-filter-clear {
    min-height: 40px;
  }
}
</style>
