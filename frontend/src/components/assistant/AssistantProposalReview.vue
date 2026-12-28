<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import type { ReviewProposal } from "./assistantDiff";
import { collectSecrets } from "./assistantDiff";
import AssistantProposalDiff from "./AssistantProposalDiff.vue";

const props = defineProps<{
  proposals: ReviewProposal[];
  busy: Set<string>;
  /** Proposals whose target changed after they were drafted. */
  conflicts?: Set<string>;
  batchBusy: boolean;
}>();
const emit = defineEmits<{
  decide: [ids: string[], action: "apply" | "reject", secrets: Record<string, string>];
}>();
const { t } = useI18n();
const selection = ref(new Set<string>());
const secrets = ref<Record<string, string>>({});
const pending = computed(() => props.proposals.filter((item) => item.status === "PENDING"));
const selected = computed(() => pending.value.filter((item) => selection.value.has(item.id)));

function select(id: string, checked: boolean) {
  if (checked) selection.value.add(id);
  else selection.value.delete(id);
}

function setSecret(id: string, value: string) {
  if (value) secrets.value = { ...secrets.value, [id]: value };
  else if (id in secrets.value) {
    const next = { ...secrets.value };
    delete next[id];
    secrets.value = next;
  }
}

function decide(ids: string[], action: "apply" | "reject") {
  emit("decide", ids, action, action === "apply" ? collectSecrets(ids, secrets.value) : {});
}

// A proposal that leaves PENDING drops its secret; a failed apply keeps it for the retry.
watch(
  () => props.proposals.map((item) => `${item.id}:${item.status}`).join("|"),
  () => {
    const live = new Set(
      props.proposals.filter((item) => item.status === "PENDING").map((item) => item.id),
    );
    const next = Object.fromEntries(Object.entries(secrets.value).filter(([id]) => live.has(id)));
    if (Object.keys(next).length !== Object.keys(secrets.value).length) secrets.value = next;
  },
);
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
      :secret="secrets[proposal.id] ?? ''"
      @update:secret="setSecret(proposal.id, $event)"
      @select="select(proposal.id, $event)"
    />
    <div v-if="pending.length" class="flex flex-wrap items-center gap-2">
      <Button
        type="button"
        size="sm"
        :disabled="batchBusy || !selected.length"
        @click="
          decide(
            selected.map(({ id }) => id),
            'apply',
          )
        "
      >
        {{ t("assistantChat.applySelected", { count: selected.length }) }}
      </Button>
      <Button
        type="button"
        variant="outline"
        size="sm"
        :disabled="batchBusy"
        @click="
          decide(
            pending.map(({ id }) => id),
            'reject',
          )
        "
      >
        {{ t("assistantChat.rejectAll") }}
      </Button>
    </div>
  </div>
</template>
