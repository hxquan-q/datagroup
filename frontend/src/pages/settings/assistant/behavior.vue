<script setup lang="ts">
import {
  ElMessage,
  ElMessageBox,
  type FormInstance,
  type FormRules,
  type InputNumberInstance,
} from "element-plus";
import { computed, ref, shallowRef, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { onBeforeRouteLeave } from "vue-router";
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
const scopeModel = ref<AssistantBehaviorScope>("chat");
const switchingScope = ref(false);
const chatQuery = useResource("settings-chat", () => getAssistantSettings("chat"));
const platformQuery = useResource("settings-platform", () => getAssistantSettings("platform"));

const currentQuery = computed(() => (activeScope.value === "platform" ? platformQuery : chatQuery));
const settings = computed(() => currentQuery.value.data.value);
const isPending = computed(() => currentQuery.value.isPending.value);
const isError = computed(() => currentQuery.value.isError.value);

const formRef = useTemplateRef<FormInstance>("behavior-form");
const timeoutInput = useTemplateRef<InputNumberInstance>("timeout-input");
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

async function switchScope(next: string | number | boolean | undefined) {
  if (
    (next !== "chat" && next !== "platform") ||
    next === activeScope.value ||
    saving.value ||
    switchingScope.value
  ) {
    scopeModel.value = activeScope.value;
    return;
  }
  switchingScope.value = true;
  try {
    if (dirty.value) {
      try {
        await ElMessageBox.confirm(t("common.discardChanges"), t("common.unsavedChanges"), {
          type: "warning",
          confirmButtonText: t("common.discard"),
          cancelButtonText: t("common.cancel"),
        });
      } catch {
        return;
      }
    }

    activeScope.value = next;
    const record = next === "platform" ? platformQuery.data.value : chatQuery.data.value;
    if (record) setForm(record);
    else {
      saved.value = undefined;
      form.value = undefined;
    }
  } finally {
    // Let the real Element Plus radio model restore the checked state after cancel.
    scopeModel.value = activeScope.value;
    switchingScope.value = false;
  }
}

onBeforeRouteLeave((to) => {
  if (!dirty.value || to.path === "/login") return true;
  return ElMessageBox.confirm(t("common.discardChanges"), t("common.unsavedChanges"), {
    type: "warning",
    confirmButtonText: t("common.discard"),
    cancelButtonText: t("common.cancel"),
  }).then(
    () => true,
    () => false,
  );
});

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

async function saveBehavior() {
  if (!dirty.value || saving.value || !form.value) return;
  if (!(await formRef.value?.validate().catch(() => false))) {
    timeoutInput.value?.focus();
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
    ElMessage.success(t("common.saveSuccess"));
    await refreshConfiguration();
  } catch (error) {
    report(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <div class="flex min-w-0 flex-col gap-4">
    <el-skeleton v-if="isPending" :rows="5" animated />
    <Empty v-else-if="isError" class="min-h-[200px]">
      <EmptyHeader>
        <EmptyTitle>{{ t("common.loadFailed") }}</EmptyTitle>
      </EmptyHeader>
      <EmptyContent>
        <el-button @click="currentQuery.refetch()">{{ t("common.refresh") }}</el-button>
      </EmptyContent>
    </Empty>

    <PageSection
      v-else-if="form"
      :title="activeScope === 'platform' ? settingsT('scopePlatform') : settingsT('scopeChat')"
      :description="
        activeScope === 'platform' ? settingsT('scopePlatformHint') : settingsT('scopeChatHint')
      "
    >
      <template #actions>
        <el-radio-group
          v-model="scopeModel"
          size="small"
          :disabled="saving"
          :aria-label="t('assistantSettings.tab_behavior')"
          @change="switchScope"
        >
          <el-radio-button value="chat">{{ settingsT("scopeChat") }}</el-radio-button>
          <el-radio-button value="platform">{{ settingsT("scopePlatform") }}</el-radio-button>
        </el-radio-group>
      </template>

      <el-form
        ref="behavior-form"
        :model="form"
        :rules="rules"
        class="w-full max-w-[760px]"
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
            <el-input
              v-model="form.systemPrompt"
              type="textarea"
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
            <el-input-number
              ref="timeout-input"
              v-model="form.timeout"
              v-bind="timeout"
              class="!w-full !max-w-48"
              controls-position="right"
            />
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
          <el-button type="primary" native-type="submit" :disabled="!dirty" :loading="saving">{{
            t("common.save")
          }}</el-button>
        </FormActionBar>
      </el-form>
    </PageSection>
  </div>
</template>

<style scoped>
.behavior-option {
  display: grid;
  min-inline-size: 0;
  justify-items: start;
  gap: 4px;
}

.behavior-hint {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.4;
}
</style>
