<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { listMcpServices, type McpServiceVO } from "~/api/mcp-service";
import PlaygroundTab from "~/components/mcp-service/PlaygroundTab.vue";

const { t } = useI18n();

const services = ref<McpServiceVO[]>([]);
const loading = ref(true);
const selectedServiceId = ref("");

onMounted(async () => {
  try {
    const resp = await listMcpServices(1, 100, undefined, "PUBLISHED");
    services.value = resp.data ?? [];
    if (services.value.length > 0) {
      selectedServiceId.value = services.value[0].id;
    }
  } finally {
    loading.value = false;
  }
});
</script>

<template>
  <div class="p-5 md:p-6 flex flex-col h-full">
    <div class="flex flex-wrap items-center justify-between gap-3 pb-4">
      <div>
        <h1 class="text-[24px] font-bold leading-tight">{{ t("playground.pageTitle") }}</h1>
        <p class="text-[13px] text-[var(--ep-text-color-secondary)] mt-1">
          {{ t("playground.pageSubtitle") }}
        </p>
      </div>
      <el-select
        v-if="services.length > 0"
        v-model="selectedServiceId"
        class="!w-full md:!w-[260px]"
        :placeholder="t('playground.pickService')"
      >
        <el-option v-for="svc in services" :key="svc.id" :value="svc.id" :label="svc.name" />
      </el-select>
    </div>

    <div
      v-loading="loading"
      class="min-h-[420px] min-w-0 flex-1 rounded-panel border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] p-3 md:p-5"
    >
      <el-empty
        v-if="!loading && services.length === 0"
        :description="t('playground.noPublishedService')"
      />
      <PlaygroundTab
        v-else-if="selectedServiceId"
        :key="selectedServiceId"
        :service-id="selectedServiceId"
      />
    </div>
  </div>
</template>
