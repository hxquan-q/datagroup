<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { SessionReportData } from "~/api/mcp-tool-test";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { formatDateTime } from "~/composables/datetime";

const props = defineProps<{ data: SessionReportData }>();

const { t } = useI18n();

const items = computed<InfoListItem[]>(() => [
  {
    key: "recordedAt",
    label: t("mcpService.toolTest.sessionRecordedAt"),
    value: formatDateTime(props.data.recorded_at, "—"),
  },
  {
    key: "id",
    label: t("mcpService.toolTest.sessionId"),
    value: props.data.id,
    mono: true,
    copyable: true,
  },
]);
</script>

<template>
  <div class="flex flex-col gap-4">
    <el-alert
      :type="data.recorded ? 'success' : 'warning'"
      :closable="false"
      show-icon
      :title="
        data.recorded
          ? t('mcpService.toolTest.sessionRecorded')
          : t('mcpService.toolTest.sessionNotRecorded')
      "
    />
    <InfoList :items="items" />
  </div>
</template>
