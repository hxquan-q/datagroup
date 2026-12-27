<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { useElementSize } from "@vueuse/core";
import { CircleAlert } from "@lucide/vue";
import { listPrincipalAcls, listUserGroups, type UserGroupVO } from "~/api/people";
import { peopleKeys, subjectKeys } from "~/api/query-keys";
import CollectionFeedback from "~/components/common/CollectionFeedback.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import WorkspaceColumns from "~/components/common/WorkspaceColumns.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import GroupFormDialog from "~/components/people/GroupFormDialog.vue";
import GroupTable from "~/components/people/GroupTable.vue";
import UserGroupDetailPanel from "~/components/people/UserGroupDetailPanel.vue";
import type { UserGroupListItem } from "~/components/people/peopleFormat";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";

const { t } = useI18n();
const queryClient = useQueryClient();

const collapseAt = 900;
const container = ref<HTMLElement>();
const { width } = useElementSize(container);

const searchInput = ref("");
const appliedKeyword = ref("");
const selectedId = ref<string | null>(null);
const editingGroup = ref<UserGroupVO | null>(null);
const groupFormOpen = ref(false);

const {
  data: itemsData,
  isError: groupsFailed,
  isFetching: groupsFetching,
  isPending: groupsPending,
  refetch: refetchGroups,
} = useQuery({
  queryKey: computed(() => peopleKeys.groupList(appliedKeyword.value)),
  queryFn: async ({ signal }): Promise<UserGroupListItem[]> => {
    const groups = await listUserGroups(appliedKeyword.value || undefined, signal);
    const acls = await Promise.all(
      groups.map((group) => listPrincipalAcls("GROUP", group.id, signal)),
    );
    return groups.map((group, index) => ({
      group,
      subjects: (acls[index] ?? []).map((acl) => acl.resource_name || acl.resource_id),
    }));
  },
  staleTime: 0,
  meta: { inlineError: true },
});

const items = computed(() => itemsData.value ?? []);
const stale = computed(() => groupsFailed.value && items.value.length > 0);

watch(
  items,
  (list) => {
    if (!list.length) {
      selectedId.value = null;
      return;
    }
    if (!selectedId.value || !list.some((item) => item.group.id === selectedId.value)) {
      selectedId.value = list[0]?.group.id ?? null;
    }
  },
  { immediate: true },
);
const selectedGroup = computed(
  () => items.value.find((item) => item.group.id === selectedId.value)?.group ?? null,
);

function submitSearch() {
  const q = searchInput.value.trim();
  searchInput.value = q;
  if (q === appliedKeyword.value) void refetchGroups();
  else appliedKeyword.value = q;
}

function clearSearch() {
  searchInput.value = "";
  if (appliedKeyword.value) appliedKeyword.value = "";
  else void refetchGroups();
}

function openEdit(group: UserGroupVO) {
  editingGroup.value = group;
  groupFormOpen.value = true;
}

function groupSaved() {
  void queryClient.invalidateQueries({ queryKey: peopleKeys.all });
  void queryClient.invalidateQueries(subjectKeys.aclLists());
}

function groupDeleted() {
  selectedId.value = null;
  void queryClient.invalidateQueries({ queryKey: peopleKeys.all });
  void queryClient.invalidateQueries(subjectKeys.aclLists());
}
</script>

<template>
  <div ref="container" class="people-page section-catalog">
    <WorkspaceColumns
      :columns="['minmax(0, 1fr)', 'minmax(300px, 360px)']"
      :collapse="collapseAt"
      fill-available
      gap="16"
    >
      <DataTableShell
        catalog
        class="people-list-panel"
        :viewport-label="width >= collapseAt ? t('people.groups.tableLabel') : undefined"
        :viewport-key="appliedKeyword"
        :loading="groupsFetching"
        :pagination-disabled="groupsFetching"
        :skeleton="groupsPending"
        :skeleton-label="t('people.groups.loading')"
      >
        <template #toolbar>
          <ListToolbar
            v-model="searchInput"
            catalog
            :placeholder="t('people.groups.searchPlaceholder')"
            @search="submitSearch"
            @clear="clearSearch"
          />
        </template>

        <CollectionFeedback
          v-if="groupsFailed && !stale"
          kind="error"
          :title="t('people.groups.loadFailed')"
          :description="t('people.groups.loadFailedHint')"
        >
          <Button
            type="button"
            variant="outline"
            :disabled="groupsFetching"
            @click="refetchGroups()"
          >
            {{ t("common.refresh") }}
          </Button>
        </CollectionFeedback>
        <CollectionFeedback
          v-else-if="!items.length"
          :kind="appliedKeyword ? 'filtered' : 'empty'"
          :title="t(appliedKeyword ? 'people.groups.emptyFiltered' : 'people.groups.emptyList')"
          :description="
            t(appliedKeyword ? 'people.groups.emptyFilteredHint' : 'people.groups.emptyHint')
          "
        >
          <Button v-if="appliedKeyword" type="button" variant="outline" @click="clearSearch">
            {{ t("common.clearSearch") }}
          </Button>
        </CollectionFeedback>
        <template v-else>
          <div v-if="stale" class="people-stale" role="status">
            <span class="people-stale-text">
              <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
              {{ t("people.groups.stale") }}
            </span>
            <Button
              type="button"
              variant="outline"
              size="sm"
              :disabled="groupsFetching"
              @click="refetchGroups()"
            >
              {{ t("common.refresh") }}
            </Button>
          </div>
          <GroupTable :items="items" :selected-id="selectedId" @select="selectedId = $event" />
        </template>
      </DataTableShell>

      <UserGroupDetailPanel
        v-if="selectedGroup"
        :key="selectedGroup.id"
        :group="selectedGroup"
        @edit="openEdit"
        @deleted="groupDeleted"
      />
      <WorkSurface v-else as="div" class="people-detail">
        <div
          v-if="groupsPending"
          class="grid gap-2"
          role="status"
          :aria-label="t('people.detail.loading')"
        >
          <Skeleton class="h-6 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
          <Skeleton class="h-4 w-2/3 motion-reduce:animate-none" aria-hidden="true" />
          <Skeleton class="h-4 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
        </div>
        <CollectionFeedback
          v-else
          kind="empty"
          :title="t('people.groups.selectTitle')"
          :description="t('people.groups.selectDescription')"
        />
      </WorkSurface>
    </WorkspaceColumns>

    <GroupFormDialog v-model="groupFormOpen" :group="editingGroup" @saved="groupSaved" />
  </div>
</template>

<style scoped>
.people-page,
.people-list-panel {
  min-width: 0;
}

.people-detail {
  min-block-size: 100%;
}

.people-stale {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
  padding: 8px 12px;
  border-block-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.people-stale-text {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.people-stale-text :deep(svg) {
  flex: none;
  color: var(--status-warning);
}
</style>
