<script setup lang="ts">
import { MoreHorizontal } from "@lucide/vue";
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
</script>

<template>
  <div class="table-actions" @click.stop>
    <el-button
      v-for="action in props.actions.filter((item) => item.inline)"
      :key="action.label"
      class="desktop-action"
      link
      :type="action.danger ? 'danger' : 'primary'"
      :disabled="action.disabled"
      :loading="action.loading"
      @click="action.run"
    >
      {{ action.label }}
    </el-button>
    <el-dropdown
      trigger="click"
      :class="{ 'mobile-menu': props.actions.every((item) => item.inline) }"
    >
      <el-button
        link
        :icon="MoreHorizontal"
        class="row-action-trigger"
        :aria-label="t('common.actions')"
      />
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item
            v-for="action in props.actions"
            :key="action.label"
            :class="{ 'desktop-hidden-action': action.inline }"
            :disabled="action.disabled || action.loading"
            @click="action.run"
          >
            <span :class="{ 'text-[var(--ep-color-danger)]': action.danger }">{{
              action.label
            }}</span>
          </el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>
</template>

<style scoped>
.row-action-trigger {
  min-width: 32px;
  min-height: var(--ep-component-size-small);
}
/* Dropdown items are teleported to the body, so they never carry this component's scope attribute. */
@media (min-width: 1280px) {
  :global(.ep-dropdown-menu__item.desktop-hidden-action),
  .mobile-menu {
    display: none;
  }
}
@media (width < 1280px) {
  .desktop-action {
    display: none;
  }
}
@media (width < 768px) {
  .row-action-trigger {
    min-width: 40px;
    min-height: 40px;
  }
}
</style>
