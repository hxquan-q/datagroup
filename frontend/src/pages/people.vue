<route lang="yaml">
meta:
  activeMenu: /people
  admin: true
</route>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { useQueryClient } from "@tanstack/vue-query";
import { Plus } from "@lucide/vue";
import { peopleKeys } from "~/api/query-keys";
import DetailPageShell from "~/components/common/DetailPageShell.vue";
import type { SectionNavItem } from "~/components/common/SectionNav.vue";
import WorkspaceShell from "~/components/common/WorkspaceShell.vue";
import GroupFormDialog from "~/components/people/GroupFormDialog.vue";
import UserFormDialog from "~/components/people/UserFormDialog.vue";
import { Button } from "~/components/ui/button";

const { t } = useI18n();
const route = useRoute();
const queryClient = useQueryClient();

const userFormOpen = ref(false);
const groupFormOpen = ref(false);

const tabs = computed<SectionNavItem[]>(() => [
  { key: "/people", label: t("people.tabs.people"), to: { path: "/people" } },
  { key: "/people/groups", label: t("people.tabs.groups"), to: { path: "/people/groups" } },
  {
    key: "/people/login-logs",
    label: t("people.tabs.loginLogs"),
    to: { path: "/people/login-logs" },
  },
  {
    key: "/people/audit-logs",
    label: t("people.tabs.auditLogs"),
    to: { path: "/people/audit-logs" },
  },
]);

const active = computed(() => {
  const path = route.path.replace(/\/+$/, "") || "/";
  const match = tabs.value.find(
    (item) => item.key !== "/people" && (path === item.key || path.startsWith(`${item.key}/`)),
  );
  return match?.key ?? "/people";
});

async function invalidatePeople() {
  await queryClient.invalidateQueries({ queryKey: peopleKeys.all });
}

function openUserForm() {
  userFormOpen.value = true;
}

function openGroupForm() {
  groupFormOpen.value = true;
}

function userCreated() {
  void invalidatePeople();
}

function groupSaved() {
  void invalidatePeople();
}
</script>

<template>
  <WorkspaceShell>
    <template #header>
      <DetailPageShell :breadcrumbs="[{ label: t('people.title') }]" :title="t('people.title')">
        <template v-if="active === '/people'" #actions>
          <Button type="button" @click="openUserForm">
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("people.actions.createUser") }}
          </Button>
        </template>
        <template v-else-if="active === '/people/groups'" #actions>
          <Button type="button" @click="openGroupForm">
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("people.actions.createGroup") }}
          </Button>
        </template>
      </DetailPageShell>
    </template>

    <template #navigation>
      <SectionNav :items="tabs" :active="active" :label="t('people.title')" />
    </template>

    <div data-section-workspace-view class="people-section">
      <RouterView />
    </div>

    <UserFormDialog v-model="userFormOpen" @created="userCreated" />
    <GroupFormDialog v-model="groupFormOpen" :group="null" @saved="groupSaved" />
  </WorkspaceShell>
</template>

<style scoped>
.people-section {
  min-width: 0;
}

.people-section :deep(.data-table-shell--viewport thead th) {
  position: sticky;
  top: 0;
  z-index: 1;
  background: var(--surface-subtle);
}

[data-section-bounded-content] .people-section :deep(:is(.people-list-panel, .people-detail)) {
  min-block-size: 0;
}

[data-section-bounded-content] .people-section :deep(.people-detail) {
  overflow: auto;
}
</style>
