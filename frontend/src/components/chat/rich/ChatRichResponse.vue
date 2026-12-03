<script setup lang="ts">
import { math } from "@stream-markdown/math";
import { useMutationObserver } from "@vueuse/core";
import { ElMessage } from "element-plus";
import { onMounted, shallowRef, useId, useTemplateRef } from "vue";
import type { ControlsConfig, Extensions } from "vue-stream-markdown";
import MessageResponse from "~/components/ai-elements/message/MessageResponse.vue";
import { useMarkdownExtensions } from "~/components/ai-elements/message/useMarkdownExtensions";
import { copyToClipboard } from "~/utils/clipboard";
import type { ChatArtifact } from "./chatArtifact";
import {
  artifactLanguage,
  chatMarkdownOptions,
  completeChatMarkdown,
  isClosedArtifact,
  safeMermaid,
} from "./chatMarkdown";
import { useRichMessages } from "./richMessages";
import "katex/dist/katex.min.css";

const props = withDefaults(
  defineProps<{ text: string; streaming?: boolean; id: string; enableArtifacts?: boolean }>(),
  { streaming: false, enableArtifacts: true },
);
const emit = defineEmits<{ preview: [artifact: ChatArtifact] }>();
const { locale, richT } = useRichMessages();
const { extensions: defaultExtensions } = useMarkdownExtensions();

const extensions: Extensions = {
  ...defaultExtensions,
  mermaid: safeMermaid(),
  math: math({ config: { trust: false, throwOnError: false, maxSize: 20, maxExpand: 500 } }),
};
const previewers = { components: { html: false }, progressive: { mermaid: false } };

const controls: ControlsConfig = {
  code: {
    customize(builtins, { node, nodeKey }) {
      const actions = builtins.map((item) =>
        item.key === "copy"
          ? {
              ...item,
              async onClick() {
                if (await copyToClipboard(node.value)) ElMessage.success(richT("copied"));
                else ElMessage.error(richT("copyFailed"));
              },
            }
          : item,
      );
      const language = artifactLanguage(node.lang);
      if (props.enableArtifacts && language && isClosedArtifact(node.meta) && node.value.trim()) {
        actions.unshift({
          key: "chat-artifact",
          name: richT("preview"),
          icon: "preview",
          variant: "text",
          onClick: () =>
            emit("preview", { id: `${props.id}:${nodeKey}`, language, code: node.value }),
        });
      }
      return actions;
    },
  },
};

const namespace = useId();
const body = useTemplateRef<HTMLElement>("body");
const headings = shallowRef<{ id: string; text: string; level: number }[]>([]);

function readHeadings() {
  if (props.streaming) return;
  const elements = body.value?.querySelectorAll<HTMLElement>("h1, h2, h3, h4, h5, h6") ?? [];
  headings.value = Array.from(elements, (element, i) => {
    const id = `chat-heading-${namespace}-${i}`;
    element.id = id;
    element.tabIndex = -1;
    return { id, text: element.textContent?.trim() ?? "", level: Number(element.tagName[1]) };
  }).filter((heading) => heading.text);
}

function jumpToHeading(id: string) {
  const heading = body.value?.querySelector<HTMLElement>(`#${id}`);
  heading?.focus({ preventScroll: true });
  heading?.scrollIntoView({ block: "start" });
}

onMounted(readHeadings);
useMutationObserver(body, readHeadings, { childList: true, subtree: true, characterData: true });
</script>

<template>
  <div class="chat-rich-response">
    <div ref="body" class="answer-body">
      <MessageResponse
        :content="text"
        :mode="streaming ? 'streaming' : 'static'"
        :caret="streaming ? 'circle' : undefined"
        :enable-animate="false"
        :locale="locale"
        :extensions="extensions"
        :controls="controls"
        :completion="completeChatMarkdown"
        :parser-options="chatMarkdownOptions"
        :previewers="previewers"
        :image-options="{ referrerPolicy: 'no-referrer' }"
        :link-options="{ favicon: false }"
      />
    </div>
    <details v-if="!streaming && headings.length >= 2" class="answer-outline">
      <summary>{{ richT("outline") }}</summary>
      <nav :aria-label="richT('outline')">
        <ul>
          <li
            v-for="heading in headings"
            :key="heading.id"
            :style="{ paddingInlineStart: `${(heading.level - 1) * 0.65}rem` }"
          >
            <a :href="`#${heading.id}`" @click.prevent="jumpToHeading(heading.id)">
              {{ heading.text }}
            </a>
          </li>
        </ul>
      </nav>
    </details>
  </div>
</template>

<style scoped>
.chat-rich-response,
.answer-body {
  min-width: 0;
}

.answer-outline {
  margin-block-start: 0.75rem;
  color: var(--muted-foreground);
  font-size: var(--font-size-body);
}

.answer-outline summary {
  width: fit-content;
  padding-block: 0.25rem;
  cursor: pointer;
}

.answer-outline summary:hover {
  color: var(--foreground);
}

.answer-outline ul {
  max-height: 12rem;
  overflow: auto;
  margin-block: 0.25rem 0;
  border-inline-start: 1px solid var(--border);
  padding-inline-start: 0.75rem;
  list-style: none;
}

.answer-outline a {
  display: inline-block;
  padding-block: 2px;
  color: var(--ep-color-primary);
  overflow-wrap: anywhere;
}

.answer-outline a:hover {
  text-decoration: underline;
}

.answer-body :deep(.stream-markdown) {
  font-size: 0.9375rem;
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.answer-body :deep([data-stream-markdown="p"]) {
  margin-block: 0.75em;
}

.answer-body :deep([data-stream-markdown="p"]:is(li *, td *, th *)) {
  margin-block: 0;
}

.answer-body :deep([data-stream-markdown^="heading-"]) {
  margin-block: 1.25em 0.45em;
  font-size: 1rem;
  line-height: 1.4;
}

.answer-body :deep([data-stream-markdown="heading-1"]) {
  font-size: 1.3125rem;
}

.answer-body :deep([data-stream-markdown="heading-2"]) {
  font-size: 1.125rem;
}

.answer-body :deep([data-stream-markdown="blockquote"]) {
  border-inline-start: 1px solid var(--border);
  padding-inline-start: 0.875rem;
  font-style: normal;
}

.answer-body :deep([data-stream-markdown="caret"]) {
  color: var(--muted-foreground);
  font-size: 0.67em;
  vertical-align: 0.12em;
}

.answer-body :deep([id^="chat-heading-"]) {
  scroll-margin-block-start: 12px;
}
</style>
