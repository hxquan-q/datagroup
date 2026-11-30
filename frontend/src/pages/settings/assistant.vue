<script setup lang="ts">
import { computed, onMounted, provide, ref } from "vue";
import { useI18n } from "vue-i18n";
import { definePage } from "vue-router/experimental";
import { assistantAccess } from "~/api/assistantChat";
import { notifyError } from "~/api/http";
import {
  assistantAccessFailure,
  assistantPermissionStatus,
} from "~/components/settings/assistant/useAssistantConfiguration";

definePage({ redirect: "/settings/assistant/providers" });

const { t } = useI18n();
const access = ref<"checking" | "allowed" | "denied" | "error" | "expired">("checking");
const sections = computed(() => [
  { path: "/settings/assistant/providers", label: t("assistantSettings.tab_providers") },
  { path: "/settings/assistant/models", label: t("assistantSettings.models") },
  { path: "/settings/assistant/behavior", label: t("assistantSettings.tab_behavior") },
]);

function rejectAccess(status: 401 | 403) {
  access.value = status === 403 ? "denied" : "expired";
}

provide(assistantAccessFailure, rejectAccess);

async function checkAccess() {
  access.value = "checking";
  try {
    const { admin } = await assistantAccess();
    access.value = admin ? "allowed" : "denied";
  } catch (error) {
    const status = assistantPermissionStatus(error);
    if (status) rejectAccess(status);
    else access.value = "error";
    notifyError(error, t("common.loadFailed"));
  }
}

onMounted(checkAccess);
</script>

<template>
  <section class="list-page max-w-5xl">
    <header class="page-heading">
      <div>
        <h1>{{ t("assistantSettings.title") }}</h1>
        <p>{{ t("assistantSettings.subtitle") }}</p>
      </div>
    </header>

    <el-skeleton v-if="access === 'checking'" :rows="3" animated />
    <el-empty v-else-if="access === 'denied'" :description="t('common.noPermission')" />
    <el-empty v-else-if="access === 'error'" :description="t('common.loadFailed')">
      <el-button @click="checkAccess">{{ t("common.refresh") }}</el-button>
    </el-empty>

    <template v-else-if="access === 'allowed'">
      <nav
        class="flex min-w-0 flex-wrap gap-1 rounded-[10px] bg-[var(--ep-fill-color)] p-1"
        :aria-label="t('assistantSettings.title')"
      >
        <RouterLink
          v-for="section in sections"
          :key="section.path"
          :to="section.path"
          exact-active-class="assistant-section-active"
          class="assistant-section-link grid min-h-10 place-items-center rounded-lg px-3 text-center text-[13px] font-medium leading-snug text-[var(--ep-text-color-secondary)] no-underline hover:text-[var(--ep-text-color-primary)] md:min-h-8"
        >
          {{ section.label }}
        </RouterLink>
      </nav>
      <RouterView />
    </template>
  </section>
</template>

<style scoped>
.assistant-section-link:focus-visible {
  outline: 2px solid var(--ep-color-primary-light-5);
  outline-offset: 2px;
}

.assistant-section-active {
  background: var(--ep-bg-color);
  color: var(--ep-color-primary);
  font-weight: 650;
}
</style>
