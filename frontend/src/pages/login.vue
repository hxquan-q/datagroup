<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { Eye, EyeOff, LoaderCircle } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const auth = useAuthStore();
const name = ref("");
const password = ref("");
const submitted = ref(false);
const rejected = ref("");
const revealed = ref(false);
const form = useTemplateRef<HTMLFormElement>("form");
const missingName = computed(() => submitted.value && !name.value);
const missingPassword = computed(() => submitted.value && !password.value);

async function signIn() {
  if (auth.loading) return;
  submitted.value = true;
  rejected.value = "";
  if (missingName.value || missingPassword.value) {
    await nextTick();
    form.value?.querySelector<HTMLInputElement>("input[aria-invalid=true]")?.focus();
    return;
  }
  try {
    await auth.login(name.value, password.value);
  } catch (error) {
    rejected.value = resolveErrorMessage(normalizeError(error), t("auth.loginFailed"));
  }
}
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
      <div class="grid gap-1.5">
        <label for="login-name">{{ t("common.username") }}</label>
        <Input
          id="login-name"
          v-model="name"
          name="username"
          autocomplete="username"
          required
          class="h-11 md:h-10"
          :aria-invalid="missingName"
          :aria-describedby="missingName ? 'name-error' : undefined"
        />
        <p v-if="missingName" id="name-error" class="text-xs text-status-danger">
          {{ t("common.required", { name: t("common.username") }) }}
        </p>
      </div>
      <div class="grid gap-1.5">
        <label for="login-secret">{{ t("common.password") }}</label>
        <div class="relative">
          <Input
            id="login-secret"
            v-model="password"
            name="password"
            autocomplete="current-password"
            required
            :type="revealed ? 'text' : 'password'"
            class="h-11 pr-12 md:h-10"
            :aria-invalid="missingPassword"
            :aria-describedby="missingPassword ? 'secret-error' : undefined"
          />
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
        <p v-if="missingPassword" id="secret-error" class="text-xs text-status-danger">
          {{ t("common.required", { name: t("common.password") }) }}
        </p>
      </div>
      <p v-if="rejected" role="alert" class="text-sm text-status-danger">{{ rejected }}</p>
      <Button type="submit" class="mt-1 h-11 w-full" :disabled="auth.loading">
        <LoaderCircle v-if="auth.loading" class="animate-spin" aria-hidden="true" />{{
          t("auth.login")
        }}
      </Button>
    </form>
  </AuthShell>
</template>
