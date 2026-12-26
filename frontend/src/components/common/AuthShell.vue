<script setup lang="ts">
withDefaults(defineProps<{ titleId?: string }>(), { titleId: "login-title" });
</script>

<template>
  <main class="auth-page">
    <section class="auth-panel" :aria-labelledby="titleId">
      <div class="auth-brand">
        <img src="/xiaoai.svg" alt="" width="32" height="32" />
        <span>XIAOAI</span>
      </div>
      <slot />
    </section>
  </main>
</template>

<style scoped>
.auth-page {
  display: grid;
  min-height: 100dvh;
  align-items: safe center;
  justify-items: center;
  padding: 24px 16px;
  background: var(--surface-canvas);
}
.auth-panel {
  width: min(100%, 420px);
  padding: clamp(24px, 5vw, 36px);
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
  box-shadow: var(--shadow-card-hover);
}
.auth-brand {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 24px;
  color: var(--ink-heading);
  font-size: var(--font-size-section);
  font-weight: 600;
  letter-spacing: -0.01em;
}
</style>
