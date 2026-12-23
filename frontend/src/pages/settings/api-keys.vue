<script setup lang="ts">
import { confirm } from "~/composables/confirm";
import { computed, onMounted, ref, watch } from "vue";
import { ElMessage, type FormInstance, type FormRules } from "element-plus";
import { Plus, Copy } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { formatDateTime } from "~/composables/datetime";
import { copyToClipboard } from "~/utils/clipboard";
import { notifyError } from "~/api/http";
import { createApiKey, deleteApiKey, listApiKeys } from "~/api/auth";
import type { ApiKey, ApiKeyCreated } from "~/api/types";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ListRowActions from "~/components/common/ListRowActions.vue";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyContent from "~/components/ui/empty/EmptyContent.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import { Button } from "~/components/ui/button";
import { useAuthStore } from "~/stores/auth";
import { useSectionCatalog } from "~/composables/useSectionCatalog";
import { maxCatalogPage } from "~/utils/catalog-query";

const { t } = useI18n();
const authStore = useAuthStore();

const loading = ref(false);
const loadFailed = ref(false);
const keys = ref<ApiKey[]>([]);
const { filters, keyword, navigate } = useSectionCatalog();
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
  if (!busy && !failed && query.page > lastPage) void navigate({ ...query, page: lastPage }, true);
});

function changePage(page: number) {
  const query = filters.value;
  const replacingInvalidPage = query.page > maxCatalogPage(matchedKeys.value.length, query.size);
  void navigate({ ...query, page }, replacingInvalidPage);
}

function searchKeys() {
  const q = keyword.value.trim();
  keyword.value = q;
  void navigate({ ...filters.value, q, page: 1 });
}

const dialogVisible = ref(false);
const creating = ref(false);
const formRef = ref<FormInstance>();
// Select sentinel for "never expires". el-select cannot render a null option value
// (selected state is indistinguishable from unselected), so 0 is used in the form
// and converted to undefined (→ omitted from JSON → null → expiresAt=null) on submit.
const NEVER_EXPIRES = 0;
const createForm = ref({ name: "", expiresInDays: NEVER_EXPIRES });
const createdKey = ref<ApiKeyCreated | null>(null);

const rules = computed<FormRules>(() => ({
  name: [
    { required: true, message: t("common.required", { name: t("apiKeys.name") }), trigger: "blur" },
    { max: 64, message: t("common.nameLengthError"), trigger: "blur" },
  ],
}));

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
  createForm.value = { name: "", expiresInDays: NEVER_EXPIRES };
  createdKey.value = null;
  dialogVisible.value = true;
}

async function submitCreate() {
  if (creating.value || !formRef.value) return;
  creating.value = true;
  createForm.value.name = createForm.value.name.trim();
  try {
    const valid = await formRef.value.validate().catch(() => false);
    if (!valid) return;
    const { name, expiresInDays } = createForm.value;
    createdKey.value = await createApiKey(
      name,
      expiresInDays === NEVER_EXPIRES ? undefined : expiresInDays,
    );
    dialogVisible.value = false;
    await loadKeys();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    creating.value = false;
  }
}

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
    ElMessage.success(t("apiKeys.deleted"));
    await loadKeys();
  } catch (error: any) {
    console.error("Failed to delete API key:", error);
    notifyError(error, t("common.operationFailed"));
  }
}

async function copyText(text: string) {
  const success = await copyToClipboard(text);
  if (success) {
    ElMessage.success(t("common.copySuccess"));
  } else {
    ElMessage.error(t("common.copyFailed"));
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
    @page-change="changePage"
    @page-size-change="navigate({ ...filters, size: $event, page: 1 })"
  >
    <template #toolbar>
      <ListToolbar
        v-model="keyword"
        :placeholder="t('apiKeys.searchPlaceholder')"
        @search="searchKeys"
        @clear="searchKeys"
      />
    </template>
    <template #toolbarActions>
      <el-button type="primary" :icon="Plus" :disabled="!canCreateApiKey" @click="openCreate">
        {{ t("apiKeys.create") }}
      </el-button>
    </template>
    <div
      v-if="loadFailed"
      class="flex flex-wrap items-center justify-between gap-2 p-3"
      role="status"
    >
      {{ t("common.loadFailed") }}
      <el-button :loading="loading" @click="loadKeys">{{ t("common.refresh") }}</el-button>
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
          <StatusBadge v-if="row.expires_at === null">{{ t("apiKeys.never") }}</StatusBadge>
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
        <Empty class="py-4">
          <EmptyHeader>
            <EmptyDescription>
              {{ t(filters.q ? "common.noSearchResults" : "apiKeys.emptyList") }}
            </EmptyDescription>
          </EmptyHeader>
          <EmptyContent v-if="!filters.q">
            <Button
              type="button"
              variant="outline"
              :disabled="!canCreateApiKey"
              @click="openCreate"
            >
              {{ t("apiKeys.create") }}
            </Button>
          </EmptyContent>
        </Empty>
      </template>
    </el-table>
  </DataTableShell>

  <el-dialog
    v-model="dialogVisible"
    :title="t('apiKeys.create')"
    width="520px"
    :close-on-click-modal="false"
    destroy-on-close
  >
    <el-form
      id="api-key-create-form"
      ref="formRef"
      :model="createForm"
      :rules="rules"
      label-position="top"
      @submit.prevent="submitCreate"
    >
      <el-form-item :label="t('apiKeys.name')" prop="name">
        <el-input
          v-model="createForm.name"
          :placeholder="t('common.placeholder.name')"
          maxlength="64"
          show-word-limit
        />
      </el-form-item>

      <el-form-item :label="t('apiKeys.expiresInDaysLabel')">
        <el-select v-model="createForm.expiresInDays" class="w-full">
          <el-option :label="t('apiKeys.never')" :value="NEVER_EXPIRES" />
          <el-option :label="t('apiKeys.days7')" :value="7" />
          <el-option :label="t('apiKeys.days30')" :value="30" />
          <el-option :label="t('apiKeys.days90')" :value="90" />
          <el-option :label="t('apiKeys.days180')" :value="180" />
          <el-option :label="t('apiKeys.days365')" :value="365" />
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="dialogVisible = false">{{ t("common.cancel") }}</el-button>
      <el-button type="primary" native-type="submit" form="api-key-create-form" :loading="creating">
        {{ t("common.confirm") }}
      </el-button>
    </template>
  </el-dialog>

  <el-dialog
    v-model="createdKeyDialog"
    :title="t('apiKeys.createdTitle')"
    width="560px"
    :close-on-click-modal="false"
  >
    <p class="mb-4 text-sm text-[var(--status-warning)]">{{ t("apiKeys.showOnceWarning") }}</p>

    <div class="secret-callout space-y-2">
      <label for="created-api-key" class="block text-xs font-semibold text-[var(--ink-secondary)]">
        {{ t("apiKeys.key") }}
      </label>
      <el-input
        id="created-api-key"
        :model-value="createdKey?.key"
        readonly
        size="large"
        class="secret-callout-input font-mono"
      >
        <template #append>
          <el-button type="primary" :icon="Copy" @click="copyText(createdKey?.key || '')">
            {{ t("common.copy") }}
          </el-button>
        </template>
      </el-input>
    </div>

    <template #footer>
      <el-button type="primary" @click="createdKey = null">
        {{ t("common.confirm") }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.secret-callout {
  padding: 12px;
  border: 1px solid var(--selection-border);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.secret-callout-input :deep(.ep-input__wrapper) {
  background: var(--surface-default);
}
</style>
