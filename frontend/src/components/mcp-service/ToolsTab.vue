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
const activeSubTab = ref<"prebuilt" | "custom">("prebuilt");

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
  <PageSection
    v-loading="loading"
    :title="
      activeSubTab === 'prebuilt'
        ? t('mcpService.tool.prebuiltTitle')
        : t('mcpService.tool.customTitle')
    "
  >
    <template #actions>
      <el-radio-group v-model="activeSubTab" size="small" :aria-label="t('mcpService.tab.tools')">
        <el-radio-button value="prebuilt">
          {{ t("mcpService.tool.prebuiltTitle") }}
          <span class="ml-1 tabular-nums">{{ prebuiltTools.length }}</span>
        </el-radio-button>
        <el-radio-button value="custom">
          {{ t("mcpService.tool.customTitle") }}
          <span class="ml-1 tabular-nums">{{ customTools.length }}</span>
        </el-radio-button>
      </el-radio-group>
    </template>

    <PrebuiltToolList
      v-if="activeSubTab === 'prebuilt'"
      :tools="prebuiltTools"
      :service-id="props.serviceId"
      @refresh="handleListRefresh"
    />

    <CustomToolList
      v-else
      :tools="customTools"
      :service-id="props.serviceId"
      @refresh="handleListRefresh"
    />
  </PageSection>
</template>
