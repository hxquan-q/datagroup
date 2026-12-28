<script setup lang="ts">
import { LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { ref, computed, onScopeDispose, watch } from "vue";
import { ElMessage } from "element-plus";
import { useQueryClient } from "@tanstack/vue-query";
import { useI18n } from "vue-i18n";
import type { DatasourceVO, DataSourcePayload } from "~/api/datasource";
import { addDataSource, updateDataSource, testConnection } from "~/api/datasource";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { datasourceKeys, workbenchKeys } from "~/api/query-keys";
import { toDatasourcePayload } from "./payload";

// i18n
const { t } = useI18n();
const queryClient = useQueryClient();

// Props & Emits
interface Props {
  modelValue: boolean;
  datasource?: DatasourceVO | null;
}

interface Emits {
  (e: "update:modelValue", value: boolean): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();

// 响应式数据
const formRef = ref();
const dialogRevision = ref(0);
const pendingSaves = ref<{ revision: number; sourceId?: string }[]>([]);
let disposed = false;
const testing = ref(false);
const verified = ref(false);
let probe: AbortController | undefined;

function cancelProbe() {
  probe?.abort();
  probe = undefined;
  testing.value = false;
}

onScopeDispose(() => {
  disposed = true;
  cancelProbe();
});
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

let opener: HTMLElement | null;
watch(visible, (open) => {
  if (open) opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
});

const isEdit = computed(() => !!props.datasource);
const submitting = computed(() => {
  const source = props.datasource?.id;
  return pendingSaves.value.some(
    ({ revision, sourceId }) =>
      revision === dialogRevision.value || (source !== undefined && source === sourceId),
  );
});

watch([visible, () => props.datasource], () => dialogRevision.value++, { flush: "sync" });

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

async function handleSubmit() {
  if (!visible.value || submitting.value) return;
  cancelProbe();
  const revision = dialogRevision.value;
  const sourceId = props.datasource?.id;
  const ownsDialog = () => !disposed && dialogRevision.value === revision && visible.value;
  pendingSaves.value = [...pendingSaves.value, { revision, sourceId }];
  errorMessage.value = "";

  try {
    const valid = await formRef.value?.validate?.();
    if (!valid || !ownsDialog()) return;
    const payload = toDatasourcePayload(formData.value, sourceId !== undefined);

    // A submitted mutation may commit after the view closes; only UI ownership is revoked.
    const saved =
      sourceId !== undefined
        ? await updateDataSource(sourceId, payload)
        : await addDataSource(payload);
    void queryClient.invalidateQueries({ queryKey: datasourceKeys.lists() });
    void queryClient.invalidateQueries({ queryKey: datasourceKeys.detail(sourceId ?? saved.id) });
    void queryClient.invalidateQueries({ queryKey: workbenchKeys.all });

    if (ownsDialog()) {
      ElMessage.success(t("common.saveSuccess"));
      visible.value = false;
    }
  } catch (error) {
    if (ownsDialog()) showError(error, t("common.operationFailed"));
  } finally {
    pendingSaves.value = pendingSaves.value.filter((save) => save.revision !== revision);
  }
}

// 取消
const handleCancel = () => {
  visible.value = false;
};
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      :aria-describedby="undefined"
      class="max-h-[92dvh] w-[94vw] max-w-xl gap-5 overflow-y-auto p-5 sm:p-6"
      @pointer-down-outside.prevent
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{
          isEdit ? t("datasource.editTitle") : t("datasource.createTitle")
        }}</DialogTitle>
      </DialogHeader>
      <p v-if="errorMessage" role="alert" class="text-body text-destructive">
        {{ errorMessage }}
      </p>
      <p v-else-if="verified" role="status" class="text-body text-[var(--status-success)]">
        {{ t("datasource.testSuccess") }}
      </p>

      <DatasourceForm ref="formRef" v-model="formData" :is-edit="isEdit" :disabled="submitting" />

      <DialogFooter>
        <Button type="button" variant="outline" @click="handleCancel">
          {{ t("common.cancel") }}
        </Button>
        <Button
          type="button"
          variant="outline"
          :disabled="testing || submitting"
          @click="handleTestConnection"
        >
          <LoaderCircle
            v-if="testing"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.testConnection") }}
        </Button>
        <Button type="button" :disabled="submitting" @click="handleSubmit">
          <LoaderCircle
            v-if="submitting"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ isEdit ? t("common.update") : t("common.create") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
