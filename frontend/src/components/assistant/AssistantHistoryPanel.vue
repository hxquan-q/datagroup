<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from "vue";
import { useElementSize } from "@vueuse/core";
import { ChevronLeft, ChevronRight, Pencil, Trash2 } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantConversation } from "~/api/assistantChat";
import QuestionMatchText from "~/components/chat/QuestionMatchText.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import { Button } from "~/components/ui/button";
import { Empty, EmptyDescription } from "~/components/ui/empty";
import { Skeleton } from "~/components/ui/skeleton";

interface Props {
  items: AssistantConversation[];
  activeId?: string;
  busy: boolean;
  loading: boolean;
  error?: string;
  keyword: string;
}

const props = defineProps<Props>();
const emit = defineEmits<{
  search: [keyword: string];
  retry: [];
  select: [item: AssistantConversation, signal: AbortSignal];
  manage: [item: AssistantConversation, remove: boolean];
}>();
const { t } = useI18n();
const toolbar = useTemplateRef<InstanceType<typeof ListToolbar>>("toolbar");
const search = ref(props.keyword);
const pending = computed(() => props.loading || search.value.trim() !== props.keyword);
const results = useTemplateRef<HTMLElement>("results");
const { height } = useElementSize(results);
const page = ref(0);
const rowHeight = computed(() => (props.keyword ? 56 : 44));
const pageSize = computed(() =>
  Math.min(10, Math.max(1, Math.floor((height.value - 44) / rowHeight.value))),
);
const offset = computed(() => page.value * pageSize.value);
const visible = computed(() => props.items.slice(offset.value, offset.value + pageSize.value));
let selection: AbortController | undefined;

function selectItem(item: AssistantConversation) {
  selection = new AbortController();
  emit("select", item, selection.signal);
}

watch(search, () => selection?.abort(), { flush: "sync" });
onBeforeUnmount(() => selection?.abort());

watch(
  [() => props.items, () => props.activeId, pageSize],
  () => {
    const active = props.items.findIndex((item) => item.id === props.activeId);
    page.value = Math.floor(Math.max(active, 0) / pageSize.value);
  },
  { immediate: true },
);

function focusSearch() {
  toolbar.value?.$el.querySelector("input").focus();
}

function applyFilter() {
  if (props.keyword !== search.value.trim()) emit("search", search.value.trim());
}

function clearFilter() {
  search.value = "";
  applyFilter();
  focusSearch();
}

onMounted(focusSearch);
</script>

<template>
  <div class="history-panel flex min-h-0 flex-1 flex-col gap-2 overflow-clip p-3">
    <ListToolbar
      ref="toolbar"
      v-model="search"
      catalog
      :placeholder="t('assistantChat.search')"
      @search="applyFilter"
      @clear="clearFilter"
    />
    <div ref="results" class="min-h-0 flex-1" :aria-busy="pending">
      <div v-if="pending" class="space-y-3 p-2" role="status">
        <span class="sr-only">{{ t("common.loading") }}</span>
        <Skeleton class="h-5 w-1/2" />
        <Skeleton class="h-5 w-5/6" />
        <Skeleton class="h-5 w-4/6" />
      </div>
      <div v-else-if="error" class="p-2 text-body" role="status">
        <p class="wrap-anywhere">{{ error }}</p>
        <Button type="button" variant="link" @click="emit('retry')">{{
          t("common.refresh")
        }}</Button>
      </div>
      <Empty v-else-if="!items.length" role="status">
        <EmptyDescription>{{
          t(keyword ? "assistantChat.noMatches" : "assistantChat.noSessions")
        }}</EmptyDescription>
      </Empty>
      <template v-else>
        <div
          v-if="items.length > pageSize"
          class="history-pagination flex h-11 items-center justify-between gap-2 text-xs text-[var(--ink-secondary)]"
        >
          <Button
            type="button"
            size="icon-sm"
            variant="outline"
            :disabled="page === 0"
            :aria-label="t('assistantChat.previousHistoryPage')"
            @click="page--"
          >
            <ChevronLeft :size="16" :stroke-width="1.75" aria-hidden="true" />
          </Button>
          <span aria-live="polite">
            {{
              t("common.tableRange", {
                first: offset + 1,
                last: offset + visible.length,
                total: items.length,
              })
            }}
          </span>
          <Button
            type="button"
            size="icon-sm"
            variant="outline"
            :disabled="offset + pageSize >= items.length"
            :aria-label="t('assistantChat.nextHistoryPage')"
            @click="page++"
          >
            <ChevronRight :size="16" :stroke-width="1.75" aria-hidden="true" />
          </Button>
        </div>
        <div
          v-for="item in visible"
          :key="item.id"
          class="history-row flex min-w-0 items-center gap-1 rounded-control px-2 hover:bg-[var(--surface-subtle)]"
          :class="{ 'is-current': item.id === activeId }"
          :style="{ height: rowHeight + 'px' }"
        >
          <button
            type="button"
            class="h-full min-w-0 flex-1 cursor-pointer truncate text-left text-body"
            :disabled="busy"
            :title="
              [item.title || t('assistantChat.untitled'), item.match?.excerpt]
                .filter(Boolean)
                .join('\n')
            "
            :aria-current="activeId === item.id ? 'true' : undefined"
            @click="selectItem(item)"
          >
            <QuestionMatchText
              :text="item.title || t('assistantChat.untitled')"
              :keyword="keyword"
              compact
            />
            <QuestionMatchText
              v-if="item.match && item.match.excerpt !== item.title"
              class="block truncate text-xs text-[var(--ink-secondary)]"
              :text="item.match.excerpt"
              :keyword="keyword"
            />
          </button>
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            :disabled="busy"
            :aria-label="t('assistantChat.rename')"
            @click="emit('manage', item, false)"
          >
            <Pencil :size="14" :stroke-width="1.75" aria-hidden="true" />
          </Button>
          <Button
            type="button"
            variant="link-destructive"
            size="icon-sm"
            :disabled="busy"
            :aria-label="t('assistantChat.delete')"
            @click="emit('manage', item, true)"
          >
            <Trash2 :size="14" :stroke-width="1.75" aria-hidden="true" />
          </Button>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped>
.history-row.is-current {
  background: var(--brand-soft);
  color: var(--ink-heading);
}
.history-row > button:first-child:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
  border-radius: var(--radius-control);
}
</style>
