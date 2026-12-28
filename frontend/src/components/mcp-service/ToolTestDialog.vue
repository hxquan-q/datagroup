<script setup lang="ts">
import { useI18n } from "vue-i18n";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import type { McpToolVO } from "~/api/mcp-tool";

const { t } = useI18n();
let opener: HTMLElement | null = null;

function rememberOpener() {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
}

defineProps<{
  visible: boolean;
  serviceId: string;
  tool: McpToolVO;
  /** Display name for the dialog title; defaults to the tool's own title. */
  label?: string;
}>();
const emit = defineEmits<{ (e: "update:visible", v: boolean): void }>();
</script>

<template>
  <Dialog :open="visible" @update:open="emit('update:visible', $event)">
    <DialogContent
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-[960px] min-w-0 grid-cols-1 gap-4 overflow-y-auto p-4 sm:p-5"
      @pointer-down-outside.prevent
      @open-auto-focus="rememberOpener"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>
          {{ t("mcpService.toolTest.title", { name: label || tool?.title || tool?.name || "" }) }}
        </DialogTitle>
        <DialogDescription>{{ t("mcpService.toolTest.draftNotice") }}</DialogDescription>
      </DialogHeader>

      <ToolTestPanel v-if="visible" :service-id="serviceId" :tool="tool" />
    </DialogContent>
  </Dialog>
</template>
