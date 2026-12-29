<script lang="ts">
import type { QueryClient } from "@tanstack/vue-query";
import { peopleKeys, subjectKeys } from "~/api/query-keys";

/** Marks people lists and every subject's member list stale after a group, its members or its grants change. */
export function invalidateGrantQueries(client: Pick<QueryClient, "invalidateQueries">) {
  return Promise.all([
    client.invalidateQueries({ queryKey: peopleKeys.groups() }),
    client.invalidateQueries({ queryKey: peopleKeys.users() }),
    client.invalidateQueries(subjectKeys.aclLists()),
  ]);
}
</script>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { Pencil, Trash2 } from "@lucide/vue";
import { notifyError } from "~/api/http";
import {
  deleteUserGroup,
  listPrincipalAcls,
  listUserGroupMembers,
  removeUserGroupMember,
  revokeAcl,
  type PrincipalAclVO,
  type UserGroupVO,
} from "~/api/people";
import type { UserBrief } from "~/api/types";
import PageSection from "~/components/common/PageSection.vue";
import StatusBadge from "~/components/common/StatusBadge.vue";
import WorkSurface from "~/components/common/WorkSurface.vue";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { confirm } from "~/composables/confirm";
import AddGroupMembersDialog from "./AddGroupMembersDialog.vue";
import GrantSubjectDialog from "./GrantSubjectDialog.vue";
import { displayGroupName, displayPersonName } from "./peopleFormat";

interface Props {
  group: UserGroupVO;
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: "edit", group: UserGroupVO): void;
  (e: "deleted"): void;
}>();

const { t } = useI18n();
const queryClient = useQueryClient();
const groupName = computed(() => displayGroupName(props.group, t));

const addOpen = ref(false);
const grantOpen = ref(false);
const deleting = ref(false);
const removingId = ref<string | null>(null);
const revokingId = ref<string | null>(null);

const {
  data: membersData,
  isPending: membersPending,
  isError: membersFailed,
  isFetching: membersFetching,
  refetch: refetchMembers,
} = useQuery({
  queryKey: computed(() => peopleKeys.groupMembers(props.group.id)),
  queryFn: ({ signal }) => listUserGroupMembers(props.group.id, signal),
  enabled: computed(() => !props.group.built_in),
  meta: { inlineError: true },
});

const {
  data: aclsData,
  isPending: aclsPending,
  isError: aclsFailed,
  isFetching: aclsFetching,
  refetch: refetchAcls,
} = useQuery({
  queryKey: computed(() => peopleKeys.groupAcls(props.group.id)),
  queryFn: ({ signal }) => listPrincipalAcls("GROUP", props.group.id, signal),
  meta: { inlineError: true },
});

const members = computed(() => (props.group.built_in ? [] : (membersData.value ?? [])));
const memberIds = computed(() => members.value.map((member) => member.id));
const acls = computed(() => aclsData.value ?? []);
const grantedSubjectIds = computed(() => acls.value.map((acl) => acl.resource_id));

const memberCount = computed(() =>
  props.group.built_in || membersPending.value ? props.group.member_count : members.value.length,
);
const membersTitle = computed(() => t("people.groups.membersTitle", { count: memberCount.value }));

function initialOf(member: UserBrief): string {
  return Array.from(displayPersonName(member))[0] || "?";
}

function aclSubjectName(acl: PrincipalAclVO): string {
  return acl.resource_name || acl.resource_id;
}

async function invalidatePeople() {
  await invalidateGrantQueries(queryClient);
}

async function removeMember(member: UserBrief) {
  if (removingId.value) return;
  const name = displayPersonName(member);
  const accepted = await confirm({
    title: t("people.groups.removeMemberConfirmTitle", {
      name,
      group: groupName.value,
    }),
    description: t("people.groups.removeMemberConfirmDescription"),
    confirmText: t("people.groups.removeMemberAction"),
    cancelText: t("common.cancel"),
    tone: "danger",
  });
  if (!accepted) return;
  removingId.value = member.id;
  try {
    await removeUserGroupMember(props.group.id, member.id);
    toast.success(t("people.groups.memberRemoved", { name }));
    await invalidatePeople();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    removingId.value = null;
  }
}

async function revokeSubject(acl: PrincipalAclVO) {
  if (revokingId.value) return;
  const subject = aclSubjectName(acl);
  const accepted = await confirm({
    title: t("people.groups.revokeConfirmTitle", { name: subject, group: groupName.value }),
    description: t("people.groups.revokeConfirmDescription"),
    confirmText: t("people.groups.revokeAction"),
    cancelText: t("common.cancel"),
    tone: "danger",
  });
  if (!accepted) return;
  revokingId.value = acl.id;
  try {
    await revokeAcl("SUBJECT", acl.resource_id, props.group.id, "GROUP");
    toast.success(t("people.groups.revokedNotice", { name: subject }));
    await invalidateGrantQueries(queryClient);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    revokingId.value = null;
  }
}

async function deleteGroup() {
  if (deleting.value || props.group.built_in) return;
  const accepted = await confirm({
    title: t("people.groups.deleteConfirmTitle", { name: groupName.value }),
    description: t("people.groups.deleteConfirmDescription"),
    confirmText: t("common.delete"),
    cancelText: t("common.cancel"),
    tone: "danger",
  });
  if (!accepted) return;
  deleting.value = true;
  try {
    await deleteUserGroup(props.group.id);
    toast.success(t("people.groups.deletedNotice", { name: groupName.value }));
    await invalidatePeople();
    emit("deleted");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    deleting.value = false;
  }
}

function membersChanged() {
  void invalidatePeople();
}

function grantsChanged() {
  void invalidateGrantQueries(queryClient);
}
</script>

<template>
  <WorkSurface as="div" class="people-detail group-detail">
    <header class="people-detail-head">
      <div class="group-heading">
        <div class="group-title-row">
          <h2 :title="groupName">{{ groupName }}</h2>
          <StatusBadge v-if="group.built_in" variant="tag">
            {{ t("people.groups.builtIn") }}
          </StatusBadge>
        </div>
        <p v-if="group.description" class="group-description">{{ group.description }}</p>
        <p v-else-if="group.built_in" class="group-description">
          {{ t("people.groups.allUsersHint") }}
        </p>
      </div>
      <div v-if="!group.built_in" class="group-head-actions">
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="deleting"
          @click="emit('edit', group)"
        >
          <Pencil :size="14" :stroke-width="1.75" aria-hidden="true" />
          {{ t("common.edit") }}
        </Button>
        <Button
          type="button"
          variant="outline"
          size="sm"
          class="people-stop-button"
          :disabled="deleting"
          @click="deleteGroup"
        >
          <Trash2 :size="14" :stroke-width="1.75" aria-hidden="true" />
          {{ t("common.delete") }}
        </Button>
      </div>
    </header>

    <div class="group-detail-grid grid gap-6 md:grid-cols-2">
      <PageSection>
        <div class="group-section-head">
          <h3 class="group-section-title">{{ membersTitle }}</h3>
          <Button
            v-if="!group.built_in"
            type="button"
            variant="outline"
            size="sm"
            :disabled="membersPending || membersFailed"
            @click="addOpen = true"
          >
            {{ t("people.groups.addMembersAction") }}
          </Button>
        </div>

        <p v-if="group.built_in" class="people-empty-line">
          {{ t("people.groups.builtInMembersHint") }}
        </p>
        <div
          v-else-if="membersPending"
          class="grid gap-2"
          role="status"
          :aria-label="t('people.groups.membersLoading')"
        >
          <Skeleton class="h-4 w-2/3 motion-reduce:animate-none" aria-hidden="true" />
          <Skeleton class="h-4 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
        </div>
        <div v-else-if="membersFailed" class="people-inline-failed" role="alert">
          <span>{{ t("people.groups.membersFailed") }}</span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="membersFetching"
            @click="refetchMembers()"
          >
            {{ t("common.refresh") }}
          </Button>
        </div>
        <p v-else-if="!members.length" class="people-empty-line">
          {{ t("people.groups.membersEmpty") }}
        </p>
        <ul v-else class="member-list">
          <li v-for="member in members" :key="member.id">
            <span class="member-identity">
              <span class="member-avatar" aria-hidden="true">{{ initialOf(member) }}</span>
              <span class="member-copy">
                <span class="member-name" :title="displayPersonName(member)">{{
                  displayPersonName(member)
                }}</span>
                <span class="member-login">{{ member.name }}</span>
              </span>
            </span>
            <Button
              type="button"
              variant="link-destructive"
              size="sm"
              :disabled="removingId === member.id"
              @click="removeMember(member)"
            >
              {{ t("people.groups.removeMemberAction") }}
            </Button>
          </li>
        </ul>
      </PageSection>

      <PageSection>
        <div class="group-section-head">
          <h3 class="group-section-title">{{ t("people.detail.subjects") }}</h3>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="aclsPending || aclsFetching || aclsFailed"
            @click="grantOpen = true"
          >
            {{ t("people.groups.grantAction") }}
          </Button>
        </div>

        <div
          v-if="aclsPending"
          class="grid gap-2"
          role="status"
          :aria-label="t('people.groups.subjectsLoading')"
        >
          <Skeleton class="h-4 w-2/3 motion-reduce:animate-none" aria-hidden="true" />
          <Skeleton class="h-4 w-1/2 motion-reduce:animate-none" aria-hidden="true" />
        </div>
        <div v-else-if="aclsFailed" class="people-inline-failed" role="alert">
          <span>{{ t("people.groups.subjectsFailed") }}</span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="aclsFetching"
            @click="refetchAcls()"
          >
            {{ t("common.refresh") }}
          </Button>
        </div>
        <p v-else-if="!acls.length" class="people-empty-line">
          {{ t("people.groups.noSubjects") }}
        </p>
        <ul v-else class="subject-list">
          <li v-for="acl in acls" :key="acl.id">
            <span class="subject-name" :title="aclSubjectName(acl)">{{ aclSubjectName(acl) }}</span>
            <Button
              type="button"
              variant="link-destructive"
              size="sm"
              :disabled="revokingId === acl.id"
              @click="revokeSubject(acl)"
            >
              {{ t("people.groups.revokeAction") }}
            </Button>
          </li>
        </ul>
      </PageSection>
    </div>

    <AddGroupMembersDialog
      v-model="addOpen"
      :group-id="group.id"
      :group-name="groupName"
      :member-ids="memberIds"
      @added="membersChanged"
    />
    <GrantSubjectDialog
      v-model="grantOpen"
      :group-id="group.id"
      :group-name="groupName"
      :granted-subject-ids="grantedSubjectIds"
      @granted="grantsChanged"
    />
  </WorkSurface>
</template>

<style scoped>
.people-detail {
  min-block-size: 100%;
}

[data-section-bounded-content] .people-detail {
  min-block-size: 0;
  overflow: auto;
}

.people-detail-head {
  display: flex;
  flex: none;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.group-detail-grid {
  min-width: 0;
}

.group-section-head {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin-block-end: 12px;
}

.group-section-title {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 20px;
}

.group-detail-grid > :deep(.page-section + .page-section) {
  margin-top: 0;
  padding-top: 0;
  border-top: 0;
}

@media (width >= 768px) {
  .group-detail-grid {
    align-items: start;
  }
}

.group-heading {
  min-width: 0;
}

.group-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.group-title-row h2 {
  margin: 0;
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-weight: 600;
  line-height: 1.35;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.group-description {
  margin: 4px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.group-head-actions {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}

.group-head-actions :deep(.people-stop-button) {
  border-color: color-mix(in srgb, var(--status-danger) 45%, var(--stroke-default));
  color: var(--status-danger);
}

.group-head-actions :deep(.people-stop-button:hover) {
  border-color: var(--status-danger);
  background: color-mix(in srgb, var(--status-danger) 8%, transparent);
  color: var(--status-danger);
}

.member-list,
.subject-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.member-list li,
.subject-list li {
  display: flex;
  min-height: 40px;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0;
  border-block-end: 1px solid var(--stroke-default);
}

.member-list li:last-child,
.subject-list li:last-child {
  border-block-end: 0;
}

.member-identity {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 10px;
}

.member-avatar {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.member-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 0;
}

.member-name {
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.member-login {
  overflow: hidden;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.subject-name {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-primary);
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
</style>
