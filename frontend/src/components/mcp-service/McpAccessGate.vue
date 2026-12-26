<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { normalizeError } from "~/api/error";
import type { McpServiceAccessVO } from "~/api/mcp-service";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { useMcpServiceAccess } from "~/composables/useMcpServiceAccess";

/** Loads a service's access settings and renders the load failure state. */
const props = defineProps<{ serviceId: string }>();
defineSlots<{ default(props: { access: McpServiceAccessVO }): unknown }>();
const { t } = useI18n();
const query = useMcpServiceAccess(
  () => props.serviceId,
  () => true,
);
const denied = computed(
  () => !!query.error.value && normalizeError(query.error.value).status === 403,
);
</script>

<template>
  <div
    v-if="query.isPending.value"
    class="grid gap-3"
    role="status"
    :aria-label="t('common.loading')"
  >
    <Skeleton class="h-4 w-40 motion-reduce:animate-none" aria-hidden="true" />
    <Skeleton class="h-8 w-full max-w-md motion-reduce:animate-none" aria-hidden="true" />
  </div>
  <CollectionFeedback
    v-else-if="denied"
    kind="empty"
    :title="t('mcpService.serviceKey.needsEdit')"
    :description="t('mcpService.configuration.view')"
  />
  <slot v-else-if="query.data.value" :access="query.data.value" />
  <CollectionFeedback
    v-else
    kind="error"
    announce
    :title="t('mcpService.serviceKey.loadFailed')"
    :description="t('mcpService.serviceKey.loadFailedHint')"
  >
    <Button variant="outline" class="max-md:min-h-10" @click="query.refetch()">
      {{ t("mcpService.serviceKey.retry") }}
    </Button>
  </CollectionFeedback>
</template>
