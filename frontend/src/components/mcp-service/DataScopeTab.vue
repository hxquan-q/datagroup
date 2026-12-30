<script setup lang="ts">
import { computed, nextTick, onMounted, ref, useTemplateRef, watch } from "vue";
import { confirm } from "~/composables/confirm";
import { useQueryState } from "~/composables/useWorkspaceRoute";
import { useI18n } from "vue-i18n";
import { CircleAlert, Pencil, Plus } from "@lucide/vue";
import type { DataScopeAccessMode, DataScopeItem } from "~/api/mcp-service";
import { getDataScope, saveDataScope } from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { allowedSchemasOf, isSchemaScopeMode } from "~/utils/data-scope";
import ListToolbar from "~/components/common/ListToolbar.vue";
import { Empty, EmptyDescription } from "~/components/ui/empty";
import { Alert, AlertDescription, AlertTitle } from "~/components/ui/alert";
import { Button } from "~/components/ui/button";

const { t } = useI18n();

const props = defineProps<{
  serviceId: string;
}>();

const emit = defineEmits<{ (e: "refresh"): void }>();

const scopeRead = ref<"loading" | "ready" | "failed">("loading");
const loading = computed(() => scopeRead.value === "loading");
const saving = ref(false);
const canEdit = computed(() => scopeRead.value === "ready" && !saving.value);
const items = ref<DataScopeItem[]>([]);
const toolbar = useTemplateRef<InstanceType<typeof ListToolbar>>("toolbar");
const { q: keyword } = useQueryState("scope", { q: "" });
const groups = computed(() => {
  const query = keyword.value.trim().toLowerCase();
  const rows = items.value
    .map((item, index) => ({
      item,
      index,
      name: item.reference_name || item.reference_id,
      schemas: allowedSchemasOf(item),
    }))
    .filter(
      ({ name, schemas }) =>
        !query ||
        name.toLowerCase().includes(query) ||
        schemas.some((schema) => schema.toLowerCase().includes(query)),
    );
  return [
    { title: t("common.subject"), rows: rows.filter(({ item }) => item.scope_type === "SUBJECT") },
    {
      title: t("common.dataSource"),
      rows: rows.filter(({ item }) => item.scope_type === "DATA_SOURCE"),
    },
  ].filter((group) => group.rows.length);
});

function focusSearch() {
  toolbar.value?.$el.querySelector("input").focus();
}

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
    await nextTick(focusSearch);
  }
};

const handleRemove = async (index: number) => {
  const accepted = await confirm({
    title: t("common.confirm"),
    description: t("mcpService.dataScope.deleteConfirm"),
    tone: "danger",
  });
  if (!accepted) return;

  const saved = await persistItems(items.value.filter((_, i) => i !== index));
  if (saved) await nextTick(focusSearch);
};

watch(accessDialogVisible, (open) => {
  if (!open) accessDialogIndex.value = null;
});

onMounted(() => {
  loadDataScope();
});
</script>

<template>
  <WorkSurface v-loading="loading" fill-available density="compact">
    <ListToolbar
      ref="toolbar"
      v-model="keyword"
      catalog
      :placeholder="t('mcpService.dataScope.searchScope')"
      @clear="focusSearch"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          class="max-md:min-h-10"
          :disabled="!canEdit"
          @click="addDialogVisible = true"
        >
          <Plus :stroke-width="1.75" aria-hidden="true" />
          {{ t("mcpService.dataScope.addScope") }}
        </Button>
      </template>
    </ListToolbar>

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
      v-else-if="scopeRead === 'ready' && !groups.length"
      class="flex-none items-start px-0 py-2 text-left md:px-0 md:py-2"
    >
      <EmptyDescription role="status">
        {{ t(items.length ? "mcpService.dataScope.noResults" : "mcpService.dataScope.empty") }}
      </EmptyDescription>
    </Empty>

    <template v-else-if="scopeRead === 'ready'">
      <PageSection v-for="group in groups" :key="group.title" :title="group.title">
        <ul class="m-0 list-none divide-y divide-(--stroke-default) p-0">
          <li
            v-for="{ item, index, name, schemas } in group.rows"
            :key="item.id || item.reference_id"
            class="grid min-h-11 grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 py-1 hover:bg-(--surface-subtle)"
            :class="{
              'md:grid-cols-[minmax(0,2fr)_minmax(0,3fr)_auto]': item.scope_type === 'DATA_SOURCE',
            }"
          >
            <ListIdentityCell
              :label="name"
              :to="
                item.scope_type === 'SUBJECT'
                  ? `/subjects/${item.reference_id}`
                  : `/datasources/${item.reference_id}/tables`
              "
              wrap-label-on-mobile
            />
            <Button
              v-if="item.scope_type === 'DATA_SOURCE'"
              type="button"
              variant="link"
              class="min-w-0 max-w-full justify-self-start max-md:col-span-full max-md:row-start-2 max-md:min-h-11 max-md:flex-wrap max-md:justify-start"
              :disabled="!canEdit"
              :title="t('mcpService.dataScope.clickToConfig')"
              @click="openAccessDialog(index)"
            >
              <span class="sr-only">{{ name }}</span>
              <span class="inline-flex shrink-0 items-center gap-1.5">
                {{
                  isSchemaScopeMode(item)
                    ? t("mcpService.dataScope.modeSchemaScope")
                    : t("mcpService.dataScope.modeImported")
                }}
                <Pencil :stroke-width="1.75" aria-hidden="true" />
              </span>
              <ListCellText
                v-if="schemas.length"
                :value="schemas.join(', ')"
                class="text-left text-text-secondary max-md:basis-full"
                mono
                wrap-on-mobile
              />
            </Button>
            <Button
              type="button"
              variant="link-destructive"
              class="max-md:min-h-11"
              :disabled="!canEdit"
              @click="handleRemove(index)"
            >
              {{ t("common.delete") }}<span class="sr-only">{{ name }}</span>
            </Button>
          </li>
        </ul>
      </PageSection>
    </template>

    <ScopePicker
      v-model="addDialogVisible"
      :saving="saving"
      :existing-items="items"
      @confirm="handleConfirmAdd"
    />

    <ScopeAccessDialog
      v-model="accessDialogVisible"
      :item="accessDialogItem"
      :saving="saving"
      @confirm="handleAccessConfirm"
    />
  </WorkSurface>
</template>
