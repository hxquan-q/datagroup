<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import type { AdminAuditLogVO } from "~/api/people";
import { formatDateTime } from "~/composables/datetime";
import { summarizeAuditChange } from "./auditFormat";

const props = defineProps<{
  logs: AdminAuditLogVO[];
  groupNames?: ReadonlyMap<string, string>;
}>();

const { t } = useI18n();
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);
const mobile = useMediaQuery("(width < 768px)");

function actionLabel(log: AdminAuditLogVO): string {
  return t(`people.audit.action.${log.action}`);
}

function targetTypeLabel(log: AdminAuditLogVO): string {
  return t(`people.audit.targetType.${log.target_type}`);
}

function targetName(log: AdminAuditLogVO): string {
  return log.target_key || log.target_id || "—";
}

function operatorName(log: AdminAuditLogVO): string {
  return log.operator_name || log.operator_id || "—";
}

function changeSummary(log: AdminAuditLogVO): string {
  return summarizeAuditChange(log, translate, { groupNames: props.groupNames }) || "—";
}
</script>

<template>
  <div class="log-table-wrap">
    <table
      v-if="!mobile"
      class="people-data-table audit-table"
      :aria-label="t('people.auditLogs.tableLabel')"
    >
      <thead>
        <tr>
          <th scope="col" class="col-time">{{ t("people.auditLogs.time") }}</th>
          <th scope="col" class="col-operator">{{ t("people.auditLogs.operator") }}</th>
          <th scope="col" class="col-action">{{ t("people.auditLogs.actionLabel") }}</th>
          <th scope="col" class="col-target">{{ t("people.auditLogs.target") }}</th>
          <th scope="col" class="col-change">{{ t("people.auditLogs.change") }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="log in logs" :key="log.id">
          <td class="col-time">{{ formatDateTime(log.created_at) }}</td>
          <td class="col-operator">
            <span class="text-truncate" :title="operatorName(log)">{{ operatorName(log) }}</span>
          </td>
          <td class="col-action">{{ actionLabel(log) }}</td>
          <td class="col-target">
            <span class="target-cell">
              <span class="text-truncate target-name" :title="targetName(log)">
                {{ targetName(log) }}
              </span>
              <span class="target-type">{{ targetTypeLabel(log) }}</span>
            </span>
          </td>
          <td class="col-change">
            <span class="text-truncate" :title="changeSummary(log)">{{ changeSummary(log) }}</span>
          </td>
        </tr>
      </tbody>
    </table>

    <ul v-else class="people-card-list" :aria-label="t('people.auditLogs.tableLabel')">
      <li v-for="log in logs" :key="log.id" class="log-card">
        <span class="log-card-head">
          <span class="log-card-time">{{ formatDateTime(log.created_at) }}</span>
          <span class="log-card-action">{{ actionLabel(log) }}</span>
        </span>
        <span class="log-card-target">
          {{ targetName(log) }}
          <span class="log-card-type">{{ targetTypeLabel(log) }}</span>
        </span>
        <span class="log-card-meta">
          {{ t("people.auditLogs.operator") }}：{{ operatorName(log) }}
        </span>
        <span class="log-card-meta">{{ changeSummary(log) }}</span>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.log-table-wrap {
  min-width: 0;
  container-type: inline-size;
}

.people-data-table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: var(--font-size-body);
}

.people-data-table th {
  padding: 7px 12px;
  border-block-end: 1px solid var(--stroke-default);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 400;
  text-align: start;
  white-space: nowrap;
}

.people-data-table td {
  height: var(--table-row-min);
  padding: 6px 12px;
  overflow: hidden;
  border-block-end: 1px solid var(--stroke-default);
  color: var(--ink-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.people-data-table tbody tr:last-child td {
  border-block-end: 0;
}

.col-time {
  width: 150px;
}

.col-operator {
  width: 110px;
}

.col-action {
  width: 96px;
}

.col-target {
  width: 190px;
}

.col-change {
  width: auto;
}

.text-truncate {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.target-cell {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 0;
}

.target-name {
  color: var(--ink-heading);
  line-height: 19px;
}

.target-type {
  overflow: hidden;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 16px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.people-card-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.log-card {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
  padding: 12px 14px;
  border-block-end: 1px solid var(--stroke-default);
}

.log-card:last-child {
  border-block-end: 0;
}

.log-card-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.log-card-time {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.log-card-action {
  color: var(--ink-heading);
  font-size: var(--font-size-support);
  font-weight: 500;
}

.log-card-target {
  overflow: hidden;
  color: var(--ink-heading);
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-card-type {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.log-card-meta {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

@container (width < 760px) {
  .col-operator {
    display: none;
  }
}
</style>
