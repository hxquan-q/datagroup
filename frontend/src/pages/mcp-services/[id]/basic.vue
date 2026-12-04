<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { updateMcpService, type McpServiceVO } from "~/api/mcp-service";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ serviceId: string; service: McpServiceVO | null }>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const form = ref({ name: "", description: "" });
const saving = ref(false);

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
  if (!form.value.name.trim()) {
    ElMessage.warning(t("common.required", { name: t("common.name") }));
    return;
  }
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
  <section class="work-surface basic-surface">
    <PageSection :title="t('mcpService.nameAndDescription')">
      <el-form label-position="top" class="flex flex-col gap-4">
        <el-form-item :label="t('common.name')" required class="!mb-0">
          <el-input
            v-model="form.name"
            :placeholder="t('common.placeholder.name')"
            maxlength="64"
            show-word-limit
          />
        </el-form-item>
        <el-form-item :label="t('common.description')" class="!mb-0">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="5"
            maxlength="500"
            show-word-limit
            :placeholder="t('common.placeholder.description')"
          />
        </el-form-item>
      </el-form>
      <FormActionBar :dirty="isDirty" :updated-at="service?.updated_at ?? null">
        <el-button type="primary" round :loading="saving" :disabled="!isDirty" @click="save">
          {{ t("common.save") }}
        </el-button>
      </FormActionBar>
    </PageSection>
  </section>
</template>

<style scoped>
.basic-surface {
  max-width: 760px;
}
</style>
