<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { Box, ChevronDown, ChevronRight, Plus } from "@lucide/vue";
import { ElMessage, type FormInstance, type FormRules } from "element-plus";
import { computed, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import {
  createModel,
  createProvider,
  deleteModel,
  deleteProvider,
  listModels,
  listProviders,
  setDefaultModel,
  testProvider,
  updateAssistantModel,
  updateProvider,
  type AssistantReasoningEffort,
  type ModelVO,
  type ProviderVO,
} from "~/api/assistantChat";
import ProviderModelList from "~/components/settings/assistant/ProviderModelList.vue";
import { useAssistantSettingsMessages } from "~/components/settings/assistant/assistantSettingsMessages";
import { useAssistantConfiguration } from "~/components/settings/assistant/useAssistantConfiguration";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyContent from "~/components/ui/empty/EmptyContent.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import EmptyTitle from "~/components/ui/empty/EmptyTitle.vue";
import { confirm } from "~/composables/confirm";

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();
const { useResource, refreshConfiguration, report } = useAssistantConfiguration();
const providersQuery = useResource("providers", listProviders);
const modelsQuery = useResource("models", listModels);
const { data: providers } = providersQuery;
const { data: models } = modelsQuery;
const isPending = computed(() => providersQuery.isPending.value || modelsQuery.isPending.value);
const isError = computed(() => providersQuery.isError.value || modelsQuery.isError.value);

const modelsByProvider = computed(() => {
  const map = new Map<string, ModelVO[]>();
  for (const model of models.value ?? []) {
    const list = map.get(model.provider_id) ?? [];
    list.push(model);
    map.set(model.provider_id, list);
  }
  return map;
});

const collapsed = ref<Record<string, boolean>>({});
const dialogOpen = ref(false);
const editing = ref<ProviderVO>();
const formRef = useTemplateRef<FormInstance>("provider-form");
const form = ref({ name: "", baseUrl: "", apiKey: "", description: "" });
const saving = ref(false);
const busyProvider = ref<string>();
const testingProvider = ref<string>();

const efforts: AssistantReasoningEffort[] = ["low", "medium", "high"];
const modelDialogOpen = ref(false);
const editingModel = ref<ModelVO>();
const modelFormRef = useTemplateRef<FormInstance>("model-form");
const savingModel = ref(false);
const busyModel = ref<string>();
const modelForm = ref({
  providerId: "",
  modelName: "",
  reasoningEfforts: [] as AssistantReasoningEffort[],
  defaultEffort: "" as AssistantReasoningEffort | "",
});

const rules = computed<FormRules>(() => ({
  name: [
    {
      required: true,
      whitespace: true,
      message: t("common.required", { name: t("assistantSettings.providerName") }),
    },
  ],
  baseUrl: [
    {
      required: true,
      whitespace: true,
      message: t("common.required", { name: settingsT("baseUrl") }),
    },
  ],
}));

const modelRules = computed<FormRules>(() => ({
  providerId: [
    {
      required: true,
      message: t("common.required", { name: t("assistantSettings.providerName") }),
    },
  ],
  modelName: [
    {
      required: true,
      whitespace: true,
      message: t("common.required", { name: t("assistantSettings.modelName") }),
    },
  ],
}));

watch(
  () => modelForm.value.reasoningEfforts,
  (supported) => {
    if (modelForm.value.defaultEffort && !supported.includes(modelForm.value.defaultEffort)) {
      modelForm.value.defaultEffort = "";
    }
  },
);

const keyWillBeCleared = computed(
  () =>
    editing.value?.api_key_masked &&
    editing.value.base_url.trim().replace(/\/+$/, "") !==
      form.value.baseUrl.trim().replace(/\/+$/, ""),
);

function formatHost(url: string) {
  try {
    return new URL(url).host || url;
  } catch {
    return url;
  }
}

function retryLoad() {
  if (providersQuery.isError.value) void providersQuery.refetch();
  if (modelsQuery.isError.value) void modelsQuery.refetch();
}

function toggleExpand(providerId: string) {
  collapsed.value[providerId] = !collapsed.value[providerId];
}

function openProvider(provider?: ProviderVO) {
  editing.value = provider;
  form.value = {
    name: provider?.name ?? "",
    baseUrl: provider?.base_url ?? "",
    apiKey: "",
    description: provider?.description ?? "",
  };
  dialogOpen.value = true;
}

async function saveProvider() {
  if (saving.value || !formRef.value) return;
  const valid = await formRef.value.validate().catch(() => false);
  if (!valid || saving.value) return;
  saving.value = true;
  try {
    const provider = editing.value;
    const { name, baseUrl, apiKey, description } = form.value;
    const fields = { name: name.trim(), base_url: baseUrl.trim(), description: description.trim() };
    if (provider) {
      await updateProvider(provider.id, { ...fields, ...(apiKey ? { api_key: apiKey } : {}) });
    } else {
      await createProvider({ ...fields, api_key: apiKey });
    }
    form.value.apiKey = "";
    dialogOpen.value = false;
    ElMessage.success(t("common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

async function toggleProvider(provider: ProviderVO) {
  busyProvider.value = provider.id;
  try {
    await updateProvider(provider.id, { enabled: !provider.enabled });
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    busyProvider.value = undefined;
  }
}

async function removeProvider(provider: ProviderVO) {
  busyProvider.value = provider.id;
  try {
    const confirmed = await confirm({
      title: t("assistantSettings.deleteProviderConfirm"),
      confirmText: t("common.delete"),
      tone: "danger",
    });
    if (!confirmed) return;
    await deleteProvider(provider.id);
    ElMessage.success(t("common.deleteSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    busyProvider.value = undefined;
  }
}

async function discoverModels(provider: ProviderVO) {
  testingProvider.value = provider.id;
  try {
    const result = await testProvider(provider.id);
    if (!result.ok) {
      ElMessage.error(t("assistantSettings.testFailed"));
      return;
    }
    collapsed.value[provider.id] = false;
    ElMessage.success(t("assistantSettings.testSuccess", { count: result.models.length }));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("assistantSettings.testFailed"));
  } finally {
    testingProvider.value = undefined;
  }
}

function openAddModel(provider: ProviderVO) {
  editingModel.value = undefined;
  modelForm.value = {
    providerId: provider.id,
    modelName: "",
    reasoningEfforts: [],
    defaultEffort: "",
  };
  modelDialogOpen.value = true;
}

function openEditModel(model: ModelVO) {
  editingModel.value = model;
  modelForm.value = {
    providerId: model.provider_id,
    modelName: model.model_name,
    reasoningEfforts: [...model.reasoning_efforts],
    defaultEffort: model.default_reasoning_effort ?? "",
  };
  modelDialogOpen.value = true;
}

async function saveModel() {
  if (savingModel.value || !modelFormRef.value) return;
  const valid = await modelFormRef.value.validate().catch(() => false);
  if (!valid || savingModel.value) return;
  savingModel.value = true;
  try {
    const { providerId, modelName, defaultEffort, reasoningEfforts } = modelForm.value;
    if (editingModel.value) {
      await updateAssistantModel(editingModel.value.id, {
        reasoning_efforts: efforts.filter((effort) => reasoningEfforts.includes(effort)),
        default_reasoning_effort: defaultEffort || null,
      });
    } else {
      await createModel(providerId, modelName.trim());
      collapsed.value[providerId] = false;
    }
    modelDialogOpen.value = false;
    ElMessage.success(t("common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    savingModel.value = false;
  }
}

async function changeModel(model: ModelVO, action: "toggle" | "allowChat" | "default" | "delete") {
  busyModel.value = model.id;
  try {
    if (action === "toggle" || action === "allowChat") {
      await updateAssistantModel(model.id, { enabled: action === "allowChat" || !model.enabled });
    } else if (action === "default") {
      await setDefaultModel(model.id);
    } else {
      const confirmed = await confirm({
        title: settingsT("deleteModelConfirm", { name: model.model_name }),
        confirmText: t("common.delete"),
        tone: "danger",
      });
      if (!confirmed) return;
      await deleteModel(model.id);
    }
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    busyModel.value = undefined;
  }
}
</script>

<template>
  <PageSection :description="settingsT('sharedModelsHint')">
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        :disabled="isPending || isError || !!(busyProvider || testingProvider)"
        @click="openProvider()"
      >
        {{ t("assistantSettings.addProvider") }}
      </el-button>
    </template>
    <div class="flex min-w-0 flex-col gap-3">
      <el-skeleton v-if="isPending" :rows="3" animated />
      <Empty v-else-if="isError" class="min-h-[200px]">
        <EmptyHeader>
          <EmptyTitle>{{ t("common.loadFailed") }}</EmptyTitle>
        </EmptyHeader>
        <EmptyContent>
          <el-button @click="retryLoad()">{{ t("common.refresh") }}</el-button>
        </EmptyContent>
      </Empty>
      <Empty v-else-if="!providers?.length" class="min-h-[200px]">
        <EmptyHeader>
          <EmptyDescription>{{ t("assistantSettings.emptyProviders") }}</EmptyDescription>
        </EmptyHeader>
      </Empty>

      <WorkSurface
        v-for="provider in providers"
        v-else
        :key="provider.id"
        as="div"
        class="provider-surface"
      >
        <div class="flex min-w-0 flex-wrap items-start justify-between gap-3">
          <div class="flex min-w-0 flex-1 items-start gap-3">
            <!-- Pointer shortcut for the chevron toggle at the end of the row, which is the
                 keyboard and screen reader control. -->
            <span
              aria-hidden="true"
              class="mt-0.5 flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-control border border-[var(--stroke-default)] bg-[var(--surface-subtle)] text-[var(--brand-link)]"
              @click="toggleExpand(provider.id)"
            >
              <Box :size="16" :stroke-width="1.75" aria-hidden="true" />
            </span>

            <div class="min-w-0 flex-1">
              <div class="flex min-w-0 flex-wrap items-center gap-2">
                <h3 class="console-card-title truncate" :title="provider.name">
                  {{ provider.name }}
                </h3>
                <StatusBadge :tone="provider.enabled ? 'success' : 'neutral'">
                  {{
                    provider.enabled
                      ? t("assistantSettings.enabled")
                      : t("assistantSettings.disabled")
                  }}
                </StatusBadge>
              </div>
              <div
                class="mt-1 flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5 text-body text-[var(--ink-secondary)]"
              >
                <span
                  class="min-w-0 break-all font-mono text-[var(--ink-secondary)]"
                  :title="provider.base_url"
                >
                  {{ formatHost(provider.base_url) }}
                </span>
                <span aria-hidden="true">·</span>
                <span>
                  {{
                    settingsT("modelCount", {
                      count: (modelsByProvider.get(provider.id) ?? []).length,
                    })
                  }}
                </span>
                <span aria-hidden="true">·</span>
                <span>
                  {{ provider.api_key_masked ? settingsT("apiKeySaved") : settingsT("noApiKey") }}
                </span>
              </div>
              <p
                v-if="provider.description"
                class="console-card-description mt-1"
                :title="provider.description"
              >
                {{ provider.description }}
              </p>
            </div>
          </div>

          <div class="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-2">
            <el-button
              size="small"
              type="primary"
              plain
              :loading="testingProvider === provider.id"
              :disabled="!!(busyProvider || testingProvider)"
              @click="discoverModels(provider)"
            >
              {{ settingsT("discoverModels") }}
            </el-button>
            <el-button
              size="small"
              :icon="Plus"
              :disabled="!!(busyProvider || testingProvider)"
              @click="openAddModel(provider)"
            >
              {{ t("assistantSettings.addModel") }}
            </el-button>
            <el-button
              link
              type="primary"
              class="!ml-0"
              :disabled="!!(busyProvider || testingProvider)"
              @click="openProvider(provider)"
            >
              {{ t("common.edit") }}
            </el-button>
            <el-button
              link
              type="primary"
              class="!ml-0"
              :disabled="!!(busyProvider || testingProvider)"
              @click="toggleProvider(provider)"
            >
              {{
                provider.enabled ? t("assistantSettings.disable") : t("assistantSettings.enable")
              }}
            </el-button>
            <el-button
              link
              type="danger"
              class="!ml-0"
              :disabled="!!(busyProvider || testingProvider)"
              @click="removeProvider(provider)"
            >
              {{ t("common.delete") }}
            </el-button>
            <el-button
              link
              class="!ml-0"
              :aria-label="
                collapsed[provider.id] ? settingsT('expandModels') : settingsT('collapseModels')
              "
              :aria-expanded="!collapsed[provider.id]"
              @click="toggleExpand(provider.id)"
            >
              <ChevronRight
                v-if="collapsed[provider.id]"
                :size="16"
                :stroke-width="1.75"
                aria-hidden="true"
              />
              <ChevronDown v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
            </el-button>
          </div>
        </div>

        <ProviderModelList
          v-if="!collapsed[provider.id]"
          :models="modelsByProvider.get(provider.id) ?? []"
          :busy-model="busyModel"
          :disabled="!!(busyProvider || testingProvider)"
          :provider-enabled="provider.enabled"
          @edit="openEditModel"
          @toggle="changeModel($event, 'toggle')"
          @allow-chat="changeModel($event, 'allowChat')"
          @set-default="changeModel($event, 'default')"
          @delete="changeModel($event, 'delete')"
        />
      </WorkSurface>
    </div>

    <el-dialog
      v-model="dialogOpen"
      :title="editing ? t('assistantSettings.editProvider') : t('assistantSettings.addProvider')"
      width="480px"
      :close-on-click-modal="false"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      destroy-on-close
      @closed="form.apiKey = ''"
    >
      <el-form
        id="assistant-provider-form"
        ref="provider-form"
        :model="form"
        :rules="rules"
        label-position="top"
        :disabled="saving"
        @submit.prevent="saveProvider"
      >
        <el-form-item :label="t('assistantSettings.providerName')" prop="name">
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item :label="settingsT('baseUrl')" prop="baseUrl">
          <el-input
            v-model="form.baseUrl"
            inputmode="url"
            placeholder="https://api.example.com/v1"
            autocomplete="off"
            :spellcheck="false"
          />
        </el-form-item>
        <el-form-item :label="settingsT('apiKey')" prop="apiKey">
          <el-input v-model="form.apiKey" type="password" autocomplete="new-password" />
          <p class="m-0 mt-1 text-body leading-normal text-[var(--ep-text-color-secondary)]">
            {{
              keyWillBeCleared
                ? settingsT("apiKeyUrlChanged")
                : editing?.api_key_masked
                  ? t("assistantSettings.apiKeyKeep")
                  : settingsT("apiKeyOptional")
            }}
          </p>
        </el-form-item>
        <el-form-item :label="t('assistantSettings.providerDesc')" prop="description">
          <el-input v-model="form.description" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogOpen = false">
          {{ t("common.cancel") }}
        </el-button>
        <el-button
          type="primary"
          native-type="submit"
          form="assistant-provider-form"
          :loading="saving"
        >
          {{ t("common.save") }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="modelDialogOpen"
      :title="editingModel ? settingsT('configureReasoning') : t('assistantSettings.addModel')"
      width="460px"
      :close-on-click-modal="false"
      :close-on-press-escape="!savingModel"
      :show-close="!savingModel"
      destroy-on-close
    >
      <el-form
        id="assistant-model-form"
        ref="model-form"
        :model="modelForm"
        :rules="modelRules"
        label-position="top"
        :disabled="savingModel"
        @submit.prevent="saveModel"
      >
        <template v-if="!editingModel">
          <el-form-item :label="t('assistantSettings.modelName')" prop="modelName">
            <el-input v-model="modelForm.modelName" placeholder="deepseek-v4-1-flash-1017" />
          </el-form-item>
        </template>
        <template v-else>
          <p class="m-0 mb-4 font-mono text-body text-[var(--ep-text-color-secondary)]">
            {{ editingModel.model_name }}
          </p>
          <el-form-item :label="settingsT('reasoningEfforts')">
            <el-checkbox-group v-model="modelForm.reasoningEfforts">
              <el-checkbox v-for="effort in efforts" :key="effort" :value="effort">
                {{ settingsT(effort) }}
              </el-checkbox>
            </el-checkbox-group>
          </el-form-item>
          <el-form-item :label="settingsT('defaultEffort')">
            <el-select v-model="modelForm.defaultEffort" class="w-full">
              <el-option value="" :label="settingsT('noDefaultEffort')" />
              <el-option
                v-for="effort in modelForm.reasoningEfforts"
                :key="effort"
                :value="effort"
                :label="settingsT(effort)"
              />
            </el-select>
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button :disabled="savingModel" @click="modelDialogOpen = false">
          {{ t("common.cancel") }}
        </el-button>
        <el-button
          type="primary"
          native-type="submit"
          form="assistant-model-form"
          :loading="savingModel"
        >
          {{ t("common.save") }}
        </el-button>
      </template>
    </el-dialog>
  </PageSection>
</template>

<style scoped>
.provider-surface {
  transition:
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.provider-surface:hover {
  border-color: var(--selection-border);
  box-shadow: var(--shadow-card-hover);
}
</style>
