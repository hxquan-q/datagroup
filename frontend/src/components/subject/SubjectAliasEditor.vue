<script setup lang="ts">
import { nextTick, ref, useId } from "vue";
import { X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";

const aliases = defineModel<string[]>({ required: true });
const { t } = useI18n();
const aliasInput = ref("");
const aliasEditing = ref(false);
const aliasInputId = useId();
const addAliasId = useId();
defineExpose({ editing: aliasEditing });

async function startAlias() {
  aliasEditing.value = true;
  await nextTick();
  document.getElementById(aliasInputId)?.focus();
}

async function finishAlias({ add, refocus }: { add: boolean; refocus?: boolean }) {
  if (!aliasEditing.value) return;
  const value = aliasInput.value.trim();
  if (add && value && !aliases.value.includes(value)) aliases.value = [...aliases.value, value];
  aliasInput.value = "";
  aliasEditing.value = false;
  if (refocus) {
    await nextTick();
    document.getElementById(addAliasId)?.focus();
  }
}

function handleAliasKey(event: KeyboardEvent, add: boolean) {
  // Enter/Escape while choosing IME candidates belong to the input method, not this editor.
  event.stopPropagation();
  if (event.isComposing || event.keyCode === 229) return;
  event.preventDefault();
  void finishAlias({ add, refocus: true });
}

async function removeAlias(index: number, event: MouseEvent) {
  aliases.value = aliases.value.filter((_, i) => i !== index);
  if (event.detail === 0) {
    await nextTick();
    const nextIndex = Math.min(index, aliases.value.length - 1);
    const targetId = nextIndex < 0 ? addAliasId : `${addAliasId}-${nextIndex}`;
    document.getElementById(targetId)?.focus();
  }
}
</script>

<template>
  <div class="flex flex-wrap items-center gap-2">
    <span
      v-for="(alias, index) in aliases"
      :key="alias"
      class="inline-flex min-w-0 max-w-full items-center gap-1 rounded-control border border-[var(--stroke-default)] bg-[var(--surface-subtle)] pl-2 text-sm"
    >
      <span class="truncate" :title="alias">{{ alias }}</span>
      <Button
        :id="`${addAliasId}-${index}`"
        type="button"
        variant="ghost"
        size="icon"
        class="size-6 shrink-0 max-md:size-11"
        :aria-label="t('common.removeAlias', { alias })"
        :title="t('common.removeAlias', { alias })"
        @click="removeAlias(index, $event)"
      >
        <X :size="15" :stroke-width="1.75" aria-hidden="true" />
      </Button>
    </span>
    <Input
      v-if="aliasEditing"
      :id="aliasInputId"
      v-model="aliasInput"
      :aria-label="t('common.addAlias')"
      class="max-w-48"
      @keydown.enter="handleAliasKey($event, true)"
      @keydown.esc="handleAliasKey($event, false)"
      @blur="finishAlias({ add: true })"
    />
    <Button
      v-else
      :id="addAliasId"
      type="button"
      variant="outline"
      size="sm"
      class="max-md:min-h-11"
      @click="startAlias"
    >
      + {{ t("common.addAlias") }}
    </Button>
  </div>
</template>
