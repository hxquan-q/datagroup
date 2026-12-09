<script setup lang="ts">
import { Ellipsis, Pencil, Shield, Trash2 } from "@lucide/vue";
import { onBeforeUnmount, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { canManageSubject } from "~/api/permission";
import { normalizeError } from "~/api/error";
import { Button } from "~/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu";

const props = defineProps<{ id: string; name: string }>();
const emit = defineEmits<{ edit: []; authorize: []; delete: [] }>();
const { t } = useI18n();
const state = ref<"loading" | "allowed" | "denied" | "error">("loading");
let request: AbortController | undefined;

function cancelCheck() {
  request?.abort();
  request = undefined;
  state.value = "loading";
}

async function check(open: boolean) {
  cancelCheck();
  if (!open) return;
  const current = new AbortController();
  request = current;
  try {
    const allowed = await canManageSubject(props.id, current.signal);
    if (request === current) state.value = allowed ? "allowed" : "error";
  } catch (error) {
    if (request === current)
      state.value = normalizeError(error).status === 403 ? "denied" : "error";
  }
}

watch(() => props.id, cancelCheck);
onBeforeUnmount(cancelCheck);
</script>

<template>
  <DropdownMenu @update:open="check">
    <DropdownMenuTrigger as-child>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        class="subject-action-trigger"
        :aria-label="t('subject.directory.rowActions', { name })"
      >
        <Ellipsis :size="16" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </DropdownMenuTrigger>
    <DropdownMenuContent align="end" class="min-w-40">
      <template v-if="state === 'allowed'">
        <DropdownMenuItem @select="emit('edit')">
          <Pencil aria-hidden="true" />{{ t("common.edit") }}
        </DropdownMenuItem>
        <DropdownMenuItem @select="emit('authorize')">
          <Shield aria-hidden="true" />{{ t("permission.button") }}
        </DropdownMenuItem>
        <DropdownMenuSeparator />
        <DropdownMenuItem class="text-destructive" @select="emit('delete')">
          <Trash2 aria-hidden="true" />{{ t("common.delete") }}
        </DropdownMenuItem>
      </template>
      <div v-else class="px-2 py-1 text-xs text-[var(--ink-secondary)]" role="status">
        {{ t(`subject.directory.access.${state}`) }}
      </div>
    </DropdownMenuContent>
  </DropdownMenu>
</template>

<style scoped>
@media (width < 768px) {
  .subject-action-trigger {
    min-width: 44px;
    min-height: 44px;
  }
}
</style>
