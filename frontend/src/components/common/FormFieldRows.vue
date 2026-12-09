<template>
  <div class="form-field-rows">
    <slot />
  </div>
</template>

<style scoped>
.form-field-rows {
  min-inline-size: 0;
  container: form-fields / inline-size;
}
</style>
