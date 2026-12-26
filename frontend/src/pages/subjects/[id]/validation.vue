<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { ArrowLeft } from "@lucide/vue";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Button } from "~/components/ui/button";
import { returnToMcpRelease } from "~/components/mcp-service/mcp-release-quality-route";
import { returnToReleaseImpact } from "~/components/subject/subject-preflight-quality";
import ValidationCaseList from "~/components/subject/ValidationCaseList.vue";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string; datasourceId?: string }>();
const { t } = useI18n();
const route = useRoute();
const backToMcpRelease = computed(() => returnToMcpRelease(props.subjectId, route.query));
const backToImpact = computed(
  () => backToMcpRelease.value ?? returnToReleaseImpact(props.subjectId, route.query),
);
defineEmits<{ refresh: [] }>();
</script>

<template>
  <div class="validation-page min-w-0 space-y-3">
    <Button v-if="backToImpact" variant="ghost" size="sm" as-child>
      <RouterLink :to="backToImpact">
        <ArrowLeft class="size-4" aria-hidden="true" />
        {{
          t(
            backToMcpRelease
              ? "mcpService.release.workbench.backToService"
              : "subjectWorkspace.impact.preflight.back",
          )
        }}
      </RouterLink>
    </Button>
    <ValidationCaseList :key="subjectId" :subject-id="subjectId" @refresh="$emit('refresh')" />
  </div>
</template>

<style scoped>
@media (width >= 768px) and (height >= 30rem) {
  .validation-page {
    display: flex;
    flex-direction: column;
  }
  .validation-page > a {
    align-self: flex-start;
  }
}
</style>
