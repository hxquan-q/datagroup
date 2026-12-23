<script setup lang="ts">
import { Ellipsis, Info, Layers, PlugZap, Wrench } from "@lucide/vue";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { RouterLink } from "vue-router";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";

const props = defineProps<{ id: string; name: string }>();
const { t } = useI18n();
const basePath = computed(() => `/mcp-services/${encodeURIComponent(props.id)}`);
</script>

<template>
  <DropdownMenu>
    <DropdownMenuTrigger as-child>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        class="mcp-table-quick-nav-trigger"
        :aria-label="t('mcpService.directory.quickNav', { name })"
      >
        <Ellipsis :size="16" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </DropdownMenuTrigger>
    <DropdownMenuContent align="end" class="min-w-40">
      <DropdownMenuItem as-child>
        <RouterLink :to="basePath + '/basic'">
          <Info aria-hidden="true" />{{ t("mcpService.tab.basic") }}
        </RouterLink>
      </DropdownMenuItem>
      <DropdownMenuItem as-child>
        <RouterLink :to="basePath + '/connect'">
          <PlugZap aria-hidden="true" />{{ t("mcpService.tab.connect") }}
        </RouterLink>
      </DropdownMenuItem>
      <DropdownMenuItem as-child>
        <RouterLink :to="basePath + '/scope'">
          <Layers aria-hidden="true" />{{ t("mcpService.tab.dataScope") }}
        </RouterLink>
      </DropdownMenuItem>
      <DropdownMenuItem as-child>
        <RouterLink :to="basePath + '/tools'">
          <Wrench aria-hidden="true" />{{ t("mcpService.tab.tools") }}
        </RouterLink>
      </DropdownMenuItem>
    </DropdownMenuContent>
  </DropdownMenu>
</template>
