<script setup lang="ts">
import { Handle, Position } from "@xyflow/vue";
import { useI18n } from "vue-i18n";
import type { RelationColumnVO } from "~/api/table-relation";
import { qualifiedTableName } from "~/utils/table-name";
import type { TableNodeData } from "./useRelationGraph";
import { portId, tablePortId } from "./relationGraphLayout";

defineProps<{
  data: TableNodeData;
  fields?: ReadonlyMap<string, RelationColumnVO>;
  focusedColumn?: string;
}>();
defineEmits<{ focusColumn: [table: string, column: string] }>();
const { t } = useI18n();
</script>

<template>
  <div class="table-node" :class="{ 'table-node-collapsed': !data.expanded }">
    <div class="table-node-header">
      <Handle
        :id="tablePortId('target', data.table.id)"
        type="target"
        :position="data.expanded ? Position.Left : Position.Top"
        class="table-handle"
      />
      <Handle
        :id="tablePortId('source', data.table.id)"
        type="source"
        :position="data.expanded ? Position.Right : Position.Bottom"
        class="table-handle"
      />
      <span class="table-name" :title="qualifiedTableName(data.table)">
        <span v-if="data.table.schema" class="table-schema">{{ data.table.schema }}.</span
        ><span class="table-base">{{ data.table.name }}</span>
      </span>
      <span
        class="field-count"
        :aria-label="t('relation.joinColumnCount', { count: data.columns.length })"
      >
        {{ data.columns.length }}
      </span>
    </div>
    <template v-if="data.expanded">
      <div v-if="data.columns.length" class="table-column-list">
        <div
          v-for="column in data.columns"
          :key="column"
          class="table-column-row"
          :class="{ 'table-column-active': focusedColumn === column }"
          @click.stop="$emit('focusColumn', data.table.id, column)"
        >
          <Handle
            v-if="data.targetPorts.includes(column)"
            :id="portId('target', data.table.id, column)"
            type="target"
            :position="Position.Left"
            class="field-handle field-handle-left"
          />
          <Handle
            v-if="data.sourcePorts.includes(column)"
            :id="portId('source', data.table.id, column)"
            type="source"
            :position="Position.Right"
            class="field-handle field-handle-right"
          />
          <span class="column-name" :title="column">{{ column }}</span>
          <span v-if="fields?.get(column)?.primary_key" class="key-badge">PK</span>
          <span v-if="fields?.get(column)?.foreign_key" class="key-badge">FK</span>
          <span class="column-type" :title="fields?.get(column)?.column_type">{{
            fields?.get(column)?.column_type
          }}</span>
        </div>
      </div>
      <div v-else class="table-no-columns">{{ t("relation.noJoinColumns") }}</div>
    </template>
  </div>
</template>

<style scoped>
.table-node {
  width: 100%;
  height: 100%;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}
.table-node-header {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding-inline: 8px;
  border-bottom: 1px solid var(--stroke-default);
  border-radius: calc(var(--radius-control) - 1px) calc(var(--radius-control) - 1px) 0 0;
  background: var(--surface-canvas);
}
.table-node-collapsed .table-node-header {
  border-bottom: 0;
  border-radius: calc(var(--radius-control) - 1px);
}
/* The schema gives up its width long before the table name does. */
.table-name {
  display: flex;
  min-width: 0;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}
.table-schema,
.table-base {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.table-schema {
  flex: 0 100 auto;
  color: var(--ink-secondary);
  font-weight: 400;
}
.table-base {
  flex: 0 1 auto;
}
.field-count {
  margin-left: auto;
  padding-inline: 4px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font: var(--font-size-support) var(--font-mono);
}
.table-column-list {
  position: relative;
}
.table-column-row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding-inline: 8px;
  color: var(--ink-primary);
  cursor: pointer;
  font: var(--font-size-support) var(--font-mono);
}
.table-column-row + .table-column-row {
  border-top: 1px solid var(--stroke-default);
}
.table-column-row:hover,
.table-column-active {
  background: var(--brand-soft);
  color: var(--brand-primary);
}
.column-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.column-type {
  max-width: 40%;
  margin-left: auto;
  overflow: hidden;
  color: var(--ink-secondary);
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.key-badge {
  padding-inline: 2px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.table-no-columns {
  padding: 4px 8px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
.field-handle {
  width: 7px;
  height: 7px;
  border: 1px solid var(--surface-default);
  background: var(--ink-secondary);
  opacity: 0.9;
}
.field-handle-left {
  left: -4px;
}
.field-handle-right {
  right: -4px;
}
.table-handle {
  opacity: 0;
}
</style>
