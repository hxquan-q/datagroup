<script setup lang="ts">
import { Download, Ellipsis, Pencil, Table2, Trash2 } from "@lucide/vue";
import { useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";

defineProps<{
  destination: RouteLocationRaw;
  name: string;
  exporting?: boolean;
}>();
const emit = defineEmits<{ edit: []; export: []; delete: [] }>();
const { t } = useI18n();
const trigger = useTemplateRef<InstanceType<typeof Button>>("trigger");
let pendingAction: "edit" | "delete" | undefined;

function afterClose(event: Event) {
  if (!pendingAction) return;
  event.preventDefault();
  trigger.value?.$el.focus();
  if (pendingAction === "edit") emit("edit");
  else emit("delete");
  pendingAction = undefined;
}
</script>

<template>
  <DropdownMenu>
    <DropdownMenuTrigger as-child>
      <Button
        ref="trigger"
        type="button"
        variant="ghost"
        size="icon"
        class="datasource-row-trigger"
        :aria-label="t('datasource.catalog.rowActions', { name })"
      >
        <Ellipsis :size="16" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </DropdownMenuTrigger>

    <DropdownMenuContent align="end" @close-auto-focus="afterClose">
      <DropdownMenuItem as-child>
        <RouterLink :to="destination"
          ><Table2 aria-hidden="true" />{{ t("datasource.tableManage") }}</RouterLink
        >
      </DropdownMenuItem>
      <DropdownMenuItem @select="pendingAction = 'edit'"
        ><Pencil aria-hidden="true" />{{ t("common.edit") }}</DropdownMenuItem
      >
      <DropdownMenuItem :disabled="exporting" @select="emit('export')"
        ><Download aria-hidden="true" />{{ t("semanticPackage.export.action") }}</DropdownMenuItem
      >
      <DropdownMenuSeparator />
      <DropdownMenuItem class="text-destructive" @select="pendingAction = 'delete'"
        ><Trash2 aria-hidden="true" />{{ t("common.delete") }}</DropdownMenuItem
      >
    </DropdownMenuContent>
  </DropdownMenu>
</template>

<style scoped>
@media (width < 768px) {
  .datasource-row-trigger {
    min-width: 44px;
    min-height: 44px;
  }
}
</style>
