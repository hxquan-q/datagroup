<script setup lang="ts">
import { Ellipsis, Pencil, Shield, Table2, Trash2 } from "@lucide/vue";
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

defineProps<{ destination: RouteLocationRaw; name: string }>();
const emit = defineEmits<{ edit: []; authorize: []; delete: [] }>();
const { t } = useI18n();
</script>

<template>
  <DropdownMenu>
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
