<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "~/components/ui/popover";
import StatusBadge from "./StatusBadge.vue";
import { useElementSize } from "@vueuse/core";

const props = withDefaults(
  defineProps<{
    aliases?: string[];
    ownerName?: string;
    detailTitle?: string;
    maxVisible?: number;
    editable?: boolean;
  }>(),
  {
    aliases: () => [],
    ownerName: "",
    detailTitle: "",
    maxVisible: 3,
    editable: false,
  },
);

const emit = defineEmits<{ (e: "edit"): void }>();
const { t } = useI18n();
const title = computed(() => props.detailTitle || t("common.aliases"));

/** Text width a cut-off chip keeps visible, about four characters; shorter aliases show whole. */
const READABLE_CHIP_TEXT = 48;

const rowRef = ref<HTMLElement>();
const { width: rowWidth } = useElementSize(rowRef);
/** Chips shown in the row: up to `maxVisible`, fewer when the row is too narrow to read them. */
const shownCount = ref(props.maxVisible);
const anyTruncated = ref(false);

const visibleAliases = computed(() => props.aliases.slice(0, shownCount.value));
const hiddenCount = computed(() => Math.max(props.aliases.length - shownCount.value, 0));
const showDetail = computed(() => hiddenCount.value > 0 || anyTruncated.value);

let fitRun = 0;

/**
 * Starts from `maxVisible` chips and drops the last one while any chip shows less than its whole
 * alias and less than READABLE_CHIP_TEXT; the first chip always stays. Measures again after
 * the detail control appears, since it takes room from the chips.
 */
async function fitChips() {
  const run = ++fitRun;
  shownCount.value = Math.min(props.maxVisible, props.aliases.length);
  anyTruncated.value = false;
  for (;;) {
    await nextTick();
    if (run !== fitRun) return;
    const contents = [...(rowRef.value?.querySelectorAll(".semantic-alias-tag") ?? [])];
    const cramped = contents.some(
      (content) => content.clientWidth + 1 < Math.min(content.scrollWidth, READABLE_CHIP_TEXT),
    );
    if (cramped && shownCount.value > 1) {
      shownCount.value -= 1;
      continue;
    }
    const truncated = contents.some((content) => content.scrollWidth > content.clientWidth + 1);
    if (truncated && !anyTruncated.value) {
      anyTruncated.value = true;
      continue;
    }
    return;
  }
}

/** The detail card stays mounted while open; a refit that would unmount it waits until it closes. */
const detailOpen = ref(false);
let refitOnClose = false;

function refit() {
  if (detailOpen.value) {
    refitOnClose = true;
    return;
  }
  void fitChips();
}

onMounted(fitChips);
watch([() => props.aliases, () => props.maxVisible, rowWidth], refit);
watch(detailOpen, (open) => {
  if (!open && refitOnClose) {
    refitOnClose = false;
    void fitChips();
  }
});
</script>

<template>
  <div v-if="aliases.length" ref="rowRef" class="semantic-chip-row">
    <StatusBadge
      v-for="alias in visibleAliases"
      :key="alias"
      variant="tag"
      :title="alias"
      class="min-w-0 max-w-28 shrink"
    >
      <span class="semantic-alias-tag truncate">{{ alias }}</span>
    </StatusBadge>
    <Popover v-if="showDetail" v-model:open="detailOpen">
      <PopoverTrigger as-child>
        <Button
          type="button"
          size="xs"
          variant="secondary"
          class="semantic-overflow-button"
          :aria-label="
            detailTitle ? `${ownerName} · ${detailTitle} · ${aliases.length}` : undefined
          "
          @click.stop
        >
          {{ hiddenCount > 0 ? `+${hiddenCount}` : t("common.detail") }}
        </Button>
      </PopoverTrigger>
      <PopoverContent class="w-75 max-w-[calc(100vw-2rem)]" :aria-label="title">
        <div class="chip-detail-card">
          <div class="chip-detail-header">
            <div>
              <div class="chip-detail-title">{{ title }}</div>
              <div class="chip-detail-meta">{{ ownerName }} · {{ aliases.length }}</div>
            </div>
            <Button
              v-if="editable"
              type="button"
              variant="link"
              @click="
                detailOpen = false;
                emit('edit');
              "
            >
              {{ t("common.edit") }}
            </Button>
          </div>
          <div class="flex flex-wrap gap-1">
            <StatusBadge v-for="alias in aliases" :key="alias" variant="tag">
              <span class="whitespace-normal break-all">{{ alias }}</span>
            </StatusBadge>
          </div>
        </div>
      </PopoverContent>
    </Popover>
  </div>
  <span v-else class="text-sm text-[var(--ep-text-color-placeholder)]">-</span>
</template>
