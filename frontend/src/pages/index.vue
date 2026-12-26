<script setup lang="ts">
import AdminWorkbench from "~/components/workbench/AdminWorkbench.vue";
import MemberWorkbench from "~/components/workbench/MemberWorkbench.vue";
import { useAuthStore } from "~/stores/auth";

const auth = useAuthStore();
</script>

<template>
  <AdminWorkbench v-if="auth.user && auth.isAdmin" />
  <MemberWorkbench v-else-if="auth.user" />
</template>
