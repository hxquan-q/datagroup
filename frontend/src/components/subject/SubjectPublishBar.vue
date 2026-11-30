<script setup lang="ts">
import { ref } from "vue";
import { Rocket, RefreshCw } from "@lucide/vue";
import {
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogOverlay,
  DialogPortal,
  DialogRoot,
  DialogTitle,
} from "reka-ui";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import type { summarizeValidations } from "~/composables/useSubjectWorkbench";

const props = defineProps<{
  publishing?: { changes: number; services: McpServiceVO[] };
  validation?: ReturnType<typeof summarizeValidations>;
  loading: boolean;
  incomplete: boolean;
}>();
const emit = defineEmits<{ refresh: [] }>();
const { t } = useI18n();
const router = useRouter();
const chooserOpen = ref(false);

async function openService(service: McpServiceVO) {
  const failure = await router.push({
    path: `/mcp-services/${encodeURIComponent(service.id)}`,
    query: { publish: "1" },
  });
  if (!failure) chooserOpen.value = false;
}

function precheck() {
  const services = props.publishing?.services ?? [];
  if (services.length === 1 && services[0]) void openService(services[0]);
  else if (services.length > 1) chooserOpen.value = true;
}
</script>

<template>
  <section class="workbench-status" :aria-label="t('subjectWorkbench.publishState')">
    <div class="status-info" aria-live="polite">
      <span>
        {{
          publishing
            ? t("subjectWorkbench.changes", { count: publishing.changes })
            : t(loading ? "subjectWorkbench.loading" : "subjectWorkbench.changesUnavailable")
        }}
      </span>
      <span v-if="validation">
        {{
          validation.rate === null
            ? t("subjectWorkbench.noResults")
            : t("subjectWorkbench.validationRate", validation)
        }}
        <template v-if="validation.pending">
          · {{ t("subjectWorkbench.pending", { count: validation.pending }) }}
        </template>
      </span>
      <span v-else-if="!loading">{{ t("subjectWorkbench.validationUnavailable") }}</span>
      <span v-if="!loading && publishing && !publishing.services.length && publishing.changes">
        {{ t("subjectWorkbench.noPublishableService") }}
      </span>
    </div>
    <div class="status-actions">
      <el-button
        :icon="RefreshCw"
        :aria-label="t('common.refresh')"
        :title="t(incomplete ? 'subjectWorkbench.incomplete' : 'common.refresh')"
        :loading="loading"
        @click="emit('refresh')"
      />
      <el-button
        type="primary"
        :icon="Rocket"
        :disabled="loading || !publishing?.services.length"
        :title="
          t(
            !loading && publishing && !publishing.services.length
              ? 'subjectWorkbench.noPublishableService'
              : 'subjectWorkbench.precheck',
          )
        "
        @click="precheck"
      >
        {{ t("subjectWorkbench.precheck") }}
      </el-button>
    </div>
  </section>

  <DialogRoot v-model:open="chooserOpen">
    <DialogPortal>
      <DialogOverlay class="service-chooser-overlay" />
      <DialogContent class="service-chooser">
        <DialogTitle class="font-semibold">{{ t("subjectWorkbench.chooseService") }}</DialogTitle>
        <DialogDescription class="text-[var(--ep-text-color-secondary)]">
          {{ t("subjectWorkbench.chooseServiceDescription") }}
        </DialogDescription>
        <ul class="space-y-2">
          <li v-for="service in publishing?.services" :key="service.id">
            <el-button class="max-w-full" @click="openService(service)">
              <span class="truncate">{{ service.name }}</span>
            </el-button>
          </li>
        </ul>
        <DialogClose as-child>
          <el-button class="justify-self-end">{{ t("common.cancel") }}</el-button>
        </DialogClose>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>

<style scoped>
.workbench-status {
  position: sticky;
  z-index: 3;
  top: 0;
  display: flex;
  min-height: 40px;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 12px;
  border-block: 1px solid var(--stroke-default);
  background: var(--surface-canvas);
}

.status-info,
.status-actions {
  display: flex;
  align-items: center;
}

.status-info {
  min-width: 0;
  flex-wrap: wrap;
  gap: 2px 12px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.status-actions {
  flex-shrink: 0;
}

.service-chooser-overlay {
  position: fixed;
  z-index: 50;
  inset: 0;
  background: var(--ep-overlay-color-lighter);
}

.service-chooser {
  position: fixed;
  z-index: 51;
  top: 50%;
  left: 50%;
  display: grid;
  width: min(440px, calc(100vw - 24px));
  max-height: 80dvh;
  gap: 12px;
  overflow: auto;
  padding: 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--ep-bg-color);
  box-shadow: var(--shadow-overlay);
  translate: -50% -50%;
}

@media (width < 768px) {
  .workbench-status {
    flex-wrap: wrap;
    padding-block: 6px;
  }

  .status-actions {
    margin-inline-start: auto;
  }
}
</style>
