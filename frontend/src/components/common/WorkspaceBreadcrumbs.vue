<script setup lang="ts">
import { useI18n } from "vue-i18n";
import {
  Breadcrumb,
  BreadcrumbItem,
  BreadcrumbLink,
  BreadcrumbList,
  BreadcrumbPage,
  BreadcrumbSeparator,
} from "~/components/ui/breadcrumb";
import type { WorkspaceBreadcrumb } from "~/composables/workspaceBreadcrumbs";

defineProps<{ items: WorkspaceBreadcrumb[] }>();

const { t } = useI18n();
</script>

<template>
  <Breadcrumb :aria-label="t('common.breadcrumbs')">
    <BreadcrumbList class="flex-nowrap">
      <template v-for="(item, index) in items" :key="index">
        <BreadcrumbSeparator v-if="index > 0" />
        <BreadcrumbItem class="max-w-44">
          <BreadcrumbLink v-if="item.to" as-child>
            <RouterLink :to="item.to" :title="item.label">{{ item.label }}</RouterLink>
          </BreadcrumbLink>
          <BreadcrumbPage v-else :title="item.label">{{ item.label }}</BreadcrumbPage>
        </BreadcrumbItem>
      </template>
    </BreadcrumbList>
  </Breadcrumb>
</template>
