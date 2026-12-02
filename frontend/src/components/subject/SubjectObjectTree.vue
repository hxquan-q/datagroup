<script setup lang="ts">
import { computed, ref } from "vue";
import { PanelLeftClose, PanelLeftOpen, Search } from "@lucide/vue";
import { useI18n } from "vue-i18n";
import { filterWorkbenchNodes, type WorkbenchNode } from "~/composables/useSubjectWorkbench";

const props = defineProps<{ nodes: WorkbenchNode[]; active: string }>();
const emit = defineEmits<{ navigate: [key: string] }>();
const { t } = useI18n();
const search = ref("");
const collapsed = ref(false);
const visibleNodes = computed(() => filterWorkbenchNodes(props.nodes, search.value));

function selectNode(event: Event) {
  const select = event.target as HTMLSelectElement;
  const key = select.value;
  select.value = props.active;
  emit("navigate", key);
}
</script>

<template>
  <nav
    class="object-tree"
    :class="{ 'is-collapsed': collapsed }"
    :aria-label="t('subjectWorkbench.objects')"
  >
    <div class="desktop-tree">
      <div class="tree-heading">
        <span v-if="!collapsed">{{ t("subjectWorkbench.objects") }}</span>
        <button
          type="button"
          class="tree-toggle"
          :aria-label="t(collapsed ? 'subjectWorkbench.expand' : 'subjectWorkbench.collapse')"
          :aria-expanded="!collapsed"
          aria-controls="subject-object-list"
          @click="collapsed = !collapsed"
        >
          <PanelLeftOpen v-if="collapsed" :size="16" />
          <PanelLeftClose v-else :size="16" />
        </button>
      </div>
      <div v-show="!collapsed" id="subject-object-list">
        <el-input
          v-model="search"
          :prefix-icon="Search"
          :placeholder="t('subjectWorkbench.filter')"
          :aria-label="t('subjectWorkbench.filter')"
          clearable
        />
        <ul v-if="visibleNodes.length" class="tree-nodes">
          <li v-for="node in visibleNodes" :key="node.key">
            <button
              type="button"
              :aria-current="node.key === active ? 'page' : undefined"
              @click="emit('navigate', node.key)"
            >
              <span>{{ node.label }}</span>
              <span v-if="node.count !== undefined" class="tree-count">{{ node.count }}</span>
            </button>
          </li>
        </ul>
        <p v-else class="tree-count mt-2">{{ t("subjectWorkbench.noMatches") }}</p>
      </div>
    </div>
    <label class="mobile-tree">
      <span>{{ t("subjectWorkbench.objects") }}</span>
      <select :value="active" @change="selectNode">
        <option
          v-for="node in nodes"
          :key="node.key"
          :value="node.key"
          :selected="node.key === active"
        >
          {{ node.count === undefined ? node.label : `${node.label} (${node.count})` }}
        </option>
      </select>
    </label>
  </nav>
</template>

<style scoped>
.object-tree {
  width: 240px;
  min-width: 0;
  flex-shrink: 0;
  border-inline-end: 1px solid var(--stroke-default);
}

.object-tree.is-collapsed {
  width: 44px;
}

.desktop-tree {
  position: sticky;
  top: 40px;
  padding: 8px;
}

.tree-heading {
  display: flex;
  min-height: 32px;
  align-items: center;
  justify-content: space-between;
  color: var(--ep-text-color-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
}

.tree-toggle,
.tree-nodes button {
  cursor: pointer;
  border-radius: var(--radius-control);
}

.tree-toggle {
  display: grid;
  width: 28px;
  height: 28px;
  place-items: center;
  color: var(--ep-text-color-secondary);
}

.tree-nodes {
  margin-top: 8px;
}

.tree-nodes button {
  display: flex;
  min-height: 34px;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 8px;
  color: var(--ep-text-color-regular);
  font-size: var(--font-size-body);
  text-align: start;
}

.tree-toggle:hover,
.tree-nodes button:hover {
  background: var(--ep-fill-color-light);
}

.tree-nodes button[aria-current="page"] {
  background: var(--ep-color-primary-light-9);
  color: var(--ep-color-primary);
  font-weight: 600;
}

.tree-count {
  color: var(--ep-text-color-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.mobile-tree {
  display: none;
}

@media (width < 768px) {
  .object-tree,
  .object-tree.is-collapsed {
    width: 100%;
    border-inline-end: 0;
    border-block-end: 1px solid var(--stroke-default);
  }

  .desktop-tree {
    display: none;
  }

  .mobile-tree {
    display: flex;
    min-width: 0;
    align-items: center;
    gap: 10px;
    padding: 8px 12px;
    font-size: var(--font-size-body);
  }

  .mobile-tree select {
    min-width: 0;
    flex: 1;
    min-height: 36px;
    padding: 0 8px;
    border: 1px solid var(--stroke-default);
    border-radius: var(--radius-control);
    background: var(--ep-bg-color);
    color: var(--ep-text-color-primary);
    font-size: inherit;
  }
}
</style>
