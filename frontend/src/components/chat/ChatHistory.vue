<script setup lang="ts">
import { computed, useTemplateRef } from "vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Skeleton } from "~/components/ui/skeleton";
import { Pencil, Plus, Search, Trash2, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantConversation } from "~/api/assistantChat";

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
  select: [id: string];
  manage: [item: AssistantConversation, remove: boolean];
  reload: [event: MouseEvent];
  close: [];
}>();
const { t } = useI18n();
const searchInput = useTemplateRef<InstanceType<typeof Input>>("searchInput");

defineExpose({ focusSearch: () => searchInput.value?.$el.focus() });

const groups = computed(() => {
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  const cutoff = (days: number) => new Date(today).setDate(today.getDate() - days);
  const yesterday = cutoff(1);
  const week = cutoff(6);
  const buckets = [
    { key: "today", items: [] as AssistantConversation[] },
    { key: "yesterday", items: [] as AssistantConversation[] },
    { key: "lastWeek", items: [] as AssistantConversation[] },
    { key: "older", items: [] as AssistantConversation[] },
  ] as const;
  for (const item of props.items) {
    const time = Date.parse(item.updated_at);
    const index = time >= today.getTime() ? 0 : time >= yesterday ? 1 : time >= week ? 2 : 3;
    buckets[index].items.push(item);
  }
  return buckets.filter(({ items }) => items.length);
});
</script>

<template>
  <aside
    id="chat-history"
    class="flex min-h-0 min-w-0 flex-col gap-3 bg-[var(--surface-canvas)] p-4"
    :aria-label="t('assistantChat.history')"
  >
    <div class="flex min-h-8 items-center justify-between gap-2">
      <h2 class="text-sm font-semibold">{{ t("assistantChat.history") }}</h2>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        class="history-close"
        :aria-label="t('assistantChat.close')"
        @click="emit('close')"
        ><X aria-hidden="true"
      /></Button>
    </div>
    <Button
      type="button"
      variant="outline"
      class="justify-start"
      :disabled="busy"
      @click="emit('create')"
    >
      <Plus aria-hidden="true" />{{ t("assistantChat.newChat") }}
    </Button>
    <div class="relative">
      <Search
        aria-hidden="true"
        class="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
      />
      <Input
        ref="searchInput"
        v-model="search"
        type="search"
        class="rounded-full pl-9"
        :placeholder="t('assistantChat.search')"
        :aria-label="t('assistantChat.search')"
      />
    </div>
    <div class="min-h-0 flex-1 overflow-y-auto" :aria-busy="loading || retrying">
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
        <h3 class="px-2 pb-1 text-xs font-medium text-muted-foreground">
          {{ t(`assistantChat.${group.key}`) }}
        </h3>
        <ul class="space-y-0.5">
          <li
            v-for="item in group.items"
            :key="item.id"
            class="history-item relative flex min-w-0 items-center rounded-lg"
            :class="{ 'is-current': activeId === item.id }"
          >
            <button
              type="button"
              class="history-title min-w-0 flex-1 truncate rounded-lg min-h-11 px-2 py-2.5 text-left text-sm"
              :disabled="busy"
              :title="item.title || t('assistantChat.untitled')"
              :aria-current="activeId === item.id ? 'true' : undefined"
              @click="emit('select', item.id)"
            >
              {{ item.title || t("assistantChat.untitled") }}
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
                <Pencil :size="14" />
              </button>
              <button
                type="button"
                class="history-action"
                :disabled="busy"
                :aria-label="t('assistantChat.delete')"
                :title="t('assistantChat.delete')"
                @click="emit('manage', item, true)"
              >
                <Trash2 :size="14" />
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

.history-item:hover {
  background: var(--accent);
}

.history-item.is-current {
  background: var(--brand-soft);
  color: var(--brand-link);
}

.history-item.is-current > button {
  font-weight: 600;
}

.history-action {
  display: grid;
  place-items: center;
  width: 2rem;
  height: 2rem;
  border-radius: var(--radius-md);
  color: var(--muted-foreground);
}

.history-action:hover {
  color: var(--foreground);
  background: var(--background);
}

@media (hover: hover) {
  .history-actions {
    position: absolute;
    inset-inline-end: 0;
    pointer-events: none;
    opacity: 0;
  }

  .history-item:is(:hover, :focus-within) .history-title {
    padding-inline-end: 4.5rem;
  }

  .history-item:is(:hover, :focus-within) .history-actions {
    pointer-events: auto;
    opacity: 1;
  }
}

@media (max-width: 960px) {
  .history-close {
    display: inline-flex;
  }
  .history-action {
    width: 2.75rem;
    height: 2.75rem;
  }
}
</style>
