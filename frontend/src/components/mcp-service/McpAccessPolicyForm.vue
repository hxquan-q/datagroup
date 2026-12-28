<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { useForm } from "vee-validate";
import { z } from "zod";
import { useQueryClient } from "@tanstack/vue-query";
import { LoaderCircle } from "@lucide/vue";
import { toast } from "vue-sonner";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { notifyError } from "~/api/http";
import { updateMcpServiceAccessPolicy, type McpServiceAccessVO } from "~/api/mcp-service";
import { mcpAccessKeys } from "~/api/query-keys";
import { Button } from "~/components/ui/button";
import { FormField } from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import { Textarea } from "~/components/ui/textarea";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import { toTypedSchema } from "~/lib/form-schema";
import { CALL_TIMEOUT_MAX, CALL_TIMEOUT_MIN, allowlistEntries, isIpEntry } from "./serviceAccess";

const props = defineProps<{ serviceId: string; access: McpServiceAccessVO }>();
const { t } = useI18n();
const queryClient = useQueryClient();
const form = useTemplateRef<HTMLFormElement>("form");

interface PolicyValues {
  allowlist: string;
  timeout: string;
}
const toValues = (access: McpServiceAccessVO): PolicyValues => ({
  allowlist: access.ip_allowlist.join("\n"),
  timeout: access.call_timeout_seconds == null ? "" : String(access.call_timeout_seconds),
});

const validationSchema = computed(() =>
  toTypedSchema(
    z.object({
      allowlist: z.string().superRefine((text, context) => {
        const invalid = allowlistEntries(text).find((entry) => !isIpEntry(entry));
        if (invalid !== undefined) {
          context.addIssue({
            code: "custom",
            message: t("mcpService.accessControl.ipInvalid", { value: invalid }),
          });
        }
      }),
      timeout: z.string().refine(
        (value) =>
          !value.trim() ||
          (/^\d+$/.test(value.trim()) &&
            Number(value) >= CALL_TIMEOUT_MIN &&
            Number(value) <= CALL_TIMEOUT_MAX),
        t("mcpService.accessControl.timeoutInvalid", {
          min: CALL_TIMEOUT_MIN,
          max: CALL_TIMEOUT_MAX,
        }),
      ),
    }),
  ),
);
const { handleSubmit, isSubmitting, values, resetForm } = useForm({
  validationSchema,
  initialValues: toValues(props.access),
});
const saved = ref(toValues(props.access));
const dirty = computed(
  () =>
    allowlistEntries(values.allowlist ?? "").join("\n") !==
      allowlistEntries(saved.value.allowlist).join("\n") ||
    (values.timeout ?? "").trim() !== saved.value.timeout,
);
useLeaveGuard(dirty);
const rejected = ref("");

function discard() {
  rejected.value = "";
  resetForm({ values: { ...saved.value } });
}

const save = handleSubmit(
  async (input) => {
    if (!dirty.value) return;
    rejected.value = "";
    const timeout = input.timeout.trim();
    try {
      const next = await updateMcpServiceAccessPolicy(props.serviceId, {
        ip_allowlist: allowlistEntries(input.allowlist),
        call_timeout_seconds: timeout ? Number(timeout) : null,
      });
      queryClient.setQueryData(mcpAccessKeys.detail(props.serviceId), next);
      saved.value = toValues(next);
      resetForm({ values: { ...saved.value } });
      toast.success(t("mcpService.accessControl.saved"));
    } catch (error) {
      const failure = normalizeError(error);
      if (failure.status === 400 || failure.status === 422) {
        rejected.value = resolveErrorMessage(failure, t("common.operationFailed"));
      } else {
        notifyError(error, t("common.operationFailed"));
      }
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);
</script>

<template>
  <PageSection
    :title="t('mcpService.tab.accessControl')"
    :description="t('mcpService.accessControl.description')"
    compact-heading
  >
    <form ref="form" novalidate class="w-full" @submit.prevent="save">
      <FormFieldRows>
        <FormField v-slot="{ componentField, errorMessage }" name="allowlist">
          <FormFieldRow
            v-slot="{ id, describedBy, invalid }"
            :label="t('mcpService.accessControl.ipAllowlist')"
            :help="t('mcpService.accessControl.ipAllowlistHint')"
            :error="errorMessage"
          >
            <Textarea
              :id="id"
              v-bind="componentField"
              :aria-describedby="describedBy"
              :aria-invalid="invalid"
              rows="5"
              spellcheck="false"
              autocomplete="off"
              class="font-mono text-xs"
              :placeholder="t('mcpService.accessControl.ipAllowlistPlaceholder')"
              :disabled="isSubmitting"
            />
          </FormFieldRow>
        </FormField>
        <FormField v-slot="{ componentField, errorMessage }" name="timeout">
          <FormFieldRow
            v-slot="{ id, describedBy, invalid }"
            :label="t('mcpService.accessControl.timeout')"
            :help="
              t('mcpService.accessControl.timeoutHint', {
                min: CALL_TIMEOUT_MIN,
                max: CALL_TIMEOUT_MAX,
              })
            "
            :error="errorMessage"
          >
            <div class="flex items-center gap-2">
              <Input
                :id="id"
                v-bind="componentField"
                :aria-describedby="describedBy"
                :aria-invalid="invalid"
                inputmode="numeric"
                autocomplete="off"
                class="w-28"
                :placeholder="t('mcpService.accessControl.timeoutPlaceholder')"
                :disabled="isSubmitting"
              />
              <span class="text-xs text-[var(--ink-secondary)]">
                {{ t("mcpService.accessControl.seconds") }}
              </span>
            </div>
          </FormFieldRow>
        </FormField>
      </FormFieldRows>
      <p v-if="rejected" role="alert" class="m-0 text-xs text-destructive">
        {{ rejected }}
      </p>
      <FormActionBar :dirty="dirty">
        <Button type="submit" :disabled="!dirty || isSubmitting">
          <LoaderCircle v-if="isSubmitting" class="animate-spin" aria-hidden="true" />
          {{ t("common.save") }}
        </Button>
        <Button
          v-if="dirty"
          type="button"
          variant="outline"
          :disabled="isSubmitting"
          @click="discard"
        >
          {{ t("common.discard") }}
        </Button>
      </FormActionBar>
    </form>
  </PageSection>
</template>
