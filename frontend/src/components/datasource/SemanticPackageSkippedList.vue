<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import {
  categoryLabel,
  skippedReason,
  type SemanticPackageSkippedItem,
} from "~/api/semantic-package";
import { Button } from "~/components/ui/button";

const props = defineProps<{
  items: SemanticPackageSkippedItem[];
  /** Shows only the items of one category. */
  category?: string | null;
}>();
const emit = defineEmits<{ showAll: [] }>();

const { t } = useI18n();
const rows = computed(() =>
  props.category ? props.items.filter((item) => item.category === props.category) : props.items,
);
</script>

<template>
  <PageSection :level="3" :title="t('semanticPackage.skipped.title')" focusable-title>
    <template v-if="category" #actions>
      <span class="text-[var(--ink-secondary)]">
        {{ t("semanticPackage.skipped.filtered", { name: categoryLabel(category, t) }) }}
      </span>
      <Button type="button" variant="link" @click="emit('showAll')">
        {{ t("semanticPackage.skipped.showAll") }}
      </Button>
    </template>
    <el-table :data="rows" max-height="360" class="console-list-table w-full">
      <!-- @vue-generic {SemanticPackageSkippedItem} -->
      <el-table-column :label="t('semanticPackage.skipped.category')" min-width="110">
        <template #default="{ row }">{{ categoryLabel(row.category, t) }}</template>
      </el-table-column>
      <!-- @vue-generic {SemanticPackageSkippedItem} -->
      <el-table-column :label="t('semanticPackage.skipped.key')" min-width="220">
        <template #default="{ row }">
          <ListCellText mono :value="row.key" />
        </template>
      </el-table-column>
      <!-- @vue-generic {SemanticPackageSkippedItem} -->
      <el-table-column :label="t('semanticPackage.skipped.reason')" min-width="240">
        <template #default="{ row }">
          <span class="skipped-reason">{{ skippedReason(row, t) }}</span>
        </template>
      </el-table-column>
    </el-table>
  </PageSection>
</template>

<style scoped>
.skipped-reason {
  display: block;
  padding-block: 4px;
  line-height: 1.5;
  white-space: normal;
  overflow-wrap: anywhere;
}
</style>
