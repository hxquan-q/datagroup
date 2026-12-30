<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { Button } from "~/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "~/components/ui/popover";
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
const { t, locale } = useI18n();
const title = computed(() => props.detailTitle || t("common.aliases"));

const rowRef = ref<HTMLElement>();
const { width: rowWidth } = useElementSize(rowRef);
const previewRef = ref<HTMLElement>();
const shownCount = ref(props.maxVisible);
const anyTruncated = ref(false);

const separator = computed(() => t("common.listSeparator"));
const needsQuoting = (value: string) =>
  value.includes(separator.value.trim()) || value.includes('"') || !value.trim();
const visibleAliases = computed(() =>
  props.aliases
    .slice(0, shownCount.value)
    .map((value) => (needsQuoting(value) ? JSON.stringify(value) : value))
    .join(separator.value),
);
const hiddenCount = computed(() => Math.max(props.aliases.length - shownCount.value, 0));
const showDetail = computed(
  () => hiddenCount.value > 0 || anyTruncated.value || props.aliases.some(needsQuoting),
);

let fitRun = 0;

/** The first alias stays visible even when it needs truncation. */
async function fitAliases() {
  const run = ++fitRun;
  shownCount.value = Math.min(props.maxVisible, props.aliases.length);
  anyTruncated.value = false;
  for (;;) {
    await nextTick();
    const preview = previewRef.value;
    if (run !== fitRun || !preview || preview.scrollWidth <= preview.clientWidth) return;
    if (shownCount.value <= 1) {
      anyTruncated.value = true;
      return;
    }
    shownCount.value--;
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
  void fitAliases();
}

onMounted(fitAliases);
watch([() => props.aliases, () => props.maxVisible, rowWidth, locale], refit);
watch(detailOpen, (open) => {
  if (!open && refitOnClose) {
    refitOnClose = false;
    void fitAliases();
  }
});
</script>

<template>
  <div v-if="aliases.length" ref="rowRef" class="flex min-w-0 items-center gap-1">
    <span ref="previewRef" class="min-w-0 truncate" :title="visibleAliases">{{
      visibleAliases
    }}</span>
    <Popover v-if="showDetail" v-model:open="detailOpen">
      <PopoverTrigger as-child>
        <Button
          type="button"
          size="xs"
          variant="link"
          class="shrink-0"
          :aria-description="[ownerName, title].filter(Boolean).join(' ')"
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
              <div v-if="ownerName" class="chip-detail-meta">{{ ownerName }}</div>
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
          <ul class="grid max-h-60 gap-1 overflow-y-auto">
            <li
              v-for="(alias, index) in aliases"
              :key="index"
              class="whitespace-pre-wrap wrap-anywhere"
            >
              {{ alias || '""' }}
            </li>
          </ul>
        </div>
      </PopoverContent>
    </Popover>
  </div>
  <span v-else class="text-sm text-[var(--ep-text-color-placeholder)]">-</span>
</template>
