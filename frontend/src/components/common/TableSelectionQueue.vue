<script setup lang="ts">
import { X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";

defineProps<{ items: { key: string; label: string }[]; hint: string; disabled?: boolean }>();
const emit = defineEmits<{ remove: [key: string] }>();
const { t } = useI18n();
</script>

<template>
  <section
    class="min-w-0 space-y-2 sm:border-l sm:border-border sm:pl-4"
    :aria-label="t('tableInfo.selectedTables')"
  >
    <h3 class="text-sm font-semibold" aria-live="polite">
      {{ t("tableInfo.importQueue", { count: items.length }) }}
    </h3>
    <p class="text-xs text-muted-foreground">{{ hint }}</p>
    <p v-if="!items.length" class="py-1 text-sm text-muted-foreground">
      {{ t("tableInfo.emptySelected") }}
    </p>
    <ul v-else class="max-h-32 divide-y divide-border overflow-y-auto sm:max-h-72">
      <li v-for="item in items" :key="item.key" class="flex min-w-0 items-center gap-2 py-1">
        <span class="min-w-0 flex-1 truncate font-mono text-xs" :title="item.label">{{
          item.label
        }}</span>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          :disabled="disabled"
          :aria-label="t('tableInfo.removeQueued', { name: item.label })"
          @click="emit('remove', item.key)"
        >
          <X :size="16" :stroke-width="1.75" aria-hidden="true" />
        </Button>
      </li>
    </ul>
  </section>
</template>
