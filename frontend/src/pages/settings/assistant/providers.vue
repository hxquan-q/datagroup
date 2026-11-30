<script setup lang="ts">
import { Plus } from "@lucide/vue";
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from "element-plus";
import { computed, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import {
  createProvider,
  deleteProvider,
  listProviders,
  testProvider,
  updateProvider,
  type ProviderVO,
} from "~/api/assistantChat";
import { useAssistantSettingsMessages } from "~/components/settings/assistant/assistantSettingsMessages";
import { useAssistantConfiguration } from "~/components/settings/assistant/useAssistantConfiguration";

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();
const { useResource, refreshConfiguration, report } = useAssistantConfiguration();
const { data: providers, isPending, isError, refetch } = useResource("providers", listProviders);

const dialogOpen = ref(false);
const editing = ref<ProviderVO>();
const formRef = useTemplateRef<FormInstance>("provider-form");
const form = ref({ name: "", baseUrl: "", apiKey: "", description: "" });
const saving = ref(false);
const busyProvider = ref<string>();
const testingProvider = ref<string>();
const discovered = ref<Record<string, string[]>>({});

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

const keyWillBeCleared = computed(
  () =>
    editing.value?.api_key_masked &&
    editing.value.base_url.trim().replace(/\/+$/, "") !==
      form.value.baseUrl.trim().replace(/\/+$/, ""),
);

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
  if (saving.value || !(await formRef.value?.validate().catch(() => false))) return;
  saving.value = true;
  const provider = editing.value;
  const { name, baseUrl, apiKey, description } = form.value;
  const fields = { name: name.trim(), base_url: baseUrl.trim(), description: description.trim() };

  try {
    if (provider) {
      await updateProvider(provider.id, { ...fields, ...(apiKey ? { api_key: apiKey } : {}) });
      delete discovered.value[provider.id];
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
    await ElMessageBox.confirm(t("assistantSettings.deleteProviderConfirm"), t("common.warning"), {
      type: "warning",
    });
    await deleteProvider(provider.id);
    delete discovered.value[provider.id];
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
  delete discovered.value[provider.id];
  try {
    const result = await testProvider(provider.id);
    if (!result.ok) {
      ElMessage.error(t("assistantSettings.testFailed"));
      return;
    }
    discovered.value[provider.id] = result.models;
    ElMessage.success(t("assistantSettings.testSuccess", { count: result.models.length }));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("assistantSettings.testFailed"));
  } finally {
    testingProvider.value = undefined;
  }
}
</script>

<template>
  <div class="flex min-w-0 flex-col gap-4">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <h2 class="m-0 text-lg font-bold">{{ t("assistantSettings.tab_providers") }}</h2>
      <el-button
        type="primary"
        :icon="Plus"
        :disabled="isPending || isError || !!(busyProvider || testingProvider)"
        @click="openProvider()"
      >
        {{ t("assistantSettings.addProvider") }}
      </el-button>
    </div>

    <el-skeleton v-if="isPending" :rows="3" animated />
    <el-empty v-else-if="isError" :description="t('common.loadFailed')">
      <el-button @click="refetch()">{{ t("common.refresh") }}</el-button>
    </el-empty>
    <el-empty v-else-if="!providers?.length" :description="t('assistantSettings.emptyProviders')" />
    <article v-for="provider in providers" v-else :key="provider.id" class="console-card">
      <div class="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-2">
        <h3 class="console-card-title truncate" :title="provider.name">{{ provider.name }}</h3>
        <el-tag :type="provider.enabled ? 'success' : 'info'" size="small" effect="plain">
          {{ provider.enabled ? t("assistantSettings.enabled") : t("assistantSettings.disabled") }}
        </el-tag>
      </div>
      <p v-if="provider.description" class="console-card-description" :title="provider.description">
        {{ provider.description }}
      </p>
      <div
        class="flex min-w-0 flex-wrap gap-x-4 gap-y-1 text-[13px] text-[var(--ep-text-color-secondary)]"
      >
        <span class="min-w-0 break-all font-mono">{{ provider.base_url }}</span>
        <span>{{
          provider.api_key_masked ? settingsT("apiKeySaved") : settingsT("noApiKey")
        }}</span>
      </div>

      <div class="flex min-w-0 flex-wrap items-center gap-x-4 gap-y-2">
        <el-button
          type="primary"
          plain
          :loading="testingProvider === provider.id"
          :disabled="!!(busyProvider || testingProvider)"
          @click="discoverModels(provider)"
        >
          {{ settingsT("discoverModels") }}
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
          {{ provider.enabled ? t("assistantSettings.disable") : t("assistantSettings.enable") }}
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
      </div>

      <div
        v-if="discovered[provider.id]"
        class="border-t border-[var(--ep-border-color-lighter)] pt-3 text-[13px]"
        role="status"
      >
        <details v-if="discovered[provider.id].length">
          <summary class="cursor-pointer font-medium">
            {{ settingsT("discoveredModels", { count: discovered[provider.id].length }) }}
          </summary>
          <ul class="my-2 max-h-44 overflow-auto pl-5 font-mono">
            <li v-for="model in discovered[provider.id]" :key="model" class="break-all">
              {{ model }}
            </li>
          </ul>
        </details>
        <p v-else class="m-0 text-[var(--ep-text-color-secondary)]">
          {{ t("assistantSettings.noModels") }}
        </p>
        <RouterLink
          to="/settings/assistant/models"
          class="mt-2 inline-block text-[var(--ep-color-primary)] hover:underline"
        >
          {{ settingsT("viewModels") }}
        </RouterLink>
      </div>
    </article>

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
          <el-input v-model="form.baseUrl" placeholder="https://api.example.com/v1" />
        </el-form-item>
        <el-form-item :label="settingsT('apiKey')" prop="apiKey">
          <el-input v-model="form.apiKey" type="password" autocomplete="new-password" />
          <p class="m-0 mt-1 text-[13px] leading-normal text-[var(--ep-text-color-secondary)]">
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
        <el-button :disabled="saving" @click="dialogOpen = false">{{
          t("common.cancel")
        }}</el-button>
        <el-button type="primary" :loading="saving" @click="saveProvider">{{
          t("common.save")
        }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
