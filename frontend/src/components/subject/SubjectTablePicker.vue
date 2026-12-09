<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useQuery, useQueryClient } from "@tanstack/vue-query";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { getSchemas } from "~/api/datasource";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { addTableToSubject, getAvailableTables, type SubjectAvailableTableVO } from "~/api/subject";
import { invalidateSubjectLinks } from "./subject-table-cache";
import { subjectKeys } from "~/api/query-keys";
import TableSelectionQueue from "~/components/common/TableSelectionQueue.vue";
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
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { linkSubjectTables } from "./subject-table-linking";

const props = defineProps<{ subjectId: string; datasourceId: string; editable: boolean }>();
const open = defineModel<boolean>({ required: true });
const { t } = useI18n();
const client = useQueryClient();
const schemaId = useId();
const searchId = useId();
const browser = ref("");
const keyword = ref("");
const selection = ref(new Map<string, SubjectAvailableTableVO>());
const completed = ref(new Set<string>());
const queue = computed(() =>
  [...selection.value.values()].map((item) => ({
    key: item.table_id,
    label: [item.schema, item.table_name].filter(Boolean).join("."),
  })),
);
const submitting = ref(false);
const failure = ref("");
const progress = ref<{ added: number; skipped: number } | null>(null);
let opener: HTMLElement | null = null;

const catalog = useQuery({
  queryKey: computed(() => ["subject-picker-schemas", props.datasourceId] as const),
  queryFn: ({ signal, queryKey: [, id] }) => getSchemas(id, signal),
  enabled: computed(() => open.value && props.editable && Boolean(props.datasourceId)),
  meta: { inlineError: true },
  staleTime: 0,
});
const available = useQuery({
  queryKey: computed(
    () => [...subjectKeys.availableTables(props.subjectId), browser.value] as const,
  ),
  queryFn: ({ signal, queryKey: [, subjectId, , schema] }) =>
    getAvailableTables(subjectId, schema, signal),
  enabled: computed(() => open.value && props.editable && Boolean(browser.value)),
  meta: { inlineError: true },
  staleTime: 0,
});
const matches = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  return (available.data.value ?? []).filter(
    (item) =>
      !completed.value.has(item.table_id) &&
      (!q ||
        item.table_name.toLowerCase().includes(q) ||
        item.description?.toLowerCase().includes(q)),
  );
});

const bulk = computed(() => {
  const count = matches.value.filter((item) => selection.value.has(item.table_id)).length;
  return count === 0 ? false : count < matches.value.length ? "indeterminate" : true;
});

watch(open, (value) => {
  if (!value) return;
  opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  selection.value.clear();
  completed.value.clear();
  browser.value = "";
  keyword.value = "";
  failure.value = "";
  progress.value = null;
});
watch([open, () => catalog.data.value], ([visible, options]) => {
  if (visible && options?.length && !options.includes(browser.value)) {
    browser.value = options[0] ?? "";
  }
});
watch(browser, () => {
  keyword.value = "";
});

function toggle(item: SubjectAvailableTableVO, checked: boolean) {
  if (submitting.value || !props.editable) return;
  if (checked) {
    selection.value.set(item.table_id, { ...item, schema: item.schema || browser.value });
  } else {
    selection.value.delete(item.table_id);
  }
}

function setOpen(value: boolean) {
  if (!submitting.value) open.value = value;
}

async function submit() {
  if (!props.editable || submitting.value || !selection.value.size) return;
  submitting.value = true;
  failure.value = "";
  progress.value = null;
  const subjectId = props.subjectId;
  const snapshot = [...selection.value.values()];
  try {
    const result = await linkSubjectTables(snapshot, async (item) => {
      try {
        await addTableToSubject(subjectId, { table_id: item.table_id });
        return "linked";
      } catch (error) {
        if (normalizeError(error).code === "SM005") return "already-linked";
        throw error;
      }
    });
    for (const item of [...result.linked, ...result.alreadyLinked]) {
      selection.value.delete(item.table_id);
      completed.value.add(item.table_id);
    }
    const counts = { added: result.linked.length, skipped: result.alreadyLinked.length };
    if (counts.added || counts.skipped || !result.ok) {
      void invalidateSubjectLinks(client, subjectId);
    }
    if (!result.ok) {
      failure.value = resolveErrorMessage(
        normalizeError(result.error),
        t("common.operationFailed"),
      );
      if (counts.added || counts.skipped) progress.value = counts;
      return;
    }
    ElMessage.success(t("subject.linkedTables.result", counts));
    open.value = false;
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="setOpen">
    <DialogContent
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-3xl gap-3 overflow-y-auto p-4 sm:p-5"
      @close-auto-focus="
        (event) => {
          if (opener?.isConnected) {
            event.preventDefault();
            opener.focus();
          }
        }
      "
      @pointer-down-outside="
        (event) => {
          if (selection.size || submitting) event.preventDefault();
        }
      "
    >
      <DialogHeader class="pr-5 text-left">
        <DialogTitle>{{ t("subject.addTable") }}</DialogTitle>
        <DialogDescription>{{ t("subject.addTableHint") }}</DialogDescription>
      </DialogHeader>

      <div class="grid min-w-0 gap-4 sm:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <section class="min-w-0 space-y-2" :aria-label="t('tableInfo.availableTables')">
          <h3 class="text-sm font-semibold">{{ t("tableInfo.availableTables") }}</h3>
          <p v-if="!editable" role="status" class="text-sm text-muted-foreground">
            {{ t("subject.linkedTables.accessNeeded") }}
          </p>
          <p
            v-else-if="catalog.isPending.value"
            role="status"
            class="py-4 text-sm text-muted-foreground"
          >
            {{ t("common.loading") }}
          </p>
          <div v-else-if="catalog.isError.value" class="flex flex-wrap items-center gap-3 py-3">
            <p role="alert" class="text-sm">
              {{
                t(
                  normalizeError(catalog.error.value).status === 403
                    ? "subject.linkedTables.sourceDenied"
                    : "tableInfo.catalogFailed",
                )
              }}
            </p>
            <Button type="button" variant="outline" @click="catalog.refetch()">{{
              t("common.refresh")
            }}</Button>
          </div>
          <p v-else-if="!catalog.data.value?.length" class="py-4 text-sm text-muted-foreground">
            {{ t("tableInfo.noSchemas") }}
          </p>
          <template v-else>
            <div class="grid min-w-0 grid-cols-[minmax(0,2fr)_minmax(0,3fr)] gap-2 self-start">
              <div class="min-w-0 space-y-1">
                <label :for="schemaId" class="block text-xs font-medium text-muted-foreground">{{
                  t("common.schema")
                }}</label>
                <Select v-model="browser" :disabled="submitting">
                  <SelectTrigger
                    :id="schemaId"
                    class="w-full min-w-0"
                    :aria-label="t('common.schema')"
                  >
                    <SelectValue :placeholder="t('tableInfo.selectSchema')" />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem v-for="name in catalog.data.value" :key="name" :value="name">{{
                      name
                    }}</SelectItem>
                  </SelectContent>
                </Select>
              </div>
              <div class="min-w-0 space-y-1">
                <label :for="searchId" class="block text-xs font-medium text-muted-foreground">{{
                  t("common.search")
                }}</label>
                <Input
                  :id="searchId"
                  v-model="keyword"
                  type="search"
                  class="min-w-0"
                  :disabled="submitting"
                  :placeholder="t('subject.linkedTables.pickerSearch')"
                  :aria-label="t('tableInfo.searchPlaceholder')"
                />
              </div>
            </div>
            <label
              v-if="available.isSuccess.value && matches.length"
              class="flex min-h-8 items-center gap-2 px-2 text-xs text-muted-foreground"
            >
              <Checkbox
                :model-value="bulk"
                :disabled="submitting"
                @update:model-value="
                  (state) => matches.forEach((row) => toggle(row, state === true))
                "
              />
              {{ t("tableInfo.selectMatches", { count: matches.length }) }}
            </label>
            <div
              class="h-40 overflow-y-auto rounded-md border border-border sm:h-60"
              :aria-busy="available.isPending.value"
            >
              <p
                v-if="available.isPending.value"
                role="status"
                class="p-3 text-sm text-muted-foreground"
              >
                {{ t("common.loading") }}
              </p>
              <div v-else-if="available.isError.value" class="space-y-2 p-3">
                <p role="alert" class="text-sm">{{ t("tableInfo.sourceTablesFailed") }}</p>
                <Button type="button" variant="outline" size="sm" @click="available.refetch()">{{
                  t("common.refresh")
                }}</Button>
              </div>
              <p v-else-if="!matches.length" class="p-3 text-sm text-muted-foreground">
                {{
                  t(keyword.trim() ? "common.noSearchResults" : "subject.linkedTables.noAvailable")
                }}
              </p>
              <ul v-else class="divide-y divide-border">
                <li v-for="item in matches" :key="item.table_id">
                  <label
                    class="flex min-h-10 cursor-pointer items-center gap-2 px-3 py-2 hover:bg-accent"
                  >
                    <Checkbox
                      :model-value="selection.has(item.table_id)"
                      :disabled="submitting"
                      :aria-label="item.table_name"
                      @update:model-value="toggle(item, $event === true)"
                    />
                    <span class="min-w-0 flex-1">
                      <span class="block truncate font-mono text-xs" :title="item.table_name">{{
                        item.table_name
                      }}</span>
                      <span
                        v-if="item.description"
                        class="block truncate text-xs text-muted-foreground"
                        :title="item.description"
                        >{{ item.description }}</span
                      >
                    </span>
                  </label>
                </li>
              </ul>
            </div>
          </template>
        </section>
        <TableSelectionQueue
          :items="queue"
          :hint="t('subject.linkedTables.queueHint')"
          :disabled="submitting || !editable"
          @remove="selection.delete($event)"
        />
      </div>
      <div v-if="failure" role="alert" class="space-y-1 text-sm text-destructive">
        <p>{{ failure }}</p>
        <p v-if="progress">{{ t("subject.linkedTables.result", progress) }}</p>
      </div>
      <DialogFooter>
        <Button type="button" variant="outline" :disabled="submitting" @click="setOpen(false)">{{
          t("common.cancel")
        }}</Button>
        <Button type="button" :disabled="submitting || !editable || !queue.length" @click="submit">
          {{
            submitting
              ? t("common.loading")
              : queue.length
                ? t("tableInfo.addSelectedCount", { count: queue.length })
                : t("tableInfo.addSelected")
          }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
