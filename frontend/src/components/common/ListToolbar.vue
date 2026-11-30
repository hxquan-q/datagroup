<script setup lang="ts">
import { Search } from "@lucide/vue";
import { useI18n } from "vue-i18n";

const keyword = defineModel<string>({ required: true });
defineProps<{ placeholder: string }>();
const emit = defineEmits<{ search: []; clear: [] }>();
const { t } = useI18n();
</script>

<template>
  <form class="toolbar toolbar--compact" role="search" @submit.prevent="emit('search')">
    <ConsoleToolbar>
      <div class="toolbar-fields">
        <el-input
          v-model="keyword"
          :placeholder="placeholder"
          :aria-label="placeholder"
          clearable
          class="toolbar-search"
          @clear="emit('clear')"
        >
          <template #prefix><Search :size="16" /></template>
        </el-input>
        <slot />
      </div>
      <template #actions>
        <el-button type="primary" plain native-type="submit" :icon="Search">{{
          t("common.search")
        }}</el-button>
        <slot name="actions" />
      </template>
    </ConsoleToolbar>
  </form>
</template>
