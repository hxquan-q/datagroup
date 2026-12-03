<script setup lang="ts">
import { definePage } from "vue-router/experimental";

// 字段已并入“表与字段”页的右栏，旧链接跳到对应表
definePage({
  redirect: (to) => {
    const { id, tableId } = to.params as { id: string; tableId: string };
    const query = { ...to.query };
    delete query.tableName;
    return {
      path: `/datasources/${id}/tables`,
      query: { ...query, table: tableId },
    };
  },
});
</script>

<template>
  <div />
</template>
