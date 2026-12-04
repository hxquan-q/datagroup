<script setup lang="ts">
import type { SubjectVO } from "~/api/subject";
import { formatDateTime } from "~/composables/datetime";
import { useI18n } from "vue-i18n";
import { useElementSize } from "@vueuse/core";
import { computed, ref } from "vue";
import { useTableDensity } from "~/composables/responsiveTable";
import ListRowActions from "~/components/common/ListRowActions.vue";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";

const { t } = useI18n();
const { compactActions } = useTableDensity();
const tableContainer = ref<HTMLElement>();
const { width: tableWidth } = useElementSize(tableContainer);
// Minimum widths below sum to 1100px; narrower containers drop the metadata columns.
const showMetadata = computed(() => tableWidth.value >= 1100);

interface Props {
  data: SubjectVO[];
  hasFilter?: boolean;
}

interface Emits {
  (e: "detail", subject: SubjectVO): void;
  (e: "edit", subject: SubjectVO): void;
  (e: "delete", subject: SubjectVO): void;
  (e: "authorize", subject: SubjectVO): void;
}

defineProps<Props>();
defineEmits<Emits>();
</script>

<template>
  <div ref="tableContainer" class="min-h-0 min-w-0 flex-1">
    <el-table
      :data="data"
      stripe
      class="console-responsive-table console-list-table w-full"
      @row-click="(row: SubjectVO) => $emit('detail', row)"
    >
      <!-- @vue-generic {SubjectVO} -->
      <el-table-column prop="name" :label="t('common.name')" min-width="220">
        <template #default="{ row }">
          <ListIdentityCell :label="row.name" :identifier="row.id" @open="$emit('detail', row)" />
        </template>
      </el-table-column>
      <!-- @vue-generic {SubjectVO} -->
      <el-table-column :label="t('common.aliases')" min-width="180">
        <template #default="{ row }">
          <div @click.stop>
            <AliasOverflowCell
              :aliases="row.aliases"
              :owner-name="row.name"
              editable
              @edit="$emit('edit', row)"
            />
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('subject.datasource')" min-width="130">
        <template #default="{ row }">
          {{ row.datasource_name || row.datasource_id }}
        </template>
      </el-table-column>
      <el-table-column
        v-if="showMetadata"
        prop="description"
        :label="t('common.description')"
        min-width="140"
        show-overflow-tooltip
      />
      <el-table-column
        v-if="showMetadata"
        prop="created_user_name"
        :label="t('common.createdBy')"
        min-width="90"
      />
      <el-table-column prop="updated_at" :label="t('common.updatedAt')" min-width="160">
        <template #default="{ row }">
          {{ formatDateTime(row.updated_at) }}
        </template>
      </el-table-column>
      <!-- @vue-generic {SubjectVO} -->
      <el-table-column
        class-name="console-action-column"
        :label="t('common.actions')"
        :width="compactActions ? 76 : 180"
        fixed="right"
        align="right"
      >
        <template #default="{ row }">
          <ListRowActions
            :actions="[
              { label: t('common.detail'), run: () => $emit('detail', row), inline: true },
              { label: t('common.edit'), run: () => $emit('edit', row), inline: true },
              { label: t('permission.button'), run: () => $emit('authorize', row) },
              { label: t('common.delete'), run: () => $emit('delete', row), danger: true },
            ]"
          />
        </template>
      </el-table-column>
      <template #empty>
        <el-empty :description="t(hasFilter ? 'common.noSearchResults' : 'subject.noSubject')" />
      </template>
    </el-table>
  </div>
</template>
