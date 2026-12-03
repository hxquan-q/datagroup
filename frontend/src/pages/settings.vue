<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { definePage } from "vue-router/experimental";
import type { SegmentedTabItem } from "~/components/common/SegmentedTabs.vue";

definePage({ redirect: "/settings/network-access" });

const { t } = useI18n();
const route = useRoute();
const router = useRouter();

const tabs = computed<SegmentedTabItem[]>(() => [
  { key: "/settings/network-access", label: t("settings.nav.networkAccess") },
  { key: "/settings/api-keys", label: t("settings.nav.apiKeys") },
  { key: "/settings/assistant/providers", label: t("assistantSettings.tab_providers") },
  { key: "/settings/assistant/behavior", label: t("assistantSettings.tab_behavior") },
]);

const activeTab = computed({
  get: () => tabs.value.find((tab) => route.path.startsWith(tab.key))?.key ?? "",
  set: (path: string) => void router.push(path),
});
</script>

<template>
  <div class="list-page table-page">
    <header class="page-heading">
      <h1>{{ t("settings.nav.title") }}</h1>
    </header>
    <nav :aria-label="t('settings.nav.title')">
      <SegmentedTabs v-model="activeTab" :tabs="tabs" variant="page" />
    </nav>
    <RouterView />
  </div>
</template>
