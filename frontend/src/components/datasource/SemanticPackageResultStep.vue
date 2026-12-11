<script setup lang="ts">
import { ChevronRight } from "@lucide/vue";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import type { SemanticPackageApplyResult } from "~/api/semantic-package";
import SemanticPackageCategoryTable from "./SemanticPackageCategoryTable.vue";
import SemanticPackageSkippedList from "./SemanticPackageSkippedList.vue";

const props = defineProps<{ result: SemanticPackageApplyResult; targetName: string }>();

const { t, locale } = useI18n();
const formatCount = (value: number) => value.toLocaleString(locale.value);

const totals = computed(() =>
  props.result.categories.reduce(
    (sum, category) => ({
      created: sum.created + category.created,
      updated: sum.updated + category.updated,
      skipped: sum.skipped + category.skipped,
    }),
    { created: 0, updated: 0, skipped: 0 },
  ),
);

interface NextStep {
  key: string;
  text: string;
  link: string;
  to: RouteLocationRaw;
}

const nextSteps = computed<NextStep[]>(() => [
  ...props.result.mcp_services.map((service) => ({
    key: `service-${service.id}`,
    text: t("semanticPackage.result.publishService", { name: service.name }),
    link: t("semanticPackage.result.publishLink"),
    to: `/mcp-services/${encodeURIComponent(service.id)}/version`,
  })),
  {
    key: "validate",
    text: t("semanticPackage.result.validate"),
    link: t("semanticPackage.result.validateLink"),
    to: "/subjects",
  },
  {
    key: "source",
    text: t("semanticPackage.result.openSource"),
    link: t("semanticPackage.result.openSourceLink"),
    to: `/datasources/${encodeURIComponent(props.result.data_source_id)}/tables`,
  },
]);
</script>

<template>
  <WorkSurface
    :title="t('semanticPackage.result.title')"
    :description="
      t('semanticPackage.result.summary', {
        name: targetName,
        created: formatCount(totals.created),
        updated: formatCount(totals.updated),
        skipped: formatCount(totals.skipped),
      })
    "
    focusable-title
  >
    <template #actions>
      <StatusBadge tone="success" dot>{{ t("semanticPackage.result.done") }}</StatusBadge>
    </template>

    <SemanticPackageCategoryTable :categories="result.categories" />

    <PageSection :level="3" :title="t('semanticPackage.result.nextTitle')">
      <ul class="check-list">
        <li v-for="step in nextSteps" :key="step.key" class="check-row">
          <div class="check-row-head">
            <span class="min-w-0">{{ step.text }}</span>
            <RouterLink :to="step.to" class="surface-link shrink-0">
              {{ step.link }}
              <ChevronRight :size="15" :stroke-width="1.75" aria-hidden="true" />
            </RouterLink>
          </div>
        </li>
      </ul>
    </PageSection>

    <SemanticPackageSkippedList v-if="result.skipped.length" :items="result.skipped" />
  </WorkSurface>
</template>
