<script setup lang="ts">
import { AtSign, Slash } from "@lucide/vue";
import { computed, nextTick, ref, useId, watch } from "vue";
import { useI18n } from "vue-i18n";
import { PromptInputTextarea, usePromptInput } from "~/components/ai-elements/prompt-input";

const props = defineProps<{
  disabled: boolean;
  commandsEnabled: boolean;
  mentionsEnabled: boolean;
  services: { id: string; name: string }[];
}>();
const emit = defineEmits<{ mention: [serviceId: string]; draft: [text: string] }>();
const { t } = useI18n();
const { setTextInput, textInput } = usePromptInput();
watch(textInput, (text) => emit("draft", text), { flush: "sync" });
const listId = useId();
const region = ref<HTMLElement>();
const menuPanel = ref<HTMLElement>();
const trigger = ref<{ kind: "/" | "@"; start: number; end: number; query: string }>();
const activeIndex = ref(0);
const commands = ["metric", "term", "query"] as const;

const options = computed(() => {
  const menu = trigger.value;
  if (!menu) return [];
  const query = menu.query.toLowerCase();
  if (menu.kind === "@") {
    return props.services
      .filter(({ name }) => name.toLowerCase().includes(query))
      .slice(0, 8)
      .map(({ id, name }) => ({ id, label: name, value: "", detail: "" }));
  }
  return commands
    .filter((name) => name !== "query" || props.mentionsEnabled)
    .map((name) => ({
      id: name,
      label: `/${name}`,
      detail: t(`assistantChat.commands.${name}.name`),
      value: t(`assistantChat.commands.${name}.prompt`),
    }))
    .filter(({ id, detail }) => id.includes(query) || detail.toLowerCase().includes(query));
});

watch(
  () => [props.disabled, props.commandsEnabled, props.mentionsEnabled],
  () => {
    if (
      props.disabled ||
      (trigger.value?.kind === "/" && !props.commandsEnabled) ||
      (trigger.value?.kind === "@" && !props.mentionsEnabled)
    )
      close();
  },
);

watch(options, (items) => {
  activeIndex.value = Math.min(activeIndex.value, Math.max(0, items.length - 1));
});

watch(
  [options, activeIndex],
  () => {
    menuPanel.value?.scrollIntoView({ block: "nearest" });
    document.getElementById(`${listId}-${activeIndex.value}`)?.scrollIntoView({ block: "nearest" });
  },
  { flush: "post" },
);

function textarea() {
  return region.value?.querySelector("textarea");
}

function tokenStart(value: string, caret: number, trigger: "/" | "@"): number {
  let index = caret - 1;
  while (index >= 0 && !/\s/.test(value[index]) && value[index] !== trigger) index--;
  if (index < 0 || value[index] !== trigger) return -1;
  if (trigger === "/" && value.slice(0, index).trim()) return -1;
  if (trigger === "@" && index > 0 && !/\s/.test(value[index - 1])) return -1;
  return index;
}

function tokenEnd(value: string, caret: number, trigger: "/" | "@"): number {
  let index = caret;
  while (index < value.length && !/\s/.test(value[index]) && value[index] !== trigger) index++;
  return index;
}

function syncMenu(node: HTMLTextAreaElement) {
  if (node.selectionStart !== node.selectionEnd) {
    close();
    return;
  }
  const caret = node.selectionStart;
  const slash = props.commandsEnabled ? tokenStart(node.value, caret, "/") : -1;
  const mention = slash < 0 && props.mentionsEnabled ? tokenStart(node.value, caret, "@") : -1;
  const start = slash >= 0 ? slash : mention;
  if (start < 0) {
    close();
    return;
  }
  const kind = slash >= 0 ? ("/" as const) : ("@" as const);
  const next = {
    kind,
    start,
    end: tokenEnd(node.value, caret, kind),
    query: node.value.slice(start + 1, caret),
  };
  if (
    next.kind !== trigger.value?.kind ||
    next.start !== trigger.value?.start ||
    next.query !== trigger.value?.query
  )
    activeIndex.value = 0;
  trigger.value = next;
}

function updateMenu(event: Event) {
  if (event.target instanceof HTMLTextAreaElement && !(event as InputEvent).isComposing) {
    syncMenu(event.target);
  }
}

function close() {
  trigger.value = undefined;
}

function keepMenu(event: KeyboardEvent) {
  if (!trigger.value || event.isComposing) return;
  const items = options.value;
  if (event.key === "Escape") {
    event.preventDefault();
    event.stopPropagation();
    close();
  } else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
    if (!items.length) return;
    event.preventDefault();
    activeIndex.value =
      (activeIndex.value + (event.key === "ArrowDown" ? 1 : -1) + items.length) % items.length;
  } else if (
    (event.key === "Enter" && !event.shiftKey) ||
    (event.key === "Tab" && !event.shiftKey)
  ) {
    const item = items[activeIndex.value];
    if (!item) {
      close();
      return;
    }
    event.preventDefault();
    event.stopPropagation();
    void select(item);
  }
}

async function select(item: (typeof options.value)[number]) {
  const menu = trigger.value;
  const node = textarea();
  if (!menu || !node) return;
  const before = node.value.slice(0, menu.start);
  const after = node.value.slice(menu.end);
  const value = menu.kind === "@" ? "" : item.value;
  if (menu.kind === "@") emit("mention", item.id);
  close();
  setTextInput(before + value + after);
  await nextTick();
  node.focus();
  node.setSelectionRange(before.length + value.length, before.length + value.length);
}

async function openCommands() {
  const node = textarea();
  if (!node) return;
  node.focus();
  const command = /^\s*\/[^\s/]*/.exec(node.value)?.[0];
  if (!command) {
    setTextInput(`/${node.value ? ` ${node.value}` : ""}`);
    await nextTick();
  }
  const caret = command?.length ?? 1;
  node.setSelectionRange(caret, caret);
  syncMenu(node);
}

async function insertPrompt(prompt: string) {
  const node = textarea();
  if (props.disabled || !node) return;
  const before = node.value.slice(0, node.selectionStart);
  const after = node.value.slice(node.selectionEnd);
  const insert =
    (before && !/\s$/.test(before) ? "\n" : "") +
    prompt +
    (after && !/^\s/.test(after) ? "\n" : "");
  if ((before + insert + after).length > node.maxLength) return;
  close();
  setTextInput(before + insert + after);
  await nextTick();
  node.focus();
  node.setSelectionRange(before.length + insert.length, before.length + insert.length);
}

defineExpose({ openCommands, insertPrompt });
</script>

<template>
  <div
    ref="region"
    class="w-full min-w-0"
    @input="updateMenu"
    @click="updateMenu"
    @compositionend="updateMenu"
    @keydown.capture="keepMenu"
    @keyup.left.right.home.end="updateMenu"
    @focusout="close"
  >
    <PromptInputTextarea
      :disabled="disabled"
      maxlength="8000"
      :placeholder="t('assistantChat.placeholder')"
      :aria-label="t('assistantChat.message')"
      :aria-autocomplete="trigger ? 'list' : undefined"
      :aria-controls="trigger ? listId : undefined"
      :aria-activedescendant="trigger && options.length ? `${listId}-${activeIndex}` : undefined"
    />
    <div
      v-if="trigger"
      ref="menuPanel"
      class="command-menu absolute bottom-full z-20 mb-2 w-[min(100%,24rem)] rounded-panel border border-border bg-popover p-1.5 text-popover-foreground"
    >
      <p class="flex items-center gap-2 px-2 py-1.5 text-xs font-medium text-muted-foreground">
        <Slash v-if="trigger.kind === '/'" :size="13" aria-hidden="true" />
        <AtSign v-else :size="13" aria-hidden="true" />
        {{ t(trigger.kind === "/" ? "assistantChat.commandMenu" : "assistantChat.service") }}
      </p>
      <ul
        :id="listId"
        role="listbox"
        :aria-label="
          t(trigger.kind === '/' ? 'assistantChat.commandMenu' : 'assistantChat.service')
        "
        class="max-h-48 overflow-y-auto"
      >
        <li
          v-for="(item, i) in options"
          :id="`${listId}-${i}`"
          :key="item.id"
          role="option"
          :aria-selected="i === activeIndex"
          class="flex cursor-pointer items-baseline gap-2 rounded-md px-2 py-2 text-sm"
          :class="{ 'bg-accent text-accent-foreground': i === activeIndex }"
          @pointerenter="activeIndex = i"
          @mousedown.prevent
          @click="select(item)"
        >
          <span class="truncate font-medium">{{ item.label }}</span>
          <span v-if="item.detail" class="truncate text-xs text-muted-foreground">{{
            item.detail
          }}</span>
        </li>
      </ul>
      <p v-if="!options.length" class="px-2 py-2 text-sm text-muted-foreground" role="status">
        {{ t("assistantChat.noCommandMatches") }}
      </p>
    </div>
  </div>
</template>

<style scoped>
.command-menu {
  box-shadow: var(--shadow-overlay);
}
</style>
