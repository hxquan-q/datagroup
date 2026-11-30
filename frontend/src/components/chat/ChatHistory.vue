<script setup lang="ts">
import { computed, useTemplateRef } from "vue";
import type { ElInput } from "element-plus";
import { Pencil, Plus, Search, Trash2, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import type { AssistantConversation } from "~/api/assistantChat";

const props = defineProps<{
  items: AssistantConversation[];
  activeId?: string;
  busy: boolean;
  loading: boolean;
  failed: boolean;
}>();
const search = defineModel<string>({ required: true });
const emit = defineEmits<{
  create: [];
  select: [id: string];
  manage: [item: AssistantConversation, remove: boolean];
  reload: [];
  close: [];
}>();
const { t } = useI18n();
const searchInput = useTemplateRef<InstanceType<typeof ElInput>>("searchInput");

defineExpose({ focusSearch: () => searchInput.value?.focus() });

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
    class="flex min-h-0 min-w-0 flex-col gap-4 bg-[var(--background)] p-4"
    :aria-label="t('assistantChat.history')"
  >
    <div class="flex items-center justify-between gap-2">
      <h2 class="text-sm font-semibold">{{ t("assistantChat.history") }}</h2>
      <el-button
        class="history-close"
        text
        :aria-label="t('assistantChat.close')"
        @click="emit('close')"
      >
        <X :size="18" />
      </el-button>
    </div>
    <el-button plain type="primary" :disabled="busy" @click="emit('create')">
      <Plus :size="16" class="mr-1.5" />{{ t("assistantChat.newChat") }}
    </el-button>
    <el-input
      ref="searchInput"
      v-model="search"
      clearable
      :placeholder="t('assistantChat.search')"
      :aria-label="t('assistantChat.search')"
    >
      <template #prefix><Search :size="15" /></template>
    </el-input>
    <div class="min-h-0 flex-1 overflow-y-auto" :aria-busy="loading">
      <template v-if="failed">
        <p class="text-sm text-muted-foreground">{{ t("common.loadFailed") }}</p>
        <el-button link type="primary" @click="emit('reload')">{{ t("common.refresh") }}</el-button>
      </template>
      <p v-else-if="loading" class="text-sm text-muted-foreground" role="status">
        {{ t("common.loading") }}
      </p>
      <p v-else-if="!groups.length" class="text-sm text-muted-foreground">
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
              class="history-title min-w-0 flex-1 truncate rounded-lg px-2 py-2.5 text-left text-sm"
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

.history-item:hover,
.history-item.is-current {
  background: var(--accent);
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
}
</style>
