<script setup lang="ts">
import { computed, useTemplateRef } from "vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Skeleton } from "~/components/ui/skeleton";
import { Pencil, Plus, Search, Trash2, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantConversation } from "~/api/assistantChat";
import QuestionMatchText from "./QuestionMatchText.vue";

const props = defineProps<{
  items: AssistantConversation[];
  activeId?: string;
  busy: boolean;
  loading: boolean;
  failed: boolean;
  retrying: boolean;
}>();
const search = defineModel<string>({ required: true });
const emit = defineEmits<{
  create: [];
  select: [item: AssistantConversation];
  manage: [item: AssistantConversation, remove: boolean];
  reload: [event: MouseEvent];
  close: [];
}>();
const { t } = useI18n();
const searchInput = useTemplateRef<InstanceType<typeof Input>>("searchInput");

defineExpose({ focusSearch: () => searchInput.value?.$el.focus() });

function clearSearch(event: KeyboardEvent) {
  if (!search.value) return;
  event.stopPropagation();
  if (!event.isComposing) search.value = "";
}

const pad = (value: number) => String(value).padStart(2, "0");

function isToday(date: Date) {
  const now = new Date();
  return (
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate()
  );
}

function formatShortTime(value: string) {
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return "";
  if (isToday(date)) return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

function formatMinuteTime(value: string) {
  const date = new Date(value);
  const clock = `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  return isToday(date) ? clock : `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${clock}`;
}

function formatPreciseTime(value: string) {
  const date = new Date(value);
  const clock = `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
  return isToday(date) ? clock : `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${clock}`;
}

function formatFullTime(value: string) {
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return "";
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(
    date.getHours(),
  )}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

const groups = computed(() => {
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  const cutoff = (days: number) => new Date(today).setDate(today.getDate() - days);
  const yesterday = cutoff(1);
  const week = cutoff(6);
  const counts = new Map<string, number>();
  const rows = props.items.map((item) => {
    const title = item.title?.trim() ? item.title : t("assistantChat.untitled");
    // The docked row fits about 12 full-width characters beside the action buttons.
    let prefix = "";
    let width = 0;
    for (const char of title.trim().replace(/\s+/g, " ").toLowerCase()) {
      prefix += char;
      width += char <= "~" ? 1 : 2;
      if (width >= 24) break;
    }
    counts.set(prefix, (counts.get(prefix) ?? 0) + 1);
    const excerpt = item.match?.excerpt;
    return {
      item,
      title,
      prefix,
      excerpt: excerpt !== title ? excerpt : undefined,
      updated: "",
      timestamp: "",
      suffix: "",
    };
  });
  const shortCounts = new Map<string, number>();
  const keyword = search.value.trim().toLowerCase();
  const buckets = [
    { key: "today", items: [] as typeof rows },
    { key: "yesterday", items: [] as typeof rows },
    { key: "lastWeek", items: [] as typeof rows },
    { key: "older", items: [] as typeof rows },
  ] as const;
  for (const row of rows) {
    const time = Date.parse(row.item.updated_at);
    if ((counts.get(row.prefix) ?? 0) > 1) {
      if (Number.isFinite(time)) {
        row.updated = formatShortTime(row.item.updated_at);
        row.timestamp = formatFullTime(row.item.updated_at);
        const labelKey = `${row.prefix}\u0000${row.updated}`;
        shortCounts.set(labelKey, (shortCounts.get(labelKey) ?? 0) + 1);
      }
      if (row.title.length > row.prefix.length) {
        const suffix = Array.from(row.title).slice(-6).join("");
        const match = row.title.toLowerCase().indexOf(keyword);
        if (match < 0 || match + keyword.length <= row.title.length - suffix.length) {
          row.suffix = suffix;
        }
      }
    }
    const index = time >= today.getTime() ? 0 : time >= yesterday ? 1 : time >= week ? 2 : 3;
    buckets[index].items.push(row);
  }
  const labelKey = (row: (typeof rows)[number]) => `${row.prefix}\u0000${row.updated}`;
  const countLabels = () => {
    const countsByLabel = new Map<string, number>();
    for (const row of rows) {
      if (row.updated)
        countsByLabel.set(labelKey(row), (countsByLabel.get(labelKey(row)) ?? 0) + 1);
    }
    return countsByLabel;
  };
  // Widen only colliding labels from minute to hour-minute, then to seconds for same-minute ties.
  for (const { items } of buckets) {
    for (const row of items) {
      if (row.updated && (shortCounts.get(labelKey(row)) ?? 0) > 1) {
        row.updated = isToday(new Date(row.item.updated_at))
          ? formatPreciseTime(row.item.updated_at)
          : formatMinuteTime(row.item.updated_at);
      }
    }
  }
  const minuteCounts = countLabels();
  for (const { items } of buckets) {
    for (const row of items) {
      if (row.updated && (minuteCounts.get(labelKey(row)) ?? 0) > 1) {
        row.updated = formatPreciseTime(row.item.updated_at);
      }
    }
  }
  return buckets.filter(({ items }) => items.length);
});
</script>

<template>
  <aside
    id="chat-history"
    class="flex min-h-0 min-w-0 flex-col gap-3 bg-[var(--surface-chrome)] p-4"
    :aria-label="t('assistantChat.history')"
  >
    <div class="flex min-h-8 shrink-0 flex-wrap items-center justify-between gap-2">
      <h2 class="text-sm font-semibold text-[var(--ink-heading)]">
        {{ t("assistantChat.history") }}
      </h2>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        class="history-close"
        :aria-label="t('assistantChat.close')"
        @click="emit('close')"
        ><X aria-hidden="true"
      /></Button>
      <Button
        type="button"
        variant="outline"
        class="history-create justify-start px-2"
        :disabled="busy"
        @click="emit('create')"
      >
        <Plus aria-hidden="true" />{{ t("assistantChat.newChat") }}
      </Button>
    </div>
    <div class="relative">
      <Search
        aria-hidden="true"
        class="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-[var(--ink-muted)]"
      />
      <Input
        ref="searchInput"
        v-model="search"
        type="search"
        class="history-search rounded-[var(--radius-control)] bg-[var(--surface-default)] pl-9"
        :placeholder="t('assistantChat.search')"
        :aria-label="t('assistantChat.search')"
        autocomplete="off"
        @keydown.esc="clearSearch"
      />
    </div>
    <div class="-mx-2 min-h-0 flex-1 overflow-y-auto" :aria-busy="loading || retrying">
      <div v-if="failed || retrying" class="space-y-1 px-2 text-xs">
        <p role="status">{{ t(retrying ? "common.loading" : "common.loadFailed") }}</p>
        <Button
          type="button"
          variant="link"
          :aria-disabled="retrying || undefined"
          class="aria-disabled:cursor-wait aria-disabled:opacity-60"
          @click="!retrying && emit('reload', $event)"
        >
          {{ t("common.refresh") }}
        </Button>
      </div>
      <div v-else-if="loading" class="space-y-3 px-2" role="status">
        <span class="sr-only">{{ t("common.loading") }}</span>
        <Skeleton class="h-3 w-1/2" /><Skeleton class="h-3 w-5/6" /><Skeleton class="h-3 w-4/6" />
      </div>
      <p v-else-if="!groups.length" class="px-2 text-xs text-muted-foreground" role="status">
        {{ t(search.trim() ? "assistantChat.noMatches" : "assistantChat.noSessions") }}
      </p>
      <section v-for="group in groups" v-else :key="group.key" class="mb-4">
        <h3 class="px-2 pb-1 text-xs font-normal text-text-muted">
          {{ t(`assistantChat.${group.key}`) }}
        </h3>
        <ul class="space-y-0.5">
          <li
            v-for="{ item, title, excerpt, updated, timestamp, suffix } in group.items"
            :key="item.id"
            class="history-item relative flex min-w-0 items-center rounded-[var(--radius-control)]"
            :class="{ 'is-current': activeId === item.id }"
          >
            <button
              type="button"
              class="history-title min-h-11 min-w-0 flex-1 truncate rounded-control px-2 py-1.5 text-left text-body"
              :disabled="busy"
              :title="[title, excerpt, timestamp].filter(Boolean).join('\n')"
              :aria-current="activeId === item.id ? 'true' : undefined"
              @click="emit('select', item)"
            >
              <span v-if="suffix" class="flex">
                <QuestionMatchText
                  class="min-w-0 truncate"
                  :text="title.slice(0, -suffix.length)"
                  :keyword="search.trim()"
                  compact
                />
                <span class="shrink-0">{{ suffix }}</span>
              </span>
              <QuestionMatchText
                v-else-if="search.trim()"
                :text="title"
                :keyword="search.trim()"
                compact
              />
              <template v-else>{{ title }}</template>
              <QuestionMatchText
                v-if="excerpt"
                class="block truncate text-xs font-normal text-[var(--ink-secondary)]"
                :text="excerpt"
                :keyword="search.trim()"
                compact
              />
              <time
                v-if="updated"
                :datetime="item.updated_at"
                class="block text-xs font-normal text-muted-foreground tabular-nums"
                >{{ updated }}</time
              >
            </button>
            <div class="history-actions flex shrink-0 pr-1">
              <button
                type="button"
                class="history-action"
                :disabled="busy"
                :aria-label="t('assistantChat.rename')"
                :title="t('assistantChat.rename')"
                @click="emit('manage', item, false)"
              >
                <Pencil :size="14" aria-hidden="true" />
              </button>
              <button
                type="button"
                class="history-action"
                :disabled="busy"
                :aria-label="t('assistantChat.delete')"
                :title="t('assistantChat.delete')"
                @click="emit('manage', item, true)"
              >
                <Trash2 :size="14" aria-hidden="true" />
              </button>
            </div>
          </li>
        </ul>
      </section>
    </div>
  </aside>
</template>

<style scoped>
.history-close {
  display: none;
}

.history-create {
  color: var(--ink-heading);
}

.history-search {
  height: 34px;
}

.history-item {
  color: var(--ink-secondary);
}

.history-item:hover {
  background: var(--nav-hover);
  color: var(--ink-heading);
}

.history-item.is-current {
  outline: 1px solid var(--selection-border);
  outline-offset: -1px;
  background: var(--brand-soft);
}

.history-item.is-current > .history-title {
  color: var(--ink-heading);
  font-weight: 600;
}

.history-title:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.history-action {
  display: grid;
  place-items: center;
  width: 2rem;
  height: 2rem;
  border-radius: var(--radius-control);
  color: var(--ink-muted);
}

.history-action:hover {
  color: var(--ink-primary);
  background: var(--surface-default);
}

.history-action:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 1px;
}

@media (hover: hover) {
  .history-item:not(:hover, :focus-within) .history-actions {
    position: absolute;
    inset-inline-end: 0;
    pointer-events: none;
    opacity: 0;
  }
}

@media (max-width: 960px) {
  .history-search,
  .history-create {
    min-height: 40px;
  }
  .history-create {
    width: 100%;
  }
  .history-close {
    display: inline-flex;
  }
  .history-action {
    width: 2.75rem;
    height: 2.75rem;
  }
}
</style>
