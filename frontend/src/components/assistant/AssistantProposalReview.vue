<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import type { ReviewProposal } from "./assistantDiff";
import AssistantProposalDiff from "./AssistantProposalDiff.vue";

const props = defineProps<{
  proposals: ReviewProposal[];
  busy: Set<string>;
  /** Proposals whose target changed after they were drafted. */
  conflicts?: Set<string>;
  batchBusy: boolean;
}>();
const emit = defineEmits<{ decide: [ids: string[], action: "apply" | "reject"] }>();
const { t } = useI18n();
const selection = ref(new Set<string>());
const pending = computed(() => props.proposals.filter((item) => item.status === "PENDING"));
const selected = computed(() => pending.value.filter((item) => selection.value.has(item.id)));

function select(id: string, checked: boolean) {
  if (checked) selection.value.add(id);
  else selection.value.delete(id);
}
</script>

<template>
  <div v-if="proposals.length" class="flex min-w-0 flex-col gap-2">
    <AssistantProposalDiff
      v-for="proposal in proposals"
      :key="proposal.id"
      :proposal="proposal"
      :selected="selection.has(proposal.id)"
      :busy="batchBusy || busy.has(proposal.id)"
      :conflict="Boolean(conflicts?.has(proposal.id))"
      @select="select(proposal.id, $event)"
    />
    <div v-if="pending.length" class="flex flex-wrap items-center gap-2">
      <el-button
        size="small"
        type="primary"
        :disabled="batchBusy || !selected.length"
        @click="
          emit(
            'decide',
            selected.map(({ id }) => id),
            'apply',
          )
        "
      >
        {{ t("assistantChat.applySelected", { count: selected.length }) }}
      </el-button>
      <el-button
        size="small"
        class="!m-0"
        :disabled="batchBusy"
        @click="
          emit(
            'decide',
            pending.map(({ id }) => id),
            'reject',
          )
        "
      >
        {{ t("assistantChat.rejectAll") }}
      </el-button>
    </div>
  </div>
</template>
