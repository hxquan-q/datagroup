<script setup lang="ts">
import { ArrowUpRight, Ellipsis, Shield, Trash2 } from "@lucide/vue";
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

defineProps<{ destination: RouteLocationRaw; name: string; manageable: boolean }>();
const emit = defineEmits<{ authorize: []; delete: [] }>();
const { t } = useI18n();
</script>

<template>
  <DropdownMenu>
    <DropdownMenuTrigger as-child>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        class="mcp-directory-menu-trigger"
        :aria-label="t('mcpService.directory.rowActions', { name })"
      >
        <Ellipsis :size="16" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </DropdownMenuTrigger>
    <DropdownMenuContent align="end">
      <DropdownMenuItem as-child>
        <RouterLink :to="destination"
          ><ArrowUpRight aria-hidden="true" />{{ t("common.detail") }}</RouterLink
        >
      </DropdownMenuItem>
      <template v-if="manageable">
        <DropdownMenuItem @select="emit('authorize')"
          ><Shield aria-hidden="true" />{{ t("permission.button") }}</DropdownMenuItem
        >
        <DropdownMenuSeparator />
        <DropdownMenuItem class="text-destructive" @select="emit('delete')"
          ><Trash2 aria-hidden="true" />{{ t("common.delete") }}</DropdownMenuItem
        >
      </template>
    </DropdownMenuContent>
  </DropdownMenu>
</template>

<style scoped>
@media (width < 768px) {
  .mcp-directory-menu-trigger {
    min-width: 44px;
    min-height: 44px;
  }
}
</style>
