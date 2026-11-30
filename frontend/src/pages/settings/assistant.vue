<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage, ElMessageBox } from "element-plus";
import { Plug, Plus, Star, Trash2 } from "@lucide/vue";
import {
  createModel,
  createProvider,
  deleteModel,
  deleteProvider,
  getAssistantSettings,
  listModels,
  listProviders,
  setDefaultModel,
  testProvider,
  updateAssistantSettings,
  updateProvider,
  type AssistantSettingsVO,
  type ModelVO,
  type ProviderVO,
} from "~/api/assistantChat";
import { notifyError } from "~/api/http";

const { t } = useI18n();

const tab = ref<"providers" | "behavior">("providers");
const providers = ref<ProviderVO[]>([]);
const models = ref<ModelVO[]>([]);

function modelsOf(providerId: string) {
  return models.value.filter((x) => x.provider_id === providerId);
}
const settings = ref<AssistantSettingsVO | null>(null);
const loading = ref(false);

const showProviderDialog = ref(false);
const providerForm = ref({ id: "", name: "", base_url: "", api_key: "", description: "" });
const testing = ref<Record<string, boolean>>({});

const showModelDialog = ref(false);
const modelForm = ref({ provider_id: "", model_name: "" });

const behaviorForm = ref({ system_prompt: "", max_rounds: 6, timeout_seconds: 120 });

async function reload() {
  loading.value = true;
  try {
    [providers.value, models.value, settings.value] = await Promise.all([
      listProviders(),
      listModels(),
      getAssistantSettings(),
    ]);
    behaviorForm.value = {
      system_prompt: settings.value.system_prompt ?? "",
      max_rounds: settings.value.max_rounds ?? 6,
      timeout_seconds: settings.value.timeout_seconds ?? 120,
    };
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    loading.value = false;
  }
}

onMounted(reload);

function openCreateProvider() {
  providerForm.value = { id: "", name: "", base_url: "", api_key: "", description: "" };
  showProviderDialog.value = true;
}

function openEditProvider(p: ProviderVO) {
  providerForm.value = {
    id: p.id,
    name: p.name,
    base_url: p.base_url,
    api_key: "",
    description: p.description ?? "",
  };
  showProviderDialog.value = true;
}

async function saveProvider() {
  try {
    if (providerForm.value.id) {
      const patch: Record<string, unknown> = {
        name: providerForm.value.name,
        base_url: providerForm.value.base_url,
        description: providerForm.value.description,
      };
      if (providerForm.value.api_key) {
        patch.api_key = providerForm.value.api_key;
      }
      await updateProvider(providerForm.value.id, patch);
    } else {
      await createProvider({
        name: providerForm.value.name,
        base_url: providerForm.value.base_url,
        api_key: providerForm.value.api_key,
        description: providerForm.value.description,
      });
    }
    showProviderDialog.value = false;
    ElMessage.success(t("common.saveSuccess"));
    reload();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

async function removeProvider(p: ProviderVO) {
  try {
    await ElMessageBox.confirm(t("assistantSettings.deleteProviderConfirm"), t("common.warning"), {
      type: "warning",
    });
    await deleteProvider(p.id);
    reload();
  } catch (error) {
    if (error !== "cancel") notifyError(error, t("common.operationFailed"));
  }
}

async function toggleProvider(p: ProviderVO) {
  try {
    await updateProvider(p.id, { enabled: !p.enabled });
    reload();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

async function testConnection(p: ProviderVO) {
  testing.value[p.id] = true;
  try {
    const result = await testProvider(p.id);
    ElMessage.success(t("assistantSettings.testSuccess", { count: result.models.length }));
    await reload();
  } catch (error) {
    notifyError(error, t("assistantSettings.testFailed"));
  } finally {
    testing.value[p.id] = false;
  }
}

function openCreateModel() {
  modelForm.value = { provider_id: providers.value[0]?.id ?? "", model_name: "" };
  showModelDialog.value = true;
}

async function saveModel() {
  try {
    await createModel(modelForm.value.provider_id, modelForm.value.model_name);
    showModelDialog.value = false;
    reload();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

async function makeDefault(m: ModelVO) {
  try {
    await setDefaultModel(m.id);
    reload();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

async function removeModel(m: ModelVO) {
  try {
    await deleteModel(m.id);
    reload();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}

async function saveBehavior() {
  try {
    await updateAssistantSettings({
      system_prompt: behaviorForm.value.system_prompt || null,
      max_rounds: behaviorForm.value.max_rounds,
      timeout_seconds: behaviorForm.value.timeout_seconds,
    });
    ElMessage.success(t("common.saveSuccess"));
    reload();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  }
}
</script>

<template>
  <div class="p-5 md:p-6 flex flex-col gap-4 max-w-5xl">
    <div>
      <h1 class="text-2xl font-bold text-[var(--ep-text-color-primary)]">
        {{ t("assistantSettings.title") }}
      </h1>
      <p class="text-[13px] text-[var(--ep-text-color-secondary)] mt-1">
        {{ t("assistantSettings.subtitle") }}
      </p>
    </div>

    <div v-if="settings" class="panel p-4 flex flex-wrap items-center gap-3 text-[13px]">
      <span class="text-[var(--ep-text-color-secondary)]"
        >{{ t("assistantSettings.effective") }}:</span
      >
      <el-tag size="small" :type="settings.configured ? 'success' : 'warning'">
        {{ settings.configured ? settings.effective_model : t("assistantSettings.notConfigured") }}
      </el-tag>
      <span class="text-xs text-[var(--ep-text-color-secondary)]">
        {{
          settings.effective_source === "database"
            ? t("assistantSettings.sourceDb")
            : t("assistantSettings.sourceEnv")
        }}
      </span>
    </div>

    <div class="flex gap-2 border-b border-[var(--ep-border-color-lighter)]">
      <button
        v-for="tabKey in ['providers', 'behavior'] as const"
        :key="tabKey"
        class="px-4 py-2 text-sm cursor-pointer border-b-2 -mb-px"
        :class="
          tab === tabKey
            ? 'border-[var(--ep-color-primary)] text-[var(--ep-color-primary)] font-semibold'
            : 'border-transparent text-[var(--ep-text-color-secondary)]'
        "
        @click="tab = tabKey"
      >
        {{ t(`assistantSettings.tab_${tabKey}`) }}
      </button>
    </div>

    <div v-if="tab === 'providers'" v-loading="loading" class="flex flex-col gap-4">
      <div class="flex gap-2">
        <el-button type="primary" @click="openCreateProvider">
          <Plus :size="14" class="mr-1" />{{ t("assistantSettings.addProvider") }}
        </el-button>
        <el-button :disabled="!providers.length" @click="openCreateModel">
          <Plus :size="14" class="mr-1" />{{ t("assistantSettings.addModel") }}
        </el-button>
      </div>

      <div v-for="p in providers" :key="p.id" class="panel overflow-hidden">
        <div
          class="flex flex-wrap items-center gap-3 px-5 py-4 border-b border-[var(--ep-border-color-lighter)]"
        >
          <span class="font-semibold text-[15px]">{{ p.name }}</span>
          <el-tag size="small" effect="light" :type="p.enabled ? 'success' : 'info'">
            {{ p.enabled ? t("assistantSettings.enabled") : t("assistantSettings.disabled") }}
          </el-tag>
          <span v-if="p.description" class="text-xs text-[var(--ep-text-color-secondary)]">{{
            p.description
          }}</span>
          <span class="flex-1" />
          <el-button
            size="small"
            type="primary"
            plain
            :loading="testing[p.id]"
            @click="testConnection(p)"
          >
            <Plug :size="13" class="mr-1" />{{ t("assistantSettings.test") }}
          </el-button>
          <el-button size="small" link type="primary" @click="openEditProvider(p)">{{
            t("common.edit")
          }}</el-button>
          <el-button size="small" link type="primary" @click="toggleProvider(p)">
            {{ p.enabled ? t("assistantSettings.disable") : t("assistantSettings.enable") }}
          </el-button>
          <el-button
            size="small"
            type="danger"
            link
            :aria-label="t('common.delete')"
            @click="removeProvider(p)"
          >
            <Trash2 :size="14" />
          </el-button>
        </div>
        <div class="px-5 py-3 flex flex-col gap-3">
          <div
            class="flex flex-wrap items-center gap-x-5 gap-y-1 text-xs text-[var(--ep-text-color-secondary)]"
          >
            <span class="font-mono">{{ p.base_url }}</span>
            <span class="font-mono">{{ p.api_key_masked || "—" }}</span>
          </div>
          <div>
            <div
              class="text-xs font-semibold text-[var(--ep-text-color-secondary)] mb-2 uppercase tracking-wide"
            >
              {{ t("assistantSettings.models") }}
            </div>
            <div class="flex flex-wrap gap-2">
              <el-tooltip
                v-for="m in modelsOf(p.id)"
                :key="m.id"
                :content="
                  m.is_default
                    ? t('assistantSettings.defaultModel')
                    : t('assistantSettings.makeDefault')
                "
                placement="top"
              >
                <div
                  class="flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs transition-colors"
                  :class="
                    m.is_default
                      ? 'border-[var(--ep-color-warning-light-5)] bg-[var(--ep-color-warning-light-9)]'
                      : 'border-[var(--ep-border-color-light)] hover:border-[var(--ep-color-primary-light-5)]'
                  "
                >
                  <Star
                    :size="12"
                    class="cursor-pointer"
                    :class="
                      m.is_default
                        ? 'text-[var(--ep-color-warning)] fill-[var(--ep-color-warning)]'
                        : 'text-[var(--ep-text-color-secondary)]'
                    "
                    @click="m.is_default ? null : makeDefault(m)"
                  />
                  <span class="font-mono">{{ m.model_name }}</span>
                  <el-button
                    link
                    size="small"
                    class="!ml-0.5"
                    :aria-label="t('common.delete')"
                    @click="removeModel(m)"
                  >
                    <Trash2 :size="11" />
                  </el-button>
                </div>
              </el-tooltip>
              <span
                v-if="!modelsOf(p.id).length"
                class="text-xs text-[var(--ep-text-color-secondary)]"
              >
                {{ t("assistantSettings.noModels") }}
              </span>
            </div>
          </div>
        </div>
      </div>

      <el-empty
        v-if="!loading && !providers.length"
        :description="t('assistantSettings.emptyProviders')"
      />
    </div>

    <div v-if="tab === 'behavior'" class="panel p-5 flex flex-col gap-4 max-w-2xl">
      <div>
        <div class="text-sm font-semibold mb-1">{{ t("assistantSettings.systemPrompt") }}</div>
        <el-input
          v-model="behaviorForm.system_prompt"
          type="textarea"
          :rows="5"
          :placeholder="t('assistantSettings.systemPromptPlaceholder')"
        />
      </div>
      <div class="flex gap-4">
        <div>
          <div class="text-sm font-semibold mb-1">{{ t("assistantSettings.maxRounds") }}</div>
          <el-input-number v-model="behaviorForm.max_rounds" :min="1" :max="20" />
        </div>
        <div>
          <div class="text-sm font-semibold mb-1">{{ t("assistantSettings.timeout") }}</div>
          <el-input-number v-model="behaviorForm.timeout_seconds" :min="10" :max="600" />
        </div>
      </div>
      <div>
        <el-button type="primary" @click="saveBehavior">{{ t("common.save") }}</el-button>
      </div>
    </div>

    <el-dialog
      v-model="showProviderDialog"
      :title="
        providerForm.id ? t('assistantSettings.editProvider') : t('assistantSettings.addProvider')
      "
      width="480px"
    >
      <el-form label-position="top" size="default">
        <el-form-item :label="t('assistantSettings.providerName')" required>
          <el-input v-model="providerForm.name" placeholder="qwen / deepseek / openai" />
        </el-form-item>
        <el-form-item label="Base URL" required>
          <el-input v-model="providerForm.base_url" placeholder="https://api.example.com/v1" />
        </el-form-item>
        <el-form-item label="API Key" :required="!providerForm.id">
          <el-input
            v-model="providerForm.api_key"
            type="password"
            show-password
            :placeholder="providerForm.id ? t('assistantSettings.apiKeyKeep') : 'sk-...'"
          />
        </el-form-item>
        <el-form-item :label="t('assistantSettings.providerDesc')">
          <el-input v-model="providerForm.description" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showProviderDialog = false">{{ t("common.cancel") }}</el-button>
        <el-button
          type="primary"
          :disabled="!providerForm.name || !providerForm.base_url"
          @click="saveProvider"
        >
          {{ t("common.save") }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="showModelDialog" :title="t('assistantSettings.addModel')" width="420px">
      <el-form label-position="top" size="default">
        <el-form-item :label="t('assistantSettings.providerName')" required>
          <el-select v-model="modelForm.provider_id" class="w-full">
            <el-option v-for="p in providers" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('assistantSettings.modelName')" required>
          <el-input v-model="modelForm.model_name" placeholder="qwen3.8-27b" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showModelDialog = false">{{ t("common.cancel") }}</el-button>
        <el-button
          type="primary"
          :disabled="!modelForm.provider_id || !modelForm.model_name"
          @click="saveModel"
        >
          {{ t("common.save") }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
