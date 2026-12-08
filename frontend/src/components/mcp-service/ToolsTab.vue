<script setup lang="ts">
import { computed, ref, onMounted } from "vue";
import { useI18n } from "vue-i18n";
import type { McpToolVO, ToolsResponse } from "~/api/mcp-tool";
import { listTools } from "~/api/mcp-tool";
import { notifyError } from "~/api/http";
import { useQueryField } from "~/composables/useWorkspaceRoute";
import PrebuiltToolList from "./PrebuiltToolList.vue";
import CustomToolList from "./CustomToolList.vue";

const { t } = useI18n();
const props = defineProps<{ serviceId: string }>();
const emit = defineEmits<{ (e: "refresh"): void }>();

const loading = ref(false);
const prebuiltTools = ref<McpToolVO[]>([]);
const customTools = ref<McpToolVO[]>([]);
// Kept in the URL so returning from the custom tool editor lands on the custom list.
const kind = useQueryField("kind");
const activeSubTab = computed({
  get: () => (kind.value === "custom" ? "custom" : "prebuilt"),
  set: (value: string) => {
    kind.value = value === "custom" ? "custom" : "";
  },
});
const subTabs = computed(() => [
  { key: "prebuilt", label: t("mcpService.tool.prebuiltTitle"), badge: prebuiltTools.value.length },
  { key: "custom", label: t("mcpService.tool.customTitle"), badge: customTools.value.length },
]);

const loadTools = async () => {
  try {
    loading.value = true;
    const data: ToolsResponse = await listTools(props.serviceId);
    prebuiltTools.value = data.prebuilt || [];
    customTools.value = data.custom || [];
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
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
      <SegmentedTabs
        v-model="activeSubTab"
        :tabs="subTabs"
        class="w-auto"
        :aria-label="t('mcpService.tab.tools')"
      />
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
