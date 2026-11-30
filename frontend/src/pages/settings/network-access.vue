<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage } from "element-plus";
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
const dirty = computed(() => settings.value != null
  && (publicBaseUrl.value.trim() !== (settings.value.public_base_url ?? "")
    || accessScope.value !== settings.value.access_scope));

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
    const [current, published] = await Promise.all([getNetworkAccess(), listMcpServices(1, 100, undefined, "PUBLISHED")]);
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
    syncSettings(await saveNetworkAccess({
      public_base_url: publicBaseUrl.value.trim() || null,
      access_scope: accessScope.value,
    }));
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
  <div v-loading="loading" class="mx-auto flex max-w-6xl flex-col gap-5 p-4 md:p-6">
    <header>
      <h1 class="m-0 text-2xl font-bold text-[var(--ep-text-color-primary)]">{{ t("networkAccess.title") }}</h1>
    </header>
    <el-empty v-if="denied" :description="t('common.noPermission')" />
    <template v-else-if="settings">
      <div class="grid min-w-0 items-start gap-5 lg:grid-cols-2">
        <section class="panel flex min-w-0 flex-col gap-4 rounded-xl p-4 md:p-5">
          <h2 class="m-0 text-lg font-semibold">{{ t("networkAccess.listen") }}</h2>
          <dl class="m-0 grid grid-cols-2 gap-3 text-sm">
            <div>
              <dt class="text-[var(--ep-text-color-secondary)]">{{ t("networkAccess.listenAddress") }}</dt>
              <dd class="m-0 mt-1 break-all font-mono">{{ settings.listen_address }}</dd>
            </div>
            <div>
              <dt class="text-[var(--ep-text-color-secondary)]">{{ t("networkAccess.listenPort") }}</dt>
              <dd class="m-0 mt-1 font-mono">{{ settings.listen_port }}</dd>
            </div>
          </dl>
          <h3 class="m-0 text-base font-semibold">{{ t("networkAccess.interfaces") }}</h3>
          <ul v-if="settings.interfaces.length" class="m-0 list-none divide-y divide-[var(--ep-border-color-lighter)] p-0">
            <li v-for="row in settings.interfaces" :key="`${row.name}-${row.address}`"
              class="flex flex-wrap items-center justify-between gap-2 py-2">
              <div class="min-w-0">
                <span class="block text-sm">{{ row.name }}</span>
                <code class="break-all text-xs text-[var(--ep-text-color-secondary)]">{{ row.address }}</code>
              </div>
              <el-tag size="small" effect="plain">{{ t(`networkAccess.interfaceKind.${row.kind}`) }}</el-tag>
            </li>
          </ul>
          <el-empty v-else :image-size="48" :description="t('networkAccess.noInterfaces')" />
        </section>
        <div class="flex min-w-0 flex-col gap-5">
          <section class="panel rounded-xl p-4 md:p-5">
            <h2 class="m-0 mb-4 text-lg font-semibold">{{ t("networkAccess.advertisedAddress") }}</h2>
            <el-form label-position="top" :disabled="saving || checking" @submit.prevent="save">
              <el-form-item :label="t('networkAccess.baseUrl')">
                <el-input v-model="publicBaseUrl" maxlength="255" clearable />
              </el-form-item>
              <el-form-item :label="t('networkAccess.scope')">
                <el-select v-model="accessScope" class="w-full">
                  <el-option v-for="scope in scopes" :key="scope" :label="t(`networkAccess.accessScope.${scope}`)" :value="scope" />
                </el-select>
              </el-form-item>
              <el-button type="primary" native-type="submit" :disabled="!dirty" :loading="saving">{{ t("common.save") }}</el-button>
            </el-form>
          </section>
          <section class="panel rounded-xl p-4 md:p-5">
            <h2 class="m-0 mb-4 text-lg font-semibold">{{ t("networkAccess.connectivity") }}</h2>
            <el-form label-position="top" @submit.prevent="check">
              <el-form-item :label="t('networkAccess.service')">
                <el-select v-model="serviceCode" class="w-full" :disabled="checking" :no-data-text="t('networkAccess.noServices')" @change="result = undefined">
                  <el-option v-for="service in services" :key="service.code" :label="service.name" :value="service.code" />
                </el-select>
              </el-form-item>
              <el-button native-type="submit" :disabled="!serviceCode || dirty || saving" :loading="checking">{{ t("networkAccess.check") }}</el-button>
            </el-form>
            <div v-if="result" role="status" class="mt-3 flex flex-wrap items-center gap-2 text-sm">
              <el-tag :type="result.reachable ? 'success' : 'danger'">
                {{ t(result.reachable ? "networkAccess.reachable" : "networkAccess.unreachable") }}
              </el-tag>
              <span v-if="result.status != null">HTTP {{ result.status }}</span>
              <span v-if="result.latency_ms != null">{{ t("networkAccess.latency", { ms: result.latency_ms }) }}</span>
              <span v-if="result.failure">{{ t(`networkAccess.failure.${result.failure}`) }}</span>
            </div>
          </section>
        </div>
      </div>
    </template>
  </div>
</template>
