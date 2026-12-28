<route lang="yaml">
meta:
  activeMenu: /mcp-services
  admin: true
</route>

<script setup lang="ts">
import { Input } from "~/components/ui/input";
import { Checkbox } from "~/components/ui/checkbox";
import { Textarea } from "~/components/ui/textarea";
import { Button } from "~/components/ui/button";
import { LoaderCircle, Plus } from "@lucide/vue";
import { computed, nextTick, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useQueryClient } from "@tanstack/vue-query";
import { useRoute, useRouter } from "vue-router";
import { toast } from "vue-sonner";
import { type FormInstance, type FormRules } from "element-plus";
import type { McpPromptVO, PromptParameter } from "~/api/mcp-prompt";
import { createPrompt, listPrompts, updatePrompt } from "~/api/mcp-prompt";
import { getMcpService } from "~/api/mcp-service";
import { mcpPromptKeys } from "~/api/query-keys";
import { extractTemplateVariables } from "~/api/template-preview";
import { notifyError } from "~/api/http";
import { useDirtySnapshot } from "~/composables/useWorkspaceRoute";

import { mcpDirectoryLocation } from "~/utils/mcp-directory";

const { t } = useI18n();
const route = useRoute("/mcp-services/[id].prompts.[promptId]");
const router = useRouter();
const queryClient = useQueryClient();
const serviceId = computed(() => route.params.id);
const promptId = computed(() => route.params.promptId);
const isEdit = computed(() => promptId.value !== "new");
const servicePath = computed(() => `/mcp-services/${encodeURIComponent(serviceId.value)}`);
const backTo = computed(() => ({ path: `${servicePath.value}/prompts`, query: route.query }));

const loading = ref(true);
const loadFailed = ref(false);
const saving = ref(false);
const scanning = ref(false);
const previewVisible = ref(false);
const serviceName = ref("");
const savedPrompt = ref<McpPromptVO | null>(null);
const formRef = ref<FormInstance>();

const rules: FormRules = {
  name: [{ required: true, message: () => t("mcpService.prompt.nameRequired"), trigger: "blur" }],
  content: [
    { required: true, message: () => t("mcpService.prompt.contentRequired"), trigger: "blur" },
  ],
};

const emptyForm = () => ({
  name: "",
  description: "",
  content: "",
  parameters: [] as PromptParameter[],
});
const form = ref(emptyForm());
const { dirty, markClean } = useDirtySnapshot(() => form.value);

const paramColumns = computed(() => [
  { key: "name", label: t("common.name"), width: "minmax(0, 2fr)" },
  { key: "required", label: t("mcpService.tool.paramRequired"), width: "56px", center: true },
  { key: "description", label: t("common.description"), width: "minmax(0, 3fr)" },
]);

const title = computed(() =>
  isEdit.value
    ? savedPrompt.value?.name || t("mcpService.prompt.editPrompt")
    : t("mcpService.prompt.addPrompt"),
);
const breadcrumbs = computed(() => [
  { label: t("mcpService.title"), to: mcpDirectoryLocation(route.query) },
  {
    label: serviceName.value || serviceId.value,
    to: { path: servicePath.value, query: route.query },
  },
  { label: t("mcpService.tab.prompts"), to: backTo.value },
  { label: title.value },
]);

function fill(prompt: McpPromptVO | null) {
  form.value = prompt
    ? {
        name: prompt.name,
        description: prompt.description || "",
        content: prompt.content || "",
        parameters: (prompt.parameters || []).map((parameter) => ({ ...parameter })),
      }
    : emptyForm();
}

async function load() {
  loading.value = true;
  loadFailed.value = false;
  try {
    const [service, prompts] = await Promise.all([
      getMcpService(serviceId.value),
      isEdit.value ? listPrompts(serviceId.value) : Promise.resolve([]),
    ]);
    const current = prompts.find((prompt) => prompt.id === promptId.value) || null;
    if (isEdit.value && !current) throw new Error("not-found");
    serviceName.value = service.name;
    savedPrompt.value = current;
    fill(current);
    markClean();
  } catch {
    loadFailed.value = true;
  } finally {
    loading.value = false;
  }
}

watch([serviceId, promptId], load, { immediate: true });

async function scanParams() {
  if (!form.value.content) {
    toast.warning(t("mcpService.prompt.contentRequired"));
    return;
  }
  scanning.value = true;
  try {
    const { variables } = await extractTemplateVariables({ template: form.value.content });
    const known = new Set(form.value.parameters.map((parameter) => parameter.name));
    const added = variables.filter((name) => !known.has(name));
    form.value.parameters.push(
      ...added.map((name) => ({ name, description: "", required: false })),
    );
    if (added.length) {
      toast.success(t("mcpService.tool.scanParamsSuccess", { count: added.length }));
    } else {
      toast.info(t("mcpService.tool.scanParamsNoNew"));
    }
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    scanning.value = false;
  }
}

const parameterTable = useTemplateRef<{ focusLastRow(): void }>("parameterTable");
async function addParam() {
  form.value.parameters.push({ name: "", description: "", required: false });
  await nextTick();
  parameterTable.value?.focusLastRow();
}

function removeParam(index: number) {
  form.value.parameters.splice(index, 1);
}

async function save() {
  if (!(await formRef.value?.validate().catch(() => false))) return;
  if (!form.value.content.trim()) {
    toast.warning(t("mcpService.prompt.contentRequired"));
    return;
  }
  saving.value = true;
  try {
    const body = {
      name: form.value.name.trim(),
      description: form.value.description || undefined,
      content: form.value.content,
      parameters: form.value.parameters,
    };
    if (savedPrompt.value) {
      await updatePrompt(serviceId.value, savedPrompt.value.id, {
        ...body,
        enabled: savedPrompt.value.enabled,
      });
    } else {
      await createPrompt(serviceId.value, body);
    }
    markClean();
    toast.success(t("common.saveSuccess"));
    void queryClient.invalidateQueries({ queryKey: mcpPromptKeys.list(serviceId.value) });
    await nextTick();
    // A created prompt replaces the blank /new entry so Back does not reopen an empty form.
    await (savedPrompt.value ? router.push(backTo.value) : router.replace(backTo.value));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <EditorPageShell
    :breadcrumbs="breadcrumbs"
    :title="title"
    :back="backTo"
    :creating="!isEdit"
    :dirty="dirty"
    :saving="saving"
    :loading="loading"
    :load-failed="loadFailed"
    :save-disabled="!form.name.trim()"
    @save="save"
    @retry="load"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
      <PageSection :level="3" :title="t('mcpService.prompt.basicInfo')">
        <el-form-item prop="name" :label="t('mcpService.prompt.promptName')">
          <Input v-model="form.name" maxlength="128" />
        </el-form-item>
        <el-form-item :label="t('common.description')">
          <Textarea
            v-model="form.description"
            rows="2"
            class="field-sizing-content max-h-[calc(6lh+1.25rem)]"
            :placeholder="t('mcpService.prompt.descPlaceholder')"
          />
        </el-form-item>
      </PageSection>

      <PageSection :level="3">
        <el-form-item prop="content">
          <PromptTemplateEditor
            v-model="form.content"
            :label="t('mcpService.prompt.content')"
            required
          />
        </el-form-item>
      </PageSection>

      <PageSection :level="3" :title="t('mcpService.prompt.parameters')">
        <template #actions>
          <Button type="button" variant="outline" size="sm" :disabled="scanning" @click="scanParams"
            ><LoaderCircle
              v-if="scanning"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("mcpService.tool.scanParams") }}
          </Button>
          <Button type="button" variant="outline" size="sm" @click="addParam"
            ><Plus aria-hidden="true" />
            {{ t("mcpService.tool.addParam") }}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="!form.content.trim()"
            @click="previewVisible = true"
          >
            {{ t("mcpService.prompt.previewRender") }}
          </Button>
        </template>
        <EditableRowsTable
          ref="parameterTable"
          :rows="form.parameters"
          :columns="paramColumns"
          :empty-text="t('mcpService.prompt.noParams')"
          @remove="removeParam"
        >
          <template #name="{ row }">
            <Input v-model="row.name" placeholder="name" :aria-label="t('common.name')" />
          </template>
          <template #required="{ row }">
            <Checkbox v-model="row.required" :aria-label="t('mcpService.tool.paramRequired')" />
          </template>
          <template #description="{ row }">
            <Input
              v-model="row.description"
              :placeholder="t('mcpService.tool.paramDesc')"
              :aria-label="t('common.description')"
            />
          </template>
        </EditableRowsTable>
      </PageSection>
    </el-form>

    <TemplatePreviewDialog
      v-model="previewVisible"
      :template="form.content"
      mode="TEXT"
      :parameters="form.parameters"
    />
  </EditorPageShell>
</template>
