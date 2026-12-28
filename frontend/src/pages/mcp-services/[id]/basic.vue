<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { LoaderCircle } from "@lucide/vue";
import { computed, nextTick, ref, useTemplateRef, watch } from "vue";
import { toast } from "vue-sonner";
import { type FormInstance, type FormRules } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { updateMcpService, type McpServiceVO } from "~/api/mcp-service";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import McpServiceIdentityFields from "~/components/mcp-service/McpServiceIdentityFields.vue";
import { Button } from "~/components/ui/button";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  serviceRead: "loading" | "loaded" | "failed" | "inaccessible";
}>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const formRef = useTemplateRef<FormInstance>("basic-form");
const fields = useTemplateRef<InstanceType<typeof McpServiceIdentityFields>>("identity-fields");
const form = ref<{ name: string; description?: string }>({ name: "", description: "" });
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
  form.value.name !== service.name ||
  (form.value.description ?? "").trim() !== (service.description || "");
const canEdit = computed(() => props.serviceRead === "loaded");
const isDirty = computed(() => !!props.service && differs(props.service));
useLeaveGuard(isDirty);

const identity = computed<InfoListItem[]>(() => [
  {
    key: "code",
    label: t("mcpService.serviceCode"),
    value: props.service?.code,
    mono: true,
    copyable: true,
  },
  {
    key: "id",
    label: t("mcpService.serviceId"),
    value: props.service?.id,
    mono: true,
    copyable: true,
  },
]);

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
  if (!canEdit.value || saving.value || !isDirty.value) return;
  saving.value = true;
  try {
    if (!(await formRef.value?.validate().catch(() => false))) {
      saving.value = false;
      await nextTick();
      fields.value?.focusName();
      return;
    }
    if (!canEdit.value) return;
    const payload = {
      name: form.value.name.trim(),
      // An empty string clears the description.
      description: (form.value.description ?? "").trim(),
    };
    await updateMcpService(props.serviceId, payload);
    form.value = payload;
    toast.success(t("common.saveSuccess"));
    emit("refresh");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <WorkSurface fill-available density="compact">
    <PageSection :title="t('mcpService.tab.basic')">
      <el-form
        v-if="service"
        ref="basic-form"
        :model="form"
        :rules="rules"
        class="w-full"
        label-position="top"
        @submit.prevent="save"
      >
        <McpServiceIdentityFields
          ref="identity-fields"
          v-model:name="form.name"
          v-model:description="form.description"
          :disabled="saving || !canEdit"
          compact
        />
        <FormActionBar :dirty="isDirty" :updated-at="service.updated_at ?? null">
          <Button type="submit" :disabled="saving || !canEdit || !isDirty"
            ><LoaderCircle
              v-if="saving"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("common.save") }}
          </Button>
        </FormActionBar>
      </el-form>
    </PageSection>

    <template v-if="service">
      <PageSection :title="t('mcpService.configuration.identity')">
        <InfoList :items="identity" />
      </PageSection>
      <slot name="availability" />
    </template>
  </WorkSurface>
</template>
