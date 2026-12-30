<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { allPages, notifyError } from "~/api/http";
import { batchGrantSubjects } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import { listSubjects } from "~/api/subject";
import SegmentedTabs from "~/components/common/SegmentedTabs.vue";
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
import { Skeleton } from "~/components/ui/skeleton";
import { createDialogModel } from "./dialogModel";
import { computeGrantDiff, filterGrantSubjects } from "./peopleFormat";

interface Props {
  modelValue: boolean;
  groupId: string;
  groupName: string;
  grantedSubjectIds: string[];
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "granted"): void;
}>();

/** Maximum grant or revoke entries accepted by one batch request. */
const GRANT_BATCH_LIMIT = 500;

const { t } = useI18n();
const idPrefix = useId();
const granting = ref(false);
const search = ref("");
const filterMode = ref("all");
const baselineIds = ref<string[]>([]);
const checkedIds = ref<string[]>([]);

const { visible, closeAfterSuccess, close } = createDialogModel({
  open: () => props.modelValue,
  busy: () => granting.value,
  update: (value) => emit("update:modelValue", value),
});

const {
  data: subjectsData,
  isPending: subjectsPending,
  isError: subjectsFailed,
  isFetching: subjectsFetching,
  refetch: refetchSubjects,
} = useQuery({
  queryKey: peopleKeys.subjectOptions(),
  queryFn: ({ signal }) => allPages((page) => listSubjects(page, 100, undefined, signal)),
  enabled: computed(() => props.modelValue),
  staleTime: 60_000,
  meta: { inlineError: true },
});

const checkedSet = computed(() => new Set(checkedIds.value));
const grantedSet = computed(() => new Set(baselineIds.value));
const diff = computed(() => computeGrantDiff(baselineIds.value, checkedIds.value));
const toGrantIds = computed(() => diff.value.grantIds);
const toRevokeIds = computed(() => diff.value.revokeIds);
const dirty = computed(() => toGrantIds.value.length + toRevokeIds.value.length > 0);
const exceedsLimit = computed(
  () => toGrantIds.value.length > GRANT_BATCH_LIMIT || toRevokeIds.value.length > GRANT_BATCH_LIMIT,
);

const filterTabs = computed(() => [
  { key: "all", label: t("people.groups.grantFilterAll") },
  { key: "available", label: t("people.groups.grantFilterAvailable") },
  { key: "granted", label: t("people.groups.grantFilterGranted") },
]);

const allSubjects = computed(() =>
  [...(subjectsData.value ?? [])].sort(
    (left, right) => left.name.localeCompare(right.name) || left.id.localeCompare(right.id),
  ),
);

const filteredSubjects = computed(() =>
  filterGrantSubjects(allSubjects.value, baselineIds.value, filterMode.value, search.value),
);

const emptyMessage = computed(() => {
  if (search.value.trim()) return t("people.groups.grantNoMatch");
  if (filterMode.value === "available") return t("people.groups.grantEmptyAvailable");
  if (filterMode.value === "granted") return t("people.groups.grantEmptyGranted");
  return t("people.groups.grantEmpty");
});

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    baselineIds.value = [...props.grantedSubjectIds];
    checkedIds.value = [...props.grantedSubjectIds];
    search.value = "";
    filterMode.value = "all";
  },
  { immediate: true },
);

function optionId(id: string): string {
  return `${idPrefix}-${id}`;
}

function setChecked(id: string, checked: boolean) {
  if (checked) {
    if (!checkedSet.value.has(id)) checkedIds.value = [...checkedIds.value, id];
  } else {
    checkedIds.value = checkedIds.value.filter((item) => item !== id);
  }
}

function selectFiltered() {
  const next = new Set(checkedIds.value);
  for (const subject of filteredSubjects.value) next.add(subject.id);
  checkedIds.value = [...next];
}

function clearFiltered() {
  const removed = new Set(filteredSubjects.value.map((subject) => subject.id));
  checkedIds.value = checkedIds.value.filter((id) => !removed.has(id));
}

async function submit() {
  if (!dirty.value || exceedsLimit.value || granting.value) return;
  granting.value = true;
  try {
    await batchGrantSubjects({
      resource_type: "SUBJECT",
      principal_type: "GROUP",
      principal_id: props.groupId,
      grant_subject_ids: [...toGrantIds.value],
      revoke_subject_ids: [...toRevokeIds.value],
    });
    toast.success(t("people.groups.grantUpdatedNotice"));
    emit("granted");
    closeAfterSuccess();
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    granting.value = false;
  }
}
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      class="flex max-h-[86dvh] w-[min(44rem,94vw)] max-w-none flex-col gap-4 overflow-hidden p-5 sm:p-6"
    >
      <DialogHeader class="shrink-0 gap-1.5 pr-6">
        <DialogTitle>{{ t("people.groups.grantTitle", { name: groupName }) }}</DialogTitle>
        <DialogDescription>{{ t("people.groups.grantDescription") }}</DialogDescription>
      </DialogHeader>

      <div class="flex min-h-0 flex-1 flex-col gap-3">
        <Input
          v-model="search"
          :placeholder="t('people.groups.grantSearchPlaceholder')"
          :aria-label="t('people.groups.grantSearchPlaceholder')"
          autocomplete="off"
        />

        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="w-72 max-w-full">
            <SegmentedTabs v-model="filterMode" :tabs="filterTabs" />
          </div>
          <div class="flex flex-wrap items-center gap-3">
            <Button
              type="button"
              variant="link"
              size="sm"
              :disabled="!filteredSubjects.length || granting"
              @click="selectFiltered"
            >
              {{ t("people.groups.grantSelectFiltered") }}
            </Button>
            <Button
              type="button"
              variant="link"
              size="sm"
              :disabled="!filteredSubjects.length || granting"
              @click="clearFiltered"
            >
              {{ t("people.groups.grantClearFiltered") }}
            </Button>
          </div>
        </div>

        <div
          class="flex min-h-[14rem] flex-1 flex-col overflow-y-auto rounded-control border border-[var(--stroke-default)]"
          role="group"
          :aria-label="t('people.groups.grantDialogLabel')"
        >
          <div
            v-if="subjectsPending"
            class="grid gap-3 p-4"
            role="status"
            :aria-label="t('people.groups.grantLoading')"
          >
            <Skeleton
              v-for="index in 4"
              :key="index"
              class="h-9 w-full motion-reduce:animate-none"
              aria-hidden="true"
            />
          </div>
          <div
            v-else-if="subjectsFailed"
            role="alert"
            class="flex flex-wrap items-center justify-between gap-2 p-4 text-xs text-[var(--status-danger)]"
          >
            <span>{{ t("people.groups.grantFailed") }}</span>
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
          <p
            v-else-if="!filteredSubjects.length"
            class="m-0 px-4 py-10 text-center text-xs text-[var(--ink-secondary)]"
          >
            {{ emptyMessage }}
          </p>
          <ul v-else class="grant-option-list">
            <li v-for="subject in filteredSubjects" :key="subject.id">
              <label :for="optionId(subject.id)" class="grant-option">
                <Checkbox
                  :id="optionId(subject.id)"
                  :model-value="checkedSet.has(subject.id)"
                  :disabled="granting"
                  @update:model-value="setChecked(subject.id, $event === true)"
                />
                <span class="grant-option-text">
                  <span class="grant-option-title">
                    <span class="grant-option-name" :title="subject.name">{{ subject.name }}</span>
                    <span v-if="grantedSet.has(subject.id)" class="grant-option-tag">
                      {{ t("people.groups.grantedTag") }}
                    </span>
                  </span>
                  <span v-if="subject.datasource_name" class="grant-option-source">
                    {{ subject.datasource_name }}
                  </span>
                </span>
              </label>
            </li>
          </ul>
        </div>
      </div>

      <DialogFooter
        class="shrink-0 flex-row flex-wrap items-center justify-between gap-2 sm:justify-between"
      >
        <span
          role="status"
          class="flex min-w-0 flex-wrap gap-x-3 gap-y-1 text-xs text-[var(--ink-secondary)]"
        >
          <span>{{ t("people.groups.grantSelectedCount", { count: checkedIds.length }) }}</span>
          <span v-if="dirty">
            {{
              t("people.groups.grantChangesSummary", {
                grant: toGrantIds.length,
                revoke: toRevokeIds.length,
              })
            }}
          </span>
          <span v-if="exceedsLimit" class="text-[var(--status-danger)]">
            {{ t("people.groups.grantLimitExceeded", { max: GRANT_BATCH_LIMIT }) }}
          </span>
        </span>
        <div class="flex items-center gap-2">
          <Button type="button" variant="outline" :disabled="granting" @click="close">
            {{ t("common.cancel") }}
          </Button>
          <Button
            type="button"
            :disabled="!dirty || exceedsLimit || granting"
            :aria-busy="granting || undefined"
            @click="submit"
          >
            <LoaderCircle
              v-if="granting"
              class="animate-spin motion-reduce:animate-none"
              aria-hidden="true"
            />
            {{ t("people.groups.grantSaveAction") }}
          </Button>
        </div>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.grant-option-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.grant-option-list li {
  border-block-end: 1px solid var(--stroke-default);
}

.grant-option-list li:last-child {
  border-block-end: 0;
}

.grant-option {
  display: flex;
  min-height: 52px;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  cursor: pointer;
}

.grant-option:hover {
  background: var(--surface-subtle);
}

.grant-option:has(:focus-visible) {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.grant-option-text {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.grant-option-title {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 8px;
}

.grant-option-name {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.grant-option-tag,
.grant-option-source {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 16px;
}

.grant-option-tag {
  flex: none;
}

.grant-option-source {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
