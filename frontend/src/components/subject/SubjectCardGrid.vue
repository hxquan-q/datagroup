<script setup lang="ts">
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Database } from "@lucide/vue";
import type { SubjectVO } from "~/api/subject";
import ListCellText from "~/components/common/ListCellText.vue";
import SubjectRowActions from "./SubjectRowActions.vue";

defineProps<{
  subjects: SubjectVO[];
  to: (subject: SubjectVO) => RouteLocationRaw;
}>();
const emit = defineEmits<{ edit: [SubjectVO]; delete: [SubjectVO]; authorize: [SubjectVO] }>();
const { t } = useI18n();
</script>

<template>
  <ResourceCardGrid :count="subjects.length">
    <article v-for="subject in subjects" :key="subject.id" class="resource-card subject-card">
      <div class="subject-card-heading">
        <h2 :title="subject.name">
          <RouterLink :to="to(subject)" class="block min-w-0 truncate">
            {{ subject.name }}
          </RouterLink>
        </h2>
        <SubjectRowActions
          :id="subject.id"
          :name="subject.name"
          @edit="emit('edit', subject)"
          @authorize="emit('authorize', subject)"
          @delete="emit('delete', subject)"
        />
      </div>

      <div class="subject-card-source" :aria-label="t('subject.datasource')">
        <Database :size="15" :stroke-width="1.75" aria-hidden="true" />
        <ListCellText
          :value="subject.datasource_name || subject.datasource_id || null"
          :mono="!subject.datasource_name"
        />
      </div>
      <p v-if="subject.description" class="subject-card-description" :title="subject.description">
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
    </article>
  </ResourceCardGrid>
</template>

<style scoped>
.subject-card {
  display: flex;
  min-width: 0;
  min-height: 126px;
  flex-direction: column;
  padding: 16px;
  cursor: default;
  transition:
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}
.subject-card:hover {
  border-color: var(--selection-border);
  box-shadow: var(--shadow-card-hover);
  transform: none;
}
.subject-card-heading {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.subject-card-heading h2 {
  min-width: 0;
  margin: 0;
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 1.5;
}
.subject-card-heading a {
  color: var(--brand-link);
}
.subject-card-heading a:hover {
  text-decoration: underline;
}
.subject-card-heading a:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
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
