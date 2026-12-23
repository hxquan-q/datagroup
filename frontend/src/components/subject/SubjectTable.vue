<script setup lang="ts">
import { computed, ref } from "vue";
import { useElementSize, useMediaQuery } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import type { SubjectVO } from "~/api/subject";
import { formatDateTime } from "~/composables/datetime";
import ListCellText from "~/components/common/ListCellText.vue";
import ListIdentityCell from "~/components/common/ListIdentityCell.vue";
import SubjectRowActions from "./SubjectRowActions.vue";

defineProps<{ data: SubjectVO[]; to: (subject: SubjectVO) => RouteLocationRaw }>();
const emit = defineEmits<{ edit: [SubjectVO]; delete: [SubjectVO]; authorize: [SubjectVO] }>();

const { t } = useI18n();
const mobile = useMediaQuery("(width < 768px)");
const container = ref<HTMLElement>();
const { width } = useElementSize(container);
const showAliases = computed(() => width.value >= 720);
const showMetadata = computed(() => width.value >= 1080);

function subjectSummary(subject: SubjectVO): string {
  const description = subject.description?.trim();
  if (description) return description;
  const aliases = (subject.aliases ?? []).map((alias) => alias.trim()).filter(Boolean);
  if (aliases.length) return aliases.slice(0, 3).join("、");
  return subject.id;
}
</script>

<template>
  <div ref="container" class="min-w-0">
    <ul v-if="mobile" :aria-label="t('subject.title')" class="min-w-0">
      <li v-for="subject in data" :key="subject.id" class="subject-row">
        <div class="min-w-0">
          <ListIdentityCell :label="subject.name" :to="to(subject)">
            <template #meta>
              <span
                class="min-w-0 truncate"
                :title="`${subjectSummary(subject)} · ID: ${subject.id}`"
                >{{ subjectSummary(subject) }}</span
              >
            </template>
          </ListIdentityCell>
          <div class="subject-row-meta">
            <ListCellText :value="subject.datasource_name || subject.datasource_id || null" />
            <span v-if="subject.table_count != null" class="shrink-0 tabular-nums">
              {{ t("subject.directory.tableCount", { count: subject.table_count }) }}
            </span>
            <span v-else class="shrink-0">{{ t("subject.directory.countUnknown") }}</span>
          </div>
          <p
            v-if="subject.aliases?.length"
            class="subject-row-aliases"
            :title="subject.aliases.join(', ')"
          >
            {{ t("subject.directory.aliasList", { aliases: subject.aliases.join(", ") }) }}
          </p>
        </div>
        <SubjectRowActions
          :id="subject.id"
          :name="subject.name"
          @edit="emit('edit', subject)"
          @authorize="emit('authorize', subject)"
          @delete="emit('delete', subject)"
        />
      </li>
    </ul>
    <el-table v-else :data="data" row-key="id" class="console-list-table w-full">
      <!-- @vue-generic {SubjectVO} -->
      <el-table-column :label="t('common.name')" min-width="200">
        <template #default="{ row }">
          <ListIdentityCell :label="row.name" :to="to(row)">
            <template #meta>
              <span class="min-w-0 truncate" :title="`${subjectSummary(row)} · ID: ${row.id}`">{{
                subjectSummary(row)
              }}</span>
            </template>
          </ListIdentityCell>
        </template>
      </el-table-column>
      <el-table-column :label="t('subject.datasource')" min-width="140">
        <template #default="{ row }">
          <ListCellText
            :value="row.datasource_name || row.datasource_id || null"
            :mono="!row.datasource_name"
          />
        </template>
      </el-table-column>
      <el-table-column :label="t('subject.directory.linkedTables')" min-width="110" align="right">
        <template #default="{ row }">
          <span
            class="tabular-nums"
            :title="row.table_count == null ? t('subject.directory.countUnknown') : undefined"
            :aria-label="row.table_count == null ? t('subject.directory.countUnknown') : undefined"
            >{{ row.table_count ?? "—" }}</span
          >
        </template>
      </el-table-column>
      <el-table-column v-if="showAliases" :label="t('common.aliases')" min-width="220">
        <template #default="{ row }">
          <ListCellText :value="row.aliases?.join(', ') || null" />
        </template>
      </el-table-column>
      <el-table-column v-if="showMetadata" :label="t('common.createdBy')" min-width="104">
        <template #default="{ row }"><ListCellText :value="row.created_user_name" /></template>
      </el-table-column>
      <el-table-column v-if="showMetadata" :label="t('common.updatedAt')" min-width="150">
        <template #default="{ row }">{{ formatDateTime(row.updated_at) }}</template>
      </el-table-column>
      <!-- @vue-generic {SubjectVO} -->
      <el-table-column
        class-name="console-action-column"
        :label="t('common.actions')"
        :width="64"
        fixed="right"
        align="right"
      >
        <template #default="{ row }">
          <SubjectRowActions
            :id="row.id"
            :name="row.name"
            @edit="emit('edit', row)"
            @authorize="emit('authorize', row)"
            @delete="emit('delete', row)"
          />
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.subject-row {
  display: grid;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  gap: 8px;
  padding: 8px 8px 8px 12px;
}
.subject-row + .subject-row {
  border-block-start: 1px solid var(--stroke-default);
}
.subject-row :deep(.identity-link) {
  font-weight: 600;
}
.subject-row :deep(.copy-button) {
  min-width: 28px;
  min-height: 28px;
}
.subject-row-meta {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: 8px;
  margin-block-start: 4px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.subject-row-aliases {
  overflow: hidden;
  margin-block-start: 2px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
