<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { CircleAlert, Pencil } from "@lucide/vue";
import { notifyError } from "~/api/http";
import {
  listUserSubjects,
  updateUserStatus,
  type UserAccountVO,
  type UserStatus,
} from "~/api/people";
import { peopleKeys, subjectKeys } from "~/api/query-keys";
import InfoList, { type InfoListItem } from "~/components/common/InfoList.vue";
import PageSection from "~/components/common/PageSection.vue";
import StatusBadge from "~/components/common/StatusBadge.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";
import { formatDateTime } from "~/composables/datetime";
import ResetPasswordDialog from "./ResetPasswordDialog.vue";
import UserEditForm from "./UserEditForm.vue";
import {
  describeSubjectSources,
  displayPersonName,
  roleLabel,
  selfProtection,
  statusLabel,
  statusTone,
} from "./peopleFormat";

interface Props {
  user: UserAccountVO;
  currentUserId?: string | null;
}

const props = defineProps<Props>();
const { t } = useI18n();
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);
const queryClient = useQueryClient();

const editing = ref(false);
const resetOpen = ref(false);
const statusBusy = ref(false);

const {
  data: subjectsData,
  isPending: subjectsPending,
  isError: subjectsFailed,
  isFetching: subjectsFetching,
  refetch: refetchSubjects,
} = useQuery({
  queryKey: computed(() => peopleKeys.userSubjects(props.user.id)),
  queryFn: ({ signal }) => listUserSubjects(props.user.id, signal),
  meta: { inlineError: true },
});

const subjects = computed(() => subjectsData.value ?? []);
const protection = computed(() => selfProtection(props.user.id, props.currentUserId));
const personName = computed(() => displayPersonName(props.user));
const initial = computed(() => Array.from(personName.value)[0] || "?");
const lastLogin = computed(() =>
  props.user.last_login_at ? formatDateTime(props.user.last_login_at) : t("people.neverLoggedIn"),
);
const groupsText = computed(
  () =>
    (props.user.groups ?? [])
      .map((group) => group.name)
      .filter(Boolean)
      .join("、") || t("people.detail.none"),
);

const facts = computed<InfoListItem[]>(() => [
  { key: "org", label: t("people.fields.org"), value: props.user.org || null },
  { key: "dept", label: t("people.fields.dept"), value: props.user.dept || null },
  { key: "role", label: t("people.fields.role"), value: roleLabel(props.user.role, translate) },
  {
    key: "status",
    label: t("people.fields.status"),
    value: statusLabel(props.user.status, translate),
  },
  { key: "lastLogin", label: t("people.fields.lastLogin"), value: lastLogin.value },
  { key: "groups", label: t("people.fields.groups"), value: groupsText.value, wrap: true },
]);

async function invalidatePeople() {
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: peopleKeys.users() }),
    queryClient.invalidateQueries({ queryKey: peopleKeys.groups() }),
    queryClient.invalidateQueries(subjectKeys.aclLists()),
  ]);
}

function editSaved() {
  editing.value = false;
  void invalidatePeople();
}

function resetSaved() {
  void invalidatePeople();
}

async function changeStatus(status: UserStatus) {
  statusBusy.value = true;
  try {
    await updateUserStatus(props.user.id, status);
    toast.success(
      t(status === "DISABLED" ? "people.detail.disabledNotice" : "people.detail.enabledNotice", {
        name: personName.value,
      }),
    );
    await invalidatePeople();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    statusBusy.value = false;
  }
}

async function toggleStatus() {
  if (protection.value.disableLocked || statusBusy.value) return;
  if (props.user.status === "DISABLED") {
    await changeStatus("ACTIVE");
    return;
  }
  const accepted = await confirm({
    title: t("people.detail.disableConfirmTitle", { name: personName.value }),
    description: t("people.detail.disableConfirmDescription"),
    confirmText: t("people.detail.disableAction"),
    cancelText: t("common.cancel"),
    tone: "danger",
  });
  if (!accepted) return;
  await changeStatus("DISABLED");
}
</script>

<template>
  <WorkSurface as="div" class="people-detail">
    <header class="people-detail-head">
      <div class="person-identity">
        <span class="person-avatar" aria-hidden="true">{{ initial }}</span>
        <div class="person-identity-copy">
          <h2 :title="personName">{{ personName }}</h2>
          <span v-if="user.name !== personName" class="person-login">{{ user.name }}</span>
        </div>
      </div>
      <Button v-if="!editing" type="button" variant="outline" size="sm" @click="editing = true">
        <Pencil :size="14" :stroke-width="1.75" aria-hidden="true" />
        {{ t("common.edit") }}
      </Button>
    </header>

    <UserEditForm
      v-if="editing"
      :user="user"
      :role-locked="protection.roleLocked"
      @saved="editSaved"
      @cancel="editing = false"
    />
    <InfoList v-else :items="facts" layout="stack">
      <template #status>
        <StatusBadge :tone="statusTone(user.status)">
          {{ statusLabel(user.status, t) }}
        </StatusBadge>
      </template>
    </InfoList>

    <PageSection compact-heading :title="t('people.detail.subjects')">
      <div
        v-if="subjectsPending"
        class="grid gap-2"
        role="status"
        :aria-label="t('people.detail.subjectsLoading')"
      >
        <Skeleton class="h-4 w-2/3 motion-reduce:animate-none" aria-hidden="true" />
        <Skeleton class="h-4 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
      </div>
      <div v-else-if="subjectsFailed" class="people-inline-failed" role="alert">
        <span>{{ t("people.detail.subjectsFailed") }}</span>
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="subjectsFetching"
          @click="refetchSubjects()"
        >
          {{ t("common.refresh") }}
        </Button>
      </div>
      <p v-else-if="!subjects.length" class="people-empty-line">
        {{ t("people.detail.subjectsEmpty") }}
      </p>
      <ul v-else class="subject-list">
        <li v-for="subject in subjects" :key="subject.subject_id">
          <span class="subject-name" :title="subject.subject_name">{{ subject.subject_name }}</span>
          <span class="subject-source" :title="describeSubjectSources(subject.sources, translate)">
            {{ describeSubjectSources(subject.sources, translate) }}
          </span>
        </li>
      </ul>
    </PageSection>

    <p v-if="protection.isSelf" id="people-self-note" class="people-self-note" role="note">
      <CircleAlert :size="16" :stroke-width="1.75" aria-hidden="true" />
      <span>{{ t("people.detail.selfProtection") }}</span>
    </p>

    <footer class="people-detail-actions">
      <Button
        type="button"
        variant="outline"
        :disabled="statusBusy || editing"
        @click="resetOpen = true"
      >
        {{ t("people.detail.resetPassword") }}
      </Button>
      <Button
        type="button"
        variant="outline"
        :class="{ 'people-stop-button': user.status === 'ACTIVE' }"
        :disabled="statusBusy || editing || protection.disableLocked"
        :title="protection.disableLocked ? t('people.detail.disableLockedHint') : undefined"
        :aria-describedby="protection.isSelf ? 'people-self-note' : undefined"
        @click="toggleStatus"
      >
        {{
          user.status === "ACTIVE"
            ? t("people.detail.disableAction")
            : t("people.detail.enableAction")
        }}
      </Button>
    </footer>

    <ResetPasswordDialog v-model="resetOpen" :user="user" @success="resetSaved" />
  </WorkSurface>
</template>

<style scoped>
.people-detail {
  min-block-size: 100%;
}

.people-detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.person-identity {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 12px;
}

.person-avatar {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: var(--radius-pill);
  background: var(--brand-soft);
  color: var(--brand-link);
  font-size: var(--font-size-body);
  font-weight: 600;
}

.person-identity-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 1px;
}

.person-identity-copy h2 {
  margin: 0;
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.person-login {
  overflow: hidden;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.subject-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.subject-list li {
  display: flex;
  min-height: 36px;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 7px 0;
  border-block-end: 1px solid var(--stroke-default);
}

.subject-list li:last-child {
  border-block-end: 0;
}

.subject-name {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.subject-source {
  flex: none;
  max-width: 55%;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.people-empty-line {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.people-inline-failed {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--status-danger);
  font-size: var(--font-size-support);
}

.people-self-note {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.people-self-note :deep(svg) {
  flex: none;
  margin-top: 2px;
  color: var(--status-warning);
}

.people-detail-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding-top: 12px;
  border-top: 1px solid var(--stroke-default);
}

.people-detail-actions :deep(.people-stop-button) {
  border-color: color-mix(in srgb, var(--status-danger) 45%, var(--stroke-default));
  color: var(--status-danger);
}

.people-detail-actions :deep(.people-stop-button:hover) {
  border-color: var(--status-danger);
  background: color-mix(in srgb, var(--status-danger) 8%, transparent);
  color: var(--status-danger);
}
</style>
