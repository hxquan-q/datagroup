<script setup lang="ts">
import { computed } from "vue";
import { ArrowUpRight, BookOpen, Calculator, ChartColumn, ChartSpline } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";

const props = defineProps<{ name?: string; hasServices: boolean; serviceSelected: boolean }>();
const emit = defineEmits<{ select: [prompt: string] }>();
const { t } = useI18n();
const description = computed(() => {
  if (props.serviceSelected) return t("assistantChat.welcomeWithService");
  return t(
    props.hasServices ? "assistantChat.welcomeDetail" : "assistantChat.welcomeDetailWithoutMcp",
  );
});

const starters = computed(() => [
  { icon: Calculator, title: "commands.metric.name", prompt: "suggestion1" },
  props.serviceSelected
    ? { icon: ChartSpline, title: "commands.query.name", prompt: "serviceSuggestion" }
    : { icon: ChartColumn, title: "browseMetrics", prompt: "suggestion2" },
  { icon: BookOpen, title: "commands.term.name", prompt: "suggestion3" },
]);
</script>

<template>
  <div class="welcome-scroll min-h-0 flex-1 overflow-y-auto">
    <div class="welcome-content mx-auto grid min-w-0 gap-6 py-6 md:gap-8">
      <div class="welcome-banner">
        <div class="grid min-w-0 gap-2">
          <p v-if="name" class="truncate text-xs text-text-secondary">
            {{ t("assistantChat.greeting", { name }) }}
          </p>
          <h2 class="text-page leading-tight font-semibold text-[var(--ink-heading)]">
            {{ t("assistantChat.welcome") }}
          </h2>
          <p class="text-body leading-relaxed text-balance text-text-secondary">
            {{ description }}
          </p>
        </div>
      </div>
      <section aria-labelledby="starter-heading">
        <h3 id="starter-heading" class="mb-3 text-body font-semibold text-text-primary">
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
            <span class="flex min-w-0 items-center gap-2 font-semibold text-text-primary">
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
.welcome-scroll {
  container-type: inline-size;
}

.welcome-content {
  width: var(--chat-content-width);
}

.welcome-banner {
  display: grid;
  min-width: 0;
  padding: 24px 28px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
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
  gap: 8px;
  padding: 16px;
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  text-align: start;
  white-space: normal;
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.starter-question:is(:hover, :focus-visible) {
  border-color: var(--stroke-strong);
  background: var(--surface-default);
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
  .welcome-content {
    gap: 20px;
    padding-block: 16px;
  }
  .welcome-banner {
    padding: 16px;
  }
  .starter-list {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }
  .starter-question {
    gap: 4px;
    padding: 12px 14px;
  }
}

@media (width > 960px) {
  .welcome-scroll {
    flex: 0 1 auto;
    margin-block-start: auto;
  }
  .welcome-content {
    padding-block-end: 16px;
  }
}
</style>
