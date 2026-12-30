<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { RouteLocationRaw } from "vue-router";
import { Button } from "~/components/ui/button";
import CopyButton from "./CopyButton.vue";

// 名称的三种形态：给了 to 渲染为链接（可 Ctrl/Cmd/中键新标签打开）；
// 监听了 @open 渲染为按钮；都没有时只显示文字。onOpen 声明为 prop 才能判断调用方是否监听。
// current 用于只靠 query 区分的链接：RouterLink 自带的 aria-current 不看 query，会把同一页的链接都标成当前项。
const props = defineProps<{
  label: string;
  identifier?: string;
  copyableLabel?: boolean;
  wrapLabelOnMobile?: boolean;
  to?: RouteLocationRaw;
  current?: boolean;
  onOpen?: () => void;
}>();

const { t } = useI18n();
const sameIdentifier = computed(() => !!props.identifier && props.identifier === props.label);
const linkAttrs = computed((): { "aria-current"?: "true" } =>
  props.current === undefined ? {} : { "aria-current": props.current ? "true" : undefined },
);
</script>

<template>
  <div
    class="identity-cell"
    :class="{ 'identity-cell--wrap-mobile': wrapLabelOnMobile }"
    @click.stop
  >
    <div class="identity-name">
      <RouterLink
        v-if="to"
        :to="to"
        v-bind="linkAttrs"
        class="identity-label identity-link block truncate font-medium"
        :title="label"
      >
        {{ label }}
      </RouterLink>
      <Button
        v-else-if="props.onOpen"
        variant="link"
        type="button"
        class="identity-label !justify-start !p-0 cursor-pointer font-medium"
        :title="label"
        @click="props.onOpen?.()"
      >
        <span class="block truncate">{{ label }}</span>
      </Button>
      <span v-else class="identity-label block truncate font-medium" :title="label">
        {{ label }}
      </span>
      <CopyButton
        v-if="copyableLabel || sameIdentifier"
        class="shrink-0"
        :class="{ 'identity-name-copy': !sameIdentifier }"
        :text="label"
        :label="t('common.copyNamed', { name: label })"
      />
    </div>
    <div v-if="(identifier && !sameIdentifier) || $slots.meta" class="identity-meta">
      <slot name="meta" />
      <template v-if="identifier && !sameIdentifier">
        <span class="min-w-0 truncate font-mono" :title="identifier">{{ identifier }}</span>
        <CopyButton :text="identifier" />
      </template>
    </div>
  </div>
</template>

<style scoped>
.identity-cell {
  display: flex;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 0;
}

.identity-name {
  display: flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 4px;
}

.identity-label {
  max-width: 100%;
  min-width: 0;
  height: auto;
  border: 0;
  font-size: var(--font-size-body);
  line-height: 20px;
}

.identity-link {
  color: var(--brand-link);
  text-decoration: none;
}

.identity-link:hover {
  text-decoration: underline;
}

.identity-link[aria-current="true"] {
  font-weight: 600;
}

.identity-label > :deep(span) {
  display: block;
  min-width: 0;
}

@media (hover: hover) and (pointer: fine) {
  .identity-name-copy {
    opacity: 0;
    transition: opacity var(--xiaoai-motion);
  }

  .identity-cell:hover .identity-name-copy,
  .identity-name-copy:focus-visible,
  .identity-name-copy[data-copied] {
    opacity: 1;
  }
}

.identity-meta {
  display: flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 4px;
  color: var(--ink-muted);
  font-size: var(--font-size-support);
  line-height: 16px;
}

/* A compact hit area keeps the two-line identity cell within the list row height. */
.identity-meta :deep(.copy-button) {
  width: 16px;
  height: 16px;
}

@media (width < 768px) {
  .identity-cell--wrap-mobile .identity-label,
  .identity-cell--wrap-mobile .identity-label :deep(span) {
    overflow-wrap: anywhere;
    white-space: normal;
  }
}
</style>
