<script setup lang="ts">
import { definePage } from "vue-router/experimental";

// The subject workspace opens on its metrics; old links to /subjects/:id land there.
definePage({
  redirect: (to) => {
    const { id } = to.params as { id: string };
    return { path: `/subjects/${encodeURIComponent(id)}/metrics`, query: to.query };
  },
});
</script>

<template>
  <div />
</template>
