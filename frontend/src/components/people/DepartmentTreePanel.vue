<script setup lang="ts">
import { computed, ref } from "vue";
import { useI18n } from "vue-i18n";
import { ChevronRight } from "@lucide/vue";
import type { UserDepartmentCountVO } from "~/api/people";
import WorkSurface from "~/components/common/WorkSurface.vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Skeleton } from "~/components/ui/skeleton";
import {
  buildDepartmentTree,
  departmentFilterKey,
  filterDepartmentTree,
  sumDepartmentCount,
  type DepartmentFilter,
  type DepartmentTreeChildNode,
  type DepartmentTreeGroupNode,
} from "./departmentTree";

const props = withDefaults(
  defineProps<{
    rows: UserDepartmentCountVO[];
    selected: DepartmentFilter;
    loading?: boolean;
    failed?: boolean;
  }>(),
  { loading: false, failed: false },
);

const emit = defineEmits<{
  "update:selected": [filter: DepartmentFilter];
  retry: [];
}>();

const { t } = useI18n();
const keyword = ref("");
const collapsedKeys = ref<string[]>([]);
const collapsedSet = computed(() => new Set(collapsedKeys.value));

const groups = computed(() => buildDepartmentTree(props.rows));
const totalCount = computed(() => sumDepartmentCount(props.rows));
const filteredGroups = computed(() =>
  filterDepartmentTree(groups.value, keyword.value, {
    unassignedOrg: t("people.deptTree.unassignedOrg"),
    unassignedDept: t("people.deptTree.unassignedDept"),
  }),
);

const selectedKey = computed(() => departmentFilterKey(props.selected));

function groupLabel(group: DepartmentTreeGroupNode): string {
  return group.kind === "unassignedOrg" ? t("people.deptTree.unassignedOrg") : group.label;
}

function childLabel(child: DepartmentTreeChildNode): string {
  return child.kind === "orgUnassignedDept" || child.kind === "unassignedOrgNoDept"
    ? t("people.deptTree.unassignedDept")
    : child.label;
}

function isExpanded(group: DepartmentTreeGroupNode): boolean {
  return Boolean(keyword.value.trim()) || !collapsedSet.value.has(group.key);
}

function toggleGroup(key: string) {
  collapsedKeys.value = collapsedSet.value.has(key)
    ? collapsedKeys.value.filter((item) => item !== key)
    : [...collapsedKeys.value, key];
}

function select(filter: DepartmentFilter) {
  emit("update:selected", filter);
}
</script>

<template>
  <WorkSurface as="div" density="compact" class="dept-tree-panel">
    <h2 class="dept-tree-title">{{ t("people.deptTree.title") }}</h2>
    <Input
      v-model="keyword"
      class="dept-tree-search"
      :placeholder="t('people.deptTree.searchPlaceholder')"
      :aria-label="t('people.deptTree.searchPlaceholder')"
      autocomplete="off"
    />

    <div class="dept-tree-body">
      <div
        v-if="loading && !rows.length"
        class="grid gap-2 p-1"
        role="status"
        :aria-label="t('people.deptTree.title')"
      >
        <Skeleton
          v-for="index in 5"
          :key="index"
          class="h-6 w-full motion-reduce:animate-none"
          aria-hidden="true"
        />
      </div>
      <div v-else-if="failed && !rows.length" class="dept-tree-failed" role="alert">
        <span>{{ t("people.deptTree.loadFailed") }}</span>
        <Button type="button" variant="outline" size="sm" @click="emit('retry')">
          {{ t("common.refresh") }}
        </Button>
      </div>
      <ul v-else class="dept-tree" :aria-label="t('people.deptTree.label')">
        <li>
          <button
            type="button"
            class="dept-tree-node dept-tree-all"
            :class="{ 'is-selected': selectedKey === 'all' }"
            :aria-pressed="selectedKey === 'all'"
            @click="select({ kind: 'all' })"
          >
            <span class="dept-tree-label">{{ t("people.deptTree.allPeople") }}</span>
            <span class="dept-tree-count">{{ totalCount }}</span>
          </button>
        </li>

        <li v-if="!filteredGroups.length" class="dept-tree-hint">
          {{ keyword.trim() ? t("common.noSearchResults") : t("people.deptTree.empty") }}
        </li>

        <li v-for="group in filteredGroups" :key="group.key">
          <div class="dept-tree-group-row">
            <Button
              v-if="group.children.length"
              type="button"
              variant="ghost"
              size="icon-sm"
              class="dept-tree-toggle"
              :aria-expanded="isExpanded(group)"
              :aria-label="groupLabel(group)"
              @click="toggleGroup(group.key)"
            >
              <ChevronRight
                :size="14"
                :stroke-width="1.75"
                :class="{ 'rotate-90': isExpanded(group) }"
                aria-hidden="true"
              />
            </Button>
            <span v-else class="dept-tree-toggle-spacer" aria-hidden="true" />
            <button
              type="button"
              class="dept-tree-node"
              :class="{ 'is-selected': selectedKey === group.key }"
              :aria-pressed="selectedKey === group.key"
              :title="groupLabel(group)"
              @click="select(group.filter)"
            >
              <span class="dept-tree-label">{{ groupLabel(group) }}</span>
              <span class="dept-tree-count">{{ group.count }}</span>
            </button>
          </div>

          <ul v-if="isExpanded(group)" class="dept-tree-children">
            <li v-for="child in group.children" :key="child.key">
              <button
                type="button"
                class="dept-tree-node dept-tree-child"
                :class="{ 'is-selected': selectedKey === child.key }"
                :aria-pressed="selectedKey === child.key"
                :title="childLabel(child)"
                @click="select(child.filter)"
              >
                <span class="dept-tree-label">{{ childLabel(child) }}</span>
                <span class="dept-tree-count">{{ child.count }}</span>
              </button>
            </li>
          </ul>
        </li>
      </ul>
    </div>
  </WorkSurface>
</template>

<style scoped>
.dept-tree-panel {
  min-block-size: 0;
}

.dept-tree-title {
  margin: 0;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  font-weight: 600;
  line-height: 20px;
}

.dept-tree-search {
  flex: none;
}

.dept-tree-body {
  flex: 1 1 auto;
  min-block-size: 0;
  overflow-y: auto;
}

[data-section-bounded-content] .dept-tree-panel {
  overflow: hidden;
}

.dept-tree,
.dept-tree-children {
  margin: 0;
  padding: 0;
  list-style: none;
}

.dept-tree-group-row {
  display: flex;
  align-items: center;
  min-width: 0;
}

.dept-tree-toggle {
  flex: none;
  margin-inline-start: 2px;
}

.dept-tree-toggle-spacer {
  flex: none;
  width: 26px;
}

.dept-tree-group-row .dept-tree-node {
  flex: 1 1 0;
  min-width: 0;
}

.dept-tree-node {
  display: flex;
  width: 100%;
  min-height: 36px;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 8px 6px 10px;
  border: 0;
  border-inline-start: 2px solid transparent;
  background: transparent;
  color: var(--ink-primary);
  font: inherit;
  font-size: var(--font-size-body);
  text-align: start;
  cursor: pointer;
}

.dept-tree-child {
  padding-inline-start: 28px;
  font-size: var(--font-size-support);
}

.dept-tree-node:hover {
  background: var(--surface-subtle);
}

.dept-tree-node:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.dept-tree-node.is-selected {
  border-inline-start-color: var(--brand-primary);
  background: var(--brand-soft);
}

.dept-tree-node.is-selected .dept-tree-label {
  color: var(--ink-heading);
  font-weight: 500;
}

.dept-tree-label {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dept-tree-count {
  flex: none;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-variant-numeric: tabular-nums;
}

.dept-tree-hint,
.dept-tree-failed {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.dept-tree-hint {
  padding: 8px 10px;
}

.dept-tree-failed {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--status-danger);
}
</style>
