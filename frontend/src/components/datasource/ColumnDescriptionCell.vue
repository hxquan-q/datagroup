<script setup lang="ts">
import { BookOpenText } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import CopyButton from "~/components/common/CopyButton.vue";
import ListCellText from "~/components/common/ListCellText.vue";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "~/components/ui/dialog";

defineProps<{
  columnName: string;
  tableName: string;
  description?: string | null;
  open: boolean;
  standalone?: boolean;
}>();

const emit = defineEmits<{ "update:open": [value: boolean] }>();
const { t } = useI18n();
</script>

<template>
  <Dialog v-if="description?.trim()" :open="open" @update:open="emit('update:open', $event)">
    <DialogTrigger v-if="!standalone" as-child>
      <button
        type="button"
        class="description-trigger"
        :aria-label="t('column.viewDescriptionFor', { name: columnName })"
      >
        <ListCellText :value="description" />
        <BookOpenText :size="15" class="shrink-0" aria-hidden="true" />
      </button>
    </DialogTrigger>

    <DialogContent
      class="flex max-h-[calc(100dvh-1rem)] w-[calc(100vw-2rem)] max-w-xl flex-col p-4 sm:p-6"
    >
      <DialogHeader class="min-w-0 shrink-0 pr-6 text-left">
        <DialogTitle>{{ t("column.viewDescription") }}</DialogTitle>
        <DialogDescription class="max-h-[25dvh] overflow-y-auto font-mono [overflow-wrap:anywhere]">
          {{ tableName }} / {{ columnName }}
        </DialogDescription>
      </DialogHeader>

      <div
        tabindex="0"
        role="region"
        :aria-label="t('column.description')"
        class="description-body"
      >
        {{ description }}
      </div>

      <DialogFooter data-slot="dialog-footer" class="shrink-0 flex-row items-center justify-end">
        <CopyButton
          class="size-9!"
          :text="description"
          :label="t('common.copyNamed', { name: t('column.description') })"
        />
        <DialogClose as-child>
          <Button variant="outline">{{ t("common.close") }}</Button>
        </DialogClose>
      </DialogFooter>
    </DialogContent>
  </Dialog>
  <span v-else class="text-muted-foreground">{{ t("column.noDescription") }}</span>
</template>

<style scoped>
.description-trigger {
  display: flex;
  width: 100%;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: inherit;
  cursor: pointer;
  text-align: start;
}

.description-trigger > svg {
  color: var(--ink-secondary);
}

.description-trigger:hover,
.description-trigger:hover > svg {
  color: var(--brand-link);
  text-decoration: underline;
}

.description-body {
  min-width: 0;
  min-height: 0;
  max-height: 55dvh;
  overflow: auto;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--ep-fill-color-lighter);
  line-height: 1.65;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.description-trigger:focus-visible,
.description-body:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 2px;
}
</style>
