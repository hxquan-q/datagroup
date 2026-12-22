<script setup lang="ts">
import { computed } from "vue";
import { BookOpen, Calculator, ChartColumn, ChartSpline, CornerDownLeft } from "@lucide/vue";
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
        <div class="relative z-1 grid min-w-0 gap-2">
          <p v-if="name" class="truncate text-xs text-text-secondary">
            {{ t("assistantChat.greeting", { name }) }}
          </p>
          <h2 class="text-page leading-tight font-semibold">{{ t("assistantChat.welcome") }}</h2>
          <p class="text-body leading-relaxed text-balance text-text-secondary">
            {{ description }}
          </p>
        </div>
        <svg class="data-orbit" viewBox="0 0 260 160" fill="none" aria-hidden="true">
          <g stroke="currentColor" stroke-width="0.9">
            <ellipse
              cx="139"
              cy="80"
              rx="111"
              ry="48"
              transform="rotate(-19 139 80)"
              opacity=".18"
            />
            <ellipse cx="139" cy="80" rx="88" ry="67" stroke-dasharray="2 5" opacity=".42" />
            <g transform="translate(139 80) rotate(-26)">
              <circle r="57" fill="var(--surface-default)" fill-opacity=".75" opacity=".55" />
              <ellipse
                v-for="i in 17"
                :key="i"
                :rx="i * 3.25"
                ry="57"
                :transform="`rotate(${i * 5})`"
                :opacity="0.22 + i * 0.03"
              />
            </g>
            <path d="M33 115c9 26 59 24 122 1s101-57 89-72" opacity=".7" />
          </g>
          <g fill="currentColor">
            <circle cx="62" cy="48" r="4" />
            <circle cx="224" cy="79" r="3.5" />
            <circle cx="84" cy="134" r="2.5" />
            <path d="M206 14q1 10 11 11-10 1-11 11-1-10-11-11 10-1 11-11Z" />
          </g>
        </svg>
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
            <span class="flex items-center gap-2 font-semibold text-text-primary">
              <component
                :is="item.icon"
                class="text-brand-link"
                :stroke-width="1.75"
                aria-hidden="true"
              />
              {{ t(`assistantChat.${item.title}`) }}
              <CornerDownLeft
                class="ml-auto text-text-muted"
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
  position: relative;
  display: grid;
  min-height: 156px;
  align-items: center;
  padding: 24px 32% 24px 28px;
  overflow: clip;
  border: 1px solid var(--selection-border);
  border-radius: var(--radius-panel);
  background: color-mix(in srgb, var(--brand-soft) 76%, var(--surface-default));
  box-shadow: var(--shadow-card);
}

.data-orbit {
  position: absolute;
  inset-inline-end: 0;
  width: 34%;
  color: var(--brand-link);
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
  box-shadow: var(--shadow-card);
  text-align: start;
  white-space: normal;
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.starter-question:is(:hover, :focus-visible) {
  border-color: var(--selection-border);
  background: var(--surface-default);
  box-shadow: var(--shadow-card-hover);
}

@container (width < 680px) {
  .welcome-content {
    gap: 20px;
    padding-block: 16px;
  }
  .welcome-banner {
    min-height: 128px;
    padding: 16px;
  }
  .welcome-banner h2 {
    max-width: 76%;
  }
  .welcome-banner .truncate {
    max-width: 72%;
  }
  .data-orbit {
    top: 0;
    width: min(30%, 112px);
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
