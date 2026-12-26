<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import PasswordChangeForm from "~/components/account/PasswordChangeForm.vue";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { displayPersonName } from "~/components/people/peopleFormat";
import { useAuthStore } from "~/stores/auth";

const { t } = useI18n();
const auth = useAuthStore();

const accountFacts = computed<InfoListItem[]>(() => {
  const user = auth.user;
  return [
    {
      key: "name",
      label: t("account.info.name"),
      value: user ? displayPersonName(user) : undefined,
    },
    { key: "loginName", label: t("account.info.loginName"), value: user?.name, mono: true },
    {
      key: "role",
      label: t("account.info.role"),
      value: user ? t(`account.role.${user.role}`) : undefined,
    },
  ];
});
</script>

<template>
  <WorkSurface fill-available density="compact">
    <PageSection :title="t('account.info.title')">
      <InfoList layout="inline" :items="accountFacts" />
    </PageSection>
    <PageSection
      :title="t('account.password.title')"
      :description="t('account.password.description')"
    >
      <PasswordChangeForm variant="section" />
    </PageSection>
  </WorkSurface>
</template>
