<route lang="yaml">
meta:
  activeMenu: /mcp-services
  admin: true
</route>

<script setup lang="ts">
import SegmentedTabs from "~/components/common/SegmentedTabs.vue";
import { Input } from "~/components/ui/input";
import { Checkbox } from "~/components/ui/checkbox";
import {
  Select,
  SelectTrigger,
  SelectValue,
  SelectItem,
  SelectContent,
} from "~/components/ui/select";
import { NumberField } from "~/components/ui/number-field";
import { Textarea } from "~/components/ui/textarea";
import { Button } from "~/components/ui/button";
import { LoaderCircle, Plus, WandSparkles } from "@lucide/vue";
import { computed, nextTick, ref, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute, useRouter } from "vue-router";
import { toast } from "vue-sonner";
import { type FormInstance, type FormRules } from "element-plus";
import type { McpToolVO, ParamSqlConfig, ToolParameter } from "~/api/mcp-tool";
import { createCustomTool, detectToolAnnotations, listTools, updateTool } from "~/api/mcp-tool";
import { getDataScope, getMcpService } from "~/api/mcp-service";
import { extractTemplateVariables } from "~/api/template-preview";
import { notifyError } from "~/api/http";
import { useDirtySnapshot } from "~/composables/useWorkspaceRoute";

type TriState = "unset" | "true" | "false";

import { mcpDirectoryLocation } from "~/utils/mcp-directory";

const { t } = useI18n();
const route = useRoute("/mcp-services/[id].tools.[toolId]");
const router = useRouter();
const serviceId = computed(() => route.params.id);
const toolId = computed(() => route.params.toolId);
const isEdit = computed(() => toolId.value !== "new");
const servicePath = computed(() => `/mcp-services/${encodeURIComponent(serviceId.value)}`);
const backTo = computed(() => ({
  path: `${servicePath.value}/tools`,
  query: { ...route.query, kind: "custom" },
}));

const loading = ref(true);
const loadFailed = ref(false);
const saving = ref(false);
const scanning = ref(false);
const detecting = ref(false);
const previewVisible = ref(false);
const serviceName = ref("");
const savedTool = ref<McpToolVO | null>(null);
const dataSources = ref<{ id: string; name: string }[]>([]);
const formRef = ref<FormInstance>();

const paramTypes: ToolParameter["type"][] = ["String", "Number", "Boolean", "DateTime", "Array"];
const rules: FormRules = {
  name: [{ required: true, message: () => t("mcpService.tool.nameRequired"), trigger: "blur" }],
  description: [
    { required: true, message: () => t("mcpService.tool.descRequired"), trigger: "blur" },
  ],
  dataSourceId: [
    { required: true, message: () => t("mcpService.tool.dataSourceRequired"), trigger: "blur" },
  ],
  sqlTemplate: [
    { required: true, message: () => t("mcpService.tool.sqlRequired"), trigger: "blur" },
  ],
};

const toTriState = (value: boolean | null | undefined): TriState =>
  value === true ? "true" : value === false ? "false" : "unset";
const fromTriState = (value: TriState): boolean | null =>
  value === "true" ? true : value === "false" ? false : null;

const emptyForm = () => ({
  name: "",
  title: "",
  description: "",
  dataSourceId: "",
  sqlTemplate: "",
  parameters: [] as ToolParameter[],
  maxRows: 1000,
  timeout: 30,
  readOnly: "unset" as TriState,
  idempotent: "unset" as TriState,
  destructive: "unset" as TriState,
});
const form = ref(emptyForm());
const { dirty, markClean } = useDirtySnapshot(() => form.value);

const triStateOptions = computed(() => [
  { label: t("mcpService.tool.annotationUnset"), value: "unset" },
  { label: t("mcpService.tool.annotationYes"), value: "true" },
  { label: t("mcpService.tool.annotationNo"), value: "false" },
]);
const annotations = computed(() => [
  { key: "readOnly" as const, label: t("mcpService.tool.readOnlyLabel") },
  { key: "idempotent" as const, label: t("mcpService.tool.idempotentLabel") },
  { key: "destructive" as const, label: t("mcpService.tool.destructiveLabel") },
]);
const paramColumns = computed(() => [
  { key: "name", label: t("common.name"), width: "minmax(0, 2fr)" },
  { key: "type", label: t("common.type"), width: "136px" },
  { key: "required", label: t("mcpService.tool.paramRequired"), width: "56px", center: true },
  { key: "description", label: t("common.description"), width: "minmax(0, 3fr)" },
]);

const title = computed(() =>
  isEdit.value
    ? savedTool.value?.title || savedTool.value?.name || t("mcpService.tool.editCustom")
    : t("mcpService.tool.addCustom"),
);
const breadcrumbs = computed(() => [
  { label: t("mcpService.title"), to: mcpDirectoryLocation(route.query) },
  {
    label: serviceName.value || serviceId.value,
    to: { path: servicePath.value, query: route.query },
  },
  { label: t("mcpService.tab.tools"), to: backTo.value },
  { label: title.value },
]);

function fill(tool: McpToolVO | null) {
  if (!tool) {
    form.value = emptyForm();
    return;
  }
  const config = (tool.config || {}) as Partial<ParamSqlConfig>;
  form.value = {
    name: tool.name,
    title: tool.title || "",
    description: tool.description || "",
    dataSourceId: config.data_source_id || "",
    sqlTemplate: config.sql_template || "",
    parameters: (config.parameters || []).map((parameter) => ({ ...parameter })),
    maxRows: config.max_rows ?? 1000,
    timeout: config.timeout ?? 30,
    readOnly: toTriState(config.read_only),
    idempotent: toTriState(config.idempotent),
    destructive: toTriState(config.destructive),
  };
}

async function load() {
  loading.value = true;
  loadFailed.value = false;
  try {
    const [service, scope, tools] = await Promise.all([
      getMcpService(serviceId.value),
      // The data source list only fills the picker; the tool stays editable without it.
      getDataScope(serviceId.value).catch(() => null),
      isEdit.value ? listTools(serviceId.value) : Promise.resolve(null),
    ]);
    const current = tools?.custom.find((tool) => tool.id === toolId.value) || null;
    if (isEdit.value && !current) throw new Error("not-found");
    serviceName.value = service.name;
    dataSources.value = (scope?.resolved_data_sources || []).map((source) => ({
      id: source.id,
      name: source.name,
    }));
    savedTool.value = current;
    fill(current);
    markClean();
  } catch {
    loadFailed.value = true;
  } finally {
    loading.value = false;
  }
}

watch([serviceId, toolId], load, { immediate: true });

async function scanParams() {
  if (!form.value.sqlTemplate) {
    toast.warning(t("mcpService.tool.sqlRequired"));
    return;
  }
  scanning.value = true;
  try {
    const { variables } = await extractTemplateVariables({ template: form.value.sqlTemplate });
    const known = new Set(form.value.parameters.map((parameter) => parameter.name));
    const added = variables.filter((name) => !known.has(name));
    form.value.parameters.push(
      ...added.map((name) => ({ name, type: "String" as const, required: false, description: "" })),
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
  form.value.parameters.push({ name: "", type: "String", required: false, description: "" });
  await nextTick();
  parameterTable.value?.focusLastRow();
}

function removeParam(index: number) {
  form.value.parameters.splice(index, 1);
}

async function detectAnnotations() {
  if (!form.value.sqlTemplate.trim()) {
    toast.warning(t("mcpService.tool.detectEmptySql"));
    return;
  }
  detecting.value = true;
  try {
    const resp = await detectToolAnnotations(serviceId.value, {
      template: form.value.sqlTemplate,
      parameters: form.value.parameters.map((parameter) => ({
        name: parameter.name,
        type: parameter.type,
      })),
    });
    form.value.readOnly = toTriState(resp.read_only);
    form.value.idempotent = toTriState(resp.idempotent);
    form.value.destructive = toTriState(resp.destructive);
    toast.success(t("mcpService.tool.detectSuccess", { op: resp.detected_operation || "SQL" }));
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    detecting.value = false;
  }
}

async function save() {
  if (!(await formRef.value?.validate().catch(() => false))) return;
  if (!form.value.sqlTemplate.trim()) {
    toast.warning(t("mcpService.tool.sqlRequired"));
    return;
  }
  saving.value = true;
  try {
    const config: ParamSqlConfig = {
      data_source_id: form.value.dataSourceId,
      sql_template: form.value.sqlTemplate,
      parameters: form.value.parameters.map((parameter) => ({ ...parameter })),
      timeout: form.value.timeout,
      max_rows: form.value.maxRows,
      read_only: fromTriState(form.value.readOnly),
      idempotent: fromTriState(form.value.idempotent),
      destructive: fromTriState(form.value.destructive),
    };
    const body = {
      name: form.value.name.trim(),
      title: form.value.title || undefined,
      description: form.value.description.trim() || undefined,
      config: JSON.stringify(config),
    };
    if (savedTool.value) {
      await updateTool(serviceId.value, savedTool.value.id, {
        ...body,
        tool_type: savedTool.value.tool_type,
        enabled: savedTool.value.enabled,
      });
      // Stay on the page so the test panel runs against what was just saved.
      savedTool.value = {
        ...savedTool.value,
        name: body.name,
        title: body.title,
        description: body.description || "",
        config: { ...config },
      };
      markClean();
    } else {
      const created = await createCustomTool(serviceId.value, {
        ...body,
        tool_type: "PARAMETERIZED_SQL",
      });
      markClean();
      await nextTick();
      await router.replace({
        path: `${servicePath.value}/tools/${encodeURIComponent(created.id)}`,
        query: route.query,
      });
    }
    toast.success(t("common.saveSuccess"));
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
    @save="save"
    @retry="load"
  >
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
      <PageSection :level="3" :title="t('mcpService.tool.basicInfo')">
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item prop="name" :label="t('mcpService.tool.toolName')">
            <Input v-model="form.name" maxlength="128" placeholder="only_letters_and_123" />
          </el-form-item>
          <el-form-item :label="t('mcpService.tool.toolTitle')">
            <Input
              v-model="form.title"
              maxlength="255"
              :placeholder="t('mcpService.tool.titlePlaceholder')"
            />
          </el-form-item>
          <el-form-item prop="description" :label="t('common.description')" class="col-span-full">
            <Textarea
              v-model="form.description"
              rows="2"
              class="field-sizing-content max-h-[calc(8lh+1.25rem)]"
              :placeholder="t('mcpService.tool.descPlaceholder')"
            />
          </el-form-item>
        </div>
      </PageSection>

      <PageSection :level="3" :title="t('mcpService.tool.execConfig')">
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item prop="dataSourceId" :label="t('mcpService.tool.dataSourceBinding')">
            <Select v-model="form.dataSourceId"
              ><SelectTrigger class="w-full"
                ><SelectValue :placeholder="t('mcpService.tool.selectDataSource')" /></SelectTrigger
              ><SelectContent
                ><SelectItem v-for="source in dataSources" :key="source.id" :value="source.id">{{
                  source.name
                }}</SelectItem></SelectContent
              ></Select
            >
          </el-form-item>
          <div class="grid grid-cols-2 gap-x-4">
            <el-form-item :label="t('mcpService.tool.maxRows')">
              <NumberField v-model="form.maxRows" :min="1" :max="100000" class="w-full" />
            </el-form-item>
            <el-form-item :label="`${t('mcpService.tool.timeout')} (s)`">
              <NumberField v-model="form.timeout" :min="1" :max="300" class="w-full" />
            </el-form-item>
          </div>
        </div>
        <el-form-item prop="sqlTemplate">
          <SqlTemplateEditor
            v-model="form.sqlTemplate"
            :label="t('mcpService.tool.sqlTemplate')"
            required
          />
        </el-form-item>
      </PageSection>

      <PageSection :level="3" :title="t('mcpService.tool.parameters')">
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
            :disabled="!form.parameters.length"
            @click="previewVisible = true"
          >
            {{ t("mcpService.tool.previewRender") }}
          </Button>
        </template>
        <EditableRowsTable
          ref="parameterTable"
          :rows="form.parameters"
          :columns="paramColumns"
          :empty-text="t('mcpService.tool.noParams')"
          @remove="removeParam"
        >
          <template #name="{ row }">
            <Input v-model="row.name" placeholder="name" :aria-label="t('common.name')" />
          </template>
          <template #type="{ row }">
            <Select v-model="row.type"
              ><SelectTrigger :aria-label="t('common.type')"><SelectValue /></SelectTrigger
              ><SelectContent
                ><SelectItem v-for="type in paramTypes" :key="type" :value="type">{{
                  type
                }}</SelectItem></SelectContent
              ></Select
            >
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

      <PageSection :level="3" :title="t('mcpService.tool.annotationsSection')">
        <template #actions>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="detecting"
            @click="detectAnnotations"
            ><LoaderCircle
              v-if="detecting"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            /><WandSparkles v-else aria-hidden="true" />
            {{ t("mcpService.tool.detectAnnotations") }}
          </Button>
        </template>
        <div class="grid grid-cols-1 gap-x-4 md:grid-cols-2">
          <el-form-item v-for="item in annotations" :key="item.key" :label="item.label">
            <SegmentedTabs
              v-model="form[item.key]"
              :aria-label="item.label"
              :tabs="triStateOptions.map(({ value, label }) => ({ key: value, label }))"
            />
          </el-form-item>
        </div>
      </PageSection>
    </el-form>

    <TemplatePreviewDialog
      v-model="previewVisible"
      :template="form.sqlTemplate"
      mode="SQL"
      :parameters="form.parameters"
    />

    <template #aside>
      <PageSection :level="3" :title="t('common.test')">
        <p v-if="!savedTool" class="aside-note">{{ t("mcpService.toolTest.saveFirst") }}</p>
        <template v-else>
          <p class="aside-note">
            {{
              dirty ? t("mcpService.toolTest.unsavedNotice") : t("mcpService.toolTest.draftNotice")
            }}
          </p>
          <ToolTestPanel stacked :service-id="serviceId" :tool="savedTool" />
        </template>
      </PageSection>
    </template>
  </EditorPageShell>
</template>

<style scoped>
.aside-note {
  margin: 0 0 16px;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}
</style>
