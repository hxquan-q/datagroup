<script setup lang="ts">
import { Plus, Upload } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";

defineProps<{
  pending: boolean;
  failed: boolean;
  page: number;
  size: number;
  total: number;
  editable: boolean;
}>();
const emit = defineEmits<{ page: [page: number]; create: []; importDbt: [] }>();
const { t } = useI18n();
</script>

<template>
  <el-pagination
    v-if="!failed && !pending && (total > size || page > 1)"
    :current-page="page"
    :page-size="size"
    :total="total"
    layout="prev, pager, next"
    size="small"
    :pager-count="3"
    class="justify-center"
    @update:current-page="emit('page', $event)"
  />
  <div v-if="editable" class="catalog-actions">
    <Button type="button" variant="outline" size="sm" @click="emit('create')">
      <Plus :size="15" :stroke-width="1.75" aria-hidden="true" />
      {{ t("metric.createButton") }}
    </Button>
    <Button type="button" variant="ghost" size="sm" @click="emit('importDbt')">
      <Upload :size="15" :stroke-width="1.75" aria-hidden="true" />
      {{ t("subjectWorkspace.metrics.dbtImport") }}
    </Button>
  </div>
</template>

<style scoped>
.catalog-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}

:deep(.ep-pagination) + .catalog-actions {
  margin-top: 8px;
}

@media (width < 768px) {
  .catalog-actions :deep(button) {
    min-height: 40px;
  }
}
</style>
