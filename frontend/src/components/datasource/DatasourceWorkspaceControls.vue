<script setup lang="ts">
import {
  ChevronDown,
  Download,
  Ellipsis,
  FileUp,
  History,
  LoaderCircle,
  RefreshCw,
} from "@lucide/vue";
import { useMediaQuery } from "@vueuse/core";
import { nextTick, useTemplateRef } from "vue";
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
  refreshing: boolean;
  /** Offers the semantic package actions, which need EDIT on the data source. */
  editable?: boolean;
  exporting?: boolean;
  importTo: RouteLocationRaw;
}>();
const emit = defineEmits<{ refresh: []; history: []; export: [] }>();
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
      <template v-if="editable">
        <DropdownMenuSeparator />
        <DropdownMenuItem
          class="min-h-[var(--list-row-height)] cursor-pointer"
          :disabled="exporting"
          @select="emit('export')"
        >
          <Download :stroke-width="1.75" aria-hidden="true" />
          {{ t("semanticPackage.export.action") }}
        </DropdownMenuItem>
        <DropdownMenuItem as-child class="min-h-[var(--list-row-height)] cursor-pointer">
          <RouterLink :to="importTo">
            <FileUp :stroke-width="1.75" aria-hidden="true" />
            {{ t("semanticPackage.import.toSource") }}
          </RouterLink>
        </DropdownMenuItem>
      </template>
    </DropdownMenuContent>
  </DropdownMenu>
  <template v-else>
    <Button type="button" variant="outline" :disabled="refreshing" @click="emit('refresh')">
      <LoaderCircle
        v-if="refreshing"
        class="animate-spin motion-reduce:animate-none"
        aria-hidden="true"
      />
      <RefreshCw v-else :size="16" :stroke-width="1.75" aria-hidden="true" />
      {{ t("common.refresh") }}
    </Button>
    <Button type="button" variant="outline" @click="emit('history')">
      <History :size="16" :stroke-width="1.75" aria-hidden="true" />
      {{ t("metadataSync.title") }}
    </Button>
    <DropdownMenu v-if="editable">
      <DropdownMenuTrigger as-child>
        <Button type="button" variant="outline" :aria-busy="exporting || undefined">
          <LoaderCircle
            v-if="exporting"
            :size="16"
            :stroke-width="1.75"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("semanticPackage.title") }}
          <ChevronDown :size="16" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" :collision-padding="12">
        <DropdownMenuItem class="cursor-pointer" :disabled="exporting" @select="emit('export')">
          <Download :stroke-width="1.75" aria-hidden="true" />
          {{ t("semanticPackage.export.action") }}
        </DropdownMenuItem>
        <DropdownMenuItem as-child class="cursor-pointer">
          <RouterLink :to="importTo">
            <FileUp :stroke-width="1.75" aria-hidden="true" />
            {{ t("semanticPackage.import.toSource") }}
          </RouterLink>
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  </template>
</template>

<style scoped>
@media (width < 768px) {
  .workspace-action-menu {
    min-height: var(--list-row-height);
  }
}
</style>
