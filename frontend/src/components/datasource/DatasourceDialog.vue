<script setup lang="ts">
import { ref, computed, onScopeDispose, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import type { DatasourceVO, DataSourcePayload } from "~/api/datasource";
import { addDataSource, updateDataSource, testConnection } from "~/api/datasource";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { toDatasourcePayload } from "./payload";

// i18n
const { t } = useI18n();

// Props & Emits
interface Props {
  modelValue: boolean;
  datasource?: DatasourceVO | null;
}

interface Emits {
  (e: "update:modelValue", value: boolean): void;
  (e: "success"): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();

// 响应式数据
const formRef = ref();
const submitting = ref(false);
const testing = ref(false);
const verified = ref(false);
let probe: AbortController | undefined;

function cancelProbe() {
  probe?.abort();
  probe = undefined;
  testing.value = false;
}

onScopeDispose(cancelProbe);
/** 最近一次测试连接/保存失败的原因，常驻在弹窗内，避免 toast 一闪而过。 */
const errorMessage = ref("");

// 表单数据
const formData = ref<DataSourcePayload>({
  name: "",
  description: "",
  jdbc_url: "",
  username: "",
  password: "",
  type: "MYSQL",
});

// 计算属性
const visible = computed({
  get: () => props.modelValue,
  set: (value) => emit("update:modelValue", value),
});

const isEdit = computed(() => !!props.datasource);

const showError = (error: unknown, fallback: string) => {
  errorMessage.value = resolveErrorMessage(normalizeError(error), fallback);
};

// 测试连接：编辑态带上 id，密码留空时由后端使用已保存的密码
const connectionPayload = (): DataSourcePayload => ({
  ...formData.value,
  ...(isEdit.value && props.datasource ? { id: props.datasource.id } : {}),
});

// 监听 datasource 变化，重置表单
watch(
  () => props.datasource,
  (newVal) => {
    if (newVal) {
      formData.value = {
        name: newVal.name,
        description: newVal.description || "",
        jdbc_url: newVal.jdbc_url,
        username: newVal.username,
        password: "",
        type: newVal.type,
      };
    } else {
      resetForm();
    }
    errorMessage.value = "";
  },
  { immediate: true },
);

// 重置表单
function resetForm() {
  formData.value = {
    name: "",
    description: "",
    jdbc_url: "",
    username: "",
    password: "",
    type: "MYSQL",
  };
  formRef.value?.resetValidation();
  errorMessage.value = "";
}

// Connection feedback belongs to the visible dialog and its current connection fields.
watch(
  [
    visible,
    () => props.datasource?.id,
    () => formData.value.jdbc_url,
    () => formData.value.username,
    () => formData.value.password,
    () => formData.value.type,
  ],
  () => {
    cancelProbe();
    verified.value = false;
    errorMessage.value = "";
  },
  { flush: "sync" },
);

async function handleTestConnection() {
  if (!visible.value || testing.value || submitting.value) return;
  const controller = new AbortController();
  probe = controller;
  testing.value = true;
  verified.value = false;
  errorMessage.value = "";
  const ownsProbe = () => probe === controller && !controller.signal.aborted && visible.value;

  try {
    const valid = await formRef.value?.validateConnectionFields?.();
    if (!valid || !ownsProbe()) return;
    const result = await testConnection(connectionPayload(), controller.signal);
    if (!ownsProbe()) return;
    if (result === true) verified.value = true;
    else errorMessage.value = t("datasource.testFailed");
  } catch (error) {
    if (ownsProbe()) showError(error, t("datasource.testFailed"));
  } finally {
    if (probe === controller) cancelProbe();
  }
}

// 提交表单
const handleSubmit = async () => {
  cancelProbe();
  const valid = await formRef.value?.validate?.();
  if (!valid) return;

  try {
    submitting.value = true;
    errorMessage.value = "";
    const payload = toDatasourcePayload(formData.value, isEdit.value);

    if (isEdit.value) {
      await updateDataSource(props.datasource!.id, payload);
    } else {
      await addDataSource(payload);
    }

    ElMessage.success(t("common.saveSuccess"));
    emit("success");
  } catch (error) {
    console.error("Failed to submit:", error);
    showError(error, t("common.operationFailed"));
  } finally {
    submitting.value = false;
  }
};

// 取消
const handleCancel = () => {
  visible.value = false;
};
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="isEdit ? t('datasource.editTitle') : t('datasource.createTitle')"
    width="35%"
    :close-on-click-modal="false"
  >
    <p v-if="errorMessage" role="alert" class="mb-4 text-sm text-[var(--ep-color-danger)]">
      {{ errorMessage }}
    </p>

    <p v-else-if="verified" role="status" class="mb-4 text-sm text-[var(--ep-color-success)]">
      {{ t("datasource.testSuccess") }}
    </p>

    <DatasourceForm ref="formRef" v-model="formData" :is-edit="isEdit" />

    <template #footer>
      <el-button @click="handleCancel">{{ t("common.cancel") }}</el-button>
      <el-button :loading="testing" :disabled="submitting" @click="handleTestConnection">
        {{ t("common.testConnection") }}
      </el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">
        {{ isEdit ? t("common.update") : t("common.create") }}
      </el-button>
    </template>
  </el-dialog>
</template>
