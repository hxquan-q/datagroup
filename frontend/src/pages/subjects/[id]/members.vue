<script lang="ts">
import type { QueryClient } from "@tanstack/vue-query";
import { peopleKeys, subjectKeys } from "~/api/query-keys";

export type MemberPrincipalType = "USER" | "GROUP";
export interface MemberPrincipal {
  principal_type: MemberPrincipalType;
  principal_id: string;
}
export type AskSourceKind = "USER" | "ALL" | "GROUP";

export function principalKey(type: MemberPrincipalType, id: string): string {
  return `${type}:${id}`;
}
export function parsePrincipalKey(key: string): MemberPrincipal {
  const index = key.indexOf(":");
  return {
    principal_type: key.slice(0, index) as MemberPrincipalType,
    principal_id: key.slice(index + 1),
  };
}
export function isAllUsers(principal: { principal_type: string; principal_id: string }): boolean {
  return principal.principal_type === "GROUP" && principal.principal_id === "ALL_USERS";
}
export function sourceKind(source: {
  principal_type: string;
  principal_id: string;
}): AskSourceKind {
  if (source.principal_type === "USER") return "USER";
  return isAllUsers(source) ? "ALL" : "GROUP";
}

/** Marks the subject member list and all people reads stale after a grant or revoke. */
export function invalidateMemberQueries(
  client: Pick<QueryClient, "invalidateQueries">,
  subjectId: string,
) {
  return Promise.all([
    client.invalidateQueries({ queryKey: subjectKeys.acls(subjectId) }),
    client.invalidateQueries({ queryKey: peopleKeys.all }),
  ]);
}
</script>

<route lang="yaml">
meta:
  admin: true
</route>

<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { LoaderCircle, Plus, RefreshCw, Search } from "@lucide/vue";
import { normalizeError, notifyError } from "~/api/error";
import {
  grantAcl,
  listAcl,
  listUserGroups,
  listUsers,
  listUserSubjects,
  revokeAcl,
  type UserAccountVO,
  type UserGroupVO,
} from "~/api/people";
import type { AclEntry } from "~/api/types";
import { useSubjectPublishedServices } from "~/composables/useSubjectWorkbench";
import { confirm } from "~/composables/confirm";
import { formatDateTime } from "~/composables/datetime";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";

type UserOption = Pick<UserAccountVO, "id" | "name" | "display_name" | "org" | "dept">;

const props = defineProps<{ subjectId: string }>();
const { t } = useI18n();
const client = useQueryClient();

const membersQuery = useQuery({
  queryKey: computed(() => subjectKeys.acls(props.subjectId)),
  queryFn: ({ queryKey: [, subjectId], signal }) => listAcl("SUBJECT", subjectId, signal),
});
const members = computed(() => membersQuery.data.value ?? []);
const keyword = ref("");
const filteredMembers = computed(() => {
  const query = keyword.value.trim().toLocaleLowerCase();
  if (!query) return members.value;
  return members.value.filter((entry) =>
    [memberName(entry), entry.login_name, entry.principal_id].some((text) =>
      text?.toLocaleLowerCase().includes(query),
    ),
  );
});
const existingKeys = computed(
  () =>
    new Set(members.value.map((entry) => principalKey(entry.principal_type, entry.principal_id))),
);

const published = useSubjectPublishedServices(() => props.subjectId);
const noPublishedService = computed(
  () => published.isSuccess.value && !published.data.value?.length,
);

const usersQuery = useQuery({
  queryKey: computed(() => peopleKeys.userList({ page: 1, size: 100 })),
  queryFn: ({ signal }) => listUsers({ page: 1, size: 100 }, signal),
});
const baseUsers = computed<UserOption[]>(() => usersQuery.data.value?.data ?? []);

const addOpen = ref(false);
const groupsQuery = useQuery({
  queryKey: computed(() => peopleKeys.groupOptions()),
  queryFn: ({ signal }) => listUserGroups(undefined, signal),
  enabled: computed(() => addOpen.value),
});

const selectedPrincipals = ref<string[]>([]);
const addKeyword = ref("");
const addSearchResults = ref<UserOption[]>([]);
const addSearching = ref(false);
const addSearchFailed = ref(false);
const adding = ref(false);
const addFailure = ref("");
const removingKey = ref("");
let addSearchToken = 0;

const addGroupOptions = computed(() => {
  const query = addKeyword.value.trim().toLocaleLowerCase();
  const groups = groupsQuery.data.value ?? [];
  if (!query) return groups;
  return groups.filter((group) =>
    [groupName(group), group.name, group.id].some((text) =>
      text.toLocaleLowerCase().includes(query),
    ),
  );
});
const addUserOptions = computed(() =>
  addKeyword.value.trim() ? addSearchResults.value : baseUsers.value,
);
const addHasOptions = computed(() =>
  Boolean(addGroupOptions.value.length || addUserOptions.value.length),
);

const selectedUserId = ref("");
const selectedPerson = ref<UserOption>();
const personKeyword = ref("");
const personSearchResults = ref<UserOption[]>([]);
const personSearching = ref(false);
const personSearchFailed = ref(false);
let personSearchToken = 0;

const personOptions = computed<UserOption[]>(() => {
  const list = personKeyword.value.trim() ? personSearchResults.value : baseUsers.value;
  const selected = selectedPerson.value;
  if (selected && !list.some((user) => user.id === selected.id)) return [selected, ...list];
  return list;
});

const personSubjectsQuery = useQuery({
  queryKey: computed(() => peopleKeys.userSubjects(selectedUserId.value)),
  queryFn: ({ queryKey: [, , , userId], signal }) => listUserSubjects(userId, signal),
  enabled: computed(() => Boolean(selectedUserId.value)),
});
const personMembership = computed(() =>
  personSubjectsQuery.data.value?.find((item) => item.subject_id === props.subjectId),
);
const canAsk = computed(() => Boolean(personMembership.value));
const askSources = computed(() => {
  const sources = personMembership.value?.sources ?? [];
  return sources.length
    ? sources.map(sourceLabel).join("、")
    : t("subjectWorkspace.members.permissionSourceNone");
});

function groupName(group: UserGroupVO) {
  return group.built_in || group.id === "ALL_USERS"
    ? t("subjectWorkspace.members.allUsers")
    : group.name;
}
function asAclEntry(row: unknown): AclEntry {
  return row as AclEntry;
}
function memberName(entry: AclEntry) {
  return isAllUsers(entry)
    ? t("subjectWorkspace.members.allUsers")
    : entry.principal_name || entry.login_name || entry.principal_id;
}
function memberMeta(entry: AclEntry) {
  if (isAllUsers(entry))
    return t("subjectWorkspace.members.memberCount", { count: entry.member_count ?? 0 });
  if (entry.principal_type === "USER")
    return entry.login_name || t("subjectWorkspace.members.typeUser");
  return t("subjectWorkspace.members.memberCount", { count: entry.member_count ?? 0 });
}
function memberType(entry: AclEntry) {
  if (isAllUsers(entry)) return t("subjectWorkspace.members.typeAll");
  return t(
    entry.principal_type === "USER"
      ? "subjectWorkspace.members.typeUser"
      : "subjectWorkspace.members.typeGroup",
  );
}
function userLabel(user: UserOption) {
  return user.display_name && user.display_name !== user.name
    ? `${user.display_name}（${user.name}）`
    : user.name;
}
function userMeta(user: UserOption) {
  return [user.org, user.dept].filter(Boolean).join(" / ");
}
function sourceLabel(source: {
  principal_type: "USER" | "GROUP";
  principal_id: string;
  principal_name?: string | null;
}) {
  const kind = sourceKind(source);
  if (kind === "USER") return t("subjectWorkspace.members.permissionSourceUser");
  if (kind === "ALL") return t("subjectWorkspace.members.permissionSourceAll");
  return t("subjectWorkspace.members.permissionSourceGroup", {
    name: source.principal_name || source.principal_id,
  });
}
function removeDescription(entry: AclEntry, name: string) {
  if (isAllUsers(entry)) return t("subjectWorkspace.members.removeDescriptionAll");
  return t(
    entry.principal_type === "GROUP"
      ? "subjectWorkspace.members.removeDescriptionGroup"
      : "subjectWorkspace.members.removeDescriptionUser",
    { name },
  );
}
function personSearchErrorText() {
  return t("subjectWorkspace.members.permissionSearchFailed");
}

async function searchPersons(query: string) {
  const value = query.trim();
  personKeyword.value = value;
  const token = ++personSearchToken;
  personSearchFailed.value = false;
  if (!value) {
    personSearchResults.value = [];
    personSearching.value = false;
    return;
  }
  personSearching.value = true;
  try {
    const page = await listUsers({ page: 1, size: 50, keyword: value });
    if (token !== personSearchToken) return;
    personSearchResults.value = page.data;
  } catch {
    if (token !== personSearchToken) return;
    personSearchFailed.value = true;
  } finally {
    if (token === personSearchToken) personSearching.value = false;
  }
}
function selectPerson(id: string) {
  selectedUserId.value = id;
  selectedPerson.value = personOptions.value.find((user) => user.id === id);
}

async function searchAddCandidates(query: string) {
  const value = query.trim();
  addKeyword.value = value;
  const token = ++addSearchToken;
  addSearchFailed.value = false;
  if (!value) {
    addSearchResults.value = [];
    addSearching.value = false;
    return;
  }
  addSearching.value = true;
  try {
    const page = await listUsers({ page: 1, size: 50, keyword: value });
    if (token !== addSearchToken) return;
    addSearchResults.value = page.data;
  } catch {
    if (token !== addSearchToken) return;
    addSearchFailed.value = true;
  } finally {
    if (token === addSearchToken) addSearching.value = false;
  }
}
function openAdd() {
  selectedPrincipals.value = [];
  addKeyword.value = "";
  addSearchResults.value = [];
  addSearchFailed.value = false;
  addFailure.value = "";
  addOpen.value = true;
}
async function submitAdd() {
  if (adding.value) return;
  const keys = selectedPrincipals.value.filter(
    (key) => !existingKeys.value.has(key) && parsePrincipalKey(key).principal_id,
  );
  if (!keys.length) return;
  adding.value = true;
  addFailure.value = "";
  const succeeded: string[] = [];
  let failed = 0;
  let failure: unknown;
  for (const key of keys) {
    try {
      await grantAcl("SUBJECT", props.subjectId, parsePrincipalKey(key));
      succeeded.push(key);
    } catch (error) {
      failed += 1;
      failure = error;
    }
  }
  adding.value = false;
  if (succeeded.length) {
    selectedPrincipals.value = selectedPrincipals.value.filter((key) => !succeeded.includes(key));
    void invalidateMemberQueries(client, props.subjectId);
  }
  if (failed) {
    addFailure.value = t("subjectWorkspace.members.addPartial", {
      count: succeeded.length,
      failed,
    });
    notifyError(failure, t("common.operationFailed"));
    return;
  }
  ElMessage.success(t("subjectWorkspace.members.addSuccess", { count: succeeded.length }));
  addOpen.value = false;
}
async function removeMember(entry: AclEntry) {
  if (removingKey.value) return;
  const key = principalKey(entry.principal_type, entry.principal_id);
  const name = memberName(entry);
  const accepted = await confirm({
    title: t("subjectWorkspace.members.removeTitle"),
    description: removeDescription(entry, name),
    confirmText: t("subjectWorkspace.members.remove"),
    tone: "danger",
  });
  if (!accepted) return;
  removingKey.value = key;
  try {
    await revokeAcl("SUBJECT", props.subjectId, entry.principal_id, entry.principal_type);
    ElMessage.success(t("subjectWorkspace.members.removeSuccess", { name }));
    void invalidateMemberQueries(client, props.subjectId);
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    removingKey.value = "";
  }
}
function refreshMembers() {
  if (!membersQuery.isFetching.value) void membersQuery.refetch();
}
function personErrorMessage(error: unknown) {
  return normalizeError(error).message || t("subjectWorkspace.members.permissionFailed");
}
</script>

<template>
  <div class="members-workspace">
    <WorkspaceColumns
      fill-available
      :columns="['minmax(0, 1fr)', 'minmax(260px, 320px)']"
      :collapse="900"
    >
      <WorkSurface
        v-if="published.isError.value"
        data-span="full"
        density="compact"
        :title="t('subjectWorkspace.members.noPublishedServices')"
      >
        <p class="surface-note" role="alert">
          {{ t("common.loadFailed") }}
        </p>
        <Button type="button" size="sm" variant="outline" @click="published.refetch()">
          {{ t("common.refresh") }}
        </Button>
      </WorkSurface>
      <WorkSurface
        v-else-if="noPublishedService"
        data-span="full"
        density="compact"
        :title="t('subjectWorkspace.members.noPublishedServices')"
      >
        <p class="surface-note">{{ t("subjectWorkspace.members.noPublishedServicesHint") }}</p>
      </WorkSurface>

      <WorkSurface
        :title="t('subjectWorkspace.members.title')"
        :description="t('subjectWorkspace.members.subtitle')"
      >
        <template #actions>
          <Button type="button" @click="openAdd">
            <Plus :size="16" :stroke-width="1.75" aria-hidden="true" />
            {{ t("subjectWorkspace.members.add") }}
          </Button>
        </template>

        <div class="members-toolbar">
          <el-input
            v-model="keyword"
            clearable
            class="members-search"
            :placeholder="t('subjectWorkspace.members.search')"
            :aria-label="t('subjectWorkspace.members.search')"
          >
            <template #prefix>
              <Search :size="16" :stroke-width="1.75" aria-hidden="true" />
            </template>
          </el-input>
          <Button
            type="button"
            variant="outline"
            size="icon"
            :aria-label="t('common.refresh')"
            :title="t('common.refresh')"
            :disabled="membersQuery.isFetching.value"
            @click="refreshMembers"
          >
            <LoaderCircle
              v-if="membersQuery.isFetching.value"
              class="size-4 animate-spin"
              aria-hidden="true"
            />
            <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
          </Button>
        </div>

        <div v-if="membersQuery.isPending.value" class="members-skeleton" aria-busy="true">
          <div v-for="row in 4" :key="row" class="h-4 w-full animate-pulse rounded bg-muted" />
        </div>
        <CollectionFeedback
          v-else-if="membersQuery.isError.value && !members.length"
          kind="error"
          :title="t('subjectWorkspace.members.loadFailed')"
          :description="t('subjectWorkspace.members.loadFailedHint')"
        >
          <Button type="button" variant="outline" @click="membersQuery.refetch()">
            {{ t("common.refresh") }}
          </Button>
        </CollectionFeedback>
        <CollectionFeedback
          v-else-if="!filteredMembers.length"
          :kind="keyword.trim() ? 'filtered' : 'empty'"
          :title="
            t(
              keyword.trim()
                ? 'subjectWorkspace.members.filteredEmpty'
                : 'subjectWorkspace.members.empty',
            )
          "
          :description="
            t(
              keyword.trim()
                ? 'subjectWorkspace.members.filteredEmptyHint'
                : 'subjectWorkspace.members.emptyHint',
            )
          "
        />
        <template v-else>
          <div v-if="membersQuery.isError.value" class="members-stale" role="status">
            {{ t("subjectWorkspace.members.loadFailedHint") }}
          </div>
          <ul class="members-rows md:hidden" :aria-label="t('subjectWorkspace.members.title')">
            <li v-for="entry in filteredMembers" :key="entry.id">
              <div class="min-w-0">
                <div class="members-name">{{ memberName(entry) }}</div>
                <div class="members-meta">{{ memberType(entry) }} · {{ memberMeta(entry) }}</div>
                <div class="members-meta">
                  {{ entry.created_by_name || entry.created_by || "—" }} ·
                  {{ entry.created_at ? formatDateTime(entry.created_at) : "—" }}
                </div>
              </div>
              <el-button
                link
                type="danger"
                :disabled="removingKey === principalKey(entry.principal_type, entry.principal_id)"
                @click="removeMember(entry)"
                >{{ t("subjectWorkspace.members.remove") }}</el-button
              >
            </li>
          </ul>
          <el-table
            :data="filteredMembers"
            row-key="id"
            class="console-list-table hidden w-full md:block"
          >
            <el-table-column :label="t('subjectWorkspace.members.columnMember')" min-width="190">
              <template #default="{ row }">
                <ListIdentityCell
                  :label="memberName(asAclEntry(row))"
                  :identifier="memberMeta(asAclEntry(row))"
                />
              </template>
            </el-table-column>
            <el-table-column :label="t('subjectWorkspace.members.columnType')" width="90">
              <template #default="{ row }">
                <StatusBadge variant="tag">{{ memberType(asAclEntry(row)) }}</StatusBadge>
              </template>
            </el-table-column>
            <el-table-column :label="t('subjectWorkspace.members.columnGrantor')" min-width="110">
              <template #default="{ row }">
                <ListCellText :value="row.created_by_name || row.created_by || null" />
              </template>
            </el-table-column>
            <el-table-column :label="t('subjectWorkspace.members.columnGrantedAt')" width="150">
              <template #default="{ row }">
                <ListCellText
                  :value="row.created_at ? formatDateTime(row.created_at) : null"
                  class="tabular-nums"
                />
              </template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="84" align="right">
              <template #default="{ row }">
                <el-button
                  link
                  type="danger"
                  :disabled="removingKey === principalKey(row.principal_type, row.principal_id)"
                  :aria-label="
                    t('subjectWorkspace.members.removeNamed', { name: memberName(asAclEntry(row)) })
                  "
                  @click="removeMember(asAclEntry(row))"
                  >{{ t("subjectWorkspace.members.remove") }}</el-button
                >
              </template>
            </el-table-column>
          </el-table>
        </template>
      </WorkSurface>

      <WorkSurface :title="t('subjectWorkspace.members.permissionTitle')">
        <div class="permission-query">
          <label for="member-permission-person" class="text-xs text-[var(--ink-secondary)]">
            {{ t("subjectWorkspace.members.permissionPerson") }}
          </label>
          <el-select
            id="member-permission-person"
            :model-value="selectedUserId"
            filterable
            remote
            remote-show-suffix
            :remote-method="searchPersons"
            :loading="personSearching"
            :placeholder="t('subjectWorkspace.members.permissionPlaceholder')"
            :aria-label="t('subjectWorkspace.members.permissionPerson')"
            class="w-full"
            popper-class="members-query-popper"
            @update:model-value="selectPerson"
          >
            <el-option
              v-for="person in personOptions"
              :key="person.id"
              :label="userLabel(person)"
              :value="person.id"
            >
              <span class="flex min-w-0 items-center justify-between gap-3">
                <span class="min-w-0 truncate">{{ userLabel(person) }}</span>
                <span
                  v-if="userMeta(person)"
                  class="max-w-[50%] shrink-0 truncate text-xs text-muted-foreground"
                  >{{ userMeta(person) }}</span
                >
              </span>
            </el-option>
          </el-select>
          <p v-if="personSearchFailed" role="alert" class="text-xs text-[var(--status-danger)]">
            {{ personSearchErrorText() }}
          </p>

          <p v-if="!selectedUserId" class="surface-note">
            {{ t("subjectWorkspace.members.permissionHint") }}
          </p>
          <p v-else-if="personSubjectsQuery.isPending.value" class="surface-note" role="status">
            {{ t("subjectWorkspace.members.permissionLoading") }}
          </p>
          <div v-else-if="personSubjectsQuery.isError.value" class="members-problem">
            <p role="alert" class="surface-note">
              {{ personErrorMessage(personSubjectsQuery.error.value) }}
            </p>
            <Button
              type="button"
              size="sm"
              variant="outline"
              @click="personSubjectsQuery.refetch()"
            >
              {{ t("common.refresh") }}
            </Button>
          </div>
          <dl v-else class="permission-facts">
            <div>
              <dt>{{ t("subjectWorkspace.members.permissionResult") }}</dt>
              <dd>
                <StatusBadge :tone="canAsk ? 'success' : 'neutral'">{{
                  t(
                    canAsk
                      ? "subjectWorkspace.members.permissionCanAsk"
                      : "subjectWorkspace.members.permissionCannotAsk",
                  )
                }}</StatusBadge>
              </dd>
            </div>
            <div>
              <dt>{{ t("subjectWorkspace.members.permissionSource") }}</dt>
              <dd class="min-w-0 break-words">{{ canAsk ? askSources : "—" }}</dd>
            </div>
          </dl>
        </div>
      </WorkSurface>
    </WorkspaceColumns>

    <Dialog :open="addOpen" @update:open="addOpen = $event">
      <DialogContent class="w-[calc(100%-1.5rem)] max-w-lg gap-3 p-4 sm:p-5">
        <DialogHeader class="pr-5">
          <DialogTitle>{{ t("subjectWorkspace.members.addTitle") }}</DialogTitle>
          <DialogDescription>{{ t("subjectWorkspace.members.addHint") }}</DialogDescription>
        </DialogHeader>

        <div class="min-w-0">
          <el-select
            v-model="selectedPrincipals"
            multiple
            filterable
            remote
            :reserve-keyword="false"
            :remote-method="searchAddCandidates"
            :loading="addSearching"
            :teleported="false"
            :placeholder="t('subjectWorkspace.members.addPlaceholder')"
            :aria-label="t('subjectWorkspace.members.addPlaceholder')"
            class="members-add-select w-full min-w-0"
          >
            <template #label="{ label }">
              <span :title="label">{{ label }}</span>
            </template>
            <el-option-group
              v-if="addGroupOptions.length"
              :label="t('subjectWorkspace.members.addGroups')"
            >
              <el-option
                v-for="group in addGroupOptions"
                :key="principalKey('GROUP', group.id)"
                :label="groupName(group)"
                :title="groupName(group)"
                :value="principalKey('GROUP', group.id)"
                :disabled="existingKeys.has(principalKey('GROUP', group.id))"
              >
                <span class="flex min-w-0 items-center justify-between gap-3">
                  <span class="min-w-0 truncate">{{ groupName(group) }}</span>
                  <span class="max-w-[50%] shrink-0 truncate text-xs text-muted-foreground">
                    {{
                      existingKeys.has(principalKey("GROUP", group.id))
                        ? t("subjectWorkspace.members.addAlready")
                        : t("subjectWorkspace.members.memberCount", {
                            count: group.member_count ?? 0,
                          })
                    }}
                  </span>
                </span>
              </el-option>
            </el-option-group>
            <el-option-group
              v-if="addUserOptions.length"
              :label="t('subjectWorkspace.members.addUsers')"
            >
              <el-option
                v-for="user in addUserOptions"
                :key="principalKey('USER', user.id)"
                :label="userLabel(user)"
                :title="userLabel(user)"
                :value="principalKey('USER', user.id)"
                :disabled="existingKeys.has(principalKey('USER', user.id))"
              >
                <span class="flex min-w-0 items-center justify-between gap-3">
                  <span class="min-w-0 truncate">{{ userLabel(user) }}</span>
                  <span class="max-w-[50%] shrink-0 truncate text-xs text-muted-foreground">
                    {{
                      existingKeys.has(principalKey("USER", user.id))
                        ? t("subjectWorkspace.members.addAlready")
                        : userMeta(user)
                    }}
                  </span>
                </span>
              </el-option>
            </el-option-group>
          </el-select>
        </div>
        <p
          v-if="groupsQuery.isError.value || usersQuery.isError.value || addSearchFailed"
          role="alert"
          class="text-xs text-[var(--status-danger)]"
        >
          {{ t("common.loadFailed") }}
        </p>
        <p
          v-else-if="!addHasOptions && !addSearching && !groupsQuery.isPending.value"
          class="text-xs text-[var(--ink-secondary)]"
        >
          {{ t("subjectWorkspace.members.addNoOptions") }}
        </p>
        <p v-if="addFailure" role="alert" class="text-xs text-[var(--status-danger)]">
          {{ addFailure }}
        </p>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="adding" @click="addOpen = false">
            {{ t("common.cancel") }}
          </Button>
          <Button type="button" :disabled="adding || !selectedPrincipals.length" @click="submitAdd">
            <LoaderCircle v-if="adding" class="size-4 animate-spin" aria-hidden="true" />
            {{ t("subjectWorkspace.members.addConfirm") }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<style scoped>
.members-workspace {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.members-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.members-search {
  min-width: 180px;
  flex: 1 1 240px;
  max-width: 360px;
}
.members-skeleton {
  display: grid;
  gap: 12px;
  padding-block: 8px;
}
.members-stale {
  padding: 8px 12px;
  border-inline-start: 3px solid var(--status-warning-dot);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  color: var(--ink-primary);
  font-size: var(--font-size-support);
}
.members-rows > li {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
  padding: 10px 0;
  border-block-start: 1px solid var(--stroke-default);
}
.members-rows > li:first-child {
  border-block-start: 0;
}
.members-name {
  overflow-wrap: anywhere;
  font-weight: 500;
}
.members-meta {
  margin-block-start: 2px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.permission-query {
  display: grid;
  gap: 10px;
  min-width: 0;
}
.permission-facts {
  display: grid;
  gap: 12px;
  margin: 0;
}
.permission-facts > div {
  display: grid;
  gap: 4px;
}
.permission-facts dt {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.permission-facts dd {
  margin: 0;
  color: var(--ink-primary);
}
.members-workspace :deep(.identity-label) {
  overflow-wrap: anywhere;
}
.members-problem {
  display: grid;
  justify-items: start;
  gap: 8px;
}
</style>

<style>
/* The dialog is portaled to body, so the dropdown stays in the dialog's layout instead of floating over it. */
.members-add-select .ep-select__popper {
  position: static !important;
  inset: auto !important;
  width: 100% !important;
  max-width: 100%;
  margin-top: 6px;
}
.members-query-popper {
  max-width: min(420px, calc(100vw - 48px));
}
.members-query-popper .ep-select-dropdown__item > span {
  min-width: 0;
}
.members-query-popper .ep-select-dropdown__item > span > span:first-child,
.members-add-select .ep-select-dropdown__item > span > span:first-child,
.members-add-select .ep-select__selected-item .ep-select__tags-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.members-query-popper .ep-select-dropdown__item > span > span:nth-child(2),
.members-add-select .ep-select-dropdown__item > span > span:nth-child(2) {
  max-width: 50%;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
