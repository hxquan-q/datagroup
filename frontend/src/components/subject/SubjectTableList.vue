<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { CircleAlert, LoaderCircle, Plus, RefreshCw, Unlink } from "@lucide/vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { useRoute, useRouter } from "vue-router";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import { canManageSubject } from "~/api/permission";
import { normalizeError } from "~/api/error";
import { getSubjectTables, removeTableFromSubject, type TableInfoVO } from "~/api/subject";
import { subjectKeys } from "~/api/query-keys";
import { notifyError } from "~/api/http";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListCellText from "~/components/common/ListCellText.vue";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";
import {
  maxCatalogPage,
  readSimpleCatalogQuery,
  simpleCatalogQuery,
  type SimpleCatalogQuery,
} from "~/utils/catalog-query";
import SubjectTablePicker from "./SubjectTablePicker.vue";
import { invalidateSubjectLinks } from "./subject-table-cache";

const props = defineProps<{ subjectId: string; datasourceId: string }>();
const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const client = useQueryClient();
const mobile = useMediaQuery("(width < 768px)");
const container = ref<HTMLElement>();
const { width } = useElementSize(container);
const picker = ref(false);
const removing = ref(false);
const filters = computed(() =>
  readSimpleCatalogQuery({
    q: route.query.table_q ?? null,
    page: route.query.table_page ?? null,
    size: route.query.table_size ?? null,
  }),
);
const keyword = ref(filters.value.q);
watch(
  () => filters.value.q,
  (q) => (keyword.value = q),
);

const tables = useQuery({
  queryKey: computed(() => subjectKeys.linkedTables(props.subjectId, filters.value)),
  queryFn: ({ signal, queryKey: [, id, , { page, size, q }] }) =>
    getSubjectTables(id, page, size, q || undefined, signal),
  meta: { inlineError: true },
});
const access = useQuery({
  queryKey: computed(() => subjectKeys.tableAccess(props.subjectId)),
  queryFn: async ({ signal, queryKey: [, id] }) => {
    try {
      return (await canManageSubject(id, signal)) ? "editor" : "unknown";
    } catch (error) {
      if (normalizeError(error).status === 403) return "viewer";
      throw error;
    }
  },
  meta: { inlineError: true },
  staleTime: 0,
});

const data = computed(() => tables.data.value?.data ?? []);
const total = computed(() => tables.data.value?.total ?? 0);
const stale = computed(() => tables.isError.value && data.value.length > 0);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const invalidPage = computed(() =>
  Boolean(tables.data.value && filters.value.page > lastPage.value),
);
const editable = computed(
  () => access.data.value === "editor" && !access.isFetching.value && !access.isError.value,
);
const accessLabel = computed(() => {
  if (access.isPending.value || access.isFetching.value)
    return "subject.linkedTables.checkingAccess";
  if (access.isError.value || access.data.value === "unknown")
    return "subject.linkedTables.accessUnknown";
  return access.data.value === "viewer" ? "subject.linkedTables.readOnly" : "";
});

function navigate(next: SimpleCatalogQuery, replace = false) {
  const { q, page, size } = simpleCatalogQuery(next);
  const target = {
    path: "/subjects/" + encodeURIComponent(props.subjectId) + "/tables",
    query: { ...route.query, table_q: q, table_page: page, table_size: size },
  };
  return replace ? router.replace(target) : router.push(target);
}
watch(
  [invalidPage, lastPage, tables.isFetching, tables.isError],
  ([invalid, page, fetching, error]) => {
    if (invalid && !fetching && !error) void navigate({ ...filters.value, page }, true);
  },
  { immediate: true },
);

function submitSearch() {
  const q = keyword.value.trim();
  keyword.value = q;
  if (q === filters.value.q && filters.value.page === 1) void tables.refetch();
  else void navigate({ ...filters.value, q, page: 1 });
}

function clear() {
  keyword.value = "";
  if (filters.value.q || filters.value.page !== 1)
    void navigate({ ...filters.value, q: "", page: 1 });
}

function changePage(page: number) {
  if (!tables.isFetching.value && !invalidPage.value && filters.value.page !== page) {
    void navigate({ ...filters.value, page });
  }
}

function changeSize(size: number) {
  if (!tables.isFetching.value && filters.value.size !== size) {
    void navigate({ ...filters.value, size, page: 1 });
  }
}

function refresh() {
  if (!tables.isFetching.value) void tables.refetch();
  if (!access.isFetching.value) void access.refetch();
}

async function remove(table: TableInfoVO) {
  if (!editable.value || removing.value) return;
  const subjectId = props.subjectId;
  const accepted = await confirm({
    title: t("subject.linkedTables.removeTitle"),
    description: t("subject.removeTableConfirm", { name: table.name }),
    confirmText: t("common.remove"),
    tone: "danger",
  });
  if (!accepted || subjectId !== props.subjectId || !editable.value) return;
  removing.value = true;
  try {
    await removeTableFromSubject(subjectId, table.id);
    ElMessage.success(t("subject.removeTableSuccess"));
    await invalidateSubjectLinks(client, subjectId, true);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    removing.value = false;
  }
}
</script>

<template>
  <section ref="container" class="linked-tables" :aria-label="t('subject.linkedTables.title')">
    <header class="linked-heading">
      <div class="min-w-0">
        <h2>{{ t("subject.linkedTables.title") }}</h2>
        <p>{{ t("subject.linkedTables.subtitle") }}</p>
      </div>
      <Button v-if="editable" type="button" @click="picker = true">
        <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
        {{ t("subject.addTable") }}
      </Button>
    </header>
    <DataTableShell
      catalog
      :page="filters.page"
      :page-size="filters.size"
      :total="invalidPage ? 0 : total"
      :pagination-disabled="tables.isFetching.value"
      @page-change="changePage"
      @page-size-change="changeSize"
    >
      <template #toolbar>
        <ListToolbar
          v-model="keyword"
          catalog
          :class="{ 'linked-toolbar--editor': !accessLabel }"
          :placeholder="t('subject.linkedTables.search')"
          @search="submitSearch"
          @clear="clear"
        >
          <template #actions>
            <span v-if="accessLabel" role="status" class="linked-access">{{ t(accessLabel) }}</span>
            <Button
              type="button"
              size="icon"
              variant="outline"
              :aria-label="t('common.refresh')"
              :disabled="tables.isFetching.value && access.isFetching.value"
              @click="refresh"
            >
              <LoaderCircle
                v-if="tables.isFetching.value || access.isFetching.value"
                :size="16"
                class="animate-spin"
                aria-hidden="true"
              />
              <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </template>
        </ListToolbar>
      </template>
      <div
        v-if="tables.isPending.value || (invalidPage && !tables.isError.value)"
        role="status"
        aria-busy="true"
        :aria-label="t('subject.linkedTables.loading')"
      >
        <div v-for="step in 4" :key="step" class="linked-skeleton">
          <Skeleton class="h-4 w-full" /><Skeleton class="h-4 w-full" />
        </div>
      </div>
      <CollectionFeedback
        v-else-if="tables.isError.value && !stale"
        kind="error"
        :title="t('subject.linkedTables.loadFailed')"
        :description="t('subject.linkedTables.loadFailedHint')"
      >
        <Button
          type="button"
          variant="outline"
          :disabled="tables.isFetching.value"
          @click="tables.refetch()"
        >
          {{ t("subject.directory.retry") }}
        </Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!data.length"
        :kind="filters.q ? 'filtered' : 'empty'"
        :title="t(filters.q ? 'common.noSearchResults' : 'subject.noTables')"
        :description="
          t(filters.q ? 'subject.linkedTables.filteredHint' : 'subject.linkedTables.emptyHint')
        "
      >
        <Button v-if="filters.q" type="button" variant="outline" @click="clear">
          {{ t("common.clearSearch") }}
        </Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="linked-stale" role="status">
          <span class="flex items-center gap-2">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("subject.linkedTables.stale") }}
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="tables.isFetching.value"
            @click="tables.refetch()"
          >
            {{ t("subject.directory.retry") }}
          </Button>
        </div>
        <ul v-if="mobile" :aria-label="t('subject.linkedTables.title')" class="min-w-0">
          <li v-for="row in data" :key="row.id" class="linked-row">
            <div class="min-w-0">
              <ListIdentityCell :label="row.name" :identifier="row.id" copyable-label />
              <p v-if="row.schema || row.description" class="linked-row-meta">
                <span v-if="row.schema" class="font-mono">{{ row.schema }}</span>
                <span v-if="row.description" :title="row.description">{{ row.description }}</span>
              </p>
              <p
                v-if="row.aliases?.length"
                class="linked-row-alias"
                :title="row.aliases.join(', ')"
              >
                {{ t("subject.directory.aliasList", { aliases: row.aliases.join(", ") }) }}
              </p>
            </div>
            <Button
              v-if="editable"
              type="button"
              size="icon"
              variant="ghost"
              class="linked-remove"
              :aria-label="t('subject.linkedTables.removeNamed', { name: row.name })"
              :disabled="removing"
              @click="remove(row)"
            >
              <Unlink :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </li>
        </ul>
        <el-table v-else :data="data" row-key="id" class="console-list-table w-full">
          <!-- @vue-generic {TableInfoVO} -->
          <el-table-column :label="t('common.tableName')" min-width="190">
            <template #default="{ row }">
              <ListIdentityCell :label="row.name" :identifier="row.id" copyable-label />
            </template>
          </el-table-column>
          <el-table-column :label="t('common.schema')" min-width="110">
            <template #default="{ row }"
              ><ListCellText :value="row.schema || null" mono
            /></template>
          </el-table-column>
          <el-table-column v-if="width >= 575" :label="t('common.aliases')" min-width="110">
            <template #default="{ row }"
              ><ListCellText :value="row.aliases?.join(', ') || null"
            /></template>
          </el-table-column>
          <el-table-column v-if="width >= 715" :label="t('common.description')" min-width="125">
            <template #default="{ row }"><ListCellText :value="row.description" /></template>
          </el-table-column>
          <!-- @vue-generic {TableInfoVO} -->
          <el-table-column v-if="editable" :label="t('common.actions')" :width="76" align="right">
            <template #default="{ row }">
              <Button
                type="button"
                variant="ghost"
                size="icon"
                :disabled="removing"
                :aria-label="t('subject.linkedTables.removeNamed', { name: row.name })"
                :title="t('subject.linkedTables.removeNamed', { name: row.name })"
                @click="remove(row)"
              >
                <Unlink :size="16" :stroke-width="1.75" aria-hidden="true" />
              </Button>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </DataTableShell>
    <SubjectTablePicker
      v-model="picker"
      :subject-id="subjectId"
      :datasource-id="datasourceId"
      :editable="editable"
    />
  </section>
</template>

<style scoped>
.linked-heading {
  display: flex;
  align-items: start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-block-end: 12px;
}
.linked-heading h2 {
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
}
.linked-heading p,
.linked-access {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.linked-heading p {
  margin-block-start: 4px;
}
.linked-skeleton,
.linked-row {
  display: grid;
  min-width: 0;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
}
.linked-skeleton {
  min-height: 48px;
  grid-template-columns: minmax(60px, 2fr) minmax(40px, 1fr);
}
.linked-row {
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
}
.linked-row + .linked-row,
.linked-skeleton + .linked-skeleton {
  border-block-start: 1px solid var(--stroke-default);
}
.linked-row-meta,
.linked-row-alias {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
  margin-block-start: 4px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.linked-row-meta > span,
.linked-row-alias {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.linked-remove {
  min-width: 44px;
  min-height: 44px;
}
.linked-stale {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 12px;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-support);
}
.linked-stale :deep(svg) {
  flex-shrink: 0;
  color: var(--status-warning);
}
@media (width < 768px) {
  .linked-tables :deep(.data-table-shell--catalog) {
    border: 0;
    border-radius: 0;
    background: transparent;
    box-shadow: none;
  }
  .linked-tables :deep(.data-table-toolbar),
  .linked-tables :deep(.data-table-footer),
  .linked-row,
  .linked-skeleton {
    padding-inline: 0;
  }
  .linked-toolbar--editor :deep(.console-toolbar-controls) {
    flex-basis: 0;
  }
  .linked-toolbar--editor :deep(.console-toolbar-actions) {
    margin-inline-start: 0;
  }
  .linked-toolbar--editor :deep(.console-toolbar-actions button) {
    min-height: 40px;
    min-width: 40px;
  }
}
</style>
