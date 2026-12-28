<script setup lang="ts">
import { confirm } from "~/composables/confirm";
import { computed, onMounted, ref, useTemplateRef, watch } from "vue";
import { Plus, LoaderCircle } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { formatDateTime } from "~/composables/datetime";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogDescription,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Input } from "~/components/ui/input";
import { Label } from "~/components/ui/label";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { toast } from "vue-sonner";
import { useForm } from "vee-validate";
import { toTypedSchema } from "~/lib/form-schema";
import { z } from "zod";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import CopyButton from "~/components/common/CopyButton.vue";
import { notifyError } from "~/api/http";
import { createApiKey, deleteApiKey, listApiKeys } from "~/api/auth";
import type { ApiKey, ApiKeyCreated } from "~/api/types";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ListRowActions from "~/components/common/ListRowActions.vue";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { useAuthStore } from "~/stores/auth";
import { useSectionCatalog } from "~/composables/useSectionCatalog";
import { maxCatalogPage } from "~/utils/catalog-query";

const { t } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const loadFailed = ref(false);
const keys = ref<ApiKey[]>([]);
const toolbar = useTemplateRef<InstanceType<typeof ListToolbar>>("toolbar");
const { filters, keyword, submitSearch, clearSearch, changePage, changeSize } = useSectionCatalog();

function resetSearch() {
  clearSearch();
  toolbar.value?.$el.querySelector("input").focus();
}

const matchedKeys = computed(() =>
  keys.value.filter((key) =>
    key.name.toLocaleLowerCase().includes(filters.value.q.toLocaleLowerCase()),
  ),
);
const visibleKeys = computed(() =>
  matchedKeys.value.slice(
    (filters.value.page - 1) * filters.value.size,
    filters.value.page * filters.value.size,
  ),
);

watch([filters, matchedKeys, loading, loadFailed], ([query, matches, busy, failed]) => {
  const lastPage = maxCatalogPage(matches.length, query.size);
  if (!busy && !failed && query.page > lastPage) changePage(lastPage, true);
});

const invalidPage = computed(
  () => filters.value.page > maxCatalogPage(matchedKeys.value.length, filters.value.size),
);

const dialogVisible = ref(false);
const NEVER_EXPIRES = 0;
const createdKey = ref<ApiKeyCreated | null>(null);
const {
  handleSubmit,
  resetForm,
  isSubmitting: creating,
} = useForm({
  initialValues: { name: "", expiresInDays: NEVER_EXPIRES },
  validationSchema: computed(() =>
    toTypedSchema(
      z.object({
        name: z
          .string()
          .trim()
          .min(1, t("common.required", { name: t("apiKeys.name") }))
          .max(64, t("common.nameLengthError")),
        expiresInDays: z.number(),
      }),
    ),
  ),
});

const createdKeyDialog = computed({
  get: () => createdKey.value !== null,
  set: (visible: boolean) => {
    if (!visible) createdKey.value = null;
  },
});

let latestRead = 0;
async function loadKeys() {
  const read = ++latestRead;
  loading.value = true;
  try {
    const items = await listApiKeys();
    if (read !== latestRead) return;
    keys.value = items;
    loadFailed.value = false;
  } catch (error) {
    if (read !== latestRead) return;
    loadFailed.value = true;
    notifyError(error, t("common.loadFailed"));
  } finally {
    if (read === latestRead) loading.value = false;
  }
}

const canCreateApiKey = computed(() => !!authStore.user);

function openCreate() {
  if (!canCreateApiKey.value) return;
  resetForm();
  createdKey.value = null;
  dialogVisible.value = true;
}

const submitCreate = handleSubmit(async ({ name, expiresInDays }) => {
  try {
    createdKey.value = await createApiKey(
      name,
      expiresInDays === NEVER_EXPIRES ? undefined : expiresInDays,
    );
    dialogVisible.value = false;
    await loadKeys();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
});

async function removeKey(key: ApiKey) {
  const accepted = await confirm({
    title: t("apiKeys.deleteConfirm", { name: key.name }),
    confirmText: t("common.delete"),
    tone: "danger",
  });
  if (!accepted) return;
  try {
    await deleteApiKey(key.id);
    keys.value = keys.value.filter((item) => item.id !== key.id);
    toast.success(t("apiKeys.deleted"));
    await loadKeys();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

function isExpired(expiresAt: string | null): boolean {
  if (!expiresAt) return false;
  return new Date(expiresAt).getTime() < Date.now();
}

onMounted(loadKeys);
</script>

<template>
  <DataTableShell
    catalog
    :viewport-label="t('apiKeys.title')"
    :viewport-key="filters.q"
    :total="matchedKeys.length"
    :page="filters.page"
    :page-size="filters.size"
    :loading="loading"
    @page-change="changePage($event, invalidPage)"
    @page-size-change="changeSize"
  >
    <template #toolbar>
      <ListToolbar
        ref="toolbar"
        v-model="keyword"
        :placeholder="t('apiKeys.searchPlaceholder')"
        @search="submitSearch()"
        @clear="resetSearch"
      />
    </template>
    <template #toolbarActions>
      <Button type="button" :disabled="!canCreateApiKey" @click="openCreate">
        <Plus aria-hidden="true" />{{ t("apiKeys.create") }}
      </Button>
    </template>
    <div
      v-if="loadFailed"
      class="flex flex-wrap items-center justify-between gap-2 p-3"
      role="status"
    >
      {{ t("common.loadFailed") }}
      <Button variant="outline" :disabled="loading" @click="loadKeys"
        ><LoaderCircle v-if="loading" class="animate-spin" aria-hidden="true" />{{
          t("common.refresh")
        }}</Button
      >
    </div>
    <el-table
      v-if="!loadFailed || visibleKeys.length"
      :data="visibleKeys"
      class="console-responsive-table console-list-table w-full"
    >
      <el-table-column prop="name" :label="t('apiKeys.name')" min-width="160">
        <template #default="{ row }">
          <span class="font-semibold text-[var(--ink-heading)]" :title="row.name">{{
            row.name
          }}</span>
        </template>
      </el-table-column>

      <el-table-column prop="key_mask" :label="t('apiKeys.key')" min-width="180">
        <template #default="{ row }">
          <ListCellText :value="row.key_mask" mono />
        </template>
      </el-table-column>

      <el-table-column :label="t('apiKeys.createdAt')" min-width="160">
        <template #default="{ row }">
          <span class="font-mono text-xs tabular-nums text-[var(--ink-secondary)]">
            {{ formatDateTime(row.created_at) }}
          </span>
        </template>
      </el-table-column>

      <el-table-column :label="t('apiKeys.lastUsed')" min-width="160">
        <template #default="{ row }">
          <span class="font-mono text-xs tabular-nums text-[var(--ink-secondary)]">
            {{ row.last_used_at ? formatDateTime(row.last_used_at) : "-" }}
          </span>
        </template>
      </el-table-column>

      <el-table-column :label="t('apiKeys.expiresAt')" min-width="160">
        <template #default="{ row }">
          <span v-if="row.expires_at === null" class="text-xs text-[var(--ink-secondary)]">{{
            t("apiKeys.never")
          }}</span>
          <StatusBadge v-else-if="isExpired(row.expires_at)" tone="danger">
            {{ t("apiKeys.expired") }}
          </StatusBadge>
          <span v-else class="font-mono text-xs tabular-nums text-[var(--ink-secondary)]">
            {{ formatDateTime(row.expires_at) }}
          </span>
        </template>
      </el-table-column>

      <!-- @vue-generic {ApiKey} -->
      <el-table-column
        class-name="console-action-column"
        fixed="right"
        :label="t('common.actions')"
        width="84"
        align="right"
      >
        <template #default="{ row }">
          <ListRowActions
            :actions="[
              {
                label: t('common.delete'),
                run: () => removeKey(row),
                inline: true,
                danger: true,
              },
            ]"
          />
        </template>
      </el-table-column>

      <template #empty>
        <CollectionFeedback
          v-if="filters.q"
          kind="filtered"
          :title="t('common.noSearchResults')"
          :description="t('apiKeys.filteredHint')"
        >
          <Button type="button" variant="outline" @click="resetSearch">
            {{ t("common.clearSearch") }}
          </Button>
        </CollectionFeedback>
        <Empty v-else class="w-full px-2 py-4">
          <EmptyHeader>
            <EmptyDescription>{{ t("apiKeys.emptyList") }}</EmptyDescription>
          </EmptyHeader>
        </Empty>
      </template>
    </el-table>
  </DataTableShell>

  <Dialog :open="dialogVisible" @update:open="!creating && (dialogVisible = $event)">
    <DialogContent :aria-describedby="undefined" @interact-outside.prevent>
      <DialogHeader
        ><DialogTitle>{{ t("apiKeys.create") }}</DialogTitle></DialogHeader
      >
      <form class="grid gap-4" @submit.prevent="!creating && submitCreate($event)">
        <FormField v-slot="{ componentField }" name="name">
          <FormItem>
            <FormLabel>{{ t("apiKeys.name") }}</FormLabel>
            <FormControl
              ><Input
                v-bind="componentField"
                maxlength="64"
                :placeholder="t('common.placeholder.name')"
                :readonly="creating"
            /></FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <FormField v-slot="{ componentField }" name="expiresInDays">
          <FormItem>
            <FormLabel>{{ t("apiKeys.expiresInDaysLabel") }}</FormLabel>
            <Select v-bind="componentField" :disabled="creating">
              <FormControl
                ><SelectTrigger class="w-full"><SelectValue /></SelectTrigger
              ></FormControl>
              <SelectContent>
                <SelectItem :value="NEVER_EXPIRES">{{ t("apiKeys.never") }}</SelectItem>
                <SelectItem v-for="days in [7, 30, 90, 180, 365]" :key="days" :value="days">{{
                  t(`apiKeys.days${days}`)
                }}</SelectItem>
              </SelectContent>
            </Select>
          </FormItem>
        </FormField>
        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            :disabled="creating"
            @click="dialogVisible = false"
            >{{ t("common.cancel") }}</Button
          >
          <Button type="submit" :disabled="creating"
            ><LoaderCircle v-if="creating" aria-hidden="true" class="animate-spin" />{{
              t("common.confirm")
            }}</Button
          >
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>
  <Dialog v-model:open="createdKeyDialog">
    <DialogContent @interact-outside.prevent>
      <DialogHeader>
        <DialogTitle>{{ t("apiKeys.createdTitle") }}</DialogTitle>
        <DialogDescription class="text-[var(--status-warning)]">{{
          t("apiKeys.showOnceWarning")
        }}</DialogDescription>
      </DialogHeader>
      <div v-if="createdKey" class="grid gap-2">
        <Label for="created-api-key">{{ t("apiKeys.key") }}</Label>
        <div class="flex items-center gap-2">
          <Input id="created-api-key" readonly :model-value="createdKey.key" class="font-mono" />
          <CopyButton :text="createdKey.key" />
        </div>
      </div>
      <DialogFooter
        ><Button @click="createdKey = null">{{ t("common.confirm") }}</Button></DialogFooter
      >
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.console-list-table :deep(.ep-table__empty-block),
.console-list-table :deep(.el-table__empty-block) {
  position: relative;
  width: 100% !important;
}

.console-list-table :deep(.ep-scrollbar__wrap:has(.ep-table__empty-block) .ep-scrollbar__view),
.console-list-table :deep(.el-scrollbar__wrap:has(.el-table__empty-block) .el-scrollbar__view) {
  width: 100%;
}

.console-list-table :deep(.ep-table__empty-text),
.console-list-table :deep(.el-table__empty-text) {
  position: static;
  width: 100%;
  transform: none;
}
</style>
