<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { normalizeError } from "~/api/http";
import { useMcpPrompts } from "~/composables/useMcpPrompts";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import PromptList from "./PromptList.vue";
import type { ToolDraftAccess } from "./tool-draft-access";

const { t } = useI18n();
const props = defineProps<{ serviceId: string; draftAccess: ToolDraftAccess }>();
defineEmits<{ refresh: [] }>();
const panel = ref<HTMLElement>();

const { data, error, isPending, isError, isFetching, refetch } = useMcpPrompts(
  () => props.serviceId,
);
const denied = computed(() => {
  const status = normalizeError(error.value).status;
  return status === 403 || status === 404;
});
const accessNotice = computed(() => {
  switch (props.draftAccess) {
    case "checking":
      return t("mcpService.prompt.checking");
    case "view":
      return t("mcpService.prompt.readOnly");
    case "unconfirmed":
      return t("mcpService.prompt.unconfirmed");
    default:
      return "";
  }
});

function retry() {
  panel.value?.focus({ preventScroll: true });
  void refetch();
}
</script>

<template>
  <PageSection
    :title="t('mcpService.prompt.title')"
    :description="t('mcpService.prompt.draftNotice')"
  >
    <div ref="panel" tabindex="-1" class="min-w-0 outline-offset-4">
      <div v-if="isPending || (isError && isFetching)" class="grid gap-2" role="status">
        <p class="text-xs text-[var(--ink-secondary)]">{{ t("mcpService.prompt.loading") }}</p>
        <Skeleton class="h-16 w-full" aria-hidden="true" />
      </div>
      <CollectionFeedback
        v-else-if="isError"
        kind="error"
        announce
        :title="t(denied ? 'mcpService.prompt.inaccessible' : 'mcpService.prompt.failed')"
        :description="
          t(denied ? 'mcpService.prompt.inaccessibleHint' : 'mcpService.prompt.failedHint')
        "
      >
        <Button v-if="!denied" variant="outline" class="max-md:min-h-10" @click="retry">
          {{ t("mcpService.prompt.retry") }}
        </Button>
      </CollectionFeedback>
      <template v-else-if="data">
        <p v-if="accessNotice" role="status" class="mb-3 text-xs text-[var(--ink-secondary)]">
          {{ accessNotice }}
        </p>
        <PromptList
          :prompts="data"
          :service-id="serviceId"
          :editable="draftAccess === 'edit'"
          :refreshing="isFetching"
          @refresh="$emit('refresh')"
        />
      </template>
    </div>
  </PageSection>
</template>
