<script setup lang="ts">
import { computed, nextTick, useId, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useForm } from "vee-validate";
import { z } from "zod";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { resetUserPassword, type UserAccountVO } from "~/api/people";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import {
  FormControl,
  FormDescription,
  FormField,
  FormItem,
  FormLabel,
  FormMessage,
} from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import { toTypedSchema } from "~/lib/form-schema";
import { createDialogModel } from "./dialogModel";
import { PASSWORD_MIN_CHARACTERS, PASSWORD_MAX_UTF8_BYTES, passwordIssue } from "./passwordPolicy";
import { displayPersonName } from "./peopleFormat";

interface Props {
  modelValue: boolean;
  user: UserAccountVO | null;
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "success"): void;
}>();

const { t } = useI18n();
const formId = useId();
const form = useTemplateRef<HTMLFormElement>("form");

function passwordMessage(value: string) {
  const issue = passwordIssue(value);
  if (issue === "required") {
    return t("common.required", { name: t("people.fields.newPassword") });
  }
  if (issue === "too_short") {
    return t("people.password.tooShort", { min: PASSWORD_MIN_CHARACTERS });
  }
  if (issue === "too_long") {
    return t("people.password.tooLong", { max: PASSWORD_MAX_UTF8_BYTES });
  }
  return "";
}

const validationSchema = computed(() =>
  toTypedSchema(
    z
      .object({
        new_password: z.string().superRefine((value, context) => {
          if (passwordIssue(value)) {
            context.addIssue({ code: "custom", message: passwordMessage(value) });
          }
        }),
        confirm_password: z.string(),
      })
      .superRefine((values, context) => {
        if (values.confirm_password !== values.new_password) {
          context.addIssue({
            code: "custom",
            path: ["confirm_password"],
            message: t("people.password.mismatch"),
          });
        }
      }),
  ),
);

const { handleSubmit, isSubmitting, resetForm } = useForm({
  validationSchema,
  initialValues: { new_password: "", confirm_password: "" },
});

const { visible, closeAfterSuccess, close } = createDialogModel({
  open: () => props.modelValue,
  busy: () => isSubmitting.value,
  update: (value) => emit("update:modelValue", value),
});

const personName = computed(() => (props.user ? displayPersonName(props.user) : ""));
const loginName = computed(() => props.user?.name ?? "");
const showLogin = computed(() => Boolean(loginName.value && loginName.value !== personName.value));

watch(
  () => props.modelValue,
  (open) => {
    if (open) resetForm();
  },
);

const submit = handleSubmit(
  async (input) => {
    const user = props.user;
    if (!user) return;
    try {
      await resetUserPassword(user.id, input.new_password);
      toast.success(t("people.reset.success", { name: displayPersonName(user) }));
      emit("success");
      closeAfterSuccess();
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      v-bind="showLogin ? {} : { 'aria-describedby': undefined }"
      class="max-h-[92dvh] w-[min(34rem,94vw)] gap-5 overflow-y-auto p-5 sm:p-6"
    >
      <DialogHeader class="gap-1.5 pr-6">
        <DialogTitle>{{ t("people.reset.title", { name: personName }) }}</DialogTitle>
        <DialogDescription v-if="showLogin">
          {{ t("people.reset.description", { loginName }) }}
        </DialogDescription>
      </DialogHeader>

      <div class="reset-consequences">
        <p class="reset-consequences-title">{{ t("people.reset.consequencesTitle") }}</p>
        <ul>
          <li>{{ t("people.reset.consequences.session") }}</li>
          <li>{{ t("people.reset.consequences.unlock") }}</li>
          <li>{{ t("people.reset.consequences.changePassword") }}</li>
          <li>{{ t("people.reset.consequences.apiKeys") }}</li>
        </ul>
      </div>

      <form :id="formId" ref="form" novalidate class="grid gap-4" @submit.prevent="submit">
        <FormField v-slot="{ componentField }" name="new_password">
          <FormItem>
            <FormLabel>{{ t("people.fields.newPassword") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                type="password"
                autocomplete="new-password"
                :disabled="isSubmitting"
              />
            </FormControl>
            <FormDescription>{{ t("people.reset.passwordHint") }}</FormDescription>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ componentField }" name="confirm_password">
          <FormItem>
            <FormLabel>{{ t("people.fields.confirmPassword") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                type="password"
                autocomplete="new-password"
                :disabled="isSubmitting"
              />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
      </form>

      <DialogFooter class="gap-2 pt-1">
        <Button type="button" variant="outline" :disabled="isSubmitting" @click="close">
          {{ t("common.cancel") }}
        </Button>
        <Button type="submit" :form="formId" :disabled="isSubmitting || !user">
          <LoaderCircle
            v-if="isSubmitting"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("people.reset.action") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.reset-consequences {
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-inline-start: 3px solid var(--status-danger);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.reset-consequences-title {
  margin: 0 0 6px;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 500;
}

.reset-consequences ul {
  display: grid;
  gap: 4px;
  margin: 0;
  padding-inline-start: 18px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.6;
}
</style>
