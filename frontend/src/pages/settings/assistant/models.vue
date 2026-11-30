<script setup lang="ts">
import { Plus } from "@lucide/vue";
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from "element-plus";
import { computed, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import {
  createModel,
  deleteModel,
  getAssistantSettings,
  listModels,
  listProviders,
  setDefaultModel,
  updateAssistantModel,
  type AssistantReasoningEffort,
  type ModelVO,
} from "~/api/assistantChat";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListCellText from "~/components/common/ListCellText.vue";
import ListRowActions from "~/components/common/ListRowActions.vue";
import { useAssistantSettingsMessages } from "~/components/settings/assistant/assistantSettingsMessages";
import { useAssistantConfiguration } from "~/components/settings/assistant/useAssistantConfiguration";
import { useTableDensity } from "~/composables/responsiveTable";

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();
const { compactActions } = useTableDensity();
const { useResource, refreshConfiguration, report } = useAssistantConfiguration();
const modelsQuery = useResource("models", listModels);
const providersQuery = useResource("providers", listProviders);
const { data: effectiveSettings } = useResource("settings", getAssistantSettings);
const { data: models } = modelsQuery;
const { data: providers } = providersQuery;
const pending = computed(() => modelsQuery.isPending.value || providersQuery.isPending.value);
const failed = computed(() => modelsQuery.isError.value || providersQuery.isError.value);
const providersById = computed(() => new Map(providers.value?.map((p) => [p.id, p])));

const efforts: AssistantReasoningEffort[] = ["low", "medium", "high"];
const dialogOpen = ref(false);
const editing = ref<ModelVO>();
const formRef = useTemplateRef<FormInstance>("model-form");
const saving = ref(false);
const busyModel = ref<string>();
const form = ref({
  providerId: "",
  modelName: "",
  reasoningEfforts: [] as AssistantReasoningEffort[],
  defaultEffort: "" as AssistantReasoningEffort | "",
});

const rules = computed<FormRules>(() => ({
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
  () => form.value.reasoningEfforts,
  (supported) => {
    if (form.value.defaultEffort && !supported.includes(form.value.defaultEffort)) {
      form.value.defaultEffort = "";
    }
  },
);

function retryList() {
  if (modelsQuery.isError.value) void modelsQuery.refetch();
  if (providersQuery.isError.value) void providersQuery.refetch();
}

function openModel(model?: ModelVO) {
  editing.value = model;
  form.value = {
    providerId: providers.value?.[0]?.id ?? "",
    modelName: "",
    reasoningEfforts: model ? [...model.reasoning_efforts] : [],
    defaultEffort: model?.default_reasoning_effort ?? "",
  };
  dialogOpen.value = true;
}

async function saveModel() {
  if (saving.value || !(await formRef.value?.validate().catch(() => false))) return;
  saving.value = true;
  const { providerId, modelName, defaultEffort, reasoningEfforts } = form.value;
  try {
    if (editing.value) {
      await updateAssistantModel(editing.value.id, {
        reasoning_efforts: efforts.filter((effort) => reasoningEfforts.includes(effort)),
        default_reasoning_effort: defaultEffort || null,
      });
    } else {
      await createModel(providerId, modelName.trim());
    }
    dialogOpen.value = false;
    ElMessage.success(t("common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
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
      await ElMessageBox.confirm(
        t("common.confirmDelete", { name: model.model_name }),
        t("common.warning"),
        {
          type: "warning",
        },
      );
      await deleteModel(model.id);
    }
    ElMessage.success(t(action === "delete" ? "common.deleteSuccess" : "common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    busyModel.value = undefined;
  }
}

function rowActions(model: ModelVO) {
  const disabled = !!busyModel.value;
  return [
    { label: settingsT("configureReasoning"), run: () => openModel(model), inline: true, disabled },
    ...(model.enabled && !model.chat_capable
      ? [{ label: settingsT("allowChat"), run: () => changeModel(model, "allowChat"), disabled }]
      : []),
    ...(!model.is_default
      ? [
          {
            label: t("assistantSettings.makeDefault"),
            run: () => changeModel(model, "default"),
            disabled:
              disabled || !model.enabled || !providersById.value.get(model.provider_id)?.enabled,
          },
        ]
      : []),
    {
      label: t(model.enabled ? "assistantSettings.disable" : "assistantSettings.enable"),
      run: () => changeModel(model, "toggle"),
      disabled,
    },
    { label: t("common.delete"), run: () => changeModel(model, "delete"), disabled, danger: true },
  ];
}
</script>

<template>
  <div class="flex min-w-0 flex-col gap-4">
    <div
      v-if="effectiveSettings"
      class="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-xl border border-[var(--ep-border-color-lighter)] bg-[var(--ep-bg-color)] px-4 py-3 text-[13px]"
    >
      <span class="font-medium">{{ t("assistantSettings.effective") }}</span>
      <span
        v-if="effectiveSettings.configured"
        class="min-w-0 break-all font-mono text-[var(--ep-color-primary)]"
        >{{ effectiveSettings.effective_model }}</span
      >
      <el-tag v-else type="warning" size="small" effect="plain">{{
        t("assistantSettings.notConfigured")
      }}</el-tag>
      <span v-if="effectiveSettings.configured" class="text-[var(--ep-text-color-secondary)]">
        {{
          effectiveSettings.effective_source === "database"
            ? t("assistantSettings.sourceDb")
            : t("assistantSettings.sourceEnv")
        }}
      </span>
    </div>

    <DataTableShell compact :loading="pending">
      <template #toolbar>
        <div class="flex flex-wrap items-center justify-between gap-3">
          <h2 class="m-0 text-lg font-bold">{{ t("assistantSettings.models") }}</h2>
          <el-button
            type="primary"
            :icon="Plus"
            :disabled="pending || failed || !providers?.length || !!busyModel"
            @click="openModel()"
          >
            {{ t("assistantSettings.addModel") }}
          </el-button>
        </div>
      </template>
      <el-empty v-if="failed" :description="t('common.loadFailed')">
        <el-button @click="retryList">{{ t("common.refresh") }}</el-button>
      </el-empty>
      <el-table
        v-else
        :data="models ?? []"
        row-key="id"
        class="console-responsive-table console-list-table w-full"
      >
        <el-table-column :label="t('assistantSettings.modelName')" min-width="160">
          <template #default="{ row }">
            <ListCellText :value="row.model_name" mono />
          </template>
        </el-table-column>
        <el-table-column :label="settingsT('provider')" min-width="104">
          <template #default="{ row }">
            <ListCellText :value="providersById.get(row.provider_id)?.name ?? '—'" />
          </template>
        </el-table-column>
        <el-table-column :label="settingsT('enabledStatus')" min-width="122">
          <template #default="{ row }">
            <div class="flex flex-wrap gap-1">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain">
                {{ row.enabled ? t("assistantSettings.enabled") : t("assistantSettings.disabled") }}
              </el-tag>
              <el-tag v-if="row.is_default" size="small" effect="light">{{
                settingsT("platformDefault")
              }}</el-tag>
              <el-tag
                v-if="row.enabled && !row.chat_capable"
                size="small"
                type="info"
                effect="plain"
              >
                {{ settingsT("notAvailableInChat") }}
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <!-- @vue-generic {ModelVO} -->
        <el-table-column :label="settingsT('reasoningEfforts')" min-width="145">
          <template #default="{ row }">
            <div v-if="row.reasoning_efforts.length" class="flex flex-wrap gap-1">
              <el-tag
                v-for="effort in row.reasoning_efforts"
                :key="effort"
                size="small"
                type="info"
                effect="plain"
              >
                {{ settingsT(effort) }}
              </el-tag>
            </div>
            <span v-else class="text-[var(--ep-text-color-secondary)]">{{
              settingsT("noEfforts")
            }}</span>
          </template>
        </el-table-column>
        <!-- @vue-generic {ModelVO} -->
        <el-table-column :label="settingsT('defaultEffort')" min-width="120">
          <template #default="{ row }">
            {{
              row.default_reasoning_effort
                ? settingsT(row.default_reasoning_effort)
                : settingsT("noDefaultEffort")
            }}
          </template>
        </el-table-column>
        <!-- @vue-generic {ModelVO} -->
        <el-table-column
          class-name="console-action-column"
          :label="t('common.actions')"
          :width="compactActions ? 76 : 152"
          align="right"
        >
          <template #default="{ row }">
            <ListRowActions :actions="rowActions(row)" />
          </template>
        </el-table-column>
        <template #empty>
          <el-empty v-if="!pending" :description="t('assistantSettings.noModels')">
            <RouterLink
              v-if="!providers?.length"
              to="/settings/assistant/providers"
              class="text-[var(--ep-color-primary)] hover:underline"
            >
              {{ t("assistantSettings.tab_providers") }}
            </RouterLink>
          </el-empty>
        </template>
      </el-table>
    </DataTableShell>

    <el-dialog
      v-model="dialogOpen"
      :title="editing ? settingsT('configureReasoning') : t('assistantSettings.addModel')"
      width="480px"
      :close-on-click-modal="false"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      destroy-on-close
    >
      <el-form
        ref="model-form"
        :model="form"
        :rules="editing ? undefined : rules"
        label-position="top"
        :disabled="saving"
        @submit.prevent="saveModel"
      >
        <template v-if="editing">
          <p
            class="mt-0 mb-4 break-all font-mono text-[13px] text-[var(--ep-text-color-secondary)]"
          >
            {{ editing.model_name }}
          </p>
          <el-form-item :label="settingsT('reasoningEfforts')">
            <el-checkbox-group
              v-model="form.reasoningEfforts"
              class="flex flex-wrap gap-x-4 gap-y-1"
            >
              <el-checkbox v-for="effort in efforts" :key="effort" :value="effort" class="!mr-0">{{
                settingsT(effort)
              }}</el-checkbox>
            </el-checkbox-group>
          </el-form-item>
          <el-form-item :label="settingsT('defaultEffort')">
            <el-select
              v-model="form.defaultEffort"
              :empty-values="[null, undefined]"
              class="w-full"
            >
              <el-option :label="settingsT('noDefaultEffort')" value="" />
              <el-option
                v-for="effort in efforts.filter((value) => form.reasoningEfforts.includes(value))"
                :key="effort"
                :label="settingsT(effort)"
                :value="effort"
              />
            </el-select>
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item :label="t('assistantSettings.providerName')" prop="providerId">
            <el-select v-model="form.providerId" class="w-full">
              <el-option
                v-for="provider in providers"
                :key="provider.id"
                :label="provider.name"
                :value="provider.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('assistantSettings.modelName')" prop="modelName">
            <el-input v-model="form.modelName" />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogOpen = false">{{
          t("common.cancel")
        }}</el-button>
        <el-button type="primary" :loading="saving" @click="saveModel">{{
          t("common.save")
        }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>
