<script setup lang="ts">
import PeopleTable from "./PeopleTable.vue";
import { useI18n } from "vue-i18n";
import type { UserAccountVO } from "~/api/people";
import StatusBadge from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { displayPersonName, roleLabel, statusLabel, statusTone } from "./peopleFormat";

defineProps<{
  users: UserAccountVO[];
  selectedId: string | null;
}>();

const emit = defineEmits<{ (e: "select", id: string): void }>();
const { t } = useI18n();
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);

function lastLogin(user: UserAccountVO): string {
  return user.last_login_at ? formatDateTime(user.last_login_at) : t("people.neverLoggedIn");
}
</script>

<template>
  <PeopleTable :label="t('people.users.tableLabel')">
    <template #columns>
      <th scope="col" class="col-name">{{ t("people.fields.name") }}</th>
      <th scope="col" class="col-dept">{{ t("people.fields.dept") }}</th>
      <th scope="col" class="col-role">{{ t("people.fields.role") }}</th>
      <th scope="col" class="col-status">{{ t("people.fields.status") }}</th>
      <th scope="col" class="col-last hide-narrow">
        {{ t("people.fields.lastLogin") }}
      </th>
    </template>
    <tr
      v-for="user in users"
      :key="user.id"
      class="people-select-row"
      :class="{ 'is-selected': user.id === selectedId }"
      @click="emit('select', user.id)"
    >
      <td class="col-name">
        <button
          type="button"
          class="person-cell"
          :aria-pressed="user.id === selectedId"
          :title="displayPersonName(user)"
          @click.stop="emit('select', user.id)"
        >
          <span class="person-name">{{ displayPersonName(user) }}</span>
          <span
            v-if="user.name !== displayPersonName(user)"
            class="person-login"
            :title="user.name"
            >{{ user.name }}</span
          >
        </button>
      </td>
      <td class="col-dept">
        <span class="cell-truncate" :title="user.dept || undefined">{{ user.dept || "—" }}</span>
      </td>
      <td class="col-role">{{ roleLabel(user.role, translate) }}</td>
      <td class="col-status">
        <StatusBadge :tone="statusTone(user.status)">
          {{ statusLabel(user.status, translate) }}
        </StatusBadge>
      </td>
      <td class="col-last hide-narrow">
        <span class="cell-truncate text-xs" :title="lastLogin(user)">{{ lastLogin(user) }}</span>
      </td>
    </tr>
    <template #cards>
      <li v-for="user in users" :key="user.id">
        <button
          type="button"
          class="person-card"
          :class="{ 'is-selected': user.id === selectedId }"
          :aria-pressed="user.id === selectedId"
          @click="emit('select', user.id)"
        >
          <span class="person-card-head">
            <span class="person-name">{{ displayPersonName(user) }}</span>
            <StatusBadge :tone="statusTone(user.status)">
              {{ statusLabel(user.status, translate) }}
            </StatusBadge>
          </span>
          <span v-if="user.name !== displayPersonName(user)" class="person-login">{{
            user.name
          }}</span>
          <span class="person-card-meta flex flex-wrap gap-x-3">
            <span v-if="user.dept">{{ user.dept }}</span>
            <span>{{ roleLabel(user.role, translate) }}</span>
          </span>
          <span class="person-card-meta">
            {{ t("people.fields.lastLogin") }}：{{ lastLogin(user) }}
          </span>
        </button>
      </li>
    </template>
  </PeopleTable>
</template>

<style scoped>
.col-dept {
  width: 24%;
}

.col-role {
  width: max(88px, 14cqi);
}

.col-status {
  width: max(92px, 13cqi);
}

.col-last {
  width: max(144px, 19cqi);
}

.person-cell {
  display: flex;
  width: 100%;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 0;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: start;
  cursor: pointer;
}

.person-cell:focus-visible {
  border-radius: var(--radius-control);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.person-name {
  max-width: 100%;
  overflow: hidden;
  color: var(--ink-heading);
  font-weight: 500;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.person-login {
  max-width: 100%;
  overflow: hidden;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cell-truncate {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

li + li {
  border-block-start: 1px solid var(--stroke-default);
}

.person-card {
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

.person-card.is-selected {
  background: var(--brand-soft);
}

.person-card:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.person-card-head {
  display: flex;
  width: 100%;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.person-card-meta {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

@container (width < 660px) {
  .hide-narrow {
    display: none;
  }
}
</style>
