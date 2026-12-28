<script setup lang="ts">
import { computed, onMounted, ref, watch } from "vue";
import { confirm } from "~/composables/confirm";
import { useI18n } from "vue-i18n";
import { CircleAlert, Trash2, Pencil, Menu, Plus, Database } from "@lucide/vue";
import type { DataScopeAccessMode, DataScopeItem } from "~/api/mcp-service";
import { getDataScope, saveDataScope } from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { allowedSchemasOf, isSchemaScopeMode } from "~/utils/data-scope";
import { Empty, EmptyDescription } from "~/components/ui/empty";
import { Alert, AlertDescription, AlertTitle } from "~/components/ui/alert";
import { Button } from "~/components/ui/button";

const { t } = useI18n();

const props = defineProps<{
  serviceId: string;
}>();

const emit = defineEmits<{ (e: "refresh"): void }>();

type ScopeType = DataScopeItem["scope_type"];

const scopeRead = ref<"loading" | "ready" | "failed">("loading");
const loading = computed(() => scopeRead.value === "loading");
const saving = ref(false);
const canEdit = computed(() => scopeRead.value === "ready" && !saving.value);
const items = ref<DataScopeItem[]>([]);

const addDialogVisible = ref(false);

const accessDialogVisible = ref(false);
const accessDialogIndex = ref<number | null>(null);
const accessDialogItem = computed(() =>
  accessDialogIndex.value == null ? null : (items.value[accessDialogIndex.value] ?? null),
);

const loadDataScope = async () => {
  scopeRead.value = "loading";
  try {
    const data = await getDataScope(props.serviceId);
    // Only a confirmed response is an editable base for an all-items replacement.
    if (!Array.isArray(data.items)) {
      scopeRead.value = "failed";
      return;
    }
    items.value = data.items;
    scopeRead.value = "ready";
  } catch {
    scopeRead.value = "failed";
  }
};

const persistItems = async (nextItems: DataScopeItem[]): Promise<boolean> => {
  if (!canEdit.value) return false;
  saving.value = true;
  try {
    await saveDataScope(props.serviceId, { items: nextItems });
    await loadDataScope();
    emit("refresh");
    return true;
  } catch (error) {
    console.error("Failed to save data scope:", error);
    notifyError(error, t("common.operationFailed"));
    return false;
  } finally {
    saving.value = false;
  }
};

const handleConfirmAdd = async (newItems: DataScopeItem[]) => {
  if (newItems.length === 0) return;

  const additions: DataScopeItem[] = newItems.map((item) => ({
    ...item,
    access_mode: item.scope_type === "DATA_SOURCE" ? ("IMPORTED_TABLES" as const) : undefined,
    allowed_schemas: [],
  }));

  const saved = await persistItems([...items.value, ...additions]);
  if (saved) {
    addDialogVisible.value = false;
  }
};

const openAccessDialog = (index: number) => {
  accessDialogIndex.value = index;
  accessDialogVisible.value = true;
};

const handleAccessConfirm = async (payload: {
  access_mode: DataScopeAccessMode;
  allowed_schemas: string[];
}) => {
  const index = accessDialogIndex.value;
  if (index == null) return;

  const nextItems = items.value.map((item, i) =>
    i === index
      ? {
          ...item,
          access_mode: payload.access_mode,
          allowed_schemas: payload.allowed_schemas,
        }
      : item,
  );

  const saved = await persistItems(nextItems);
  if (saved) {
    accessDialogVisible.value = false;
    accessDialogIndex.value = null;
  }
};

const handleRemove = async (index: number) => {
  const accepted = await confirm({
    title: t("common.confirm"),
    description: t("mcpService.dataScope.deleteConfirm"),
    tone: "danger",
  });
  if (!accepted) return;

  await persistItems(items.value.filter((_, i) => i !== index));
};

const scopeTypeLabel = (type: ScopeType) =>
  type === "DATA_SOURCE" ? t("common.dataSource") : t("common.subject");

const accessSchemas = (item: DataScopeItem) => allowedSchemasOf(item);

watch(accessDialogVisible, (open) => {
  if (!open) accessDialogIndex.value = null;
});

onMounted(() => {
  loadDataScope();
});
</script>

<template>
  <WorkSurface
    v-loading="loading"
    fill-available
    density="compact"
    :title="t('mcpService.tab.dataScope')"
  >
    <template #actions>
      <Button type="button" variant="outline" :disabled="!canEdit" @click="addDialogVisible = true"
        ><Plus aria-hidden="true" />
        {{ t("mcpService.dataScope.addScope") }}
      </Button>
    </template>

    <Alert v-if="scopeRead === 'failed'">
      <CircleAlert aria-hidden="true" />
      <AlertTitle>{{ t("mcpService.dataScope.readFailed") }}</AlertTitle>
      <AlertDescription class="flex flex-wrap items-center gap-2">
        <p>{{ t("mcpService.dataScope.readFailedHint") }}</p>
        <Button type="button" variant="outline" size="sm" @click="loadDataScope">
          {{ t("mcpService.dataScope.retryRead") }}
        </Button>
      </AlertDescription>
    </Alert>

    <Empty
      v-else-if="scopeRead === 'ready' && items.length === 0"
      class="items-start px-0 py-2 text-left md:px-0 md:py-2"
    >
      <EmptyDescription>{{ t("mcpService.dataScope.empty") }}</EmptyDescription>
    </Empty>

    <ul
      v-else-if="scopeRead === 'ready'"
      class="m-0 list-none divide-y divide-(--stroke-default) p-0"
    >
      <li
        v-for="(item, index) in items"
        :key="item.id || `${item.scope_type}-${item.reference_id}-${index}`"
        class="scope-entry"
      >
        <div class="flex min-w-0 flex-1 items-start gap-3">
          <span class="scope-icon">
            <Database v-if="item.scope_type === 'DATA_SOURCE'" :size="16" aria-hidden="true" />
            <Menu v-else :size="16" aria-hidden="true" />
          </span>
          <div class="flex min-w-0 flex-col gap-1.5">
            <div class="flex min-w-0 items-center gap-2">
              <router-link
                class="scope-name truncate hover:underline"
                :title="item.reference_name"
                :to="
                  item.scope_type === 'SUBJECT'
                    ? `/subjects/${item.reference_id}`
                    : `/datasources/${item.reference_id}/tables`
                "
              >
                {{ item.reference_name }}
              </router-link>
              <StatusBadge variant="tag">{{ scopeTypeLabel(item.scope_type) }}</StatusBadge>
            </div>
            <div class="flex min-w-0 items-center gap-1 text-[var(--ep-text-color-placeholder)]">
              <ListCellText :value="item.reference_id" mono />
              <CopyButton
                :text="item.reference_id"
                :label="t('common.copyNamed', { name: `${scopeTypeLabel(item.scope_type)} ID` })"
              />
            </div>
            <div
              class="flex min-w-0 flex-wrap items-center gap-1.5 text-xs text-[var(--ep-text-color-secondary)]"
            >
              <span>{{ t("mcpService.dataScope.accessMode") }}：</span>
              <template v-if="item.scope_type === 'DATA_SOURCE'">
                <button
                  type="button"
                  class="scope-access-pill group"
                  :class="{ 'schema-scope': isSchemaScopeMode(item) }"
                  :title="t('mcpService.dataScope.clickToConfig')"
                  @click="openAccessDialog(index)"
                >
                  <span class="pill-text">{{
                    isSchemaScopeMode(item)
                      ? t("mcpService.dataScope.modeSchemaScope")
                      : t("mcpService.dataScope.modeImported")
                  }}</span>
                  <span
                    v-if="isSchemaScopeMode(item) && accessSchemas(item).length > 0"
                    class="schema-badge"
                  >
                    {{ accessSchemas(item).join(", ") }}
                  </span>
                  <Pencil class="pill-icon" :size="16" aria-hidden="true" />
                </button>
              </template>
              <StatusBadge v-else variant="tag">{{
                t("mcpService.dataScope.subjectScope")
              }}</StatusBadge>
            </div>
          </div>
        </div>

        <div class="scope-actions">
          <Button
            type="button"
            variant="link-destructive"
            class="scope-remove"
            :disabled="saving"
            @click="handleRemove(index)"
            ><Trash2 aria-hidden="true" />
            {{ t("common.delete") }}
          </Button>
        </div>
      </li>
    </ul>

    <ScopePicker v-model="addDialogVisible" :existing-items="items" @confirm="handleConfirmAdd" />

    <ScopeAccessDialog
      v-model="accessDialogVisible"
      :item="accessDialogItem"
      :saving="saving"
      @confirm="handleAccessConfirm"
    />
  </WorkSurface>
</template>

<style scoped>
.scope-entry {
  display: grid;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px 12px;
  margin-inline: 0;
  padding: 12px 8px;
  border-radius: var(--radius-control);
  transition: background-color var(--xiaoai-motion);
}

.scope-entry:hover {
  background: var(--surface-subtle);
}

.scope-icon {
  display: inline-flex;
  width: 30px;
  height: 30px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--brand-link);
}

.scope-name {
  color: var(--ink-primary);
  font-weight: 600;
}

.scope-actions {
  align-self: center;
}

@media (width < 768px) {
  .scope-remove,
  .scope-access-pill {
    min-height: 44px;
  }
}

.scope-access-pill {
  display: inline-flex;
  max-width: 100%;
  flex-wrap: wrap;
  text-align: start;
  align-items: center;
  gap: 6px;
  padding: 2px 8px;
  border-radius: var(--radius-control);
  border: 1px solid var(--stroke-default);
  background-color: var(--surface-default);
  color: var(--ink-primary);
  font-size: var(--font-size-support);
  line-height: 20px;
  cursor: pointer;
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.scope-access-pill:hover {
  border-color: var(--selection-border);
  background-color: var(--brand-soft);
  color: var(--brand-link);
}

.scope-access-pill.schema-scope {
  border-color: var(--selection-border);
  background-color: var(--brand-soft);
  color: var(--brand-link);
}

.scope-access-pill.schema-scope:hover {
  border-color: var(--brand-primary);
  background-color: var(--brand-soft);
}

.pill-text {
  font-weight: 500;
}

.pill-icon {
  font-size: var(--font-size-support);
  color: var(--ep-text-color-placeholder);
  transition: color 0.2s;
}

.scope-access-pill:hover .pill-icon {
  color: var(--brand-link);
}

.schema-badge {
  padding: 0 4px;
  border-radius: var(--radius-control);
  background-color: var(--ep-bg-color);
  border: 1px solid var(--ep-color-primary-light-7);
  color: var(--brand-link);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  min-width: 0;
  max-width: min(100%, 240px);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
