<script setup lang="ts">
import { ref, computed, watch } from "vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { Plus, Trash2 as Delete, Menu as IconMenu } from "@lucide/vue";
import type { McpServicePayload, DataScopeItem } from "~/api/mcp-service";
import { createMcpService } from "~/api/mcp-service";
import { notifyError } from "~/api/http";

const { t } = useI18n();

interface Props {
  modelValue: boolean;
}

interface Emits {
  (e: "update:modelValue", value: boolean): void;
  (e: "success", id: string): void;
}

const props = defineProps<Props>();
const emit = defineEmits<Emits>();

const formRef = ref();
const submitting = ref(false);
const scopePickerVisible = ref(false);

const formData = ref<McpServicePayload>({
  code: "",
  name: "",
  description: "",
  data_scopes: [],
});

const visible = computed({
  get: () => props.modelValue,
  set: (value) => emit("update:modelValue", value),
});

// 打开时重置表单，避免二次打开残留上次数据（destroy-on-close 不重置父级状态）
watch(visible, (v) => {
  if (v) {
    formData.value = {
      code: "",
      name: "",
      description: "",
      data_scopes: [],
    };
    formRef.value?.resetValidation();
  }
});

const handleScopeConfirm = (newItems: DataScopeItem[]) => {
  // ScopePicker 已按 existingItems 置灰排除已选项，此处为防御性去重
  const existing = formData.value.data_scopes || [];
  const keys = new Set(existing.map((i) => `${i.scope_type}:${i.reference_id}`));
  const additions = newItems.filter((i) => !keys.has(`${i.scope_type}:${i.reference_id}`));
  formData.value.data_scopes = [...existing, ...additions];
};

const handleRemoveScope = (index: number) => {
  formData.value.data_scopes = (formData.value.data_scopes || []).filter((_, i) => i !== index);
};

const handleSubmit = async () => {
  try {
    const valid = await formRef.value?.validate?.();
    if (!valid) return;

    if ((formData.value.data_scopes?.length ?? 0) === 0) {
      ElMessage.warning(t("mcpService.create.dataScopeRequired"));
      return;
    }

    submitting.value = true;
    const res = await createMcpService(formData.value);
    ElMessage.success(t("common.saveSuccess"));

    emit("success", res.id);
  } catch (error) {
    console.error("Failed to submit:", error);
    notifyError(error, t("common.operationFailed"));
  } finally {
    submitting.value = false;
  }
};

const handleCancel = () => {
  visible.value = false;
};
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('mcpService.createTitle')"
    width="min(640px, calc(100vw - 24px))"
    :close-on-click-modal="false"
    destroy-on-close
  >
    <PageSection :title="t('mcpService.nameAndDescription')" :level="3">
      <McpServiceForm ref="formRef" v-model="formData" />
    </PageSection>

    <PageSection
      :title="t('mcpService.create.dataScopeSection')"
      :description="t('mcpService.dataScope.subtitle')"
      :level="3"
    >
      <template #actions>
        <el-button round :icon="Plus" @click="scopePickerVisible = true">
          {{ t("mcpService.create.addDataScope") }}
        </el-button>
      </template>

      <div v-if="(formData.data_scopes?.length ?? 0) === 0" class="scope-empty">
        {{ t("mcpService.create.emptyDataScope") }}
      </div>

      <ul v-else class="scope-selection">
        <li
          v-for="(item, index) in formData.data_scopes"
          :key="`${item.scope_type}-${item.reference_id}`"
          class="scope-row"
        >
          <div class="flex min-w-0 items-center gap-2">
            <el-icon class="text-[var(--ink-secondary)]" aria-hidden="true">
              <span
                v-if="item.scope_type === 'DATA_SOURCE'"
                class="icon-[codicon--database]"
              ></span>
              <IconMenu v-else />
            </el-icon>
            <span class="truncate text-sm text-[var(--ep-text-color-primary)]">
              {{ item.reference_name || item.reference_id }}
            </span>
            <StatusBadge>
              {{ item.scope_type === "DATA_SOURCE" ? t("common.dataSource") : t("common.subject") }}
            </StatusBadge>
          </div>
          <el-button
            link
            type="danger"
            :icon="Delete"
            :aria-label="
              t('mcpService.configuration.removeScope', {
                name: item.reference_name || item.reference_id,
              })
            "
            @click="handleRemoveScope(index)"
          >
            {{ t("common.delete") }}
          </el-button>
        </li>
      </ul>

      <p class="scope-note">{{ t("mcpService.create.dataScopeAccessModeHint") }}</p>
    </PageSection>

    <ScopePicker
      v-model="scopePickerVisible"
      :existing-items="formData.data_scopes || []"
      @confirm="handleScopeConfirm"
    />

    <template #footer>
      <el-button round @click="handleCancel">{{ t("common.cancel") }}</el-button>
      <el-button round type="primary" :loading="submitting" @click="handleSubmit">
        {{ t("common.create") }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.scope-empty,
.scope-note {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.scope-note {
  margin-top: 8px;
}

.scope-selection {
  margin: 0;
  padding: 0;
  list-style: none;
}

.scope-row {
  display: flex;
  min-height: var(--table-row-min);
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.scope-row + .scope-row {
  border-block-start: 1px solid var(--stroke-default);
}
</style>
