<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useElementSize } from "@vueuse/core";

const props = withDefaults(
  defineProps<{
    aliases?: string[];
    ownerName?: string;
    maxVisible?: number;
    editable?: boolean;
  }>(),
  {
    aliases: () => [],
    ownerName: "",
    maxVisible: 3,
    editable: false,
  },
);

const emit = defineEmits<{ (e: "edit"): void }>();
const { t } = useI18n();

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
    const tags = [...(rowRef.value?.querySelectorAll(".semantic-alias-tag") ?? [])];
    const contents = tags.map((tag) => tag.querySelector(".ep-tag__content") ?? tag);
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
    <el-tag
      v-for="alias in visibleAliases"
      :key="alias"
      size="small"
      type="info"
      class="semantic-alias-tag"
      :title="alias"
    >
      {{ alias }}
    </el-tag>

    <el-popover
      v-if="showDetail"
      v-model:visible="detailOpen"
      trigger="click"
      placement="bottom"
      :width="300"
    >
      <template #reference>
        <el-button size="small" class="semantic-overflow-button">
          {{ hiddenCount > 0 ? `+${hiddenCount}` : t("common.detail") }}
        </el-button>
      </template>
      <div class="chip-detail-card">
        <div class="chip-detail-header">
          <div>
            <div class="chip-detail-title">{{ t("common.aliases") }}</div>
            <div class="chip-detail-meta">{{ ownerName }} · {{ aliases.length }}</div>
          </div>
          <el-button v-if="editable" link type="primary" size="small" @click="emit('edit')">
            {{ t("common.edit") }}
          </el-button>
        </div>
        <div class="flex flex-wrap gap-1">
          <el-tag
            v-for="alias in aliases"
            :key="alias"
            size="small"
            type="info"
            class="semantic-alias-tag"
          >
            {{ alias }}
          </el-tag>
        </div>
      </div>
    </el-popover>
  </div>
  <span v-else class="text-sm text-[var(--ep-text-color-placeholder)]">-</span>
</template>
