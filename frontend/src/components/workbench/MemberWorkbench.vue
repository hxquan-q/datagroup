<script setup lang="ts">
import { computed } from "vue";
import { RouterLink } from "vue-router";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import { ChevronRight, Layers, MessageSquareText, MessagesSquare, RotateCw } from "@lucide/vue";
import { listAssistantConversations, type AssistantConversation } from "~/api/assistantChat";
import { allPages } from "~/api/http";
import { assistantChatKeys, memberWorkbenchKeys } from "~/api/query-keys";
import { listSubjects, type SubjectVO } from "~/api/subject";
import { Button } from "~/components/ui/button";
import { Skeleton } from "~/components/ui/skeleton";
import { useRelativeDay } from "~/composables/datetime";
import { useAuthStore } from "~/stores/auth";
import { hasDistinctDescription } from "~/utils/display-text";

const SUBJECT_PAGE_SIZE = 100;
const SUBJECT_PREVIEW_LIMIT = 8;
const SESSION_PREVIEW_LIMIT = 6;

const { t } = useI18n();
const auth = useAuthStore();
const relativeDay = useRelativeDay();

const {
  data: subjectData,
  isPending: subjectsPending,
  isError: subjectsFailed,
  isFetching: subjectsFetching,
  refetch: refetchSubjects,
} = useQuery({
  queryKey: memberWorkbenchKeys.subjects(),
  queryFn: ({ signal }) =>
    allPages((page) => listSubjects(page, SUBJECT_PAGE_SIZE, undefined, signal)),
  meta: { inlineError: true },
});

const {
  data: sessionData,
  isPending: sessionsPending,
  isError: sessionsFailed,
  isFetching: sessionsFetching,
  refetch: refetchSessions,
} = useQuery({
  queryKey: computed(() => assistantChatKeys.history(auth.user?.id, "")),
  queryFn: ({ signal }) => listAssistantConversations("chat", undefined, signal),
  enabled: computed(() => !!auth.user),
  meta: { inlineError: true },
});

const subjects = computed(() => (subjectData.value ?? []).slice(0, SUBJECT_PREVIEW_LIMIT));
const sessions = computed(() =>
  [...(sessionData.value ?? [])]
    .sort((a, b) => Date.parse(b.updated_at) - Date.parse(a.updated_at))
    .slice(0, SESSION_PREVIEW_LIMIT),
);

const subjectPath = (subject: SubjectVO) => `/subjects/${encodeURIComponent(subject.id)}`;
const sessionPath = (session: AssistantConversation) => ({
  path: "/chat",
  query: { c: session.id },
});
const sessionTitle = (session: AssistantConversation) =>
  session.title?.trim() || t("workbench.member.untitledSession");
const retrySubjects = () => void refetchSubjects();
const retrySessions = () => void refetchSessions();
</script>

<template>
  <ListPageShell class="member-workbench">
    <template #heading>
      <DetailPageShell
        :breadcrumbs="[{ label: t('layout.side.groups.start') }, { label: t('workbench.title') }]"
        :title="t('workbench.title')"
      >
        <template #actions>
          <Button as-child>
            <RouterLink to="/chat">
              <MessageSquareText :size="16" :stroke-width="1.75" aria-hidden="true" />
              {{ t("workbench.member.start") }}
            </RouterLink>
          </Button>
        </template>
      </DetailPageShell>
    </template>

    <WorkspaceColumns :columns="['minmax(0, 1.1fr)', 'minmax(0, 1fr)']" :collapse="900">
      <WorkSurface variant="card" class="member-card" :title="t('workbench.member.subjectsTitle')">
        <template #actions>
          <RouterLink to="/subjects" class="surface-link">
            {{ t("workbench.member.allSubjects") }}
          </RouterLink>
        </template>
        <div v-if="subjectsPending" class="member-skeleton" aria-hidden="true">
          <Skeleton class="h-14 w-full" />
          <Skeleton class="h-14 w-full" />
          <Skeleton class="h-14 w-full" />
        </div>
        <div v-else-if="subjectsFailed" class="member-state" role="status">
          <p>{{ t("workbench.cardFailed") }}</p>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="subjectsFetching"
            @click="retrySubjects"
          >
            <RotateCw :size="14" :stroke-width="1.75" aria-hidden="true" />
            {{ t("common.refresh") }}
          </Button>
        </div>
        <div v-else-if="!subjects.length" class="member-state">
          <Layers :size="20" :stroke-width="1.75" aria-hidden="true" />
          <p>{{ t("workbench.member.subjectsEmpty") }}</p>
          <p class="member-state-hint">{{ t("workbench.member.subjectsEmptyHint") }}</p>
        </div>
        <ul v-else class="member-list">
          <li v-for="subject in subjects" :key="subject.id">
            <RouterLink :to="subjectPath(subject)" class="member-row">
              <Layers class="member-row-icon" :size="16" :stroke-width="1.75" aria-hidden="true" />
              <span class="member-row-copy">
                <span class="member-row-title" :title="subject.name">{{ subject.name }}</span>
                <span
                  v-if="hasDistinctDescription(subject.description, subject.name)"
                  class="member-row-meta"
                  :title="subject.description"
                >
                  {{ subject.description }}
                </span>
              </span>
              <ChevronRight
                class="member-row-chevron"
                :size="16"
                :stroke-width="1.75"
                aria-hidden="true"
              />
            </RouterLink>
          </li>
        </ul>
      </WorkSurface>

      <WorkSurface variant="card" class="member-card" :title="t('workbench.member.sessionsTitle')">
        <template #actions>
          <RouterLink to="/chat" class="surface-link">
            {{ t("workbench.member.allSessions") }}
          </RouterLink>
        </template>
        <div v-if="sessionsPending" class="member-skeleton" aria-hidden="true">
          <Skeleton class="h-14 w-full" />
          <Skeleton class="h-14 w-full" />
          <Skeleton class="h-14 w-full" />
        </div>
        <div v-else-if="sessionsFailed" class="member-state" role="status">
          <p>{{ t("workbench.cardFailed") }}</p>
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="sessionsFetching"
            @click="retrySessions"
          >
            <RotateCw :size="14" :stroke-width="1.75" aria-hidden="true" />
            {{ t("common.refresh") }}
          </Button>
        </div>
        <div v-else-if="!sessions.length" class="member-state">
          <MessagesSquare :size="20" :stroke-width="1.75" aria-hidden="true" />
          <p>{{ t("workbench.member.sessionsEmpty") }}</p>
        </div>
        <ul v-else class="member-list">
          <li v-for="session in sessions" :key="session.id">
            <RouterLink :to="sessionPath(session)" class="member-row">
              <MessagesSquare
                class="member-row-icon"
                :size="16"
                :stroke-width="1.75"
                aria-hidden="true"
              />
              <span class="member-row-copy">
                <span class="member-row-title">{{ sessionTitle(session) }}</span>
                <span class="member-row-meta">{{ relativeDay(session.updated_at) }}</span>
              </span>
              <ChevronRight
                class="member-row-chevron"
                :size="16"
                :stroke-width="1.75"
                aria-hidden="true"
              />
            </RouterLink>
          </li>
        </ul>
      </WorkSurface>
    </WorkspaceColumns>
  </ListPageShell>
</template>

<style scoped>
.member-workbench {
  gap: 16px;
  padding-block-end: 24px;
}

.member-card {
  min-height: 200px;
}

.member-card :deep(.page-section) {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
}

.member-card :deep(.work-surface-body) {
  min-height: 0;
  flex: 1;
}

.member-skeleton {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.member-state {
  display: flex;
  min-height: 132px;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  line-height: 1.5;
  text-align: center;
}

.member-state > p {
  margin: 0;
}

.member-state > svg {
  color: var(--ink-muted);
}

.member-state-hint {
  color: var(--ink-muted);
  font-size: var(--font-size-support);
}

.member-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.member-list li + li {
  border-top: 1px solid var(--stroke-default);
}

.member-row {
  display: flex;
  min-height: 56px;
  min-width: 0;
  align-items: center;
  gap: 12px;
  margin-inline: -8px;
  padding: 8px;
  border-radius: var(--radius-control);
  color: inherit;
  text-decoration: none;
  transition: background-color var(--xiaoai-motion);
}

.member-row:hover {
  background: var(--surface-subtle);
}

.member-row:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.member-row-icon {
  flex: none;
  color: var(--ink-muted);
}

.member-row-copy {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.member-row-title {
  overflow: hidden;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.member-row:hover .member-row-title {
  color: var(--brand-link);
}

.member-row-meta {
  overflow: hidden;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.member-row-chevron {
  flex: none;
  color: var(--ink-muted);
}

@media (prefers-reduced-motion: no-preference) {
  .member-row-chevron {
    transition:
      transform var(--xiaoai-motion),
      color var(--xiaoai-motion);
  }

  .member-row:hover .member-row-chevron {
    transform: translateX(2px);
  }
}
</style>
