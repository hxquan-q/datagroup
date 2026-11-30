<script setup lang="ts">
import type { DatasourceVO } from "~/api/datasource";
import { formatDateTime } from "~/composables/datetime";
import { useI18n } from "vue-i18n";
import { useMediaQuery } from "@vueuse/core";
import ListRowActions from "~/components/common/ListRowActions.vue";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";

const { t } = useI18n();
const mobile = useMediaQuery("(max-width: 768px)");

interface Props {
  data: DatasourceVO[];
  hasFilter?: boolean;
}

interface Emits {
  (e: "edit", datasource: DatasourceVO): void;
  (e: "delete", datasource: DatasourceVO): void;
  (e: "table-manage", datasource: DatasourceVO): void;
  (e: "authorize", datasource: DatasourceVO): void;
}

defineProps<Props>();
defineEmits<Emits>();
</script>

<template>
  <el-table :data="data" stripe class="console-list-table w-full">
    <!-- @vue-generic {DatasourceVO} -->
    <el-table-column prop="name" :label="t('common.name')" min-width="180">
      <template #default="{ row }">
        <ListIdentityCell
          :label="row.name"
          :identifier="row.id"
          @open="$emit('table-manage', row)"
        />
      </template>
    </el-table-column>
    <el-table-column prop="type" :label="t('common.type')" min-width="110" />
    <el-table-column
      prop="description"
      :label="t('common.description')"
      min-width="180"
      show-overflow-tooltip
    />
    <el-table-column prop="created_user_name" :label="t('common.createdBy')" min-width="100" />
    <el-table-column prop="updated_at" :label="t('common.updatedAt')" min-width="160">
      <template #default="{ row }">
        {{ formatDateTime(row.updated_at) }}
      </template>
    </el-table-column>
    <!-- @vue-generic {DatasourceVO} -->
    <el-table-column
      :label="t('common.actions')"
      :width="mobile ? 76 : 200"
      fixed="right"
      align="right"
    >
      <template #default="{ row }">
        <ListRowActions
          :actions="[
            {
              label: t('datasource.tableManage'),
              run: () => $emit('table-manage', row),
              inline: true,
            },
            { label: t('common.edit'), run: () => $emit('edit', row), inline: true },
            { label: t('permission.button'), run: () => $emit('authorize', row) },
            { label: t('common.delete'), run: () => $emit('delete', row), danger: true },
          ]"
        />
      </template>
    </el-table-column>
    <template #empty>
      <el-empty :description="t(hasFilter ? 'common.noSearchResults' : 'datasource.emptyList')" />
    </template>
  </el-table>
</template>
