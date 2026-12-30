<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import type { DbObject, DbObjectSearch } from "~/api/mcp-tool-test";

defineProps<{ data: DbObjectSearch }>();
const { t } = useI18n();

const objectTypeLabels = computed<Record<DbObject["type"], string>>(() => ({
  TABLE: t("mcpService.toolTest.objectTypeLabels.table"),
  VIEW: t("mcpService.toolTest.objectTypeLabels.view"),
  PROCEDURE: t("mcpService.toolTest.objectTypeLabels.procedure"),
  FUNCTION: t("mcpService.toolTest.objectTypeLabels.function"),
  TRIGGER: t("mcpService.toolTest.objectTypeLabels.trigger"),
  EVENT: t("mcpService.toolTest.objectTypeLabels.event"),
}));

function details(object: DbObject): string[] {
  const lines: string[] = [];
  if (object.parameters !== undefined) {
    lines.push(`${t("mcpService.toolTest.objectParameters")}: ${object.parameters || "—"}`);
  }
  if (object.returns) lines.push(`${t("mcpService.toolTest.objectReturns")}: ${object.returns}`);
  if (object.timing) {
    lines.push(
      `${t("mcpService.toolTest.objectTiming")}: ${object.timing} ON ${object.table ?? ""}`,
    );
  }
  if (object.schedule) {
    lines.push(
      `${t("mcpService.toolTest.objectSchedule")}: ${object.schedule}` +
        (object.status ? ` (${object.status})` : ""),
    );
  }
  return lines;
}
</script>

<template>
  <div class="flex flex-col gap-3">
    <p class="m-0 text-xs text-[var(--ink-secondary)]">
      {{
        data.objects.length
          ? t("mcpService.toolTest.objectSummary", {
              schema: data.schema,
              total: data.total,
              from: data.offset + 1,
              to: data.offset + data.objects.length,
            })
          : t("mcpService.toolTest.objectNone", { schema: data.schema })
      }}
    </p>
    <div
      v-for="object in data.objects"
      :key="`${object.type}:${object.name}`"
      class="object-item flex flex-col gap-1"
    >
      <div class="flex items-center gap-2 min-w-0">
        <span class="shrink-0 text-xs text-[var(--ink-secondary)]">{{
          objectTypeLabels[object.type] ?? object.type
        }}</span>
        <span class="font-mono text-sm truncate">{{ object.name }}</span>
      </div>
      <p v-if="object.comment" class="m-0 text-xs text-[var(--ink-secondary)]">
        {{ object.comment }}
      </p>
      <p
        v-for="line in details(object)"
        :key="line"
        class="m-0 font-mono text-xs text-[var(--ink-secondary)]"
      >
        {{ line }}
      </p>
      <pre v-if="object.ddl" class="object-ddl">{{ object.ddl }}</pre>
      <p v-else-if="object.error" class="m-0 text-xs text-[var(--ep-color-danger)]">
        {{ object.error }}
      </p>
    </div>
  </div>
</template>

<style scoped>
.object-item {
  border-bottom: 1px solid var(--ep-border-color-lighter);
  padding-bottom: 8px;
}
.object-ddl {
  margin: 4px 0 0;
  max-height: 320px;
  overflow: auto;
  font-family: monospace;
  font-size: var(--font-size-support);
  white-space: pre;
  background: var(--ep-fill-color-light);
  border-radius: var(--radius-control);
  padding: 8px 10px;
}
</style>
