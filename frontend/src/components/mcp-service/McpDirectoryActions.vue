<script setup lang="ts">
import { Ellipsis, Trash2 } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";

defineProps<{ name: string }>();
const emit = defineEmits<{ delete: [] }>();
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
      <DropdownMenuItem class="text-destructive" @select="emit('delete')"
        ><Trash2 aria-hidden="true" />{{ t("common.delete") }}</DropdownMenuItem
      >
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
