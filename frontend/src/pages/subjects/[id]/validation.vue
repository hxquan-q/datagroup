<script setup lang="ts">
import { ArrowLeft } from "@lucide/vue";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { Button } from "~/components/ui/button";
import { returnToReleaseImpact } from "~/components/subject/subject-preflight-quality";
import ValidationCaseList from "~/components/subject/ValidationCaseList.vue";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string; datasourceId?: string }>();
const { t } = useI18n();
const route = useRoute();
const backToImpact = computed(() => returnToReleaseImpact(props.subjectId, route.query));
defineEmits<{ refresh: [] }>();
</script>

<template>
  <div class="min-w-0 space-y-3">
    <Button v-if="backToImpact" variant="ghost" size="sm" as-child>
      <RouterLink :to="backToImpact">
        <ArrowLeft class="size-4" aria-hidden="true" />
        {{ t("subjectWorkspace.impact.preflight.back") }}
      </RouterLink>
    </Button>
    <ValidationCaseList :key="subjectId" :subject-id="subjectId" @refresh="$emit('refresh')" />
  </div>
</template>
