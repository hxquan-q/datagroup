<script setup lang="ts">
import { ref, onMounted } from "vue";
import { useI18n } from "vue-i18n";
import type { McpToolVO, ToolsResponse } from "~/api/mcp-tool";
import { listTools } from "~/api/mcp-tool";
import PrebuiltToolList from "./PrebuiltToolList.vue";
import CustomToolList from "./CustomToolList.vue";

const { t } = useI18n();
const props = defineProps<{ serviceId: string }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const loading = ref(false);
const prebuiltTools = ref<McpToolVO[]>([]);
const customTools = ref<McpToolVO[]>([]);

const loadTools = async () => {
  try {
    loading.value = true;
    const data: ToolsResponse = await listTools(props.serviceId);
    prebuiltTools.value = data.prebuilt || [];
    customTools.value = data.custom || [];
  } finally {
    loading.value = false;
  }
};

const handleListRefresh = async () => {
  await loadTools();
  emit("refresh");
};

defineExpose({ loadTools });
onMounted(loadTools);
</script>

<template>
  <!-- 内置和自定义工具上下排列：标签页里不再套第二层切换 -->
  <div v-loading="loading" class="flex flex-col gap-6">
    <PageSection :title="t('mcpService.tool.prebuiltTitle')">
      <PrebuiltToolList
        :tools="prebuiltTools"
        :service-id="props.serviceId"
        @refresh="handleListRefresh"
      />
    </PageSection>

    <PageSection :title="t('mcpService.tool.customTitle')">
      <CustomToolList
        :tools="customTools"
        :service-id="props.serviceId"
        @refresh="handleListRefresh"
      />
    </PageSection>
  </div>
</template>
