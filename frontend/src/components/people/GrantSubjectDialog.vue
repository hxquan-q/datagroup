<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { allPages, notifyError } from "~/api/http";
import { grantAcl } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import { listSubjects } from "~/api/subject";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { Skeleton } from "~/components/ui/skeleton";
import { createDialogModel } from "./dialogModel";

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

const { t } = useI18n();
const selectedId = ref<string | undefined>(undefined);
const granting = ref(false);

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

const grantedSet = computed(() => new Set(props.grantedSubjectIds));
const availableSubjects = computed(() =>
  (subjectsData.value ?? [])
    .filter((subject) => !grantedSet.value.has(subject.id))
    .sort((left, right) => left.name.localeCompare(right.name)),
);
const selectedSubject = computed(() =>
  availableSubjects.value.find((subject) => subject.id === selectedId.value),
);
const allGranted = computed(() => {
  const subjects = subjectsData.value ?? [];
  return subjects.length > 0 && !availableSubjects.value.length;
});

watch(
  () => props.modelValue,
  (open) => {
    if (open) selectedId.value = undefined;
  },
);

function selectSubject(value: unknown) {
  selectedId.value = value == null ? undefined : String(value);
}

async function submit() {
  const subject = selectedSubject.value;
  if (!subject || granting.value) return;
  granting.value = true;
  try {
    await grantAcl("SUBJECT", subject.id, {
      principal_type: "GROUP",
      principal_id: props.groupId,
    });
    toast.success(t("people.groups.grantedNotice", { name: subject.name }));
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
    <DialogContent class="max-h-[92dvh] w-[min(32rem,94vw)] gap-5 overflow-y-auto p-5 sm:p-6">
      <DialogHeader class="gap-1.5 pr-6">
        <DialogTitle>{{ t("people.groups.grantTitle", { name: groupName }) }}</DialogTitle>
        <DialogDescription>{{ t("people.groups.grantDescription") }}</DialogDescription>
      </DialogHeader>

      <div class="grid gap-2">
        <div
          v-if="subjectsPending"
          class="grid gap-2"
          role="status"
          :aria-label="t('people.groups.grantLoading')"
        >
          <Skeleton class="h-5 w-2/3 motion-reduce:animate-none" aria-hidden="true" />
          <Skeleton class="h-8 w-full motion-reduce:animate-none" aria-hidden="true" />
        </div>
        <div v-else-if="subjectsFailed" role="alert" class="grant-failed">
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
        <p v-else-if="allGranted" class="grant-hint">
          {{ t("people.groups.grantAllGranted") }}
        </p>
        <p v-else-if="!availableSubjects.length" class="grant-hint">
          {{ t("people.groups.grantEmpty") }}
        </p>
        <template v-else>
          <span class="grant-label">{{ t("people.groups.grantSubjectLabel") }}</span>
          <Select
            :model-value="selectedId"
            :disabled="granting"
            @update:model-value="selectSubject"
          >
            <SelectTrigger :aria-label="t('people.groups.grantSubjectLabel')" class="w-full">
              <SelectValue :placeholder="t('people.groups.grantSelectPlaceholder')" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem
                v-for="subject in availableSubjects"
                :key="subject.id"
                :value="subject.id"
              >
                {{ subject.name }}
              </SelectItem>
            </SelectContent>
          </Select>
        </template>
      </div>

      <DialogFooter class="gap-2 pt-1">
        <Button type="button" variant="outline" :disabled="granting" @click="close">
          {{ t("common.cancel") }}
        </Button>
        <Button
          type="button"
          :disabled="!selectedSubject || granting"
          :aria-busy="granting || undefined"
          @click="submit"
        >
          <LoaderCircle
            v-if="granting"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("people.groups.grantAction") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.grant-label {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.grant-hint {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.grant-failed {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--status-danger);
  font-size: var(--font-size-support);
}
</style>
