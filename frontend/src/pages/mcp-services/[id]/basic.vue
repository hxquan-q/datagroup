<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef, watch } from "vue";
import { ElMessage, type FormInstance, type FormRules } from "element-plus";
import { useI18n } from "vue-i18n";
import { notifyError } from "~/api/http";
import { updateMcpService, type McpServiceVO } from "~/api/mcp-service";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import McpServiceIdentityFields from "~/components/mcp-service/McpServiceIdentityFields.vue";
import type { ToolDraftAccess } from "~/components/mcp-service/tool-draft-access";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { formatDateTime } from "~/composables/datetime";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";

defineOptions({ inheritAttrs: false });
const props = defineProps<{
  serviceId: string;
  service: McpServiceVO | null;
  draftAccess: ToolDraftAccess;
  serviceRead: "loading" | "loaded" | "failed" | "inaccessible";
}>();
const emit = defineEmits<{ refresh: []; retry: [] }>();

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
const canEdit = computed(() => props.serviceRead === "loaded" && props.draftAccess === "edit");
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
  ...(canEdit.value
    ? []
    : [
        {
          key: "updated",
          label: t("mcpService.overview.updatedAt"),
          value: props.service?.updated_at ? formatDateTime(props.service.updated_at) : null,
        },
      ]),
]);
const profile = computed<InfoListItem[]>(() => [
  { key: "name", label: t("common.name"), value: props.service?.name, wrap: true },
  {
    key: "description",
    label: t("common.description"),
    value: props.service?.description,
    wrap: true,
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
  <WorkSurface density="compact">
    <PageSection
      :title="t('mcpService.tab.basic')"
      :description="t('mcpService.configuration.basicDescription')"
    >
      <div
        v-if="serviceRead === 'loading'"
        class="grid gap-3"
        role="status"
        :aria-label="t('common.loading')"
      >
        <Skeleton class="h-4 w-28 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-2/3 max-w-72 motion-reduce:animate-none" aria-hidden="true" />
      </div>
      <CollectionFeedback
        v-else-if="serviceRead !== 'loaded' || !service"
        kind="error"
        announce
        :title="t('mcpService.accessConfig.loadFailed')"
        :description="
          t(
            serviceRead === 'inaccessible'
              ? 'mcpService.accessConfig.inaccessible'
              : 'mcpService.configuration.retryDescription',
          )
        "
      >
        <Button
          v-if="serviceRead === 'failed'"
          type="button"
          variant="outline"
          @click="emit('retry')"
        >
          {{ t("mcpService.accessConfig.retryDetails") }}
        </Button>
      </CollectionFeedback>
      <div v-else>
        <el-form
          v-if="canEdit"
          ref="basic-form"
          :model="form"
          :rules="rules"
          label-position="top"
          class="basic-form"
          @submit.prevent="save"
        >
          <McpServiceIdentityFields
            ref="identity-fields"
            v-model:name="form.name"
            v-model:description="form.description"
            :disabled="saving"
            compact
          />
          <FormActionBar :dirty="isDirty" :updated-at="service.updated_at ?? null">
            <el-button
              type="primary"
              native-type="submit"
              round
              :loading="saving"
              :disabled="!isDirty"
            >
              {{ t("common.save") }}
            </el-button>
          </FormActionBar>
        </el-form>
        <template v-else>
          <p role="status" class="basic-access">
            {{ t(`mcpService.configuration.${draftAccess === "edit" ? "checking" : draftAccess}`) }}
          </p>
          <InfoList :items="profile" />
        </template>
      </div>
    </PageSection>

    <template v-if="serviceRead === 'loaded' && service">
      <PageSection
        :title="t('mcpService.configuration.identity')"
        :description="t('mcpService.configuration.identityDescription')"
      >
        <InfoList :items="identity" />
      </PageSection>
      <slot name="availability" />
    </template>
  </WorkSurface>
</template>

<style scoped>
.basic-form {
  width: min(100%, 38rem);
}

.basic-access {
  margin: 0 0 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
</style>
