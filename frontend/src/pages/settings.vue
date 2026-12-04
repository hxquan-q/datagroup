<script setup lang="ts">
import { useQuery } from "@tanstack/vue-query";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { definePage } from "vue-router/experimental";
import { assistantAccess } from "~/api/assistantChat";
import { networkAdminAccess } from "~/api/network-access";
import type { SectionNavGroup, SectionNavItem } from "~/components/common/SectionNav.vue";
import { useAuthStore } from "~/stores/auth";

// API keys are every user's own; the other sections are for administrators.
definePage({ redirect: "/settings/api-keys" });

const { t } = useI18n();
const route = useRoute();
const authStore = useAuthStore();

// Each section checks its own admin list; a user only sees the sections they can manage.
const adminAccess = (key: string, queryFn: () => Promise<{ admin: boolean }>) =>
  useQuery({
    queryKey: computed(() => [key, authStore.user?.id]),
    queryFn,
    enabled: computed(() => !!authStore.user),
    retry: false,
  });
const assistantAdmin = adminAccess("assistant-admin-access", assistantAccess);
const networkAdmin = adminAccess("network-admin-access", networkAdminAccess);

const link = (path: string, label: string): SectionNavItem => ({ key: path, label, to: path });

const groups = computed<SectionNavGroup[]>(() => [
  {
    key: "account",
    label: t("settings.nav.account"),
    items: [link("/settings/api-keys", t("settings.nav.apiKeys"))],
  },
  ...(assistantAdmin.data.value?.admin
    ? [
        {
          key: "assistant",
          label: t("settings.nav.assistant"),
          items: [
            link("/settings/assistant/providers", t("assistantSettings.tab_providers")),
            link("/settings/assistant/behavior", t("assistantSettings.tab_behavior")),
          ],
        },
      ]
    : []),
  ...(networkAdmin.data.value?.admin
    ? [
        {
          key: "system",
          label: t("settings.nav.system"),
          items: [link("/settings/network-access", t("settings.nav.networkAccess"))],
        },
      ]
    : []),
]);

const active = computed(
  () =>
    groups.value.flatMap((group) => group.items).find((item) => route.path.startsWith(item.key))
      ?.key ?? "",
);
</script>

<template>
  <ListPageShell :title="t('settings.nav.title')">
    <div class="section-layout">
      <SectionNav :groups="groups" :active="active" :label="t('settings.nav.title')" />
      <div class="min-w-0">
        <RouterView />
      </div>
    </div>
  </ListPageShell>
</template>

<style scoped>
/* Unlike detail pages, settings scroll as one page, so the rows follow their content. */
.section-layout {
  flex: none;
  grid-template-rows: auto;
  align-items: start;
}
</style>
