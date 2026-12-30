<script setup lang="ts">
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Database } from "@lucide/vue";
import type { SubjectVO } from "~/api/subject";
import { hasDistinctDescription } from "~/utils/display-text";
import ListCellText from "~/components/common/ListCellText.vue";
import SubjectRowActions from "./SubjectRowActions.vue";

defineProps<{
  subjects: SubjectVO[];
  to: (subject: SubjectVO) => RouteLocationRaw;
  editable: boolean;
}>();
const emit = defineEmits<{ edit: [SubjectVO]; delete: [SubjectVO] }>();
const { t } = useI18n();
</script>

<template>
  <ResourceCardGrid :count="subjects.length">
    <ResourceCard
      v-for="subject in subjects"
      :key="subject.id"
      :name="subject.name"
      :to="to(subject)"
      class="min-h-[126px]"
    >
      <template v-if="editable" #actions>
        <SubjectRowActions
          :name="subject.name"
          @edit="emit('edit', subject)"
          @delete="emit('delete', subject)"
        />
      </template>

      <div class="subject-card-source" :aria-label="t('subject.datasource')">
        <Database :size="15" :stroke-width="1.75" aria-hidden="true" />
        <ListCellText :value="subject.datasource_name || null" />
      </div>
      <p
        v-if="hasDistinctDescription(subject.description, subject.name, subject.datasource_name)"
        class="subject-card-description"
        :title="subject.description"
      >
        {{ subject.description }}
      </p>
      <div class="subject-card-footer">
        <span v-if="subject.table_count != null" class="shrink-0 tabular-nums">
          {{ t("subject.directory.tableCount", { count: subject.table_count }) }}
        </span>
        <span v-else class="shrink-0">{{ t("subject.directory.countUnknown") }}</span>
        <ListCellText
          v-if="subject.aliases?.length"
          :value="t('subject.directory.aliasList', { aliases: subject.aliases.join(', ') })"
        />
      </div>
    </ResourceCard>
  </ResourceCardGrid>
</template>

<style scoped>
.subject-card-source,
.subject-card-footer {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.subject-card-source {
  margin-block-start: 6px;
}
.subject-card-source svg {
  flex: none;
  color: var(--brand-link);
}
.subject-card-description {
  display: -webkit-box;
  overflow: hidden;
  margin-block-start: 8px;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  overflow-wrap: anywhere;
}
.subject-card-footer {
  margin-block-start: auto;
  padding-block-start: 10px;
  border-block-start: 1px solid var(--stroke-default);
}
.subject-card-footer > span + span {
  padding-inline-start: 8px;
  border-inline-start: 1px solid var(--stroke-default);
}
</style>
