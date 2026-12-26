<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { refDebounced } from "@vueuse/core";
import { useQuery } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { LoaderCircle, Search } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { addUserGroupMembers } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import type { UserBrief } from "~/api/types";
import { searchUsers } from "~/api/user";
import { Button } from "~/components/ui/button";
import { Checkbox } from "~/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Input } from "~/components/ui/input";
import { Label } from "~/components/ui/label";
import { displayPersonName } from "./peopleFormat";

interface Props {
  modelValue: boolean;
  groupId: string;
  groupName: string;
  memberIds: string[];
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "added"): void;
}>();

const { t } = useI18n();
const idPrefix = useId();
const search = ref("");
const debounced = refDebounced(search, 300);
const appliedKeyword = computed(() => debounced.value.trim());
const searchPending = computed(() => search.value.trim() !== appliedKeyword.value);
const selected = ref<UserBrief[]>([]);
const adding = ref(false);

const memberIdSet = computed(() => new Set(props.memberIds));
const selectedIds = computed(() => new Set(selected.value.map((user) => user.id)));

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => {
    if (!value && adding.value) return;
    emit("update:modelValue", value);
  },
});

const {
  data: usersData,
  isFetching: usersFetching,
  isError: usersFailed,
  refetch: refetchUsers,
} = useQuery({
  queryKey: computed(() => peopleKeys.userSearch(appliedKeyword.value)),
  queryFn: ({ signal }) => searchUsers(appliedKeyword.value, signal),
  enabled: computed(() => props.modelValue && appliedKeyword.value.length > 0),
  meta: { inlineError: true },
});

const results = computed(() =>
  (usersData.value ?? []).filter((user) => !memberIdSet.value.has(user.id)),
);
const searching = computed(() => searchPending.value || usersFetching.value);

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    search.value = "";
    selected.value = [];
  },
);

function optionId(user: UserBrief): string {
  return `${idPrefix}-${user.id}`;
}

function toggle(user: UserBrief, checked: boolean) {
  if (checked) {
    if (!selectedIds.value.has(user.id)) selected.value = [...selected.value, user];
  } else {
    selected.value = selected.value.filter((item) => item.id !== user.id);
  }
}

async function submit() {
  if (!selected.value.length || adding.value) return;
  const ids = selected.value.map((user) => user.id);
  adding.value = true;
  try {
    await addUserGroupMembers(props.groupId, ids);
    toast.success(t("people.groups.membersAdded", { count: ids.length }));
    emit("added");
    visible.value = false;
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    adding.value = false;
  }
}

function close() {
  if (adding.value) return;
  visible.value = false;
}
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent class="max-h-[92dvh] w-[min(34rem,94vw)] gap-5 overflow-y-auto p-5 sm:p-6">
      <DialogHeader class="gap-1.5 pr-6">
        <DialogTitle>{{ t("people.groups.addMembersTitle", { name: groupName }) }}</DialogTitle>
        <DialogDescription>{{ t("people.groups.addMembersDescription") }}</DialogDescription>
      </DialogHeader>

      <div class="grid gap-3">
        <div class="relative">
          <Search
            :size="16"
            :stroke-width="1.75"
            class="add-member-search-icon"
            aria-hidden="true"
          />
          <Input
            v-model="search"
            class="pl-9"
            autocomplete="off"
            :aria-label="t('people.groups.addSearchPlaceholder')"
            :placeholder="t('people.groups.addSearchPlaceholder')"
          />
        </div>

        <p v-if="!search.trim()" class="add-member-hint">
          {{ t("people.groups.addSearchHint") }}
        </p>
        <p v-else-if="searching" role="status" class="add-member-status">
          <LoaderCircle
            :size="16"
            :stroke-width="1.75"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("people.groups.searching") }}
        </p>
        <div v-else-if="usersFailed" role="alert" class="add-member-failed">
          <span>{{ t("people.groups.searchFailed") }}</span>
          <Button type="button" variant="outline" size="sm" @click="refetchUsers()">
            {{ t("common.refresh") }}
          </Button>
        </div>
        <p v-else-if="!results.length" class="add-member-hint">
          {{ t("people.groups.noAddableUsers") }}
        </p>
        <ul v-else class="add-member-list">
          <li v-for="user in results" :key="user.id">
            <Checkbox
              :id="optionId(user)"
              :model-value="selectedIds.has(user.id)"
              :disabled="adding"
              @update:model-value="toggle(user, $event === true)"
            />
            <Label :for="optionId(user)" class="add-member-option">
              <span class="add-member-name">{{ displayPersonName(user) }}</span>
              <span class="add-member-login">{{ user.name }}</span>
            </Label>
          </li>
        </ul>
      </div>

      <DialogFooter class="gap-2 pt-1">
        <span v-if="selected.length" class="add-member-count" role="status">
          {{ t("people.groups.selectedMembers", { count: selected.length }) }}
        </span>
        <Button type="button" variant="outline" :disabled="adding" @click="close">
          {{ t("common.cancel") }}
        </Button>
        <Button
          type="button"
          :disabled="!selected.length || adding"
          :aria-busy="adding || undefined"
          @click="submit"
        >
          <LoaderCircle
            v-if="adding"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("people.groups.addAction") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.add-member-search-icon {
  position: absolute;
  top: 50%;
  left: 10px;
  transform: translateY(-50%);
  color: var(--ink-secondary);
  pointer-events: none;
}

.add-member-hint,
.add-member-status,
.add-member-failed {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.add-member-status,
.add-member-failed {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.add-member-failed {
  justify-content: space-between;
  color: var(--status-danger);
}

.add-member-list {
  display: flex;
  max-height: 15rem;
  flex-direction: column;
  margin: 0;
  padding: 0;
  overflow-y: auto;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  list-style: none;
}

.add-member-list li {
  display: flex;
  min-height: 44px;
  align-items: center;
  gap: 10px;
  padding: 6px 12px;
  border-block-end: 1px solid var(--stroke-default);
}

.add-member-list li:last-child {
  border-block-end: 0;
}

.add-member-option {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: baseline;
  gap: 8px;
  cursor: pointer;
}

.add-member-name {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.add-member-login {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.add-member-count {
  margin-inline-end: auto;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
</style>
