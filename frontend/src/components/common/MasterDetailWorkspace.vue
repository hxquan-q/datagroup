<script setup lang="ts">
import { useElementSize, useMediaQuery } from "@vueuse/core";
import { computed, inject, nextTick, onBeforeUnmount, onMounted, useTemplateRef, watch } from "vue";
import { claimSectionWorkspaceBodies } from "./sectionWorkspaceBodies";

const props = defineProps<{
  /** Used only when the two work areas no longer fit side by side. */
  detailOpen: boolean;
  listLabel: string;
  detailLabel: string;
  /** Change these for new query/page/selection data, not when simply hiding one pane. */
  listScrollKey?: string;
  detailScrollKey?: string;
}>();

const root = useTemplateRef<HTMLElement>("root");
const listPanel = useTemplateRef<HTMLElement>("listPanel");
const listBody = useTemplateRef<HTMLElement>("listBody");
const detailPanel = useTemplateRef<HTMLElement>("detailPanel");
const detailBody = useTemplateRef<HTMLElement>("detailBody");
const phone = useMediaQuery("(width < 768px)");
const { width } = useElementSize(root);
const compact = computed(() => phone.value || (width.value > 0 && width.value < 680));
const slotProps = computed(() => ({ compact: compact.value }));
const claim = inject(claimSectionWorkspaceBodies, undefined);
let release: (() => void) | undefined;
let lastListFocus: HTMLElement | undefined;

onMounted(() => {
  release = claim?.();
});
onBeforeUnmount(() => release?.());

function rememberListFocus(event: FocusEvent) {
  if (event.target instanceof HTMLElement) lastListFocus = event.target;
}

function mountedAndVisible(node: HTMLElement | null | undefined): node is HTMLElement {
  return Boolean(node?.isConnected && node.getClientRects().length);
}

async function focusList() {
  await nextTick();
  const target =
    mountedAndVisible(lastListFocus) && listPanel.value?.contains(lastListFocus)
      ? lastListFocus
      : (listPanel.value?.querySelector<HTMLElement>("[data-pane-focus]") ?? listBody.value);
  if (mountedAndVisible(target)) target.focus({ preventScroll: true });
}

async function focusDetail() {
  await nextTick();
  const target =
    detailPanel.value?.querySelector<HTMLElement>("[data-pane-focus]") ?? detailBody.value;
  if (mountedAndVisible(target)) target.focus({ preventScroll: true });
}

watch(
  () => props.listScrollKey,
  () => listBody.value?.scrollTo({ top: 0 }),
  { flush: "post" },
);
watch(
  () => props.detailScrollKey,
  () => detailBody.value?.scrollTo({ top: 0 }),
  { flush: "post" },
);

defineExpose({ compact, focusList, focusDetail });
</script>

<template>
  <div
    ref="root"
    class="master-detail"
    :class="{ 'master-detail--compact': compact }"
    data-master-detail-workspace
  >
    <div
      v-show="!compact || !detailOpen"
      ref="listPanel"
      class="master-detail-pane"
      data-master-detail-pane="list"
      @focusin="rememberListFocus"
    >
      <div v-if="$slots['list-header']" class="master-detail-header" data-master-detail-header>
        <slot name="list-header" v-bind="slotProps" />
      </div>
      <div
        ref="listBody"
        class="master-detail-body"
        role="region"
        :aria-label="listLabel"
        tabindex="0"
        data-master-detail-body="list"
      >
        <slot name="list-body" v-bind="slotProps" />
      </div>
      <div v-if="$slots['list-footer']" class="master-detail-footer" data-master-detail-footer>
        <slot name="list-footer" v-bind="slotProps" />
      </div>
    </div>

    <div
      v-show="!compact || detailOpen"
      ref="detailPanel"
      class="master-detail-pane"
      data-master-detail-pane="detail"
    >
      <div v-if="$slots['detail-header']" class="master-detail-header" data-master-detail-header>
        <slot name="detail-header" v-bind="slotProps" />
      </div>
      <div
        ref="detailBody"
        class="master-detail-body"
        role="region"
        :aria-label="detailLabel"
        tabindex="0"
        data-master-detail-body="detail"
      >
        <slot name="detail-body" v-bind="slotProps" />
      </div>
      <div v-if="$slots['detail-footer']" class="master-detail-footer" data-master-detail-footer>
        <slot name="detail-footer" v-bind="slotProps" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.master-detail {
  display: grid;
  min-inline-size: 0;
  min-block-size: 0;
  block-size: 100%;
  flex: 1 1 0;
  grid-template-columns: var(--object-list-track) minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  overflow: clip;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}

.master-detail--compact {
  grid-template-columns: minmax(0, 1fr);
}

.master-detail-pane {
  display: grid;
  min-inline-size: 0;
  min-block-size: 0;
  grid-template:
    "head" auto
    "body" minmax(0, 1fr)
    "foot" auto / minmax(0, 1fr);
  overflow: clip;
}

.master-detail:not(.master-detail--compact) [data-master-detail-pane="list"] {
  border-inline-end: 1px solid var(--stroke-default);
  background: var(--surface-subtle);
}

.master-detail-header,
.master-detail-footer {
  min-inline-size: 0;
  padding: 10px 12px;
}

.master-detail-header {
  grid-area: head;
  border-block-end: 1px solid var(--stroke-default);
}

.master-detail-footer {
  grid-area: foot;
  border-block-start: 1px solid var(--stroke-default);
}

.master-detail-body {
  grid-area: body;
  min-inline-size: 0;
  min-block-size: 0;
  overflow: hidden auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}

@media (height < 30rem) {
  .master-detail-header,
  .master-detail-footer {
    padding-block: 4px;
  }
}

.master-detail-body:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}
</style>
