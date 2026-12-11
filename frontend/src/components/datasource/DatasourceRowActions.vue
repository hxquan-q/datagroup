<script setup lang="ts">
import { Download, Ellipsis, LoaderCircle, Pencil, Shield, Table2, Trash2 } from "@lucide/vue";
import { ref } from "vue";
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
import { useDatasourceEditAccess } from "~/composables/useDatasourceTables";

const props = defineProps<{
  id: string;
  destination: RouteLocationRaw;
  name: string;
  exporting?: boolean;
}>();
const emit = defineEmits<{ edit: []; authorize: []; export: []; delete: [] }>();
const { t } = useI18n();
const open = ref(false);
// Export needs EDIT; the check runs when the menu opens, so the list loads no per-row requests.
const { query: access, editable } = useDatasourceEditAccess(() => (open.value ? props.id : ""));
</script>

<template>
  <DropdownMenu v-model:open="open">
    <DropdownMenuTrigger as-child>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        class="datasource-row-trigger"
        :aria-label="t('datasource.catalog.rowActions', { name })"
      >
        <Ellipsis :size="16" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </DropdownMenuTrigger>

    <DropdownMenuContent align="end">
      <DropdownMenuItem as-child>
        <RouterLink :to="destination"
          ><Table2 aria-hidden="true" />{{ t("datasource.tableManage") }}</RouterLink
        >
      </DropdownMenuItem>
      <DropdownMenuItem @select="emit('edit')"
        ><Pencil aria-hidden="true" />{{ t("common.edit") }}</DropdownMenuItem
      >
      <DropdownMenuItem @select="emit('authorize')"
        ><Shield aria-hidden="true" />{{ t("permission.button") }}</DropdownMenuItem
      >
      <DropdownMenuItem v-if="access.isFetching.value" disabled
        ><LoaderCircle class="animate-spin motion-reduce:animate-none" aria-hidden="true" />{{
          t("semanticPackage.export.action")
        }}</DropdownMenuItem
      >
      <DropdownMenuItem v-else-if="editable" :disabled="exporting" @select="emit('export')"
        ><Download aria-hidden="true" />{{ t("semanticPackage.export.action") }}</DropdownMenuItem
      >
      <DropdownMenuSeparator />
      <DropdownMenuItem class="text-destructive" @select="emit('delete')"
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
