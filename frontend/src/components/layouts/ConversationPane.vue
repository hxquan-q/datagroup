<template>
  <section class="conversation-pane">
    <header class="conversation-pane-header">
      <slot name="toolbar" />
    </header>
    <slot />
  </section>
</template>

<style scoped>
.conversation-pane {
  display: flex;
  min-inline-size: 0;
  min-block-size: 0;
  flex-direction: column;
}

.conversation-pane-header {
  display: flex;
  flex: none;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 16px;
  border-block-end: 1px solid var(--stroke-default);
}
</style>
