<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";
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
const mobile = useMediaQuery("(width < 768px)");

function lastLogin(user: UserAccountVO): string {
  return user.last_login_at ? formatDateTime(user.last_login_at) : t("people.neverLoggedIn");
}
</script>

<template>
  <div class="user-table-wrap">
    <table v-if="!mobile" class="people-select-table" :aria-label="t('people.users.tableLabel')">
      <thead>
        <tr>
          <th scope="col" class="col-name">{{ t("people.fields.name") }}</th>
          <th scope="col" class="col-dept">{{ t("people.fields.dept") }}</th>
          <th scope="col" class="col-role">{{ t("people.fields.role") }}</th>
          <th scope="col" class="col-status">{{ t("people.fields.status") }}</th>
          <th scope="col" class="col-last hide-narrow">
            {{ t("people.fields.lastLogin") }}
          </th>
        </tr>
      </thead>
      <tbody>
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
              <span class="person-login">{{ user.name }}</span>
            </button>
          </td>
          <td class="col-dept">
            <span class="cell-truncate" :title="user.dept || undefined">{{
              user.dept || "—"
            }}</span>
          </td>
          <td class="col-role">{{ roleLabel(user.role, translate) }}</td>
          <td class="col-status">
            <StatusBadge :tone="statusTone(user.status)">
              {{ statusLabel(user.status, translate) }}
            </StatusBadge>
          </td>
          <td class="col-last hide-narrow">
            <span class="cell-truncate text-xs" :title="lastLogin(user)">{{
              lastLogin(user)
            }}</span>
          </td>
        </tr>
      </tbody>
    </table>

    <ul v-else class="people-card-list" :aria-label="t('people.users.tableLabel')">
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
          <span class="person-login">{{ user.name }}</span>
          <span class="person-card-meta">
            {{ user.dept || "—" }} · {{ roleLabel(user.role, translate) }}
          </span>
          <span class="person-card-meta">
            {{ t("people.fields.lastLogin") }}：{{ lastLogin(user) }}
          </span>
        </button>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.user-table-wrap {
  min-width: 0;
  container-type: inline-size;
}

.people-select-table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: var(--font-size-body);
}

.people-select-table th {
  padding: 7px 10px;
  border-block-end: 1px solid var(--stroke-default);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 400;
  text-align: start;
  white-space: nowrap;
}

.people-select-table td {
  height: 52px;
  padding: 6px 10px;
  overflow: hidden;
  border-block-end: 1px solid var(--stroke-default);
  color: var(--ink-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.people-select-table tbody tr:last-child td {
  border-block-end: 0;
}

.col-name {
  width: auto;
}

.col-dept {
  width: 82px;
}

.col-role {
  width: 62px;
}

.col-status {
  width: 76px;
}

.col-last {
  width: 128px;
}

.people-select-row {
  cursor: pointer;
}

.people-select-row:hover td {
  background: var(--surface-subtle);
}

.people-select-row.is-selected td {
  background: var(--brand-soft);
}

.people-select-row.is-selected td:first-child {
  box-shadow: inset 2px 0 0 var(--brand-primary);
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

.people-card-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.people-card-list li + li {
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

@container (width < 560px) {
  .hide-narrow {
    display: none;
  }
}
</style>
