<script setup lang="ts">
import { Button } from "~/components/ui/button";
import { nextTick, ref } from "vue";
import type { InputInstance } from "element-plus";
import { useI18n } from "vue-i18n";

const aliases = defineModel<string[]>({ required: true });
const { t } = useI18n();
const draft = ref("");
const editing = ref(false);
const inputRef = ref<InputInstance>();

function confirmDraft() {
  const alias = draft.value.trim();
  if (alias && !aliases.value.includes(alias)) aliases.value = [...aliases.value, alias];
  editing.value = false;
  draft.value = "";
}

function startEditing() {
  editing.value = true;
  nextTick(() => inputRef.value?.focus());
}

function remove(alias: string) {
  aliases.value = aliases.value.filter((item) => item !== alias);
}
</script>

<template>
  <div class="flex flex-wrap gap-2">
    <el-tag
      v-for="alias in aliases"
      :key="alias"
      closable
      :disable-transitions="false"
      @close="remove(alias)"
    >
      {{ alias }}
    </el-tag>
    <el-input
      v-if="editing"
      ref="inputRef"
      v-model="draft"
      class="w-20"
      size="small"
      @keyup.enter="confirmDraft"
      @blur="confirmDraft"
    />
    <Button v-else type="button" variant="outline" size="sm" @click="startEditing"
      >+ {{ t("common.aliases") }}</Button
    >
  </div>
</template>
