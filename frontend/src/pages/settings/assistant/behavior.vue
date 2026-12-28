<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import {
  NumberField,
  NumberFieldContent,
  NumberFieldInput,
  NumberFieldDecrement,
  NumberFieldIncrement,
} from "~/components/ui/number-field";
import { Textarea } from "~/components/ui/textarea";
import { type FormInstance, type FormRules } from "element-plus";
import { RadioGroupRoot, RadioGroupItem } from "reka-ui";
import { Button } from "~/components/ui/button";
import { ButtonGroup } from "~/components/ui/button-group";
import { Skeleton } from "~/components/ui/skeleton";
import { LoaderCircle } from "@lucide/vue";
import { toast } from "vue-sonner";
import { computed, nextTick, ref, shallowRef, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import {
  getAssistantSettings,
  updateAssistantSettings,
  type AssistantBehaviorScope,
  type AssistantSettingsVO,
} from "~/api/assistantChat";
import { useAssistantSettingsMessages } from "~/components/settings/assistant/assistantSettingsMessages";
import { useAssistantConfiguration } from "~/components/settings/assistant/useAssistantConfiguration";
import FormFieldRows from "~/components/common/FormFieldRows.vue";
import { Switch } from "~/components/ui/switch";
import Empty from "~/components/ui/empty/Empty.vue";
import EmptyContent from "~/components/ui/empty/EmptyContent.vue";
import EmptyDescription from "~/components/ui/empty/EmptyDescription.vue";
import EmptyHeader from "~/components/ui/empty/EmptyHeader.vue";
import EmptyTitle from "~/components/ui/empty/EmptyTitle.vue";

interface BehaviorForm {
  systemPrompt: string;
  timeout: number | undefined;
  commands: boolean;
  mcp: boolean;
}

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();
const { useResource, refreshConfiguration, report } = useAssistantConfiguration();

const activeScope = ref<AssistantBehaviorScope>("chat");
const scopeSelector = useTemplateRef<HTMLElement>("scope-selector");
const scopes = ["chat", "platform"] as const;
const switchingScope = ref(false);
const chatQuery = useResource("settings-chat", () => getAssistantSettings("chat"), {
  inlineError: true,
});
const platformQuery = useResource("settings-platform", () => getAssistantSettings("platform"), {
  inlineError: true,
});

const currentQuery = computed(() => (activeScope.value === "platform" ? platformQuery : chatQuery));
const settings = computed(() => currentQuery.value.data.value);
const isPending = computed(() => currentQuery.value.isPending.value);
const isError = computed(() => currentQuery.value.isError.value);

const readError = computed(() =>
  resolveErrorMessage(normalizeError(currentQuery.value.error.value), t("common.loadFailed")),
);

const formRef = useTemplateRef<FormInstance>("behavior-form");
const timeoutInput = useTemplateRef<InstanceType<typeof NumberFieldInput>>("timeout-input");
const saved = shallowRef<BehaviorForm>();
const form = ref<BehaviorForm>();
const saving = ref(false);
const timeout = { min: 10, max: 600 };
const rules = computed<FormRules<BehaviorForm>>(() => ({
  timeout: [{ required: true, type: "integer", ...timeout, message: settingsT("range", timeout) }],
}));

const dirty = computed(() => {
  const current = form.value;
  const baseline = saved.value;
  return Boolean(
    current &&
    baseline &&
    (current.systemPrompt !== baseline.systemPrompt ||
      current.timeout !== baseline.timeout ||
      current.commands !== baseline.commands ||
      current.mcp !== baseline.mcp),
  );
});

const confirmDiscard = useLeaveGuard(dirty);

async function switchScope(next: unknown) {
  if (
    (next !== "chat" && next !== "platform") ||
    next === activeScope.value ||
    saving.value ||
    switchingScope.value
  ) {
    return;
  }
  switchingScope.value = true;
  try {
    if (!(await confirmDiscard())) return;

    activeScope.value = next;
    const record = next === "platform" ? platformQuery.data.value : chatQuery.data.value;
    if (record) setForm(record);
    else {
      saved.value = undefined;
      form.value = undefined;
    }
  } finally {
    switchingScope.value = false;
  }
}

function setForm(record: AssistantSettingsVO) {
  const next = {
    systemPrompt: record.system_prompt ?? "",
    timeout: record.timeout_seconds ?? 120,
    commands: record.commands_enabled,
    mcp: record.mcp_enabled,
  };
  saved.value = next;
  form.value = { ...next };
}

watch(
  settings,
  (record) => {
    if (record && !dirty.value) setForm(record);
  },
  { immediate: true },
);

async function discardDraft(event: MouseEvent) {
  if (settings.value) setForm(settings.value);
  formRef.value?.clearValidate();
  if (event.detail === 0) {
    await nextTick();
    scopeSelector.value?.querySelector<HTMLElement>('[aria-checked="true"]')?.focus();
  }
}

async function saveBehavior() {
  if (!dirty.value || saving.value || !form.value) return;
  if (!(await formRef.value?.validate().catch(() => false))) {
    timeoutInput.value?.$el.focus();
    return;
  }
  const current = { ...form.value };
  const scope = activeScope.value;
  saving.value = true;
  try {
    await updateAssistantSettings(
      {
        system_prompt: current.systemPrompt || null,
        timeout_seconds: current.timeout!,
        commands_enabled: current.commands,
        mcp_enabled: current.mcp,
      },
      scope,
    );
    saved.value = current;
    toast.success(t("common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <WorkSurface fill-available density="compact">
    <PageSection
      :title="activeScope === 'platform' ? settingsT('scopePlatform') : settingsT('scopeChat')"
      :description="
        activeScope === 'platform' ? settingsT('scopePlatformHint') : settingsT('scopeChatHint')
      "
    >
      <template #actions
        ><div ref="scope-selector">
          <RadioGroupRoot
            as-child
            :model-value="activeScope"
            orientation="horizontal"
            :disabled="saving"
            :aria-label="t('assistantSettings.tab_behavior')"
            @update:model-value="switchScope"
          >
            <ButtonGroup role="radiogroup">
              <RadioGroupItem v-for="scope in scopes" :key="scope" :value="scope" as-child>
                <Button
                  type="button"
                  variant="outline"
                  class="min-h-11 md:min-h-0 data-[state=checked]:bg-brand-soft data-[state=checked]:text-brand-link"
                  @keydown.enter.prevent="switchScope(scope)"
                  >{{ settingsT(scope === "chat" ? "scopeChat" : "scopePlatform") }}</Button
                >
              </RadioGroupItem>
            </ButtonGroup>
          </RadioGroupRoot>
        </div>
      </template>

      <Skeleton v-if="isPending" class="h-56 w-full" />
      <Empty v-else-if="isError && !dirty" class="min-h-[200px]">
        <EmptyHeader>
          <EmptyTitle>{{ t("common.loadFailed") }}</EmptyTitle>
          <EmptyDescription>{{ readError }}</EmptyDescription>
        </EmptyHeader>
        <EmptyContent>
          <Button variant="outline" @click="currentQuery.refetch()">{{
            t("common.refresh")
          }}</Button>
        </EmptyContent>
      </Empty>

      <div v-else-if="isError" role="status" class="mb-3 flex flex-wrap items-center gap-2 text-sm">
        {{ readError }}
        <Button
          variant="outline"
          :disabled="currentQuery.isFetching.value"
          @click="currentQuery.refetch()"
          ><LoaderCircle
            v-if="currentQuery.isFetching.value"
            class="animate-spin"
            aria-hidden="true"
          />{{ t("common.refresh") }}</Button
        >
      </div>
      <el-form
        v-if="form && (!isError || dirty)"
        ref="behavior-form"
        :model="form"
        :rules="rules"
        class="w-full"
        label-position="top"
        :disabled="saving"
        @submit.prevent="saveBehavior"
      >
        <FormFieldRows v-slot="{ formItemProps }" element-plus>
          <el-form-item
            v-bind="formItemProps"
            :label="t('assistantSettings.systemPrompt')"
            prop="systemPrompt"
          >
            <Textarea
              v-model="form.systemPrompt"
              :rows="5"
              :placeholder="t('assistantSettings.systemPromptPlaceholder')"
            />
          </el-form-item>

          <el-form-item
            v-bind="formItemProps"
            :label="t('assistantSettings.timeout')"
            prop="timeout"
            aria-live="polite"
          >
            <NumberField v-model="form.timeout" v-bind="timeout" class="!w-full !max-w-48"
              ><NumberFieldContent
                ><NumberFieldDecrement /><NumberFieldInput
                  ref="timeout-input"
                  class="px-8" /><NumberFieldIncrement /></NumberFieldContent
            ></NumberField>
          </el-form-item>

          <el-form-item
            v-if="activeScope === 'chat'"
            v-bind="formItemProps"
            :label="settingsT('commands')"
            for="assistant-commands-enabled"
          >
            <div class="behavior-option">
              <Switch
                id="assistant-commands-enabled"
                v-model="form.commands"
                :disabled="saving"
                :aria-label="settingsT('commands')"
                aria-describedby="assistant-commands-help"
              />
              <p id="assistant-commands-help" class="behavior-hint">
                {{ settingsT("commandsHelp") }}
              </p>
            </div>
          </el-form-item>

          <el-form-item
            v-bind="formItemProps"
            :label="settingsT('governedMcp')"
            for="assistant-mcp-enabled"
          >
            <div class="behavior-option">
              <Switch
                id="assistant-mcp-enabled"
                v-model="form.mcp"
                :disabled="saving"
                :aria-label="settingsT('governedMcp')"
                aria-describedby="assistant-mcp-help"
              />
              <p id="assistant-mcp-help" class="behavior-hint">
                {{ settingsT("governedMcpHelp") }}
              </p>
            </div>
          </el-form-item>
        </FormFieldRows>

        <FormActionBar :dirty="dirty">
          <Button type="submit" :disabled="!dirty || saving"
            ><LoaderCircle v-if="saving" class="animate-spin" aria-hidden="true" />{{
              t("common.save")
            }}</Button
          >
          <Button
            v-if="dirty"
            type="button"
            variant="outline"
            :disabled="saving"
            @click="discardDraft"
            >{{ t("common.discard") }}</Button
          >
        </FormActionBar>
      </el-form>
    </PageSection>
  </WorkSurface>
</template>

<style scoped>
.behavior-option {
  display: grid;
  width: 100%;
  min-inline-size: 0;
  box-sizing: border-box;
  justify-items: start;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.behavior-hint {
  margin: 0;
  max-inline-size: 100%;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.4;
}
</style>
