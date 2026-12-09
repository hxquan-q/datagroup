<script setup lang="ts">
import { computed, ref, useTemplateRef, watch } from "vue";
import { ElMessage, type FormInstance, type FormRules } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { updateMcpService, type McpServiceVO } from "~/api/mcp-service";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ serviceId: string; service: McpServiceVO | null }>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const formRef = useTemplateRef<FormInstance>("basic-form");
const form = ref({ name: "", description: "" });
const saving = ref(false);

const rules = computed<FormRules>(() => ({
  name: [
    {
      required: true,
      whitespace: true,
      message: t("common.required", { name: t("common.name") }),
    },
  ],
}));

const differs = (service: McpServiceVO) =>
  form.value.name !== service.name || form.value.description.trim() !== (service.description || "");
const isDirty = computed(() => !!props.service && differs(props.service));
useLeaveGuard(isDirty);

// A reload after save takes the saved values; other reloads keep unsaved edits.
watch(
  () => props.service,
  (service, previous) => {
    if (service && (!previous || !differs(previous))) {
      form.value = { name: service.name, description: service.description || "" };
    }
  },
  { immediate: true },
);

async function save() {
  if (!(await formRef.value?.validate().catch(() => false))) return;
  saving.value = true;
  try {
    await updateMcpService(props.serviceId, {
      name: form.value.name.trim(),
      // An empty string clears the description; undefined would leave the old one in place.
      description: form.value.description.trim(),
    });
    form.value = { name: form.value.name.trim(), description: form.value.description.trim() };
    ElMessage.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <WorkSurface>
    <PageSection :title="t('mcpService.nameAndDescription')">
      <el-form
        ref="basic-form"
        :model="form"
        :rules="rules"
        label-position="top"
        class="basic-form flex flex-col gap-4"
        @submit.prevent
      >
        <el-form-item :label="t('common.name')" prop="name" for="mcp-service-name" class="!mb-0">
          <el-input
            id="mcp-service-name"
            v-model="form.name"
            :placeholder="t('common.placeholder.name')"
            maxlength="64"
            show-word-limit
          />
        </el-form-item>
        <el-form-item
          :label="t('common.description')"
          prop="description"
          for="mcp-service-description"
          class="!mb-0"
        >
          <el-input
            id="mcp-service-description"
            v-model="form.description"
            type="textarea"
            :rows="5"
            maxlength="500"
            show-word-limit
            :placeholder="t('common.placeholder.description')"
          />
        </el-form-item>
        <FormActionBar class="!mt-0" :dirty="isDirty" :updated-at="service?.updated_at ?? null">
          <el-button type="primary" round :loading="saving" :disabled="!isDirty" @click="save">
            {{ t("common.save") }}
          </el-button>
        </FormActionBar>
      </el-form>
    </PageSection>
  </WorkSurface>
</template>

<style scoped>
/* The form keeps the reading width of the other settings forms inside the full-width panel. */
.basic-form {
  max-width: 760px;
}
</style>
