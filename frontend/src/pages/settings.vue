<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { definePage } from "vue-router/experimental";
import type { SectionNavItem } from "~/components/common/SectionNav.vue";
import WorkspaceShell from "~/components/common/WorkspaceShell.vue";
import { useAuthStore } from "~/stores/auth";

// Account and API keys are every user's own; the other sections are for administrators.
definePage({ redirect: "/settings/account" });

const { t } = useI18n();
const route = useRoute();
const authStore = useAuthStore();

const link = (path: string, label: string): SectionNavItem => ({ key: path, label, to: path });

const tabs = computed<SectionNavItem[]>(() => [
  link("/settings/account", t("settings.nav.account")),
  link("/settings/api-keys", t("settings.nav.apiKeys")),
  ...(authStore.isAdmin
    ? [
        link("/settings/assistant/providers", t("settings.nav.models")),
        link("/settings/assistant/behavior", t("settings.nav.behavior")),
        link("/settings/network-access", t("settings.nav.networkAccess")),
      ]
    : []),
]);

const active = computed(
  () => tabs.value.find((item) => route.path.startsWith(item.key))?.key ?? "",
);
</script>

<template>
  <WorkspaceShell :catalog-title="t('settings.nav.title')">
    <template #navigation>
      <SectionNav :items="tabs" :active="active" :label="t('settings.nav.title')" />
    </template>
    <RouterView />
  </WorkspaceShell>
</template>
