<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { AssistantProposal } from "~/api/assistantChat";
import {
  Confirmation,
  ConfirmationAccepted,
  ConfirmationAction,
  ConfirmationActions,
  ConfirmationRejected,
  ConfirmationRequest,
  ConfirmationTitle,
} from "~/components/ai-elements/confirmation";
import { collapseDiff, diffLines } from "~/utils/diff";

interface Props {
  proposal: AssistantProposal;
  busy: boolean;
  conflict: boolean;
}
const { proposal, busy, conflict } = defineProps<Props>();
const emit = defineEmits<{ decide: [action: "apply" | "reject"] }>();
const { t } = useI18n();

const diff = computed(() =>
  collapseDiff(diffLines(proposal.change.current_value, proposal.change.proposed_value)),
);

function sign(kind: string) {
  if (kind === "remove") return "-";
  if (kind === "add") return "+";
  return " ";
}
</script>

<template>
  <Confirmation
    :state="proposal.status === 'PENDING' ? 'approval-requested' : 'output-available'"
    :approval="
      proposal.status === 'PENDING'
        ? { id: proposal.id }
        : { id: proposal.id, approved: proposal.status === 'APPLIED' }
    "
    class="proposal-confirm"
  >
    <ConfirmationTitle class="block">
      <div class="flex items-center gap-2">
        <strong>{{ proposal.change.target_name }} · {{ proposal.change.field }}</strong>
        <el-tag size="small" type="info">{{ t(`assistantChat.${proposal.change.kind}`) }}</el-tag>
      </div>
      <div class="proposal-diff" role="group" :aria-label="t('assistantChat.changePreview')">
        <div
          v-for="(line, i) in diff"
          :key="i"
          class="proposal-diff-line"
          :class="`is-${line.kind}`"
        >
          <span v-if="line.kind === 'gap'" class="proposal-diff-gap">{{
            t("assistantChat.moreLines")
          }}</span>
          <template v-else>
            <span class="proposal-diff-sign" aria-hidden="true">{{ sign(line.kind) }}</span>
            <span class="proposal-diff-text">{{ line.text || " " }}</span>
          </template>
        </div>
      </div>
      <p v-if="proposal.change.reason" class="text-xs text-muted-foreground mt-1">
        {{ proposal.change.reason }}
      </p>
      <p v-if="conflict" class="text-xs text-[var(--ep-color-warning)] mt-1" role="alert">
        {{ t("assistantChat.conflict") }}
      </p>
    </ConfirmationTitle>
    <ConfirmationRequest>
      <ConfirmationActions>
        <ConfirmationAction variant="outline" :disabled="busy" @click="emit('decide', 'reject')">{{
          t("assistantChat.reject")
        }}</ConfirmationAction>
        <ConfirmationAction :disabled="busy || conflict" @click="emit('decide', 'apply')">{{
          t("assistantChat.confirm")
        }}</ConfirmationAction>
      </ConfirmationActions>
    </ConfirmationRequest>
    <ConfirmationAccepted>
      <el-tag size="small" type="success">{{ t("assistantChat.status.APPLIED") }}</el-tag>
    </ConfirmationAccepted>
    <ConfirmationRejected>
      <el-tag size="small" type="info">{{ t(`assistantChat.status.${proposal.status}`) }}</el-tag>
    </ConfirmationRejected>
  </Confirmation>
</template>

<style scoped>
.proposal-diff {
  margin-top: 8px;
  max-height: 320px;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--background);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
}

.proposal-diff-line {
  display: flex;
  min-width: max-content;
  padding: 1px 8px;
  white-space: pre-wrap;
  word-break: break-word;
}

.proposal-diff-sign {
  width: 14px;
  flex: 0 0 14px;
  color: var(--ep-text-color-secondary);
  user-select: none;
}

.proposal-diff-text {
  flex: 1;
  min-width: 0;
}

.proposal-diff-line.is-remove {
  background: var(--ep-color-danger-light-9);
}

.proposal-diff-line.is-remove .proposal-diff-sign {
  color: var(--ep-color-danger);
}

.proposal-diff-line.is-add {
  background: var(--ep-color-success-light-9);
}

.proposal-diff-line.is-add .proposal-diff-sign {
  color: var(--ep-color-success);
}

.proposal-diff-gap {
  display: block;
  padding: 2px 0;
  color: var(--ep-text-color-secondary);
  font-family: inherit;
  text-align: center;
  width: 100%;
}
</style>
