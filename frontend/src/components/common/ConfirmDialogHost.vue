<script setup lang="ts">
import { computed, shallowRef, watch } from "vue";
import { useEventListener } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { AlertDialogCancel } from "reka-ui";
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "~/components/ui/alert-dialog";
import { Button } from "~/components/ui/button";
import { confirmRequest, settleConfirm, type ConfirmRequest } from "~/composables/confirm";

const { t } = useI18n();
const open = computed(() => confirmRequest.value !== undefined);
// Keep the last request rendered while the dialog closes.
const shown = shallowRef<ConfirmRequest>();
watch(
  confirmRequest,
  (request) => {
    if (request) shown.value = request;
  },
  { immediate: true },
);

function onOpenChange(value: boolean) {
  if (!value) settleConfirm(false);
}

// Element Plus closes an el-dialog on any Escape that bubbles to document, so the confirm takes
// Escape in the capture phase, before Element Plus and Reka (both bubble-phase) see it. Focus can
// sit on body after a click on the overlay, so a listener on the dialog content is not enough.
useEventListener(
  document,
  "keydown",
  (event) => {
    if (!open.value || event.key !== "Escape") return;
    event.stopPropagation();
    settleConfirm(false);
  },
  { capture: true },
);
</script>

<template>
  <AlertDialog :open="open" @update:open="onOpenChange">
    <!-- Without a description, aria-describedby is dropped so Reka does not warn about it. -->
    <AlertDialogContent
      v-if="shown"
      v-bind="shown.description ? {} : { 'aria-describedby': undefined }"
    >
      <AlertDialogHeader>
        <AlertDialogTitle>{{ shown.title }}</AlertDialogTitle>
        <AlertDialogDescription v-if="shown.description">
          {{ shown.description }}
        </AlertDialogDescription>
      </AlertDialogHeader>
      <AlertDialogFooter>
        <!-- Cancel closes through Reka, which also gives it the initial focus. -->
        <AlertDialogCancel as-child>
          <Button variant="outline">{{ shown.cancelText ?? t("common.cancel") }}</Button>
        </AlertDialogCancel>
        <Button
          :variant="shown.tone === 'danger' ? 'destructive' : 'default'"
          @click="settleConfirm(true)"
        >
          {{ shown.confirmText ?? t("common.confirm") }}
        </Button>
      </AlertDialogFooter>
    </AlertDialogContent>
  </AlertDialog>
</template>
