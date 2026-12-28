<script setup lang="ts">
import { computed, useTemplateRef } from "vue";
import { useMediaQuery } from "@vueuse/core";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";
import { Ellipsis, LoaderCircle } from "@lucide/vue";
import { useI18n } from "vue-i18n";

interface RowAction {
  label: string;
  run: () => void;
  inline?: boolean;
  danger?: boolean;
  disabled?: boolean;
  loading?: boolean;
}

const props = defineProps<{ actions: RowAction[] }>();
const { t } = useI18n();
const trigger = useTemplateRef<InstanceType<typeof Button>>("trigger");
let pending: RowAction | undefined;
function afterClose(event: Event) {
  if (!pending) return;
  event.preventDefault();
  trigger.value?.$el.focus();
  const action = pending;
  pending = undefined;
  action.run();
}

const compact = useMediaQuery("(width < 1280px)");
const inlineActions = computed(() =>
  compact.value ? [] : props.actions.filter((item) => item.inline),
);
const menuActions = computed(() =>
  compact.value ? props.actions : props.actions.filter((item) => !item.inline),
);
</script>

<template>
  <div class="table-actions" @click.stop>
    <Button
      v-for="action in inlineActions"
      :key="action.label"
      type="button"
      :variant="action.danger ? 'link-destructive' : 'link'"
      :disabled="action.disabled || action.loading"
      @click="action.run"
    >
      <LoaderCircle v-if="action.loading" class="animate-spin" aria-hidden="true" />
      {{ action.label }}
    </Button>
    <DropdownMenu v-if="menuActions.length">
      <DropdownMenuTrigger as-child>
        <Button
          ref="trigger"
          type="button"
          variant="ghost"
          size="icon"
          class="max-md:size-10"
          :aria-label="t('common.actions')"
        >
          <Ellipsis aria-hidden="true" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" @close-auto-focus="afterClose">
        <DropdownMenuItem
          v-for="action in menuActions"
          :key="action.label"
          :class="{ 'text-destructive': action.danger }"
          :disabled="action.disabled || action.loading"
          @select="pending = action"
        >
          {{ action.label }}
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  </div>
</template>
