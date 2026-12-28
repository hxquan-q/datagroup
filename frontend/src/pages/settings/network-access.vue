<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { Switch } from "~/components/ui/switch";
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { Input } from "~/components/ui/input";
import { Button } from "~/components/ui/button";
import { LoaderCircle } from "@lucide/vue";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import { computed, onMounted, ref } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import { toast } from "vue-sonner";
import { listMcpServices, type McpServiceVO } from "~/api/mcp-service";
import {
  checkMcpConnectivity,
  getNetworkAccess,
  saveNetworkAccess,
  type AccessScope,
  type ConnectivityResult,
  type NetworkAccessSettings,
} from "~/api/network-access";
import { normalizeError, resolveErrorMessage, type ApiError } from "~/api/error";
import { allPages, notifyError } from "~/api/http";
import { groupNetworkInterfaces } from "~/utils/network-interfaces";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import EmptyTitle from "~/components/ui/empty/EmptyTitle.vue";

const { t } = useI18n();
const canFitViewport = useMediaQuery("(min-width: 768px) and (min-height: 30rem)");
const scopes: AccessScope[] = ["LOCAL", "LAN", "PUBLIC"];
const settings = ref<NetworkAccessSettings>();
const services = ref<McpServiceVO[]>([]);
const loading = ref(true);
const servicesLoading = ref(false);
const servicesError = ref<ApiError>();
const saving = ref(false);
const checking = ref(false);
const publicBaseUrl = ref("");
const accessScope = ref<AccessScope>("LOCAL");
const serviceCode = ref("");
const result = ref<ConnectivityResult>();
const showLinkLocal = ref(false);
const linkLocalCount = computed(
  () => settings.value?.interfaces.filter(({ kind }) => kind === "LINK_LOCAL").length ?? 0,
);
const interfaces = computed(() =>
  groupNetworkInterfaces(
    (settings.value?.interfaces ?? []).filter(
      ({ kind }) => showLinkLocal.value || kind !== "LINK_LOCAL",
    ),
  ),
);
const interfaceRows = computed(() =>
  interfaces.value.flatMap(({ name, addresses }) =>
    addresses.map((entry, index) => ({
      name,
      ...entry,
      rowSpan: index === 0 ? addresses.length : 0,
    })),
  ),
);
const listenerFacts = computed<InfoListItem[]>(() => [
  {
    key: "address",
    label: t("networkAccess.listenAddress"),
    value: settings.value?.listen_address,
    mono: true,
  },
  {
    key: "port",
    label: t("networkAccess.listenPort"),
    value: settings.value?.listen_port,
    mono: true,
  },
]);
const dirty = computed(
  () =>
    settings.value != null &&
    (publicBaseUrl.value.trim() !== (settings.value.public_base_url ?? "") ||
      accessScope.value !== settings.value.access_scope),
);

useLeaveGuard(dirty);

function syncSettings(value: NetworkAccessSettings) {
  settings.value = value;
  publicBaseUrl.value = value.public_base_url ?? "";
  accessScope.value = value.access_scope;
}

async function loadSettings() {
  loading.value = true;
  try {
    syncSettings(await getNetworkAccess());
    void loadServices();
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
}
async function loadServices() {
  servicesLoading.value = true;
  servicesError.value = undefined;
  try {
    services.value = await allPages((page) => listMcpServices(page, 100, undefined, "PUBLISHED"));
    serviceCode.value = services.value[0]?.code ?? "";
  } catch (error) {
    servicesError.value = normalizeError(error);
  } finally {
    servicesLoading.value = false;
  }
}
onMounted(loadSettings);

async function save() {
  if (!dirty.value || saving.value || checking.value) return;
  saving.value = true;
  try {
    syncSettings(
      await saveNetworkAccess({
        public_base_url: publicBaseUrl.value.trim() || null,
        access_scope: accessScope.value,
      }),
    );
    result.value = undefined;
    toast.success(t("networkAccess.saved"));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

/** Merges the name cells of one interface into a single row-spanning cell. */
function interfaceSpan({
  row,
  columnIndex,
}: {
  row: (typeof interfaceRows.value)[number];
  columnIndex: number;
}) {
  if (columnIndex !== 0) return [1, 1];
  return [row.rowSpan, row.rowSpan ? 1 : 0];
}

async function check() {
  if (!serviceCode.value || dirty.value || saving.value || checking.value) return;
  checking.value = true;
  result.value = undefined;
  try {
    result.value = await checkMcpConnectivity(serviceCode.value);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    checking.value = false;
  }
}
</script>

<template>
  <WorkSurface v-loading="loading" fill-available density="compact">
    <template v-if="settings">
      <PageSection
        :title="t('networkAccess.advertisedAddress')"
        :description="t('networkAccess.advertisedAddressHint')"
      >
        <el-form label-position="top" :disabled="saving || checking" @submit.prevent="save">
          <div class="grid gap-x-4 gap-y-3 sm:grid-cols-2">
            <el-form-item class="!mb-0" :label="t('networkAccess.baseUrl')">
              <Input v-model="publicBaseUrl" maxlength="255" type="search" />
            </el-form-item>
            <el-form-item class="!mb-0" :label="t('networkAccess.scope')">
              <Select v-model="accessScope"
                ><SelectTrigger class="w-full"><SelectValue /></SelectTrigger
                ><SelectContent
                  ><SelectItem v-for="scope in scopes" :key="scope" :value="scope">{{
                    t(`networkAccess.accessScope.${scope}`)
                  }}</SelectItem></SelectContent
                ></Select
              >
            </el-form-item>
          </div>
          <FormActionBar :dirty="dirty">
            <Button type="submit" :disabled="saving || checking || !dirty"
              ><LoaderCircle
                v-if="saving"
                class="animate-spin motion-reduce:animate-none"
                aria-hidden="true"
              />
              {{ t("common.save") }}
            </Button>
            <Button
              v-if="dirty"
              type="button"
              variant="outline"
              :disabled="saving || checking"
              @click="syncSettings(settings)"
              >{{ t("common.discard") }}</Button
            >
          </FormActionBar>
        </el-form>
      </PageSection>

      <PageSection
        :title="t('networkAccess.connectivity')"
        :description="t('networkAccess.connectivityHint')"
      >
        <p v-if="servicesLoading" role="status" class="text-sm text-muted-foreground">
          {{ t("common.loading") }}
        </p>
        <div
          v-else-if="servicesError"
          role="status"
          class="flex flex-wrap items-center gap-2 text-sm"
        >
          <span
            >{{ t("networkAccess.serviceListFailed") }}
            {{ resolveErrorMessage(servicesError, "") }}</span
          >
          <Button type="button" variant="outline" @click="loadServices">{{
            t("common.refresh")
          }}</Button>
        </div>
        <p v-else-if="!services.length" role="status" class="text-sm text-muted-foreground">
          {{ t("networkAccess.noServices") }}
        </p>
        <el-form
          v-else
          class="flex flex-wrap items-end gap-2"
          label-position="top"
          @submit.prevent="check"
        >
          <el-form-item class="!mb-0 min-w-[240px] flex-1" :label="t('networkAccess.service')">
            <Select
              v-model="serviceCode"
              :disabled="checking"
              @update:model-value="result = undefined"
              ><SelectTrigger class="w-full"><SelectValue /></SelectTrigger
              ><SelectContent
                ><SelectItem
                  v-for="service in services"
                  :key="service.code"
                  :value="service.code"
                  >{{ service.name }}</SelectItem
                ></SelectContent
              ></Select
            >
          </el-form-item>
          <Button
            type="submit"
            variant="outline"
            :disabled="checking || !serviceCode || dirty || saving"
            ><LoaderCircle
              v-if="checking"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("networkAccess.check") }}
          </Button>
        </el-form>
        <div role="status">
          <div v-if="result" class="probe-result">
            <StatusBadge :tone="result.reachable ? 'success' : 'danger'">
              {{ t(result.reachable ? "networkAccess.reachable" : "networkAccess.unreachable") }}
            </StatusBadge>
            <span v-if="result.status != null" class="font-mono">HTTP {{ result.status }}</span>
            <span v-if="result.latency_ms != null">{{
              t("networkAccess.latency", { ms: result.latency_ms })
            }}</span>
            <span v-if="result.failure">{{ t(`networkAccess.failure.${result.failure}`) }}</span>
          </div>
        </div>
      </PageSection>

      <PageSection :title="t('networkAccess.listen')">
        <template v-if="linkLocalCount" #actions>
          <label class="flex items-center gap-2"
            ><Switch v-model="showLinkLocal" :aria-label="t('networkAccess.showLinkLocal')" />{{
              t("networkAccess.showLinkLocal")
            }}</label
          >
        </template>
        <InfoList layout="inline" :items="listenerFacts" />
        <h3 id="interfaces-title" class="interfaces-title">
          {{ t("networkAccess.interfaces") }}
        </h3>
        <el-table
          v-if="interfaceRows.length"
          :data="interfaceRows"
          :span-method="interfaceSpan"
          :max-height="canFitViewport ? 360 : undefined"
          class="console-list-table interfaces-table max-md:hidden"
          aria-labelledby="interfaces-title"
        >
          <el-table-column :label="t('networkAccess.interfaceName')" min-width="160">
            <template #default="{ row }"><ListCellText :value="row.name" /></template>
          </el-table-column>
          <el-table-column :label="t('networkAccess.interfaceAddresses')" min-width="240">
            <template #default="{ row }"><ListCellText :value="row.address" mono /></template>
          </el-table-column>
          <el-table-column :label="t('networkAccess.interfaceType')" width="112">
            <template #default="{ row }">
              <StatusBadge variant="tag">
                {{ t(`networkAccess.interfaceKind.${row.kind}`) }}
              </StatusBadge>
            </template>
          </el-table-column>
        </el-table>
        <ul
          v-if="interfaces.length"
          class="m-0 list-none divide-y divide-[var(--stroke-default)] p-0 md:hidden"
          aria-labelledby="interfaces-title"
        >
          <li v-for="group in interfaces" :key="group.name" class="space-y-2 py-3">
            <span
              class="block text-sm font-semibold text-[var(--ink-heading)] [overflow-wrap:anywhere]"
              >{{ group.name }}</span
            >
            <ul class="m-0 list-none space-y-1.5 p-0">
              <li
                v-for="entry in group.addresses"
                :key="entry.address"
                class="flex items-center justify-between gap-3"
              >
                <span class="min-w-0 font-mono text-xs [overflow-wrap:anywhere]">{{
                  entry.address
                }}</span>
                <StatusBadge variant="tag">
                  {{ t(`networkAccess.interfaceKind.${entry.kind}`) }}
                </StatusBadge>
              </li>
            </ul>
          </li>
        </ul>
        <Empty v-else class="py-6">
          <EmptyHeader>
            <EmptyDescription>{{ t("networkAccess.noInterfaces") }}</EmptyDescription>
          </EmptyHeader>
        </Empty>
        <p v-if="linkLocalCount && !showLinkLocal" class="interfaces-note">
          {{ t("networkAccess.linkLocalHidden", { count: linkLocalCount }) }}
        </p>
      </PageSection>
    </template>
    <Empty v-else-if="!loading" class="min-h-[240px]">
      <EmptyHeader>
        <EmptyTitle>{{ t("common.loadFailed") }}</EmptyTitle>
      </EmptyHeader>
      <Button type="button" variant="outline" @click="loadSettings">{{
        t("common.refresh")
      }}</Button>
    </Empty>
  </WorkSurface>
</template>

<style scoped>
.probe-result {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-variant-numeric: tabular-nums;
}

.interfaces-title {
  margin: 16px 0 8px;
  color: var(--ink-heading);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.interfaces-table {
  box-sizing: border-box;
  max-width: 100%;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  overflow: hidden;
}

.interfaces-note {
  margin: 8px 0 0;
  color: var(--ep-text-color-placeholder);
  font-size: var(--font-size-support);
}
</style>
