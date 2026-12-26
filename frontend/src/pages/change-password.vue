<script setup lang="ts">
import { useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import { LogOut } from "@lucide/vue";
import PasswordChangeForm from "~/components/account/PasswordChangeForm.vue";
import AuthShell from "~/components/common/AuthShell.vue";
import { Button } from "~/components/ui/button";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const router = useRouter();
const auth = useAuthStore();
const changeForm = useTemplateRef<InstanceType<typeof PasswordChangeForm>>("changeForm");

function enterWorkspace() {
  void router.replace("/");
}
</script>

<template>
  <AuthShell title-id="change-password-title">
    <h1 id="change-password-title" class="mb-2 text-[length:var(--font-size-page)] font-semibold">
      {{ t("account.changePage.title") }}
    </h1>
    <p class="mb-6 text-sm text-[var(--ink-secondary)]">
      {{ t("account.changePage.description") }}
    </p>
    <PasswordChangeForm ref="changeForm" @success="enterWorkspace" />
    <div class="mt-4 text-center">
      <Button
        type="button"
        variant="link"
        :disabled="changeForm?.isSubmitting"
        @click="auth.logout()"
      >
        <LogOut :size="14" :stroke-width="1.75" aria-hidden="true" />
        {{ t("auth.logout") }}
      </Button>
    </div>
  </AuthShell>
</template>
