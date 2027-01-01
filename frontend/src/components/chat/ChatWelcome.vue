<script setup lang="ts">
import { computed } from "vue";
import { ArrowUpRight, BookOpen, Calculator, ChartColumn, ChartSpline } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";

const props = defineProps<{
  active: boolean;
  name?: string;
  subjectName?: string;
  optionsPending?: boolean;
  definition?: boolean;
  hasServices: boolean;
  serviceSelected: boolean;
}>();
const emit = defineEmits<{ select: [prompt: string] }>();
const { t } = useI18n();
const description = computed(() => {
  if (props.optionsPending) return "";
  if (props.subjectName) {
    if (props.serviceSelected) return t("assistantChat.subjectSelected");
    if (!props.hasServices) return t("assistantChat.subjectDefinitions");
    if (props.definition) return t("assistantChat.definitionMode");
  }
  if (props.hasServices && !props.serviceSelected) return t("assistantChat.welcomeDetail");
  return "";
});

const starters = computed(() => [
  {
    icon: Calculator,
    title: "commands.metric.name",
    prompt: props.subjectName ? "subjectMetric" : "suggestion1",
  },
  props.serviceSelected
    ? {
        icon: ChartSpline,
        title: "commands.query.name",
        prompt: props.subjectName ? "subjectQuery" : "serviceSuggestion",
      }
    : {
        icon: ChartColumn,
        title: "browseMetrics",
        prompt: props.subjectName ? "subjectCatalog" : "suggestion2",
      },
  {
    icon: BookOpen,
    title: "commands.term.name",
    prompt: props.subjectName ? "subjectTerms" : "suggestion3",
  },
]);
</script>

<template>
  <div class="composer-region" :class="{ 'welcome-composer': active }">
    <div class="my-auto w-full min-w-0">
      <header v-if="active" class="welcome-content mx-auto mb-4 grid gap-2 text-center">
        <p v-if="name && !subjectName" class="min-w-0 truncate text-body text-text-secondary">
          {{ t("assistantChat.greeting", { name }) }}
        </p>
        <h2 class="text-page leading-tight font-semibold wrap-anywhere text-[var(--ink-heading)]">
          {{ subjectName || t("assistantChat.welcome") }}
        </h2>
        <p v-if="description" class="text-body leading-relaxed text-balance text-text-secondary">
          {{ description }}
        </p>
      </header>
      <slot />
      <section v-if="active" class="welcome-content mx-auto" aria-labelledby="starter-heading">
        <h3 id="starter-heading" class="mb-3 text-xs font-medium text-text-secondary">
          {{ t("assistantChat.tryQuestion") }}
        </h3>
        <div class="starter-list grid gap-3">
          <Button
            v-for="item in starters"
            :key="item.prompt"
            type="button"
            variant="outline"
            class="starter-question"
            @click="emit('select', t(`assistantChat.${item.prompt}`))"
          >
            <span class="flex min-w-0 items-center gap-2 font-medium text-text-primary">
              <component
                :is="item.icon"
                class="shrink-0 text-brand-link"
                :stroke-width="1.75"
                aria-hidden="true"
              />
              <span class="min-w-0 flex-1 truncate">{{ t(`assistantChat.${item.title}`) }}</span>
              <ArrowUpRight
                class="starter-arrow shrink-0 text-text-muted"
                :stroke-width="1.75"
                aria-hidden="true"
              />
            </span>
            <span class="text-xs leading-5 font-normal text-text-secondary">
              {{ t(`assistantChat.${item.prompt}`) }}
            </span>
          </Button>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.composer-region {
  flex: none;
  min-width: 0;
}

.welcome-composer {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
  padding-block: 24px;
  container-type: inline-size;
}

.welcome-composer :deep(.command-menu) {
  inset-block: 100% auto;
  margin-block: 8px 0;
}

.welcome-content {
  width: var(--chat-content-width);
}

.starter-list {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.starter-question {
  display: grid;
  height: auto;
  min-width: 0;
  align-content: start;
  justify-content: stretch;
  gap: 6px;
  padding: 12px 14px;
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  text-align: start;
  white-space: normal;
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.starter-question:is(:hover, :focus-visible) {
  border-color: var(--brand-light-5);
  background: var(--brand-soft);
}

.starter-arrow {
  opacity: 0.55;
  transition:
    color var(--xiaoai-motion),
    opacity var(--xiaoai-motion);
}

.starter-question:is(:hover, :focus-visible) .starter-arrow {
  color: var(--brand-link);
  opacity: 0.9;
}

@container (width < 680px) {
  .starter-list {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }
  .starter-question {
    gap: 4px;
    padding: 10px 12px;
  }
}
</style>
