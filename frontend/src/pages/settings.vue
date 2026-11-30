<script setup lang="ts">
import { useI18n } from "vue-i18n";
import { KeyRound, FlaskConical, Network, Sparkles } from "@lucide/vue";

const { t } = useI18n();
const route = useRoute();

const subNavItems = computed(() => [
  { path: "/settings/network-access", label: t("settings.nav.networkAccess"), icon: Network },
  { path: "/settings/api-keys", label: t("settings.nav.apiKeys"), icon: KeyRound },
  { path: "/settings/assistant", label: t("settings.nav.assistant"), icon: Sparkles },
  { path: "/settings/playground", label: t("settings.nav.playground"), icon: FlaskConical },
]);
</script>

<template>
  <div class="flex min-h-full min-w-0 flex-col lg:h-full lg:min-h-0 lg:flex-row">
    <nav
      class="flex min-w-0 shrink-0 gap-1 overflow-x-auto border-b border-[var(--ep-border-color-lighter)] px-3 py-2 lg:w-44 lg:flex-col lg:border-r lg:border-b-0 lg:py-5"
      :aria-label="t('settings.nav.title')"
    >
      <p
        class="hidden px-2 pb-2 text-[11px] font-bold tracking-widest text-[var(--ep-text-color-secondary)] uppercase lg:block"
      >
        {{ t("settings.nav.title") }}
      </p>
      <RouterLink
        v-for="item in subNavItems"
        :key="item.path"
        :to="item.path"
        class="flex shrink-0 items-center gap-2 rounded-lg px-2.5 py-2 text-[13px] font-medium whitespace-nowrap text-[var(--ep-text-color-regular)] no-underline transition-colors hover:bg-[var(--ep-fill-color-light)] hover:text-[var(--ep-text-color-primary)]"
        :class="{
          'bg-[var(--ep-color-primary-light-9)] text-[var(--ep-color-primary)]':
            route.path.startsWith(item.path),
        }"
      >
        <component :is="item.icon" :size="15" />
        {{ item.label }}
      </RouterLink>
    </nav>
    <div class="flex-1 min-w-0 overflow-auto">
      <RouterView />
    </div>
  </div>
</template>
