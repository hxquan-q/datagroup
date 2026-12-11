<script setup lang="ts">
import { computed, ref } from "vue";
import { useRoute } from "vue-router";
import { useI18n } from "vue-i18n";
import { useQueryClient } from "@tanstack/vue-query";
import { LoaderCircle, RefreshCw } from "@lucide/vue";
import { toast } from "vue-sonner";
import { notifyError } from "~/api/http";
import { rotateMcpServiceKey, type McpServiceAccessVO } from "~/api/mcp-service";
import { mcpAccessKeys } from "~/api/query-keys";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { Button } from "~/components/ui/button";
import { confirm } from "~/composables/confirm";
import { formatDateTime } from "~/composables/datetime";
import { serviceKeyEnv } from "./clientConnection";
import McpServiceKeyField from "./McpServiceKeyField.vue";

const props = defineProps<{ serviceId: string; code: string; access: McpServiceAccessVO }>();
const { t } = useI18n();
const route = useRoute();
const queryClient = useQueryClient();
const revealed = ref(false);
const rotating = ref(false);
const rotated = ref(false);
const env = computed(() => serviceKeyEnv(props.code));
const connectTo = computed(() => ({
  path: `/mcp-services/${encodeURIComponent(props.serviceId)}/connect`,
  query: route.query,
}));

const facts = computed<InfoListItem[]>(() => {
  const { access } = props;
  const by = access.access_key_rotated_by;
  return [
    {
      key: "rotatedAt",
      label: t("mcpService.serviceKey.rotatedAt"),
      value: access.access_key_rotated_at ? formatDateTime(access.access_key_rotated_at) : null,
    },
    {
      key: "rotatedBy",
      label: t("mcpService.serviceKey.rotatedBy"),
      value: by ? by.display_name || by.name : null,
    },
    {
      key: "lastInvokedAt",
      label: t("mcpService.serviceKey.lastInvokedAt"),
      value: access.last_invoked_at
        ? formatDateTime(access.last_invoked_at)
        : t("mcpService.serviceKey.neverInvoked"),
    },
    {
      key: "lastInvokedIp",
      label: t("mcpService.serviceKey.lastInvokedIp"),
      value: access.last_invoked_ip,
      mono: true,
    },
  ];
});

async function rotate() {
  if (rotating.value) return;
  const accepted = await confirm({
    title: t("mcpService.serviceKey.rotateTitle"),
    description: t("mcpService.serviceKey.rotateDescription"),
    confirmText: t("mcpService.serviceKey.rotate"),
    tone: "danger",
  });
  if (!accepted) return;
  rotating.value = true;
  try {
    const next = await rotateMcpServiceKey(props.serviceId);
    queryClient.setQueryData(mcpAccessKeys.detail(props.serviceId), next);
    rotated.value = true;
    revealed.value = true;
    toast.success(t("mcpService.serviceKey.rotated"));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    rotating.value = false;
  }
}
</script>

<template>
  <PageSection
    :title="t('mcpService.tab.serviceKey')"
    :description="t('mcpService.serviceKey.description')"
  >
    <template #actions>
      <Button variant="outline" :disabled="rotating" @click="rotate">
        <LoaderCircle v-if="rotating" class="animate-spin" aria-hidden="true" />
        <RefreshCw v-else :size="15" :stroke-width="1.75" aria-hidden="true" />
        {{ t("mcpService.serviceKey.rotate") }}
      </Button>
    </template>
    <div class="grid gap-4">
      <McpServiceKeyField v-model:revealed="revealed" :value="access.access_key" />
      <p v-if="rotated" class="key-note" role="status">
        {{ t("mcpService.serviceKey.rotatedHint", { env }) }}
        <RouterLink :to="connectTo" class="surface-link">
          {{ t("mcpService.tab.connect") }}
        </RouterLink>
      </p>
      <InfoList :items="facts" />
    </div>
  </PageSection>
</template>

<style scoped>
.key-note {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
}
</style>
