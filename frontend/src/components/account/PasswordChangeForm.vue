<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { useForm } from "vee-validate";
import { z } from "zod";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { changePassword } from "~/api/auth";
import { normalizeError, notifyError } from "~/api/error";
import FormActionBar from "~/components/common/FormActionBar.vue";
import {
  PASSWORD_MAX_UTF8_BYTES,
  PASSWORD_MIN_CHARACTERS,
  passwordIssue,
} from "~/components/people/passwordPolicy";
import { Button } from "~/components/ui/button";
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
import { useAuthStore } from "~/stores/auth";

interface Props {
  /** `page` stacks the fields for the standalone page; `section` spreads them inside a settings panel. */
  variant?: "page" | "section";
}

const props = withDefaults(defineProps<Props>(), { variant: "page" });
const emit = defineEmits<{ (e: "success"): void }>();

const { t } = useI18n();
const auth = useAuthStore();
const form = useTemplateRef<HTMLFormElement>("form");
const rejected = ref("");
const fieldGridClass = computed(() =>
  props.variant === "section" ? "grid items-start gap-x-4 gap-y-3 sm:grid-cols-2" : "grid gap-4",
);
const fullRowClass = computed(() => (props.variant === "section" ? "sm:col-span-2" : ""));
const inputClass = computed(() => (props.variant === "page" ? "h-11 md:h-10" : ""));

function newPasswordMessage(value: string) {
  const issue = passwordIssue(value);
  if (issue === "required") return t("common.required", { name: t("account.password.new") });
  if (issue === "too_short")
    return t("account.password.tooShort", { min: PASSWORD_MIN_CHARACTERS });
  if (issue === "too_long") return t("account.password.tooLong", { max: PASSWORD_MAX_UTF8_BYTES });
  return "";
}

const validationSchema = computed(() =>
  toTypedSchema(
    z
      .object({
        current_password: z
          .string()
          .refine(
            (value) => value.trim().length > 0,
            t("common.required", { name: t("account.password.current") }),
          ),
        new_password: z.string().superRefine((value, context) => {
          const message = newPasswordMessage(value);
          if (message) context.addIssue({ code: "custom", message });
        }),
        confirm_password: z.string(),
      })
      .superRefine((values, context) => {
        if (values.confirm_password !== values.new_password) {
          context.addIssue({
            code: "custom",
            path: ["confirm_password"],
            message: t("account.password.mismatch"),
          });
        }
      }),
  ),
);

const { handleSubmit, isSubmitting, resetForm } = useForm({
  validationSchema,
  initialValues: { current_password: "", new_password: "", confirm_password: "" },
});
defineExpose({ isSubmitting });

async function reportIncorrectCurrentPassword(error: unknown) {
  const apiError = normalizeError(error);
  rejected.value = apiError.serverMessage || t("account.password.incorrect");
  await nextTick();
  form.value?.querySelector<HTMLInputElement>('input[name="current_password"]')?.focus();
}

const submit = handleSubmit(
  async (values) => {
    rejected.value = "";
    try {
      const response = await changePassword(values.current_password, values.new_password);
      // A session that ended while the request was in flight stays signed out.
      if (!auth.isLoggedIn) return;
      auth.applyPasswordChange(response.token);
      resetForm();
      toast.success(t("account.password.success"));
      emit("success");
    } catch (error) {
      const apiError = normalizeError(error);
      if (apiError.code === "AUTH011") {
        await reportIncorrectCurrentPassword(error);
        return;
      }
      notifyError(error, t("account.password.failed"));
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);
</script>

<template>
  <form ref="form" novalidate @submit.prevent="submit" @input="rejected = ''">
    <div :class="fieldGridClass">
      <FormField v-slot="{ componentField }" name="current_password">
        <FormItem :class="fullRowClass">
          <FormLabel>{{ t("account.password.current") }}</FormLabel>
          <FormControl>
            <Input
              v-bind="componentField"
              name="current_password"
              type="password"
              autocomplete="current-password"
              :disabled="isSubmitting"
              :class="inputClass"
            />
          </FormControl>
          <FormMessage />
        </FormItem>
      </FormField>
      <FormField v-slot="{ componentField }" name="new_password">
        <FormItem>
          <FormLabel>{{ t("account.password.new") }}</FormLabel>
          <FormControl>
            <Input
              v-bind="componentField"
              name="new_password"
              type="password"
              autocomplete="new-password"
              :disabled="isSubmitting"
              :class="inputClass"
            />
          </FormControl>
          <FormDescription>{{ t("account.password.hint") }}</FormDescription>
          <FormMessage />
        </FormItem>
      </FormField>
      <FormField v-slot="{ componentField }" name="confirm_password">
        <FormItem>
          <FormLabel>{{ t("account.password.confirm") }}</FormLabel>
          <FormControl>
            <Input
              v-bind="componentField"
              name="confirm_password"
              type="password"
              autocomplete="new-password"
              :disabled="isSubmitting"
              :class="inputClass"
            />
          </FormControl>
          <FormMessage />
        </FormItem>
      </FormField>
      <p v-if="rejected" role="alert" class="text-sm text-status-danger" :class="fullRowClass">
        {{ rejected }}
      </p>
    </div>
    <FormActionBar v-if="props.variant === 'section'">
      <Button type="submit" :disabled="isSubmitting">
        <LoaderCircle
          v-if="isSubmitting"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t("account.password.submit") }}
      </Button>
    </FormActionBar>
    <Button v-else type="submit" class="mt-1 h-11 w-full" :disabled="isSubmitting">
      <LoaderCircle
        v-if="isSubmitting"
        class="animate-spin motion-reduce:animate-none"
        aria-hidden="true"
      />
      {{ t("account.password.submit") }}
    </Button>
  </form>
</template>
