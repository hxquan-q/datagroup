<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { Box, ChevronDown, ChevronRight, Plus, LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Input } from "~/components/ui/input";
import { Label } from "~/components/ui/label";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { toast } from "vue-sonner";
import { useForm, useField } from "vee-validate";
import { toTypedSchema } from "~/lib/form-schema";
import { z } from "zod";
import { Skeleton } from "~/components/ui/skeleton";
import { Checkbox } from "~/components/ui/checkbox";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { computed, ref, watch } from "vue";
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
const required = (name: string) => z.string().trim().min(1, t("common.required", { name }));
const {
  values: form,
  resetForm,
  handleSubmit,
  isSubmitting: saving,
} = useForm({
  initialValues: { name: "", baseUrl: "", apiKey: "", description: "" },
  validationSchema: computed(() =>
    toTypedSchema(
      z.object({
        name: required(t("assistantSettings.providerName")),
        baseUrl: required(settingsT("baseUrl")),
        apiKey: z.string(),
        description: z.string().trim(),
      }),
    ),
  ),
});
watch(dialogOpen, (open) => {
  if (!open) resetForm();
});
const busyProvider = ref<string>();
const testingProvider = ref<string>();

const efforts: AssistantReasoningEffort[] = ["low", "medium", "high"];
const modelDialogOpen = ref(false);
const editingModel = ref<ModelVO>();
const {
  value: modelName,
  errorMessage: modelError,
  resetField: resetModel,
  validate: validateModel,
} = useField<string>(
  "modelName",
  computed(() => toTypedSchema(required(t("assistantSettings.modelName")))),
  { standalone: true, initialValue: "" },
);
const savingModel = ref(false);
const busyModel = ref<string>();
const modelForm = ref({
  providerId: "",

  reasoningEfforts: [] as AssistantReasoningEffort[],
  defaultEffort: "" as AssistantReasoningEffort | "",
});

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
    editing.value.base_url.trim().replace(/\/+$/, "") !== form.baseUrl.trim().replace(/\/+$/, ""),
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
  resetForm({
    values: {
      name: provider?.name ?? "",
      baseUrl: provider?.base_url ?? "",
      apiKey: "",
      description: provider?.description ?? "",
    },
  });
  dialogOpen.value = true;
}

const saveProvider = handleSubmit(async ({ name, baseUrl, apiKey, description }) => {
  try {
    const provider = editing.value;
    const fields = { name, base_url: baseUrl, description };
    if (provider) {
      await updateProvider(provider.id, { ...fields, ...(apiKey ? { api_key: apiKey } : {}) });
    } else {
      await createProvider({ ...fields, api_key: apiKey });
    }
    dialogOpen.value = false;
    toast.success(t("common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  }
});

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
    toast.success(t("common.deleteSuccess"));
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
      toast.error(t("assistantSettings.testFailed"));
      return;
    }
    collapsed.value[provider.id] = false;
    toast.success(t("assistantSettings.testSuccess", { count: result.models.length }));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("assistantSettings.testFailed"));
  } finally {
    testingProvider.value = undefined;
  }
}

function openAddModel(provider: ProviderVO) {
  editingModel.value = undefined;
  resetModel();
  modelForm.value = {
    providerId: provider.id,

    reasoningEfforts: [],
    defaultEffort: "",
  };
  modelDialogOpen.value = true;
}

function openEditModel(model: ModelVO) {
  editingModel.value = model;
  resetModel();
  modelForm.value = {
    providerId: model.provider_id,

    reasoningEfforts: [...model.reasoning_efforts],
    defaultEffort: model.default_reasoning_effort ?? "",
  };
  modelDialogOpen.value = true;
}

async function saveModel() {
  if (savingModel.value || !modelForm.value.providerId) return;
  if (!editingModel.value && !(await validateModel()).valid) return;
  if (savingModel.value) return;
  savingModel.value = true;
  try {
    const { providerId, defaultEffort, reasoningEfforts } = modelForm.value;
    if (editingModel.value) {
      await updateAssistantModel(editingModel.value.id, {
        reasoning_efforts: efforts.filter((effort) => reasoningEfforts.includes(effort)),
        default_reasoning_effort: defaultEffort || null,
      });
    } else {
      await createModel(providerId, modelName.value.trim());
      collapsed.value[providerId] = false;
    }
    modelDialogOpen.value = false;
    toast.success(t("common.saveSuccess"));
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
      <Button
        type="button"
        :disabled="isPending || isError || !!(busyProvider || testingProvider)"
        @click="openProvider()"
        ><Plus aria-hidden="true" />
        {{ t("assistantSettings.addProvider") }}
      </Button>
    </template>
    <div class="flex min-w-0 flex-col gap-3">
      <Skeleton v-if="isPending" class="h-36 w-full" />
      <Empty v-else-if="isError" class="min-h-[200px]">
        <EmptyHeader>
          <EmptyTitle>{{ t("common.loadFailed") }}</EmptyTitle>
        </EmptyHeader>
        <EmptyContent>
          <Button type="button" variant="outline" @click="retryLoad()">{{
            t("common.refresh")
          }}</Button>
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
            <Button
              type="button"
              variant="outline"
              size="sm"
              :disabled="!!(busyProvider || testingProvider)"
              @click="discoverModels(provider)"
              ><LoaderCircle
                v-if="testingProvider === provider.id"
                class="animate-spin"
                aria-hidden="true"
              />
              {{ settingsT("discoverModels") }}
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              :disabled="!!(busyProvider || testingProvider)"
              @click="openAddModel(provider)"
              ><Plus aria-hidden="true" />
              {{ t("assistantSettings.addModel") }}
            </Button>
            <Button
              type="button"
              variant="link"
              :disabled="!!(busyProvider || testingProvider)"
              @click="openProvider(provider)"
            >
              {{ t("common.edit") }}
            </Button>
            <Button
              type="button"
              variant="link"
              :disabled="!!(busyProvider || testingProvider)"
              @click="toggleProvider(provider)"
            >
              {{
                provider.enabled ? t("assistantSettings.disable") : t("assistantSettings.enable")
              }}
            </Button>
            <Button
              type="button"
              variant="link-destructive"
              :disabled="!!(busyProvider || testingProvider)"
              @click="removeProvider(provider)"
            >
              {{ t("common.delete") }}
            </Button>
            <Button
              type="button"
              variant="ghost"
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
            </Button>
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

    <Dialog :open="dialogOpen" @update:open="!saving && (dialogOpen = $event)">
      <DialogContent
        class="max-h-[92dvh] overflow-y-auto"
        :aria-describedby="undefined"
        @interact-outside.prevent
      >
        <DialogHeader
          ><DialogTitle>{{
            editing ? t("assistantSettings.editProvider") : t("assistantSettings.addProvider")
          }}</DialogTitle></DialogHeader
        >
        <form class="grid gap-4" @submit.prevent="!saving && saveProvider($event)">
          <FormField v-slot="{ componentField }" name="name">
            <FormItem>
              <FormLabel>{{ t("assistantSettings.providerName") }}</FormLabel>
              <FormControl><Input v-bind="componentField" :readonly="saving" /></FormControl>

              <FormMessage />
            </FormItem>
          </FormField>
          <FormField v-slot="{ componentField }" name="baseUrl">
            <FormItem>
              <FormLabel>{{ settingsT("baseUrl") }}</FormLabel>
              <FormControl
                ><Input
                  v-bind="componentField"
                  inputmode="url"
                  placeholder="https://api.example.com/v1"
                  autocomplete="off"
                  :spellcheck="false"
                  :readonly="saving"
              /></FormControl>

              <FormMessage />
            </FormItem>
          </FormField>
          <FormField v-slot="{ componentField }" name="apiKey">
            <FormItem>
              <FormLabel>{{ settingsT("apiKey") }}</FormLabel>
              <FormControl
                ><Input
                  v-bind="componentField"
                  type="password"
                  autocomplete="new-password"
                  aria-describedby="provider-key-hint"
                  :readonly="saving"
              /></FormControl>
              <p id="provider-key-hint" class="text-xs text-muted-foreground">
                {{
                  keyWillBeCleared
                    ? settingsT("apiKeyUrlChanged")
                    : editing?.api_key_masked
                      ? t("assistantSettings.apiKeyKeep")
                      : settingsT("apiKeyOptional")
                }}
              </p>
              <FormMessage />
            </FormItem>
          </FormField>
          <FormField v-slot="{ componentField }" name="description">
            <FormItem>
              <FormLabel>{{ t("assistantSettings.providerDesc") }}</FormLabel>
              <FormControl><Input v-bind="componentField" :readonly="saving" /></FormControl>

              <FormMessage />
            </FormItem>
          </FormField>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              :disabled="saving"
              @click="dialogOpen = false"
              >{{ t("common.cancel") }}</Button
            >
            <Button type="submit" :disabled="saving"
              ><LoaderCircle v-if="saving" class="animate-spin" aria-hidden="true" />{{
                t("common.save")
              }}</Button
            >
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog :open="modelDialogOpen" @update:open="!savingModel && (modelDialogOpen = $event)">
      <DialogContent :aria-describedby="undefined" @interact-outside.prevent>
        <DialogHeader
          ><DialogTitle>{{
            editingModel ? settingsT("configureReasoning") : t("assistantSettings.addModel")
          }}</DialogTitle></DialogHeader
        >
        <form class="grid gap-4" @submit.prevent="saveModel">
          <div v-if="!editingModel" class="grid gap-2">
            <Label for="assistant-model-name">{{ t("assistantSettings.modelName") }}</Label>
            <Input
              id="assistant-model-name"
              v-model="modelName"
              :disabled="savingModel"
              :aria-invalid="!!modelError"
              placeholder="deepseek-v4-1-flash-1017"
            />
            <p v-if="modelError" role="alert" class="text-sm text-destructive">{{ modelError }}</p>
          </div>
          <template v-else>
            <p class="break-all font-mono text-body text-muted-foreground">
              {{ editingModel.model_name }}
            </p>
            <fieldset :disabled="savingModel">
              <legend class="mb-2 text-body font-medium">
                {{ settingsT("reasoningEfforts") }}
              </legend>
              <div class="flex flex-wrap gap-4">
                <Label v-for="effort in efforts" :key="effort" class="flex items-center gap-2">
                  <Checkbox
                    :model-value="modelForm.reasoningEfforts.includes(effort)"
                    @update:model-value="
                      modelForm.reasoningEfforts = $event
                        ? [...modelForm.reasoningEfforts, effort]
                        : modelForm.reasoningEfforts.filter((item) => item !== effort)
                    "
                  />
                  {{ settingsT(effort) }}
                </Label>
              </div>
            </fieldset>
            <div class="grid gap-2">
              <Label for="assistant-default-effort">{{ settingsT("defaultEffort") }}</Label>
              <Select
                :model-value="modelForm.defaultEffort || 'none'"
                :disabled="savingModel"
                @update:model-value="
                  modelForm.defaultEffort = efforts.find((item) => item === $event) ?? ''
                "
              >
                <SelectTrigger id="assistant-default-effort" class="w-full"
                  ><SelectValue
                /></SelectTrigger>
                <SelectContent>
                  <SelectItem value="none">{{ settingsT("noDefaultEffort") }}</SelectItem>
                  <SelectItem
                    v-for="effort in modelForm.reasoningEfforts"
                    :key="effort"
                    :value="effort"
                    >{{ settingsT(effort) }}</SelectItem
                  >
                </SelectContent>
              </Select>
            </div>
          </template>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              :disabled="savingModel"
              @click="modelDialogOpen = false"
              >{{ t("common.cancel") }}</Button
            >
            <Button type="submit" :disabled="savingModel"
              ><LoaderCircle v-if="savingModel" class="animate-spin" aria-hidden="true" />{{
                t("common.save")
              }}</Button
            >
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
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
