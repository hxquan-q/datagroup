<route lang="yaml">
meta:
  activeMenu: /subjects
</route>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { ElMessage } from "element-plus";
import { CircleAlert, LoaderCircle, Plus, RefreshCw } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import type { SubjectVO } from "~/api/subject";
import { deleteSubject, getSubject, listSubjects } from "~/api/subject";
import { notifyError } from "~/api/http";
import { subjectKeys, workbenchKeys } from "~/api/query-keys";
import AuthDialog from "~/components/common/AuthDialog.vue";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import ViewModeToggle from "~/components/common/ViewModeToggle.vue";
import SubjectCardGrid from "~/components/subject/SubjectCardGrid.vue";
import SubjectTable from "~/components/subject/SubjectTable.vue";
import { Button } from "~/components/ui/button";
import { confirm } from "~/composables/confirm";
import {
  maxCatalogPage,
  readSimpleCatalogQuery,
  simpleCatalogQuery,
  type SimpleCatalogQuery,
} from "~/utils/catalog-query";

const { t } = useI18n();
const route = useRoute();
const router = useRouter();
const queryClient = useQueryClient();

const viewMode = useLocalStorage<"table" | "cards">("xiaoai.subjects.view", "table");
const dialogVisible = ref(false);
const currentSubject = ref<SubjectVO | null>(null);
const authDialogVisible = ref(false);
const authResourceId = ref("");

const filters = computed(() => readSimpleCatalogQuery(route.query));
const searchKeyword = ref(filters.value.q);
watch(
  () => filters.value.q,
  (keyword) => (searchKeyword.value = keyword),
);

const { data, isError, isFetching, isPending, refetch } = useQuery({
  queryKey: computed(() => subjectKeys.list(filters.value)),
  queryFn: ({ queryKey: [, , { page, size, q }], signal }) =>
    listSubjects(page, size, q || undefined, signal),
  staleTime: 0,
  meta: { inlineError: true },
});

const subjects = computed(() => data.value?.data ?? []);
const total = computed(() => data.value?.total ?? 0);
const stale = computed(() => isError.value && subjects.value.length > 0);
const lastPage = computed(() => maxCatalogPage(total.value, filters.value.size));
const invalidPage = computed(() => Boolean(data.value && filters.value.page > lastPage.value));

function navigate(next: SimpleCatalogQuery, replace = false) {
  const location = { path: "/subjects", query: { ...route.query, ...simpleCatalogQuery(next) } };
  return replace ? router.replace(location) : router.push(location);
}

watch(
  [invalidPage, lastPage, isFetching, isError],
  ([invalid, page, fetching, error]) => {
    if (invalid && !fetching && !error) void navigate({ ...filters.value, page }, true);
  },
  { immediate: true },
);

function submitSearch() {
  const q = searchKeyword.value.trim();
  searchKeyword.value = q;
  if (q === filters.value.q && filters.value.page === 1) void refetch();
  else void navigate({ ...filters.value, q, page: 1 });
}

function clearSearch() {
  searchKeyword.value = "";
  if (filters.value.q || filters.value.page !== 1) {
    void navigate({ ...filters.value, q: "", page: 1 });
  }
}

function changePage(page: number) {
  if (!isFetching.value && !invalidPage.value && filters.value.page !== page) {
    void navigate({ ...filters.value, page });
  }
}

function changeSize(size: number) {
  if (!isFetching.value && filters.value.size !== size) {
    void navigate({ ...filters.value, size, page: 1 });
  }
}

function subjectPath(subject: SubjectVO) {
  return {
    path: "/subjects/" + encodeURIComponent(subject.id),
    query: simpleCatalogQuery(filters.value),
  };
}

/** Warms the subject detail cache from a link inside the list before it is opened. */
function prefetchSubjectFromLink(event: Event) {
  const link = (event.target as Element | null)?.closest<HTMLAnchorElement>("a[href]");
  const match = link?.pathname.match(/^\/subjects\/([^/]+)$/);
  if (!match) return;
  const id = decodeURIComponent(match[1]);
  if (id === "import") return;
  void queryClient.prefetchQuery({
    queryKey: subjectKeys.detail(id),
    queryFn: ({ signal }) => getSubject(id, signal),
    meta: { inlineError: true },
  });
}

function authorize(subject: SubjectVO) {
  authResourceId.value = subject.id;
  authDialogVisible.value = true;
}

function openEditor(subject?: SubjectVO) {
  currentSubject.value = subject ? { ...subject } : null;
  dialogVisible.value = true;
}

async function invalidateLists() {
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: subjectKeys.lists() }),
    queryClient.invalidateQueries({ queryKey: workbenchKeys.all }),
  ]);
}

async function remove(subject: SubjectVO) {
  if (
    !(await confirm({
      title: t("subject.directory.deleteTitle"),
      description: t("subject.directory.deleteDescription", { name: subject.name }),
      tone: "danger",
      confirmText: t("common.delete"),
    }))
  )
    return;

  try {
    await deleteSubject(subject.id);
    ElMessage.success(t("common.deleteSuccess"));
    void queryClient.invalidateQueries({ queryKey: subjectKeys.subject(subject.id) });
    await invalidateLists();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

function saved() {
  dialogVisible.value = false;
  if (currentSubject.value) {
    void queryClient.invalidateQueries({ queryKey: subjectKeys.subject(currentSubject.value.id) });
  }
  void invalidateLists();
}
</script>

<template>
  <ListPageShell fill-available>
    <template #heading>
      <DetailPageShell
        :breadcrumbs="[{ label: t('layout.side.groups.data') }, { label: t('subject.title') }]"
        :title="t('subject.title')"
        :description="t('subject.subtitle')"
      >
        <template #actions>
          <Button type="button" @click="openEditor()">
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("subject.createButton") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>
    <DataTableShell
      catalog
      :viewport-label="t('subject.title')"
      :viewport-key="route.fullPath"
      :total="invalidPage ? 0 : total"
      :page="filters.page"
      :page-size="filters.size"
      :frameless="viewMode === 'cards'"
      :pagination-disabled="isFetching"
      :skeleton="isPending || (invalidPage && !isError)"
      :skeleton-label="t('subject.directory.loading')"
      :skeleton-variant="viewMode === 'cards' ? 'cards' : 'table'"
      @page-change="changePage"
      @page-size-change="changeSize"
      @mouseover="prefetchSubjectFromLink"
      @focusin="prefetchSubjectFromLink"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          catalog
          :placeholder="t('subject.searchPlaceholder')"
          @search="submitSearch"
          @clear="clearSearch"
        >
          <template #actions>
            <ViewModeToggle v-model="viewMode" />
            <Button
              type="button"
              variant="outline"
              size="icon"
              class="subject-refresh"
              :disabled="isFetching"
              :aria-label="t('common.refresh')"
              :title="t('common.refresh')"
              @click="refetch()"
            >
              <LoaderCircle v-if="isFetching" :size="16" class="animate-spin" aria-hidden="true" />
              <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
            </Button>
          </template>
        </ListToolbar>
      </template>

      <CollectionFeedback
        v-if="isError && !stale"
        kind="error"
        :title="t('subject.directory.loadFailed')"
        :description="t('subject.directory.loadFailedHint')"
      >
        <Button type="button" variant="outline" :disabled="isFetching" @click="refetch()">
          {{ t("subject.directory.retry") }}
        </Button>
      </CollectionFeedback>
      <CollectionFeedback
        v-else-if="!subjects.length"
        :kind="filters.q ? 'filtered' : 'empty'"
        :title="t(filters.q ? 'common.noSearchResults' : 'subject.noSubject')"
        :description="
          t(filters.q ? 'subject.directory.filteredHint' : 'subject.directory.emptyHint')
        "
      >
        <Button v-if="filters.q" type="button" variant="outline" @click="clearSearch">
          {{ t("common.clearSearch") }}
        </Button>
      </CollectionFeedback>
      <template v-else>
        <div v-if="stale" class="subject-stale" role="status">
          <span class="flex items-center gap-2">
            <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("subject.directory.stale") }}
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="isFetching"
            @click="refetch()"
          >
            {{ t("subject.directory.retry") }}
          </Button>
        </div>
        <SubjectCardGrid
          v-if="viewMode === 'cards'"
          :subjects="subjects"
          :to="subjectPath"
          @edit="openEditor"
          @authorize="authorize"
          @delete="remove"
        />
        <SubjectTable
          v-else
          :data="subjects"
          :to="subjectPath"
          @edit="openEditor"
          @authorize="authorize"
          @delete="remove"
        />
      </template>
    </DataTableShell>

    <SubjectDialog v-model="dialogVisible" :subject="currentSubject" @success="saved" />
    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="SUBJECT"
      :resource-id="authResourceId"
    />
  </ListPageShell>
</template>

<style scoped>
.subject-stale {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  padding: 8px 12px;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-support);
}
.subject-stale :deep(svg) {
  flex-shrink: 0;
  color: var(--status-warning);
}
@media (width < 768px) {
  .subject-refresh {
    min-height: 40px;
    min-width: 40px;
  }
}
</style>
