<script setup lang="ts">
import { computed, shallowRef, watch } from "vue";
import { useEventListener } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { AlertDialogCancel, DialogClose } from "reka-ui";
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "~/components/ui/alert-dialog";
import { Input } from "~/components/ui/input";
import { Label } from "~/components/ui/label";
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

// Capture Escape before it can dismiss an underlying editor, even when focus is on the overlay.
useEventListener(
  document,
  "keydown",
  (event) => {
    if (event.isComposing || !open.value || event.key !== "Escape") return;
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
      @close-auto-focus="!open && (shown = undefined)"
    >
      <AlertDialogHeader>
        <AlertDialogTitle>{{ shown.title }}</AlertDialogTitle>
        <AlertDialogDescription v-if="shown.description">
          {{ shown.description }}
        </AlertDialogDescription>
      </AlertDialogHeader>
      <div v-if="shown.input" class="grid gap-2">
        <Label for="confirm-input">{{ shown.input.label }}</Label>
        <Input
          id="confirm-input"
          v-model="shown.input.model.value"
          :aria-invalid="!!shown.input.error.value"
          :aria-describedby="shown.input.error.value ? 'confirm-error' : undefined"
          @keydown.enter.prevent="
            !$event.isComposing && !shown.input.error.value && settleConfirm(true)
          "
        />
        <p
          v-if="shown.input.error.value"
          id="confirm-error"
          role="alert"
          class="text-sm text-destructive"
        >
          {{ shown.input.error.value }}
        </p>
      </div>
      <AlertDialogFooter>
        <!-- Text prompts focus the first input. Destructive actions focus Cancel. -->
        <component :is="shown.input ? DialogClose : AlertDialogCancel" as-child>
          <Button variant="outline">{{ shown.cancelText ?? t("common.cancel") }}</Button>
        </component>
        <Button
          :variant="shown.tone === 'danger' ? 'destructive' : 'default'"
          :disabled="!!shown.input?.error.value"
          @click="settleConfirm(true)"
        >
          {{ shown.confirmText ?? t("common.confirm") }}
        </Button>
      </AlertDialogFooter>
    </AlertDialogContent>
  </AlertDialog>
</template>
