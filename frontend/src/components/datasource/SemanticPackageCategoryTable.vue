<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import {
  categoryLabel,
  orderCategories,
  type SemanticPackageCategory,
} from "~/api/semantic-package";
import { Button } from "~/components/ui/button";

const props = defineProps<{
  categories: SemanticPackageCategory[];
  /** Skipped counts become links to the skipped details of their category. */
  linkSkipped?: boolean;
}>();
const emit = defineEmits<{ showSkipped: [category: string] }>();

const { t, locale } = useI18n();
const rows = computed(() => orderCategories(props.categories));
const formatCount = (value: number) => value.toLocaleString(locale.value);
</script>

<template>
  <div class="category-table-scroll">
    <table class="summary-table category-table">
      <caption class="sr-only">
        {{
          t("semanticPackage.table.caption")
        }}
      </caption>
      <colgroup>
        <col />
        <col class="category-table-num" />
        <col class="category-table-num" />
        <col class="category-table-num" />
        <col class="category-table-num" />
      </colgroup>
      <thead>
        <tr>
          <th scope="col">{{ t("semanticPackage.table.content") }}</th>
          <th scope="col" class="is-num">{{ t("semanticPackage.table.created") }}</th>
          <th scope="col" class="is-num">{{ t("semanticPackage.table.updated") }}</th>
          <th scope="col" class="is-num">{{ t("semanticPackage.table.unchanged") }}</th>
          <th scope="col" class="is-num">{{ t("semanticPackage.table.skipped") }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.key">
          <th scope="row">
            <span class="category-name">
              <span class="truncate">{{ categoryLabel(row.key, t) }}</span>
              <StatusBadge v-if="row.key === 'mcp_services' && row.created + row.updated > 0">
                {{ t("semanticPackage.table.draft") }}
              </StatusBadge>
            </span>
          </th>
          <td class="is-num">{{ formatCount(row.created) }}</td>
          <td class="is-num">{{ formatCount(row.updated) }}</td>
          <td class="is-num is-muted">{{ formatCount(row.unchanged) }}</td>
          <td class="is-num">
            <Button
              v-if="linkSkipped && row.skipped > 0"
              type="button"
              variant="link"
              class="tabular-nums"
              :aria-label="
                t('semanticPackage.table.showSkipped', {
                  name: categoryLabel(row.key, t),
                  count: formatCount(row.skipped),
                })
              "
              @click="emit('showSkipped', row.key)"
            >
              {{ formatCount(row.skipped) }}
            </Button>
            <span v-else :class="{ 'is-muted': row.skipped === 0 }">{{
              formatCount(row.skipped)
            }}</span>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.category-table-scroll {
  min-width: 0;
  overflow-x: auto;
}

.category-table {
  min-width: 30rem;
}

.category-table-num {
  width: 6rem;
}

/* Row headers read as body cells; the shared table styles them as column headers. */
.category-table tbody th {
  height: var(--list-row-height);
  padding: 0 16px 0 0;
  border-bottom: 1px solid var(--stroke-default);
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 400;
}

.category-table tbody tr:last-child th {
  border-bottom: 0;
}

.category-name {
  display: inline-flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 8px;
}

.category-table .is-muted {
  color: var(--ink-secondary);
}
</style>
