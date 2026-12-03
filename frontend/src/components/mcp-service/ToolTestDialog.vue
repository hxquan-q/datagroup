<script setup lang="ts">
import { useI18n } from "vue-i18n";
import type { McpToolVO } from "~/api/mcp-tool";

const { t } = useI18n();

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
  <el-dialog
    :model-value="visible"
    :title="t('mcpService.toolTest.title', { name: label || tool?.title || tool?.name || '' })"
    width="960px"
    :close-on-click-modal="false"
    append-to-body
    destroy-on-close
    class="test-dialog"
    @update:model-value="emit('update:visible', $event)"
  >
    <p class="mb-3 text-xs text-[var(--ep-text-color-regular)]">
      {{ t("mcpService.toolTest.draftNotice") }}
    </p>
    <ToolTestPanel v-if="visible" :service-id="serviceId" :tool="tool" />
  </el-dialog>
</template>
