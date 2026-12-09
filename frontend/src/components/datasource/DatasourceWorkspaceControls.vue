<script setup lang="ts">
import { Ellipsis, History, LoaderCircle, RefreshCw } from "@lucide/vue";
import { useMediaQuery } from "@vueuse/core";
import { nextTick, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";

defineProps<{ refreshing: boolean }>();
const emit = defineEmits<{ refresh: []; history: [] }>();
const { t } = useI18n();
const compact = useMediaQuery("(width < 1100px)");
const actionsTrigger = useTemplateRef<InstanceType<typeof Button>>("actionsTrigger");
let openHistoryOnClose = false;

function selectHistory() {
  openHistoryOnClose = true;
}

async function afterClose(event: Event) {
  if (!openHistoryOnClose) return;
  openHistoryOnClose = false;
  event.preventDefault();
  await nextTick();
  // Element Plus records the focused element as the drawer's return target.
  const opener = actionsTrigger.value?.$el;
  if (!(opener instanceof HTMLButtonElement) || !opener.isConnected) return;
  opener.focus();
  emit("history");
}
</script>

<template>
  <DropdownMenu v-if="compact">
    <DropdownMenuTrigger as-child>
      <Button
        ref="actionsTrigger"
        type="button"
        variant="outline"
        class="workspace-action-menu"
        :aria-busy="refreshing"
      >
        <LoaderCircle
          v-if="refreshing"
          :size="16"
          :stroke-width="1.75"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        <Ellipsis v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
        {{ t("common.actions") }}
      </Button>
    </DropdownMenuTrigger>
    <DropdownMenuContent align="start" :collision-padding="12" @close-auto-focus="afterClose">
      <DropdownMenuItem
        class="min-h-[var(--list-row-height)] cursor-pointer"
        :disabled="refreshing"
        @select="emit('refresh')"
      >
        <RefreshCw :stroke-width="1.75" aria-hidden="true" />
        {{ t("common.refresh") }}
      </DropdownMenuItem>
      <DropdownMenuItem
        class="min-h-[var(--list-row-height)] cursor-pointer"
        @select="selectHistory"
      >
        <History :stroke-width="1.75" aria-hidden="true" />
        {{ t("metadataSync.title") }}
      </DropdownMenuItem>
    </DropdownMenuContent>
  </DropdownMenu>
  <template v-else>
    <el-button round :icon="RefreshCw" :loading="refreshing" @click="emit('refresh')">
      {{ t("common.refresh") }}
    </el-button>
    <el-button round :icon="History" @click="emit('history')">
      {{ t("metadataSync.title") }}
    </el-button>
  </template>
</template>

<style scoped>
@media (width < 768px) {
  .workspace-action-menu {
    min-height: var(--list-row-height);
  }
}
</style>
