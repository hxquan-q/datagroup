<script setup lang="ts">
import { ref, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { Lock, User } from "@lucide/vue";
import { ElMessage, type InputInstance } from "element-plus";
import { notifyError } from "~/api/http";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const authStore = useAuthStore();

const form = ref({
  name: "",
  password: "",
});

const nameInput = useTemplateRef<InputInstance>("nameInput");
const passwordInput = useTemplateRef<InputInstance>("passwordInput");

async function handleLogin() {
  if (authStore.loading) return;
  if (!form.value.name || !form.value.password) {
    const missing = !form.value.name ? nameInput : passwordInput;
    missing.value?.focus();
    ElMessage.warning(t("auth.inputUsernamePassword"));
    return;
  }
  try {
    await authStore.login(form.value.name, form.value.password);
  } catch (err: any) {
    notifyError(err, t("auth.loginFailed"));
  }
}
</script>

<template>
  <AuthShell>
    <div class="auth-form">
      <div class="auth-form-header">
        <h2>{{ t("auth.loginTitle") }}</h2>
        <p>{{ t("home.consoleLabel") }}</p>
      </div>

      <el-form :model="form" label-position="top" size="large" @submit.prevent="handleLogin">
        <el-form-item :label="t('common.username')">
          <el-input
            ref="nameInput"
            v-model="form.name"
            autocomplete="username"
            :placeholder="t('common.placeholder.name')"
            :prefix-icon="User"
          />
        </el-form-item>

        <el-form-item :label="t('common.password')">
          <el-input
            ref="passwordInput"
            v-model="form.password"
            autocomplete="current-password"
            type="password"
            :placeholder="t('common.placeholder.password')"
            :prefix-icon="Lock"
            show-password
          />
        </el-form-item>

        <el-form-item class="!mb-3">
          <el-button
            type="primary"
            native-type="submit"
            class="auth-submit"
            :loading="authStore.loading"
          >
            {{ t("auth.login") }}
          </el-button>
        </el-form-item>
      </el-form>
    </div>
  </AuthShell>
</template>

<style scoped>
.auth-form {
  width: 100%;
}

.auth-form-header {
  margin-bottom: 30px;
}

.auth-form-header h2 {
  margin: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.02em;
}

.auth-form-header p {
  margin: 8px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.auth-submit {
  width: 100%;
  height: 44px;
  margin-top: 4px;
  font-weight: 600;
}
</style>
