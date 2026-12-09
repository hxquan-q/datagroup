<script setup lang="ts">
import { useId } from "vue";
import { useI18n } from "vue-i18n";
import { Search, X } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";

const props = defineProps<{ pending: boolean; failed: boolean; q: string; total: number }>();
const emit = defineEmits<{ search: [q: string] }>();
const keyword = defineModel<string>("keyword", { required: true });
const { t } = useI18n();
const searchId = useId();

function clear() {
  keyword.value = "";
  if (props.q) emit("search", "");
}
</script>

<template>
  <div class="flex min-w-0 flex-wrap items-start justify-between gap-2">
    <div>
      <h2 data-pane-focus tabindex="-1" class="catalog-title">
        {{ t("subjectWorkspace.metrics.listLabel") }}
      </h2>
      <p v-if="!failed && !pending" class="catalog-count" aria-live="polite">
        {{ t("subjectWorkspace.metrics.resultCount", { count: total }) }}
      </p>
    </div>
  </div>
  <form class="catalog-search" role="search" @submit.prevent="emit('search', keyword)">
    <label :for="searchId" class="sr-only">{{ t("metric.searchPlaceholder") }}</label>
    <Input
      :id="searchId"
      v-model="keyword"
      type="search"
      class="min-w-0 flex-1"
      :placeholder="t('metric.searchPlaceholder')"
    />
    <Button
      v-if="keyword || q"
      type="button"
      size="icon-sm"
      variant="ghost"
      :aria-label="t('subjectWorkspace.metrics.clearFilter')"
      @click="clear"
    >
      <X :size="15" :stroke-width="1.75" aria-hidden="true" />
    </Button>
    <Button type="submit" size="icon-sm" variant="outline" :aria-label="t('common.search')">
      <Search :size="15" :stroke-width="1.75" aria-hidden="true" />
    </Button>
  </form>
</template>

<style scoped>
.catalog-title {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
}

.catalog-count {
  margin: 2px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.catalog-search {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 8px;
}

@media (width < 768px) {
  .catalog-search :deep(button) {
    min-width: 40px;
    min-height: 40px;
  }
}
</style>
