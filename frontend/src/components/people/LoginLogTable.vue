<script setup lang="ts">
import { useMediaQuery } from "@vueuse/core";
import { useI18n } from "vue-i18n";
import type { LoginLogVO } from "~/api/people";
import StatusBadge from "~/components/common/StatusBadge.vue";
import { formatDateTime } from "~/composables/datetime";
import { loginResultLabel, loginResultTone, loginSourceAddress } from "./peopleFormat";

defineProps<{ logs: LoginLogVO[] }>();

const { t } = useI18n();
const translate = (key: string, params?: Record<string, unknown>) =>
  params ? t(key, params) : t(key);
const mobile = useMediaQuery("(width < 768px)");

function sourceTitle(log: LoginLogVO): string | undefined {
  const addresses = [log.client_ip, log.peer_ip].filter((value): value is string => Boolean(value));
  return addresses.length ? Array.from(new Set(addresses)).join(" / ") : undefined;
}
</script>

<template>
  <div class="log-table-wrap">
    <table
      v-if="!mobile"
      class="people-data-table login-table"
      :aria-label="t('people.loginLogs.tableLabel')"
    >
      <thead>
        <tr>
          <th scope="col" class="col-time">{{ t("people.loginLogs.time") }}</th>
          <th scope="col" class="col-login">{{ t("people.loginLogs.loginName") }}</th>
          <th scope="col" class="col-result">{{ t("people.loginLogs.result") }}</th>
          <th scope="col" class="col-address">{{ t("people.loginLogs.sourceAddress") }}</th>
          <th scope="col" class="col-agent">{{ t("people.loginLogs.client") }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="log in logs" :key="log.id">
          <td class="col-time">{{ formatDateTime(log.created_at) }}</td>
          <td class="col-login">
            <span class="mono-truncate" :title="log.login_name">{{ log.login_name }}</span>
          </td>
          <td class="col-result">
            <StatusBadge :tone="loginResultTone(log.result)">
              {{ loginResultLabel(log.result, translate) }}
            </StatusBadge>
          </td>
          <td class="col-address">
            <span class="mono-truncate" :title="sourceTitle(log)">{{
              loginSourceAddress(log) || "—"
            }}</span>
          </td>
          <td class="col-agent">
            <span class="text-truncate" :title="log.user_agent || undefined">{{
              log.user_agent || "—"
            }}</span>
          </td>
        </tr>
      </tbody>
    </table>

    <ul v-else class="people-card-list" :aria-label="t('people.loginLogs.tableLabel')">
      <li v-for="log in logs" :key="log.id" class="log-card">
        <span class="log-card-head">
          <span class="log-card-time">{{ formatDateTime(log.created_at) }}</span>
          <StatusBadge :tone="loginResultTone(log.result)">
            {{ loginResultLabel(log.result, translate) }}
          </StatusBadge>
        </span>
        <span class="log-card-login">{{ log.login_name }}</span>
        <span class="log-card-meta">
          {{ t("people.loginLogs.sourceAddress") }}：{{ loginSourceAddress(log) || "—" }}
        </span>
        <span class="log-card-meta">
          {{ t("people.loginLogs.client") }}：{{ log.user_agent || "—" }}
        </span>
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

.col-login {
  width: 140px;
}

.col-result {
  width: 104px;
}

.col-address {
  width: 140px;
}

.col-agent {
  width: auto;
}

.mono-truncate {
  display: block;
  overflow: hidden;
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.text-truncate {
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

.log-card-login {
  overflow: hidden;
  color: var(--ink-heading);
  font-family: var(--font-mono);
  font-size: var(--font-size-body);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-card-meta {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

@container (width < 720px) {
  .col-agent {
    display: none;
  }
}
</style>
