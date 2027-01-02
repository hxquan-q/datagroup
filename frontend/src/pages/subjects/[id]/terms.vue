<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useRoute } from "vue-router";
import { useQuery } from "@tanstack/vue-query";
import { ChevronLeft, MessageSquareText } from "@lucide/vue";
import { normalizeError } from "~/api/error";
import { subjectKeys } from "~/api/query-keys";
import { getTermDetail } from "~/api/subject";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { Empty, EmptyContent, EmptyDescription } from "~/components/ui/empty";
import TermManager from "~/components/subject/TermManager.vue";
import { subjectQuestionLink } from "~/components/subject/subjectQuestion";
import { qualifiedTermRelation } from "~/utils/table-name";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string; datasourceId?: string }>();
defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const route = useRoute();
const termId = computed(() => {
  const id = route.query.term;
  return typeof id === "string" && id.trim() ? id : "";
});
const directory = computed(() => ({
  path: route.path,
  query: { ...route.query, term: undefined },
}));
const detail = useQuery({
  queryKey: computed(() => subjectKeys.term(props.subjectId, termId.value)),
  queryFn: ({ signal, queryKey: [, , , , id] }) => getTermDetail(id, signal),
  enabled: computed(() => !!termId.value),
  staleTime: 0,
  meta: { inlineError: true },
});
const current = computed(() => {
  const item = detail.data.value;
  return detail.isSuccess.value &&
    !detail.isFetching.value &&
    item?.id === termId.value &&
    item.subject_id === props.subjectId
    ? item
    : undefined;
});
const failed = computed(
  () => detail.isError.value && ![403, 404].includes(normalizeError(detail.error.value).status),
);
const facts = computed(() => [
  {
    key: "definition",
    label: t("subject.termDefinition"),
    value: current.value?.description,
    wrap: true,
  },
  {
    key: "aliases",
    label: t("common.aliases"),
    value: current.value?.aliases?.join(t("common.listSeparator")),
    wrap: true,
  },
  { key: "relations", label: t("subject.linkedEntities") },
]);
</script>

<template>
  <TermManager
    v-if="route.query.term === undefined"
    :subject-id="subjectId"
    :datasource-id="datasourceId"
    @refresh="$emit('refresh')"
  />
  <WorkSurface v-else :title="current?.name ?? t('subject.termDetail')" class="wrap-anywhere">
    <template #actions>
      <Button variant="ghost" size="sm" as-child>
        <RouterLink :to="directory" replace>
          <ChevronLeft :size="16" :stroke-width="1.75" aria-hidden="true" />
          {{ t("subject.backToTerms") }}
        </RouterLink>
      </Button>
      <Button v-if="current" variant="outline" as-child>
        <RouterLink :to="subjectQuestionLink(subjectId, 'term', current.id)">
          <MessageSquareText :size="16" :stroke-width="1.75" aria-hidden="true" />
          {{ t("subjectWorkspace.overview.askTerm") }}
        </RouterLink>
      </Button>
    </template>
    <div
      v-if="detail.isFetching.value"
      class="grid gap-3"
      role="status"
      aria-busy="true"
      :aria-label="t('common.loading')"
    >
      <Skeleton class="h-5 w-full" />
      <Skeleton class="h-5 w-2/3" />
    </div>
    <InfoList v-else-if="current" :items="facts">
      <template v-if="current.description" #definition>
        <p class="max-w-[72em] wrap-anywhere whitespace-pre-wrap">{{ current.description }}</p>
      </template>
      <template v-if="current.relations?.length" #relations>
        <ul class="grid min-w-0 gap-1">
          <li
            v-for="relation in current.relations"
            :key="relation.id"
            class="flex min-w-0 items-baseline gap-2 max-sm:flex-col max-sm:gap-0.5"
          >
            <span class="shrink-0 text-xs text-text-secondary">{{
              t(relation.entity_type === "TABLE" ? "subject.tableLevel" : "subject.fieldLevel")
            }}</span>
            <code class="wrap-anywhere text-xs">{{ qualifiedTermRelation(relation) }}</code>
          </li>
        </ul>
      </template>
    </InfoList>
    <Empty v-else role="status">
      <EmptyDescription>{{
        t(failed ? "common.loadFailed" : "subject.termUnavailable")
      }}</EmptyDescription>
      <EmptyContent v-if="termId">
        <Button variant="outline" @click="detail.refetch()">{{ t("common.refresh") }}</Button>
      </EmptyContent>
    </Empty>
  </WorkSurface>
</template>
