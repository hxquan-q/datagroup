<script setup lang="ts">
import { computed, nextTick, ref, useId } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Plus, Search, Trash2 } from "@lucide/vue";
import { toast } from "vue-sonner";
import { notifyError } from "~/api/http";
import { updatePrompt, deletePrompt, type McpPromptVO } from "~/api/mcp-prompt";
import { useQueryState } from "~/composables/useWorkspaceRoute";
import { confirm } from "~/composables/confirm";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Switch } from "~/components/ui/switch";

const { t } = useI18n();
const route = useRoute();
const props = defineProps<{
  prompts: McpPromptVO[];
  serviceId: string;
  editable: boolean;
  refreshing: boolean;
}>();
const emit = defineEmits<{ refresh: [] }>();
const searchId = useId();
const pendingId = ref<string>();

const { q: searchQuery } = useQueryState("prompt", { q: "" });
const filter = computed(() => searchQuery.value.trim().toLowerCase());
const filteredPrompts = computed(() => {
  if (!filter.value) return props.prompts;
  return props.prompts.filter(
    (prompt) =>
      prompt.name.toLowerCase().includes(filter.value) ||
      (prompt.description || "").toLowerCase().includes(filter.value),
  );
});

function editorLocation(promptId: string) {
  return {
    path: `/mcp-services/${encodeURIComponent(props.serviceId)}/prompts/${encodeURIComponent(promptId)}`,
    query: route.query,
  };
}

async function clearSearch() {
  searchQuery.value = "";
  await nextTick();
  document.getElementById(searchId)?.focus();
}

async function handleToggle(prompt: McpPromptVO, enabled: boolean) {
  if (!props.editable || props.refreshing || pendingId.value) return;
  pendingId.value = prompt.id;
  try {
    await updatePrompt(props.serviceId, prompt.id, {
      name: prompt.name,
      content: prompt.content,
      enabled,
      parameters: prompt.parameters,
    });
    toast.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    pendingId.value = undefined;
  }
}

async function handleDelete(prompt: McpPromptVO) {
  if (!props.editable || props.refreshing || pendingId.value) return;
  pendingId.value = prompt.id;
  try {
    const confirmed = await confirm({
      title: t("mcpService.prompt.deleteConfirm", { name: prompt.name }),
      confirmText: t("common.delete"),
      tone: "danger",
    });
    if (!confirmed || !props.editable || props.refreshing) return;
    await deletePrompt(props.serviceId, prompt.id);
    toast.success(t("common.deleteSuccess"));
    emit("refresh");
    document.getElementById(searchId)?.focus();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    pendingId.value = undefined;
  }
}
</script>

<template>
  <div class="flex min-w-0 flex-col gap-3">
    <ConsoleToolbar>
      <div class="flex min-w-0 flex-wrap items-center gap-2">
        <div class="relative min-w-0 flex-[1_1_12rem] max-md:basis-full">
          <label :for="searchId" class="sr-only">{{ t("mcpService.prompt.searchLabel") }}</label>
          <Search
            :size="15"
            :stroke-width="1.75"
            aria-hidden="true"
            class="pointer-events-none absolute start-2.5 top-1/2 -translate-y-1/2 text-[var(--ink-secondary)]"
          />
          <Input
            :id="searchId"
            v-model="searchQuery"
            type="search"
            :placeholder="t('mcpService.prompt.searchPlaceholder')"
            class="ps-8 max-md:min-h-10"
          />
        </div>
        <p role="status" class="m-0 text-xs text-[var(--ink-secondary)]">
          {{ t("mcpService.prompt.totalCount", { count: props.prompts.length }) }}
        </p>
      </div>
      <template v-if="editable" #actions>
        <Button as-child class="max-md:min-h-10">
          <RouterLink :to="editorLocation('new')">
            <Plus :size="15" :stroke-width="1.75" aria-hidden="true" />
            {{ t("mcpService.prompt.addPrompt") }}
          </RouterLink>
        </Button>
      </template>
    </ConsoleToolbar>

    <CollectionFeedback
      v-if="!prompts.length"
      kind="empty"
      :title="t('mcpService.prompt.empty')"
      :description="t('mcpService.prompt.emptyHint')"
    />
    <CollectionFeedback
      v-else-if="!filteredPrompts.length"
      kind="filtered"
      :title="t('mcpService.prompt.emptySearch')"
      :description="t('mcpService.prompt.emptySearchHint')"
    >
      <Button variant="outline" class="max-md:min-h-10" @click="clearSearch">
        {{ t("common.clearSearch") }}
      </Button>
    </CollectionFeedback>
    <ul
      v-else
      :aria-label="t('mcpService.prompt.title')"
      class="m-0 list-none divide-y divide-[var(--stroke-default)] rounded-[var(--radius-panel)] border border-[var(--stroke-default)] bg-[var(--surface-base)] p-0"
    >
      <li v-for="prompt in filteredPrompts" :key="prompt.id" class="prompt-row">
        <div class="grid min-w-0 gap-1">
          <ListIdentityCell
            :label="prompt.name"
            :to="editable ? editorLocation(prompt.id) : undefined"
            wrap-label-on-mobile
          />
          <p v-if="prompt.description" class="prompt-description">{{ prompt.description }}</p>
        </div>
        <div class="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
          <span class="text-xs text-[var(--ink-secondary)]">
            {{ t("mcpService.prompt.paramCount", { count: prompt.parameters?.length ?? 0 }) }}
          </span>
          <StatusBadge :tone="prompt.enabled ? 'success' : 'neutral'" dot>
            {{ t(prompt.enabled ? "mcpService.prompt.enabled" : "mcpService.prompt.disabled") }}
          </StatusBadge>
        </div>
        <div v-if="editable" class="prompt-actions">
          <Switch
            :model-value="prompt.enabled"
            :aria-label="t('mcpService.prompt.toggleNamed', { name: prompt.name })"
            :disabled="refreshing || !!pendingId"
            @update:model-value="(enabled) => handleToggle(prompt, enabled)"
          />
          <Button
            type="button"
            variant="ghost"
            size="icon"
            class="size-8 max-md:size-10"
            :aria-label="t('mcpService.prompt.deleteNamed', { name: prompt.name })"
            :aria-disabled="refreshing || !!pendingId || undefined"
            @click="handleDelete(prompt)"
          >
            <Trash2 :size="15" :stroke-width="1.75" aria-hidden="true" />
          </Button>
        </div>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.prompt-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(min-content, 210px) auto;
  align-items: center;
  gap: 8px 12px;
  min-block-size: 56px;
  padding: 8px 12px;
}

.prompt-description {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}

.prompt-actions {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 8px;
}

@media (width < 1024px) {
  .prompt-row {
    grid-template-columns: minmax(0, 1fr) auto;
  }

  .prompt-row > :first-child {
    grid-column: 1 / -1;
  }
}

@media (width < 768px) {
  .prompt-actions {
    justify-content: flex-start;
  }

  .prompt-actions :deep([role="switch"]) {
    position: relative;
  }

  .prompt-actions :deep([role="switch"]::before) {
    position: absolute;
    inset: -10px -2px;
    content: "";
  }
}
</style>
