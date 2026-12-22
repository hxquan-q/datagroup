<script setup lang="ts">
import { Copy, Download, X } from "@lucide/vue";
import { ElMessage } from "element-plus";
import { computed, ref, watch } from "vue";
import {
  Artifact,
  ArtifactAction,
  ArtifactActions,
  ArtifactContent,
  ArtifactHeader,
  ArtifactTitle,
} from "~/components/ai-elements/artifact";
import { CodeBlock } from "~/components/ai-elements/code-block";
import WebPreview from "~/components/ai-elements/web-preview/WebPreview.vue";
import SegmentedTabs from "~/components/common/SegmentedTabs.vue";
import { copyToClipboard } from "~/utils/clipboard";
import { createArtifactPreview } from "./artifactPreview";
import type { ChatArtifact } from "./chatArtifact";
import { useRichMessages } from "./richMessages";

const props = defineProps<{ artifact: ChatArtifact }>();
const emit = defineEmits<{ close: [] }>();
const { richT } = useRichMessages();
const mode = ref("preview");
const srcdoc = computed(() => createArtifactPreview(props.artifact.code));
const title = computed(() =>
  richT("artifact", { language: props.artifact.language.toUpperCase() }),
);
const tabs = computed(() => [
  { key: "preview", label: richT("preview") },
  { key: "source", label: richT("source") },
]);

watch(
  () => props.artifact.id,
  () => (mode.value = "preview"),
);

async function copySource() {
  if (await copyToClipboard(props.artifact.code)) ElMessage.success(richT("copied"));
  else ElMessage.error(richT("copyFailed"));
}

function downloadSource() {
  const { code, language } = props.artifact;
  const type = language === "svg" ? "image/svg+xml" : "text/html";
  const url = URL.createObjectURL(new Blob([code], { type }));
  const link = document.createElement("a");
  link.href = url;
  link.download = `artifact.${language}`;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
</script>

<template>
  <Artifact class="chat-artifact">
    <ArtifactHeader class="chat-artifact-header">
      <ArtifactTitle>{{ title }}</ArtifactTitle>
      <ArtifactActions>
        <ArtifactAction
          :icon="Copy"
          :label="richT('copy')"
          :title="richT('copy')"
          @click="copySource"
        />
        <ArtifactAction
          :icon="Download"
          :label="richT('download')"
          :title="richT('download')"
          @click="downloadSource"
        />
        <ArtifactAction
          :icon="X"
          :label="richT('close')"
          :title="richT('close')"
          @click="emit('close')"
        />
      </ArtifactActions>
    </ArtifactHeader>
    <SegmentedTabs v-model="mode" :tabs="tabs" class="artifact-tabs" :aria-label="title" />
    <ArtifactContent class="artifact-content">
      <div
        v-if="mode === 'preview'"
        class="artifact-preview"
        role="tabpanel"
        :aria-label="richT('preview')"
      >
        <WebPreview class="artifact-web-preview">
          <!-- The registry's WebPreviewBody grants privileges model output must not have. -->
          <iframe
            :key="artifact.id"
            :title="title"
            :srcdoc="srcdoc"
            sandbox=""
            referrerpolicy="no-referrer"
          />
        </WebPreview>
        <p class="preview-note">{{ richT("previewNote") }}</p>
      </div>
      <div v-else role="tabpanel" :aria-label="richT('source')" class="artifact-source">
        <CodeBlock
          :key="artifact.id"
          :code="artifact.code"
          :language="artifact.language === 'svg' ? 'xml' : 'html'"
          show-line-numbers
        />
      </div>
    </ArtifactContent>
  </Artifact>
</template>

<style scoped>
.chat-artifact {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-width: 0;
  min-height: 0;
  border-color: var(--ep-border-color);
}

.chat-artifact-header {
  gap: 8px;
  border-color: var(--ep-border-color-lighter);
}

.artifact-tabs {
  width: auto;
  margin: 8px 12px 0;
  align-self: flex-start;
}

.artifact-content {
  display: flex;
  flex: 1;
  min-height: 0;
  min-width: 0;
  padding: 12px;
  overflow: clip;
}

.artifact-preview,
.artifact-source {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}

.artifact-preview {
  gap: 8px;
}

.artifact-web-preview {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  border-color: var(--ep-border-color-lighter);
}

.artifact-web-preview iframe {
  flex: 1;
  width: 100%;
  min-height: 0;
  border: 0;
  background: white;
}

.artifact-source {
  overflow: auto;
}

.preview-note {
  flex: none;
  margin: 0;
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
}
</style>
