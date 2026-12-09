<script setup lang="ts">
import { useForm } from "vee-validate";
import { z } from "zod";
import { computed, nextTick, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { Eye, EyeOff, LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { toTypedSchema } from "~/lib/form-schema";
import { Input } from "~/components/ui/input";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const auth = useAuthStore();
const validationSchema = computed(() =>
  toTypedSchema(
    z.object({
      username: z.string().min(1, t("common.required", { name: t("common.username") })),
      password: z.string().min(1, t("common.required", { name: t("common.password") })),
    }),
  ),
);
const { handleSubmit, isSubmitting } = useForm({
  validationSchema,
  initialValues: { username: "", password: "" },
});
const rejected = ref("");
const revealed = ref(false);
const form = useTemplateRef<HTMLFormElement>("form");

const signIn = handleSubmit(
  async (values) => {
    if (auth.loading) return;
    rejected.value = "";
    try {
      await auth.login(values.username, values.password);
    } catch (error) {
      rejected.value = resolveErrorMessage(normalizeError(error), t("auth.loginFailed"));
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLInputElement>("input[aria-invalid=true]")?.focus();
  },
);
</script>

<template>
  <AuthShell>
    <header class="mb-6">
      <h1 id="login-title" class="text-[length:var(--font-size-page)] font-semibold">
        {{ t("auth.loginTitle") }}
      </h1>
      <p class="mt-1 text-sm text-muted-foreground">{{ t("home.consoleLabel") }}</p>
    </header>
    <form ref="form" novalidate class="grid gap-4" @submit.prevent="signIn" @input="rejected = ''">
      <FormField v-slot="{ componentField, errorMessage }" name="username">
        <FormItem>
          <FormLabel>{{ t("common.username") }}</FormLabel>
          <FormControl :aria-describedby="errorMessage ? 'account-error' : undefined">
            <Input
              v-bind="componentField"
              name="username"
              autocomplete="username"
              required
              class="h-11 md:h-10"
            />
          </FormControl>
          <FormMessage id="account-error" />
        </FormItem>
      </FormField>
      <FormField v-slot="{ componentField, errorMessage }" name="password">
        <FormItem>
          <FormLabel>{{ t("common.password") }}</FormLabel>
          <div class="relative">
            <FormControl :aria-describedby="errorMessage ? 'secret-error' : undefined">
              <Input
                v-bind="componentField"
                name="password"
                autocomplete="current-password"
                required
                :type="revealed ? 'text' : 'password'"
                class="h-11 pr-12 md:h-10"
              />
            </FormControl>
            <Button
              variant="ghost"
              type="button"
              size="icon"
              class="absolute inset-y-0 right-0 h-full w-11"
              :aria-label="t('auth.showPassword')"
              :title="t('auth.showPassword')"
              :aria-pressed="revealed"
              @click="revealed = !revealed"
            >
              <component :is="revealed ? EyeOff : Eye" aria-hidden="true" />
            </Button>
          </div>
          <FormMessage id="secret-error" />
        </FormItem>
      </FormField>
      <p v-if="rejected" role="alert" class="text-sm text-status-danger">{{ rejected }}</p>
      <Button type="submit" class="mt-1 h-11 w-full" :disabled="isSubmitting || auth.loading">
        <LoaderCircle v-if="auth.loading" class="animate-spin" aria-hidden="true" />{{
          t("auth.login")
        }}
      </Button>
    </form>
  </AuthShell>
</template>
