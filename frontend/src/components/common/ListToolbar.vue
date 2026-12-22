<script setup lang="ts">
import { Search, X } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import {
  InputGroup,
  InputGroupAddon,
  InputGroupButton,
  InputGroupInput,
} from "~/components/ui/input-group";

const keyword = defineModel<string>({ required: true });
withDefaults(defineProps<{ placeholder: string; catalog?: boolean }>(), { catalog: false });
const emit = defineEmits<{ search: []; clear: [] }>();
const { t } = useI18n();
</script>

<template>
  <form class="toolbar toolbar--compact" role="search" @submit.prevent="emit('search')">
    <ConsoleToolbar>
      <div v-if="catalog" class="catalog-filter">
        <InputGroup class="catalog-input-frame">
          <InputGroupAddon>
            <Search :size="16" :stroke-width="1.75" aria-hidden="true" />
          </InputGroupAddon>
          <InputGroupInput
            v-model="keyword"
            type="search"
            :placeholder="placeholder"
            :aria-label="placeholder"
            class="catalog-input"
            autocomplete="off"
          />
          <InputGroupAddon v-if="keyword" align="inline-end">
            <InputGroupButton
              type="button"
              size="icon-xs"
              :aria-label="t('common.clearSearch')"
              @click="emit('clear')"
            >
              <X :size="15" :stroke-width="1.75" aria-hidden="true" />
            </InputGroupButton>
          </InputGroupAddon>
        </InputGroup>
        <Button type="submit" variant="outline" class="catalog-submit">{{
          t("common.search")
        }}</Button>
        <slot />
      </div>
      <div v-else class="toolbar-fields">
        <el-input
          v-model="keyword"
          :placeholder="placeholder"
          :aria-label="placeholder"
          clearable
          class="toolbar-search"
          @clear="emit('clear')"
        >
          <template #prefix><Search :size="16" aria-hidden="true" /></template>
        </el-input>
        <slot />
      </div>
      <template #actions>
        <el-button v-if="!catalog" native-type="submit" :icon="Search">{{
          t("common.search")
        }}</el-button>
        <slot name="actions" />
      </template>
    </ConsoleToolbar>
  </form>
</template>

<style scoped>
.catalog-filter {
  display: flex;
  width: min(100%, 500px);
  min-width: 0;
  align-items: center;
  gap: 4px;
}
.catalog-input-frame {
  min-width: 0;
  height: var(--ep-component-size);
  flex: 1 1 auto;
  border-radius: var(--radius-control);
  background: var(--surface-default);
}
.catalog-input {
  min-width: 0;
  height: 100%;
}
.catalog-input::-webkit-search-cancel-button {
  appearance: none;
}
.catalog-submit {
  flex: 0 0 auto;
}
@media (width < 768px) {
  .catalog-filter button,
  .catalog-input-frame {
    min-height: 40px;
  }
  .catalog-filter button[aria-label] {
    min-width: 40px;
  }
}
</style>
