<script setup lang="ts">
import { X } from "@lucide/vue";
import { ElMessage } from "element-plus";
import { ref, useId } from "vue";
import { useI18n } from "vue-i18n";
import { normalizeError, resolveErrorMessage } from "~/api/error";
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
import { tableKey, useTableImport } from "./useTableImport";

const props = defineProps<{ datasourceId: string; defaultSchema?: string }>();
const emit = defineEmits<{ added: [] }>();
const { t } = useI18n();
const id = useId();
const failure = ref("");
let opener: HTMLElement | null = null;
const {
  visible,
  schema,
  keyword,
  queue,
  selected,
  submitting,
  catalog,
  tables,
  addedKeys,
  matches,
  selectable,
  bulkState,
  toggleMatches,
  open,
  toggle,
  remove,
  submit,
} = useTableImport(
  () => props.datasourceId,
  () => props.defaultSchema,
);

function setOpen(value: boolean) {
  if (!submitting.value) visible.value = value;
}

async function addSelected() {
  failure.value = "";
  try {
    const result = await submit();
    if (!result) return;
    ElMessage.success(t("tableInfo.importResult", result));
    emit("added");
  } catch (error) {
    failure.value = resolveErrorMessage(normalizeError(error), t("tableInfo.addFailed"));
  }
}

defineExpose({
  open: () => {
    failure.value = "";
    opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    open();
  },
});
</script>

<template>
  <Dialog :open="visible" @update:open="setOpen">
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
          if (selected.length) event.preventDefault();
        }
      "
    >
      <DialogHeader class="pr-5">
        <DialogTitle>{{ t("tableInfo.addTable") }}</DialogTitle>
        <DialogDescription>{{ t("tableInfo.addTableHint") }}</DialogDescription>
      </DialogHeader>

      <p v-if="catalog.isPending.value" role="status" class="py-6 text-sm text-muted-foreground">
        {{ t("common.loading") }}
      </p>
      <div v-else-if="catalog.isError.value" class="flex items-center gap-3 py-5">
        <p role="alert" class="text-sm">{{ t("tableInfo.catalogFailed") }}</p>
        <Button variant="outline" @click="catalog.refetch()">{{ t("common.refresh") }}</Button>
      </div>
      <p v-else-if="!catalog.data.value?.schemas.length" class="py-6 text-sm text-muted-foreground">
        {{ t("tableInfo.noSchemas") }}
      </p>
      <div v-else class="grid gap-4 sm:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <section class="min-w-0 space-y-2" :aria-label="t('tableInfo.availableTables')">
          <h3 class="text-sm font-semibold">{{ t("tableInfo.availableTables") }}</h3>
          <div class="space-y-2">
            <label :for="id" class="text-xs text-muted-foreground">{{ t("common.schema") }}</label>
            <Select v-model="schema" :disabled="submitting">
              <SelectTrigger :id="id" class="w-full"
                ><SelectValue :placeholder="t('tableInfo.selectSchema')"
              /></SelectTrigger>
              <SelectContent>
                <SelectItem v-for="name in catalog.data.value?.schemas" :key="name" :value="name">{{
                  name
                }}</SelectItem>
              </SelectContent>
            </Select>
            <Input
              v-model="keyword"
              type="search"
              :placeholder="t('tableInfo.searchPlaceholder')"
              :aria-label="t('tableInfo.searchPlaceholder')"
            />
          </div>
          <label
            v-if="tables.isSuccess.value && matches.length"
            class="flex items-center gap-2 px-3 text-xs text-muted-foreground"
          >
            <Checkbox
              :model-value="bulkState"
              :disabled="submitting || !selectable.length"
              @update:model-value="toggleMatches($event === true)"
            />
            {{ t("tableInfo.selectMatches", { count: selectable.length }) }}
          </label>
          <div
            class="h-40 overflow-y-auto rounded-md border border-border sm:h-56"
            :aria-busy="tables.isPending.value"
          >
            <p
              v-if="tables.isPending.value"
              role="status"
              class="p-3 text-sm text-muted-foreground"
            >
              {{ t("common.loading") }}
            </p>
            <div v-else-if="tables.isError.value" class="space-y-2 p-3">
              <p role="alert" class="text-sm">{{ t("tableInfo.sourceTablesFailed") }}</p>
              <Button variant="outline" size="sm" @click="tables.refetch()">{{
                t("common.refresh")
              }}</Button>
            </div>
            <p v-else-if="!matches.length" class="p-3 text-sm text-muted-foreground">
              {{ keyword.trim() ? t("common.noSearchResults") : t("tableInfo.emptyList") }}
            </p>
            <ul v-else class="divide-y divide-border">
              <li v-for="table in matches" :key="table.name">
                <label class="flex cursor-pointer items-center gap-2 px-3 py-2 hover:bg-accent">
                  <Checkbox
                    :model-value="queue.has(tableKey({ schema, name: table.name }))"
                    :disabled="submitting || addedKeys.has(tableKey({ schema, name: table.name }))"
                    :aria-label="table.name"
                    @update:model-value="toggle(table.name, $event === true)"
                  />
                  <span class="min-w-0 flex-1">
                    <span class="block truncate font-mono text-xs" :title="table.name">{{
                      table.name
                    }}</span>
                    <span
                      v-if="table.comment"
                      class="block truncate text-xs text-muted-foreground"
                      :title="table.comment"
                      >{{ table.comment }}</span
                    >
                  </span>
                  <span
                    v-if="addedKeys.has(tableKey({ schema, name: table.name }))"
                    class="text-xs text-muted-foreground"
                    >{{ t("tableInfo.alreadyAdded") }}</span
                  >
                </label>
              </li>
            </ul>
          </div>
        </section>
        <section
          class="min-w-0 space-y-2 sm:border-l sm:border-border sm:pl-4"
          :aria-label="t('tableInfo.selectedTables')"
        >
          <h3 class="text-sm font-semibold" aria-live="polite">
            {{ t("tableInfo.importQueue", { count: selected.length }) }}
          </h3>
          <p class="text-xs text-muted-foreground">{{ t("tableInfo.importQueueHint") }}</p>
          <p v-if="!selected.length" class="py-2 text-sm text-muted-foreground">
            {{ t("tableInfo.emptySelected") }}
          </p>
          <ul v-else class="max-h-36 divide-y divide-border overflow-y-auto sm:max-h-72">
            <li v-for="item in selected" :key="tableKey(item)" class="flex items-center gap-2 py-1">
              <span
                class="min-w-0 flex-1 truncate font-mono text-xs"
                :title="item.schema + '.' + item.name"
                >{{ item.schema }}.{{ item.name }}</span
              >
              <Button
                variant="ghost"
                size="icon"
                :disabled="submitting"
                :aria-label="t('tableInfo.removeQueued', { name: item.schema + '.' + item.name })"
                @click="remove(item)"
                ><X aria-hidden="true"
              /></Button>
            </li>
          </ul>
        </section>
      </div>
      <p v-if="failure" role="alert" class="text-sm text-destructive">{{ failure }}</p>
      <DialogFooter>
        <Button variant="outline" :disabled="submitting" @click="setOpen(false)">{{
          t("common.cancel")
        }}</Button>
        <Button :disabled="submitting || !selected.length" @click="addSelected">
          {{
            submitting
              ? t("tableInfo.importing")
              : t("tableInfo.addSelectedCount", { count: selected.length })
          }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
