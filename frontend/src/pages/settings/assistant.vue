<script setup lang="ts">
import { onMounted, provide, ref } from "vue";
import { useI18n } from "vue-i18n";
import { definePage } from "vue-router/experimental";
import { assistantAccess } from "~/api/assistantChat";
import { notifyError } from "~/api/http";
import {
  assistantAccessFailure,
  assistantPermissionStatus,
} from "~/components/settings/assistant/useAssistantConfiguration";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyContent from "~/components/ui/empty/EmptyContent.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import EmptyTitle from "~/components/ui/empty/EmptyTitle.vue";

definePage({ redirect: "/settings/assistant/providers" });

const { t } = useI18n();
const access = ref<"checking" | "allowed" | "denied" | "error" | "expired">("checking");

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
  <el-skeleton v-if="access === 'checking'" :rows="3" animated />
  <Empty v-else-if="access === 'denied'" class="min-h-[240px]">
    <EmptyHeader>
      <EmptyTitle>{{ t("common.noPermission") }}</EmptyTitle>
    </EmptyHeader>
  </Empty>
  <Empty v-else-if="access === 'error'" class="min-h-[240px]">
    <EmptyHeader>
      <EmptyTitle>{{ t("common.loadFailed") }}</EmptyTitle>
    </EmptyHeader>
    <EmptyContent>
      <el-button @click="checkAccess">{{ t("common.refresh") }}</el-button>
    </EmptyContent>
  </Empty>
  <RouterView v-else-if="access === 'allowed'" />
</template>
