<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage } from "element-plus";
import { Activity, CircleAlert, Globe, Network } from "@lucide/vue";
import { listMcpServices, type McpServiceVO } from "~/api/mcp-service";
import {
  checkMcpConnectivity,
  getNetworkAccess,
  networkAdminAccess,
  saveNetworkAccess,
  type AccessScope,
  type ConnectivityResult,
  type NetworkAccessSettings,
} from "~/api/network-access";
import { notifyError } from "~/api/http";
import { groupNetworkInterfaces } from "~/utils/network-interfaces";

const { t } = useI18n();
const scopes: AccessScope[] = ["LOCAL", "LAN", "PUBLIC"];
const settings = ref<NetworkAccessSettings>();
const services = ref<McpServiceVO[]>([]);
const loading = ref(true);
const denied = ref(false);
const saving = ref(false);
const checking = ref(false);
const publicBaseUrl = ref("");
const accessScope = ref<AccessScope>("LOCAL");
const serviceCode = ref("");
const result = ref<ConnectivityResult>();
const interfaces = computed(() => groupNetworkInterfaces(settings.value?.interfaces ?? []));
const interfaceTagTones = { LOOPBACK: "neutral", LAN: "success", CONTAINER: "primary" } as const;
const dirty = computed(
  () =>
    settings.value != null &&
    (publicBaseUrl.value.trim() !== (settings.value.public_base_url ?? "") ||
      accessScope.value !== settings.value.access_scope),
);

function syncSettings(value: NetworkAccessSettings) {
  settings.value = value;
  publicBaseUrl.value = value.public_base_url ?? "";
  accessScope.value = value.access_scope;
}

onMounted(async () => {
  try {
    const { admin } = await networkAdminAccess();
    if (!admin) {
      denied.value = true;
      return;
    }
    const [current, published] = await Promise.all([
      getNetworkAccess(),
      listMcpServices(1, 100, undefined, "PUBLISHED"),
    ]);
    syncSettings(current);
    services.value = published.data;
    serviceCode.value = services.value[0]?.code ?? "";
  } catch (error) {
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
});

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
    ElMessage.success(t("networkAccess.saved"));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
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
  <div v-loading="loading" class="list-page network-access-page">
    <header class="page-heading">
      <h1>{{ t("networkAccess.title") }}</h1>
    </header>
    <el-empty v-if="denied" :description="t('common.noPermission')" />
    <template v-else-if="settings">
      <div class="grid gap-5 lg:grid-cols-2">
        <section class="settings-panel" aria-labelledby="external-access-title">
          <h2 id="external-access-title" class="section-title">
            <Globe :size="18" aria-hidden="true" />
            {{ t("networkAccess.advertisedAddress") }}
          </h2>
          <el-form
            class="flex flex-1 flex-col gap-4"
            label-position="top"
            :disabled="saving || checking"
            @submit.prevent="save"
          >
            <el-form-item class="!mb-0" :label="t('networkAccess.baseUrl')">
              <el-input v-model="publicBaseUrl" maxlength="255" clearable />
            </el-form-item>
            <el-form-item class="!mb-0" :label="t('networkAccess.scope')">
              <el-select v-model="accessScope" class="w-full">
                <el-option
                  v-for="scope in scopes"
                  :key="scope"
                  :label="t(`networkAccess.accessScope.${scope}`)"
                  :value="scope"
                />
              </el-select>
            </el-form-item>
            <div class="settings-actions">
              <el-button
                class="cursor-pointer"
                type="primary"
                native-type="submit"
                :disabled="!dirty"
                :loading="saving"
              >
                {{ t("common.save") }}
              </el-button>
              <span
                v-if="dirty"
                class="flex items-center gap-1 text-xs font-medium text-[var(--ep-color-warning)]"
              >
                <CircleAlert :size="14" aria-hidden="true" />
                {{ t("common.unsavedChanges") }}
              </span>
            </div>
          </el-form>
        </section>
        <section class="settings-panel" aria-labelledby="connectivity-title">
          <h2 id="connectivity-title" class="section-title">
            <Activity :size="18" aria-hidden="true" />
            {{ t("networkAccess.connectivity") }}
          </h2>
          <el-form class="flex flex-1 flex-col gap-4" label-position="top" @submit.prevent="check">
            <el-form-item class="!mb-0" :label="t('networkAccess.service')">
              <el-select
                v-model="serviceCode"
                class="w-full"
                :disabled="checking"
                :no-data-text="t('networkAccess.noServices')"
                @change="result = undefined"
              >
                <el-option
                  v-for="service in services"
                  :key="service.code"
                  :label="service.name"
                  :value="service.code"
                />
              </el-select>
            </el-form-item>
            <div role="status">
              <div v-if="result" class="probe-result">
                <span class="network-tag" :data-tone="result.reachable ? 'success' : 'danger'">
                  {{
                    t(result.reachable ? "networkAccess.reachable" : "networkAccess.unreachable")
                  }}
                </span>
                <span v-if="result.status != null" class="font-mono">HTTP {{ result.status }}</span>
                <span v-if="result.latency_ms != null">{{
                  t("networkAccess.latency", { ms: result.latency_ms })
                }}</span>
                <span v-if="result.failure" class="basis-full">{{
                  t(`networkAccess.failure.${result.failure}`)
                }}</span>
              </div>
            </div>
            <div class="settings-actions">
              <el-button
                class="cursor-pointer"
                native-type="submit"
                :disabled="!serviceCode || dirty || saving"
                :loading="checking"
              >
                {{ t("networkAccess.check") }}
              </el-button>
            </div>
          </el-form>
        </section>
      </div>
      <section class="settings-panel" aria-labelledby="listener-title">
        <h2 id="listener-title" class="section-title">
          <Network :size="18" aria-hidden="true" />
          {{ t("networkAccess.listen") }}
        </h2>
        <dl class="listener-facts">
          <div class="min-w-0">
            <dt>{{ t("networkAccess.listenAddress") }}</dt>
            <dd class="break-all">{{ settings.listen_address }}</dd>
          </div>
          <div class="min-w-0">
            <dt>{{ t("networkAccess.listenPort") }}</dt>
            <dd>{{ settings.listen_port }}</dd>
          </div>
        </dl>
        <div>
          <h3 id="interfaces-title" class="m-0 mb-3 text-base font-semibold">
            {{ t("networkAccess.interfaces") }}
          </h3>
          <table
            v-if="interfaces.length"
            class="interfaces-table"
            aria-labelledby="interfaces-title"
          >
            <thead>
              <tr>
                <th scope="col" class="w-[24%]">{{ t("networkAccess.interfaceName") }}</th>
                <th scope="col">{{ t("networkAccess.interfaceAddresses") }}</th>
                <th scope="col" class="w-21 md:w-28">{{ t("networkAccess.interfaceType") }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in interfaces" :key="`${row.kind}:${row.name}`">
                <th scope="row" class="break-all font-medium">{{ row.name }}</th>
                <td>
                  <ul
                    class="m-0 list-none space-y-1 p-0 font-mono text-xs text-[var(--ep-text-color-secondary)]"
                  >
                    <li
                      v-for="address in row.addresses"
                      :key="address"
                      class="break-all select-all"
                    >
                      {{ address }}
                    </li>
                  </ul>
                </td>
                <td>
                  <span class="network-tag" :data-tone="interfaceTagTones[row.kind]">
                    {{ t(`networkAccess.interfaceKind.${row.kind}`) }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
          <el-empty v-else :image-size="48" :description="t('networkAccess.noInterfaces')" />
        </div>
      </section>
    </template>
    <el-empty v-else-if="!loading" :description="t('common.loadFailed')" />
  </div>
</template>

<style scoped>
.network-access-page {
  max-width: 1200px;
  gap: 24px;
}

.settings-panel {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 20px;
  padding: 20px;
  color: var(--ep-text-color-primary);
  background: var(--ep-bg-color);
  border: 1px solid var(--xiaoai-surface-border);
  border-radius: var(--xiaoai-surface-radius);
  box-shadow: var(--xiaoai-surface-shadow);
}

.section-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: 18px;
  font-weight: 700;
}

.section-title svg {
  color: var(--ep-text-color-secondary);
}

.settings-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-top: auto;
  padding-top: 16px;
  border-top: 1px solid var(--ep-border-color-lighter);
}

.probe-result {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 12px;
  border-radius: 9px;
  background: var(--ep-fill-color-light);
  color: var(--ep-text-color-regular);
  font-size: 13px;
}

.network-tag {
  display: inline-block;
  max-width: 100%;
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--ep-fill-color);
  color: var(--ep-text-color-regular);
  font-size: 12px;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.network-tag[data-tone="success"] {
  background: var(--ep-color-success-light-9);
  color: var(--ep-color-success-dark-2);
}

.network-tag[data-tone="primary"] {
  background: var(--ep-color-primary-light-9);
  color: var(--ep-color-primary-dark-2);
}

.network-tag[data-tone="danger"] {
  background: var(--ep-color-danger-light-9);
  color: var(--ep-color-danger-dark-2);
}

.listener-facts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin: 0;
  padding: 12px;
  border-radius: 9px;
  background: var(--ep-fill-color-light);
}

.listener-facts dt {
  color: var(--ep-text-color-secondary);
  font-size: 12px;
}

.listener-facts dd {
  margin: 4px 0 0;
  font-family: var(--font-mono);
  font-size: 14px;
}

.interfaces-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  text-align: start;
  font-size: 13px;
}

.interfaces-table th,
.interfaces-table td {
  padding: 12px 8px;
  text-align: start;
  vertical-align: top;
  border-bottom: 1px solid var(--ep-border-color-lighter);
}

.interfaces-table thead th {
  padding-block: 8px;
  color: var(--ep-text-color-secondary);
  font-size: 12px;
  font-weight: 600;
}

.interfaces-table tr > :first-child {
  padding-inline-start: 0;
}

.interfaces-table tr > :last-child {
  padding-inline-end: 0;
}

.interfaces-table tbody tr:last-child > * {
  border-bottom: 0;
  padding-block-end: 0;
}

@media (min-width: 768px) {
  .settings-panel {
    padding: 24px;
  }
}
</style>
