<script setup lang="ts">
import { computed } from "vue";
import { ArrowUpRight } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { normalizeError } from "~/api/error";
import type { ScopedReleaseSubject } from "~/composables/useServiceRelease";
import { useSubjectValidations } from "~/composables/useSubjectWorkbench";
import {
  preflightQualityGroups,
  verifiedCasesForGroup,
} from "~/components/subject/subject-preflight-quality";
import { Button } from "~/components/ui/button";
import { scopedQualityLocation } from "./mcp-release-quality-route";

const props = defineProps<{ serviceId: string; subject: ScopedReleaseSubject }>();
const route = useRoute();
const { t } = useI18n();
const cases = useSubjectValidations(() => props.subject.id);
const verified = computed(
  () => cases.isSuccess.value && !cases.isFetching.value && !cases.isError.value,
);
const mayRetry = computed(
  () => cases.isError.value && ![401, 403, 404].includes(normalizeError(cases.error.value).status),
);
const groups = computed(() =>
  props.subject.check
    ? preflightQualityGroups(props.subject.check).map((group) => ({
        ...group,
        targets: verified.value
          ? verifiedCasesForGroup(group, props.subject.id, cases.data.value ?? [])
          : [],
      }))
    : [],
);
const txt = (key: string) => t(`mcpService.release.workbench.${key}`);
function quantity(count: number, kind: "blockers" | "warnings") {
  if (count === 1) return txt(kind === "blockers" ? "oneBlocker" : "oneWarning");
  return t(`mcpService.release.${kind}`, { count });
}
</script>

<template>
  <ul class="release-quality-list">
    <li v-for="group in groups" :key="group.reason">
      <div class="release-quality-row">
        <span>{{ t(`subjectWorkspace.impact.preflight.reasons.${group.reason}.title`) }}</span>
        <span class="release-quality-count" :class="{ 'is-blocking': Boolean(group.blockers) }">
          {{
            group.blockers
              ? quantity(group.blockers, "blockers")
              : quantity(group.warnings, "warnings")
          }}
        </span>
      </div>
      <ul v-if="group.targets.length" class="release-quality-links">
        <li v-for="target in group.targets" :key="target.id">
          <RouterLink
            :to="scopedQualityLocation(serviceId, subject.id, route.query, target)"
            class="surface-link"
          >
            {{ t("mcpService.release.workbench.subjectCase", { name: target.name }) }}
            <ArrowUpRight class="size-4 shrink-0" aria-hidden="true" />
          </RouterLink>
        </li>
      </ul>
    </li>
  </ul>
  <p
    v-if="cases.isPending.value || cases.isFetching.value"
    class="release-quality-note"
    role="status"
  >
    {{ txt("checkingQuality") }}
  </p>
  <div v-else-if="!verified" class="release-quality-note">
    <p role="status">{{ txt("qualityUnverified") }}</p>
    <Button v-if="mayRetry" size="sm" type="button" variant="outline" @click="cases.refetch()">{{
      txt("retryQuality")
    }}</Button>
  </div>
  <Button v-else size="sm" variant="outline" class="mt-1" as-child>
    <RouterLink
      :to="scopedQualityLocation(serviceId, subject.id, route.query)"
      :aria-label="t('mcpService.release.workbench.subjectQualityNamed', { name: subject.name })"
    >
      {{ txt("subjectQuality") }} <ArrowUpRight class="size-4" aria-hidden="true" />
    </RouterLink>
  </Button>
</template>

<style scoped>
.release-quality-list {
  display: grid;
  min-width: 0;
  gap: 4px;
}
.release-quality-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 12px;
  padding-block: 4px;
  font-size: var(--font-size-support);
}
.release-quality-count {
  flex: none;
  color: var(--ink-secondary);
  font-variant-numeric: tabular-nums;
}
.release-quality-count.is-blocking {
  color: var(--status-danger);
  font-weight: 500;
}
.release-quality-links {
  min-width: 0;
  margin-block-end: 4px;
}
.release-quality-links .surface-link {
  gap: 6px;
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}
.release-quality-note {
  display: grid;
  justify-items: start;
  gap: 6px;
  padding-block: 4px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
</style>
