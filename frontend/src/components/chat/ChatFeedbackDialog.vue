<script lang="ts">
import type { AssistantGapCategory } from "~/api/assistantChat";

export type ChatFeedbackMode = "feedback" | "gap";
export interface ChatFeedbackSubmission {
  reportGap: boolean;
  category?: AssistantGapCategory;
  description?: string;
}

export function buildChatFeedbackSubmission(
  mode: ChatFeedbackMode,
  reportGap: boolean,
  category: ChatFeedbackSubmission["category"],
  description: string,
): ChatFeedbackSubmission | null {
  const wantsReport = mode === "gap" || reportGap;
  if (!wantsReport) return { reportGap: false };
  if (!category) return null;
  const trimmed = description.trim();
  return {
    reportGap: true,
    category,
    ...(trimmed ? { description: trimmed } : {}),
  };
}
</script>

<script setup lang="ts">
import { computed, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { assistantGapCategories } from "~/api/assistantChat";
import { Button } from "~/components/ui/button";
import { Checkbox } from "~/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Label } from "~/components/ui/label";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { Textarea } from "~/components/ui/textarea";

interface Props {
  modelValue: boolean;
  mode: ChatFeedbackMode;
  pending?: boolean;
}
const props = withDefaults(defineProps<Props>(), { pending: false });
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "submit", value: ChatFeedbackSubmission): void;
}>();
const { t } = useI18n();
const reportGap = ref(false);
const category = ref<ChatFeedbackSubmission["category"]>();
const description = ref("");
const ids = {
  reportGap: useId(),
  shareHint: useId(),
  scopeHint: useId(),
  category: useId(),
  description: useId(),
};
const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => {
    if (!value && props.pending) return;
    emit("update:modelValue", value);
  },
});
function reset() {
  reportGap.value = false;
  category.value = undefined;
  description.value = "";
}
watch(
  () => props.modelValue,
  (open) => {
    if (open) reset();
  },
);
watch(
  () => props.mode,
  () => {
    if (props.modelValue) reset();
  },
);
const needsReport = computed(() => props.mode === "gap" || reportGap.value);
const submitLabel = computed(() => {
  if (props.pending) return t("chatFeedback.submitting");
  if (props.mode === "gap") return t("chatFeedback.submitReport");
  return reportGap.value
    ? t("chatFeedback.submitFeedbackAndReport")
    : t("chatFeedback.submitFeedback");
});
function selectCategory(value: unknown) {
  category.value = value as ChatFeedbackSubmission["category"];
}
function submit() {
  if (props.pending) return;
  const value = buildChatFeedbackSubmission(
    props.mode,
    reportGap.value,
    category.value,
    description.value,
  );
  if (value) emit("submit", value);
}
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent class="max-h-[92dvh] w-[min(32rem,92vw)] gap-5 overflow-y-auto p-5 sm:p-6">
      <DialogHeader class="gap-1.5 pr-6">
        <DialogTitle>
          {{ t(props.mode === "gap" ? "chatFeedback.gapTitle" : "chatFeedback.feedbackTitle") }}
        </DialogTitle>
        <DialogDescription :class="props.mode === 'feedback' ? 'sr-only' : undefined">
          {{
            t(
              props.mode === "gap"
                ? "chatFeedback.gapDescription"
                : "chatFeedback.feedbackDescription",
            )
          }}
        </DialogDescription>
      </DialogHeader>
      <div class="grid gap-4">
        <div
          v-if="props.mode === 'feedback'"
          class="feedback-opt-in"
          :class="{ 'is-checked': reportGap }"
        >
          <Checkbox
            :id="ids.reportGap"
            :model-value="reportGap"
            :disabled="pending"
            :aria-describedby="needsReport ? ids.scopeHint : ids.shareHint"
            class="mt-0.5"
            @update:model-value="reportGap = $event === true"
          />
          <div class="grid gap-1">
            <Label :for="ids.reportGap" class="cursor-pointer text-[var(--ink-heading)]">
              {{ t("chatFeedback.reportGap") }}
            </Label>
            <p
              v-if="!needsReport"
              :id="ids.shareHint"
              class="text-xs leading-relaxed text-muted-foreground"
            >
              {{ t("chatFeedback.scoreOnlyHint") }}
            </p>
          </div>
        </div>
        <template v-if="needsReport">
          <div :id="ids.scopeHint" class="feedback-scope">
            <p class="feedback-scope-title">{{ t("chatFeedback.scopeLabel") }}</p>
            <ul class="feedback-scope-list">
              <li>
                <span class="feedback-scope-key">{{ t("chatFeedback.scopeContentsLabel") }}</span>
                <span>{{
                  t(
                    props.mode === "gap"
                      ? "chatFeedback.gapScopeContents"
                      : "chatFeedback.scopeContents",
                  )
                }}</span>
              </li>
              <li>
                <span class="feedback-scope-key">{{ t("chatFeedback.scopeAudienceLabel") }}</span>
                <span>{{ t("chatFeedback.scopeAudience") }}</span>
              </li>
              <li v-if="props.mode === 'feedback'">
                <span class="feedback-scope-key">{{ t("chatFeedback.scopeExcludedLabel") }}</span>
                <span>{{ t("chatFeedback.scopeExcluded") }}</span>
              </li>
            </ul>
          </div>
          <div class="grid gap-2">
            <Label :id="ids.category">{{ t("chatFeedback.categoryLabel") }}</Label>
            <Select
              :model-value="category"
              :disabled="pending"
              @update:model-value="selectCategory"
            >
              <SelectTrigger :aria-labelledby="ids.category" class="w-full">
                <SelectValue :placeholder="t('chatFeedback.categoryPlaceholder')" />
              </SelectTrigger>
              <SelectContent>
                <SelectItem v-for="item in assistantGapCategories" :key="item" :value="item">
                  {{ t(`chatFeedback.categories.${item}`) }}
                </SelectItem>
              </SelectContent>
            </Select>
          </div>
          <div class="grid gap-2">
            <Label :for="ids.description">{{ t("chatFeedback.descriptionLabel") }}</Label>
            <Textarea
              :id="ids.description"
              v-model="description"
              :rows="3"
              :disabled="pending"
              :placeholder="t('chatFeedback.descriptionPlaceholder')"
            />
          </div>
        </template>
      </div>
      <DialogFooter class="gap-2 pt-1">
        <Button type="button" variant="outline" :disabled="pending" @click="visible = false">
          {{ t("chatFeedback.cancel") }}
        </Button>
        <Button type="button" :disabled="pending || (needsReport && !category)" @click="submit">
          {{ submitLabel }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.feedback-opt-in {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  transition:
    border-color var(--xiaoai-motion),
    background-color var(--xiaoai-motion);
}

.feedback-opt-in:hover {
  border-color: var(--stroke-strong);
}

.feedback-opt-in.is-checked,
.feedback-opt-in.is-checked:hover {
  border-color: var(--selection-border);
  background: var(--brand-soft);
}

.feedback-scope {
  display: grid;
  gap: 8px;
  padding: 12px 14px;
  border: 1px solid var(--stroke-default);
  border-inline-start: 3px solid var(--brand-primary);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.feedback-scope-title {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.feedback-scope-list {
  display: grid;
  margin: 0;
  padding: 0;
  gap: 6px;
  list-style: none;
}

.feedback-scope-list li {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 8px;
  color: var(--ink-primary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.feedback-scope-key {
  color: var(--ink-secondary);
}
</style>
