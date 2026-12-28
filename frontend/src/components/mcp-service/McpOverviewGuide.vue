<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { ArrowRight } from "@lucide/vue";
import type { LocationQuery } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import { Button } from "~/components/ui/button";
import {
  mcpOverviewGuide,
  mcpOverviewLocation,
  type McpOverviewRead,
} from "./mcp-overview-destinations";

const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  read: McpOverviewRead;
  diffFailed: boolean;
  query: LocationQuery;
}>();
const { t } = useI18n();
const guide = computed(() =>
  mcpOverviewGuide({
    read: props.read,
    status: props.service?.status,
    hasEndpoint: Boolean(props.service?.endpoint_path?.trim()),
  }),
);
</script>

<template>
  <PageSection :title="t('mcpService.overviewGuide.title')" class="mcp-overview-guide">
    <div
      v-if="
        (guide.note !== 'draft' && guide.note !== 'disabled') ||
        (diffFailed && guide.destinations.length)
      "
      class="overview-guide-copy"
    >
      <p v-if="guide.note !== 'draft' && guide.note !== 'disabled'" role="status">
        {{ t(`mcpService.overviewGuide.${guide.note}`) }}
      </p>
      <p v-if="diffFailed && guide.destinations.length">
        {{ t("mcpService.overviewGuide.diffUnknown") }}
      </p>
    </div>

    <div v-if="guide.destinations.length" class="overview-guide-actions">
      <template v-for="(destination, index) in guide.destinations" :key="destination">
        <Button v-if="index === 0" as-child size="sm" class="overview-guide-primary">
          <RouterLink :to="mcpOverviewLocation(serviceId, destination, query)">
            {{ t(`mcpService.overviewGuide.${destination}`) }}
            <ArrowRight :size="15" :stroke-width="1.75" aria-hidden="true" />
          </RouterLink>
        </Button>
        <RouterLink
          v-else
          :to="mcpOverviewLocation(serviceId, destination, query)"
          class="surface-link overview-guide-link"
        >
          {{ t(`mcpService.overviewGuide.${destination}`) }}
        </RouterLink>
      </template>
    </div>
  </PageSection>
</template>

<style scoped>
.mcp-overview-guide {
  padding: 16px 20px;
  border: 1px solid var(--selection-border);
  border-inline-start: 3px solid var(--brand-primary);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}
.overview-guide-copy {
  display: grid;
  gap: 4px;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}
.overview-guide-copy p {
  margin: 0;
}
.overview-guide-primary,
.overview-guide-primary:hover {
  color: var(--brand-on-primary);
}

.overview-guide-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 16px;
  margin-top: 12px;
}
@media (width < 768px) {
  .mcp-overview-guide {
    padding: 14px 16px;
  }
  .overview-guide-primary,
  .overview-guide-link {
    min-height: var(--list-row-height);
  }
}
</style>
