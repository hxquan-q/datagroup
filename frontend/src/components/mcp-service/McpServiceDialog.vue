<script setup lang="ts">
import { ref, computed, watch } from "vue";
import { toast } from "vue-sonner";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Plus, Trash2, Menu, Database, LoaderCircle } from "@lucide/vue";
import type { McpServicePayload, DataScopeItem } from "~/api/mcp-service";
import { createMcpService } from "~/api/mcp-service";
import { notifyError } from "~/api/http";

const { t } = useI18n();
let opener: HTMLElement | null = null;

function rememberOpener() {
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
}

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
      toast.warning(t("mcpService.create.dataScopeRequired"));
      return;
    }

    submitting.value = true;
    const res = await createMcpService(formData.value);
    toast.success(t("common.saveSuccess"));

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
  <Dialog v-model:open="visible">
    <DialogContent
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-[640px] min-w-0 grid-cols-1 gap-4 overflow-y-auto p-4 sm:p-5"
      :aria-describedby="undefined"
      @pointer-down-outside.prevent
      @open-auto-focus="rememberOpener"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-6">
        <DialogTitle>{{ t("mcpService.createTitle") }}</DialogTitle>
      </DialogHeader>

      <PageSection :title="t('mcpService.nameAndDescription')" :level="3">
        <McpServiceForm ref="formRef" v-model="formData" />
      </PageSection>

      <PageSection :title="t('mcpService.create.dataScopeSection')" :level="3">
        <template #actions>
          <Button type="button" variant="outline" @click="scopePickerVisible = true">
            <Plus aria-hidden="true" />
            {{ t("mcpService.create.addDataScope") }}
          </Button>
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
              <span class="text-[var(--ink-secondary)]" aria-hidden="true">
                <Database v-if="item.scope_type === 'DATA_SOURCE'" :size="16" aria-hidden="true" />
                <Menu v-else :size="16" />
              </span>
              <span class="truncate text-sm text-[var(--ep-text-color-primary)]">
                {{ item.reference_name || item.reference_id }}
              </span>
              <StatusBadge variant="tag">
                {{
                  item.scope_type === "DATA_SOURCE" ? t("common.dataSource") : t("common.subject")
                }}
              </StatusBadge>
            </div>
            <Button
              type="button"
              variant="link-destructive"
              :aria-label="
                t('mcpService.configuration.removeScope', {
                  name: item.reference_name || item.reference_id,
                })
              "
              @click="handleRemoveScope(index)"
            >
              <Trash2 aria-hidden="true" />
              {{ t("common.delete") }}
            </Button>
          </li>
        </ul>

        <p class="scope-note">{{ t("mcpService.create.dataScopeAccessModeHint") }}</p>
      </PageSection>

      <ScopePicker
        v-model="scopePickerVisible"
        :existing-items="formData.data_scopes || []"
        @confirm="handleScopeConfirm"
      />

      <DialogFooter>
        <Button type="button" variant="outline" @click="handleCancel">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="submitting" :aria-busy="submitting" @click="handleSubmit">
          <LoaderCircle
            v-if="submitting"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.create") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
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
