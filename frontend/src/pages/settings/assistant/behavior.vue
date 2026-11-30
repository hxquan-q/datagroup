<script setup lang="ts">
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from "element-plus";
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

interface BehaviorForm {
  systemPrompt: string;
  maxRounds: number | undefined;
  timeout: number | undefined;
  commands: boolean;
  mcp: boolean;
}

const { t } = useI18n({ useScope: "global" });
const settingsT = useAssistantSettingsMessages();
const { useResource, refreshConfiguration, report } = useAssistantConfiguration();

const activeScope = ref<AssistantBehaviorScope>("chat");
const chatQuery = useResource("settings-chat", () => getAssistantSettings("chat"));
const platformQuery = useResource("settings-platform", () => getAssistantSettings("platform"));

const currentQuery = computed(() => (activeScope.value === "platform" ? platformQuery : chatQuery));
const settings = computed(() => currentQuery.value.data.value);
const isPending = computed(() => currentQuery.value.isPending.value);
const isError = computed(() => currentQuery.value.isError.value);

const formRef = useTemplateRef<FormInstance>("behavior-form");
const saved = shallowRef<BehaviorForm>();
const form = ref<BehaviorForm>();
const saving = ref(false);
const maxRounds = { min: 1, max: 20 };
const timeout = { min: 10, max: 600 };
const rules = computed<FormRules<BehaviorForm>>(() => ({
  maxRounds: [
    { required: true, type: "integer", ...maxRounds, message: settingsT("range", maxRounds) },
  ],
  timeout: [{ required: true, type: "integer", ...timeout, message: settingsT("range", timeout) }],
}));

const dirty = computed(() => {
  const current = form.value;
  const baseline = saved.value;
  return Boolean(
    current &&
    baseline &&
    (current.systemPrompt !== baseline.systemPrompt ||
      current.maxRounds !== baseline.maxRounds ||
      current.timeout !== baseline.timeout ||
      current.commands !== baseline.commands ||
      current.mcp !== baseline.mcp),
  );
});

async function switchScope(next: AssistantBehaviorScope) {
  if (next === activeScope.value || saving.value) return;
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
  const defaultRounds = activeScope.value === "platform" ? 8 : 6;
  const next = {
    systemPrompt: record.system_prompt ?? "",
    maxRounds: record.max_rounds ?? defaultRounds,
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
  if (!(await formRef.value?.validate().catch(() => false))) return;
  const current = { ...form.value };
  const scope = activeScope.value;
  saving.value = true;
  try {
    await updateAssistantSettings(
      {
        system_prompt: current.systemPrompt || null,
        max_rounds: current.maxRounds!,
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
    <div
      class="inline-flex w-fit flex-wrap gap-1 rounded-[10px] border border-[var(--xiaoai-surface-border)] bg-[var(--ep-bg-color)] p-1"
      role="tablist"
      :aria-label="t('assistantSettings.tab_behavior')"
    >
      <button
        type="button"
        role="tab"
        :aria-selected="activeScope === 'chat'"
        class="cursor-pointer rounded-lg border-0 px-3.5 py-1.5 text-[13px] font-medium transition-colors"
        :class="
          activeScope === 'chat'
            ? 'bg-[var(--ep-color-primary-light-9)] text-[var(--ep-color-primary)] font-semibold'
            : 'bg-transparent text-[var(--ep-text-color-secondary)] hover:text-[var(--ep-text-color-primary)]'
        "
        @click="switchScope('chat')"
      >
        {{ settingsT("scopeChat") }}
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeScope === 'platform'"
        class="cursor-pointer rounded-lg border-0 px-3.5 py-1.5 text-[13px] font-medium transition-colors"
        :class="
          activeScope === 'platform'
            ? 'bg-[var(--ep-color-primary-light-9)] text-[var(--ep-color-primary)] font-semibold'
            : 'bg-transparent text-[var(--ep-text-color-secondary)] hover:text-[var(--ep-text-color-primary)]'
        "
        @click="switchScope('platform')"
      >
        {{ settingsT("scopePlatform") }}
      </button>
    </div>

    <el-skeleton v-if="isPending" :rows="5" animated />
    <el-empty v-else-if="isError" :description="t('common.loadFailed')">
      <el-button @click="currentQuery.refetch()">{{ t("common.refresh") }}</el-button>
    </el-empty>

    <section
      v-else-if="form"
      class="console-card w-full max-w-2xl"
      aria-labelledby="assistant-behavior-title"
    >
      <div>
        <h2 id="assistant-behavior-title" class="m-0 text-lg font-bold">
          {{ activeScope === "platform" ? settingsT("scopePlatform") : settingsT("scopeChat") }}
        </h2>
        <p class="m-0 mt-1 text-[13px] text-[var(--ep-text-color-secondary)]">
          {{
            activeScope === "platform" ? settingsT("scopePlatformHint") : settingsT("scopeChatHint")
          }}
        </p>
      </div>

      <el-form
        ref="behavior-form"
        :model="form"
        :rules="rules"
        class="flex flex-col gap-4"
        label-position="top"
        :disabled="saving"
        @submit.prevent="saveBehavior"
      >
        <el-form-item
          class="!mb-0"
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
        <div class="grid gap-4 sm:grid-cols-2">
          <el-form-item class="!mb-0" :label="t('assistantSettings.maxRounds')" prop="maxRounds">
            <el-input-number
              v-model="form.maxRounds"
              v-bind="maxRounds"
              class="!w-full"
              controls-position="right"
            />
          </el-form-item>
          <el-form-item class="!mb-0" :label="t('assistantSettings.timeout')" prop="timeout">
            <el-input-number
              v-model="form.timeout"
              v-bind="timeout"
              class="!w-full"
              controls-position="right"
            />
          </el-form-item>
        </div>

        <div
          class="divide-y divide-[var(--ep-border-color-lighter)] border-y border-[var(--ep-border-color-lighter)]"
        >
          <div class="flex min-w-0 items-center justify-between gap-4 py-3">
            <div>
              <label for="assistant-commands-enabled" class="block text-sm font-medium">{{
                settingsT("commands")
              }}</label>
              <p
                id="assistant-commands-help"
                class="m-0 mt-0.5 text-[13px] leading-snug text-[var(--ep-text-color-secondary)]"
              >
                {{ settingsT("commandsHelp") }}
              </p>
            </div>
            <el-switch
              id="assistant-commands-enabled"
              v-model="form.commands"
              aria-describedby="assistant-commands-help"
              class="shrink-0"
            />
          </div>
          <div class="flex min-w-0 items-center justify-between gap-4 py-3">
            <div>
              <label for="assistant-mcp-enabled" class="block text-sm font-medium">{{
                settingsT("governedMcp")
              }}</label>
              <p
                id="assistant-mcp-help"
                class="m-0 mt-0.5 text-[13px] leading-snug text-[var(--ep-text-color-secondary)]"
              >
                {{ settingsT("governedMcpHelp") }}
              </p>
            </div>
            <el-switch
              id="assistant-mcp-enabled"
              v-model="form.mcp"
              aria-describedby="assistant-mcp-help"
              class="shrink-0"
            />
          </div>
        </div>

        <div class="flex flex-wrap items-center gap-3">
          <el-button type="primary" native-type="submit" :disabled="!dirty" :loading="saving">{{
            t("common.save")
          }}</el-button>
          <span v-if="dirty" class="text-[13px] font-medium text-[var(--ep-color-warning)]">{{
            t("common.unsavedChanges")
          }}</span>
        </div>
      </el-form>
    </section>
  </div>
</template>
