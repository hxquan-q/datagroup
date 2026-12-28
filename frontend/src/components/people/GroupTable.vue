<script setup lang="ts">
import PeopleTable from "./PeopleTable.vue";
import { useI18n } from "vue-i18n";
import StatusBadge from "~/components/common/StatusBadge.vue";
import { displayGroupName, type UserGroupListItem } from "./peopleFormat";

defineProps<{
  items: UserGroupListItem[];
  selectedId: string | null;
}>();

const emit = defineEmits<{ (e: "select", id: string): void }>();
const { t } = useI18n();
</script>

<template>
  <PeopleTable :label="t('people.groups.tableLabel')">
    <template #columns>
      <th scope="col" class="col-name">{{ t("people.groups.name") }}</th>
      <th scope="col" class="col-members">{{ t("people.groups.members") }}</th>
      <th scope="col" class="col-subjects">{{ t("people.detail.subjects") }}</th>
    </template>
    <tr
      v-for="item in items"
      :key="item.group.id"
      class="people-select-row"
      :class="{ 'is-selected': item.group.id === selectedId }"
      @click="emit('select', item.group.id)"
    >
      <td class="col-name">
        <button
          type="button"
          class="group-cell"
          :aria-pressed="item.group.id === selectedId"
          :title="displayGroupName(item.group, t)"
          @click.stop="emit('select', item.group.id)"
        >
          <span class="group-cell-head">
            <span class="group-name">{{ displayGroupName(item.group, t) }}</span>
            <StatusBadge v-if="item.group.built_in" variant="tag">
              {{ t("people.groups.builtIn") }}
            </StatusBadge>
          </span>
          <span v-if="item.group.description" class="group-desc">{{ item.group.description }}</span>
          <span v-else-if="item.group.built_in" class="group-desc">{{
            t("people.groups.allUsersHint")
          }}</span>
        </button>
      </td>
      <td class="col-members">
        <span class="cell-num">{{ item.group.member_count }}</span>
      </td>
      <td class="col-subjects">
        <div v-if="item.subjects.length" class="group-subjects">
          <StatusBadge
            v-for="subject in item.subjects.slice(0, 2)"
            :key="subject"
            variant="tag"
            class="group-subject-tag"
            :title="subject"
          >
            {{ subject }}
          </StatusBadge>
          <StatusBadge
            v-if="item.subjects.length > 2"
            variant="tag"
            :title="item.subjects.join('、')"
          >
            +{{ item.subjects.length - 2 }}
          </StatusBadge>
        </div>
        <span v-else class="group-no-subjects">
          {{ t("people.groups.noSubjects") }}
        </span>
      </td>
    </tr>
    <template #cards>
      <li v-for="item in items" :key="item.group.id">
        <button
          type="button"
          class="group-card"
          :class="{ 'is-selected': item.group.id === selectedId }"
          :aria-pressed="item.group.id === selectedId"
          @click="emit('select', item.group.id)"
        >
          <span class="group-cell-head">
            <span class="group-name">{{ displayGroupName(item.group, t) }}</span>
            <StatusBadge v-if="item.group.built_in" variant="tag">
              {{ t("people.groups.builtIn") }}
            </StatusBadge>
          </span>
          <span v-if="item.group.description" class="group-desc">{{ item.group.description }}</span>
          <span class="group-card-meta">
            {{ t("people.groups.memberCount", { count: item.group.member_count }) }}
          </span>
          <span class="group-card-meta">
            {{ t("people.detail.subjects") }}：{{
              item.subjects.length ? item.subjects.join("、") : t("people.groups.noSubjects")
            }}
          </span>
        </button>
      </li>
    </template>
  </PeopleTable>
</template>

<style scoped>
.col-members {
  width: max(84px, 16cqi);
}

.col-subjects {
  width: 42%;
}

.group-cell {
  display: flex;
  width: 100%;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: start;
  cursor: pointer;
}

.group-cell:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.group-cell-head {
  display: flex;
  max-width: 100%;
  min-width: 0;
  align-items: center;
  gap: 6px;
}

.group-name {
  min-width: 0;
  overflow: hidden;
  color: var(--ink-heading);
  font-weight: 500;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.group-desc {
  max-width: 100%;
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cell-num {
  font-variant-numeric: tabular-nums;
}

.group-subjects {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 4px;
  overflow: hidden;
}

.group-subject-tag {
  max-width: 44%;
  overflow: hidden;
  text-overflow: ellipsis;
}

.group-no-subjects {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

li + li {
  border-block-start: 1px solid var(--stroke-default);
}

.group-card {
  display: flex;
  width: 100%;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  padding: 12px 14px;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: start;
  cursor: pointer;
}

.group-card.is-selected {
  background: var(--brand-soft);
}

.group-card:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.group-card-meta {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

@container (width < 500px) {
  .col-subjects {
    width: 128px;
  }

  .group-subject-tag {
    max-width: 56px;
  }
}
</style>
