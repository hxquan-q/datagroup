<script setup lang="ts">
import { definePage } from "vue-router/experimental";

definePage({ redirect: "/settings/assistant/providers" });
</script>

<template>
  <RouterView />
</template>
