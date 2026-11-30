<script setup lang="ts">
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

interface Props {
  proposal: AssistantProposal;
  busy: boolean;
  conflict: boolean;
}
const { proposal, busy, conflict } = defineProps<Props>();
const emit = defineEmits<{ decide: [action: "apply" | "reject"] }>();
const { t } = useI18n();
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
      <strong>{{ proposal.change.target_name }} · {{ proposal.change.field }}</strong>
      <dl class="grid grid-cols-[auto_1fr] gap-x-2 text-xs mt-1">
        <dt>{{ t("assistant.current") }}</dt>
        <dd>{{ proposal.change.current_value || "—" }}</dd>
        <dt>{{ t("assistant.suggested") }}</dt>
        <dd>{{ proposal.change.proposed_value }}</dd>
      </dl>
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
      <el-tag size="small" type="info">{{ t("assistantChat.status." + proposal.status) }}</el-tag>
    </ConfirmationRejected>
  </Confirmation>
</template>
