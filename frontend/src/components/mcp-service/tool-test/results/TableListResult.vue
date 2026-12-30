<script setup lang="ts">
import { Empty, EmptyHeader, EmptyDescription } from "~/components/ui/empty";
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { Coins, Menu } from "@lucide/vue";
import type { TableListData } from "~/api/mcp-tool-test";
import { useSystemStore } from "~/stores/system";

const props = defineProps<{ data: TableListData }>();

const { t } = useI18n();
const systemStore = useSystemStore();

const totalTables = computed(
  () => props.data.data_sources?.reduce((sum, ds) => sum + (ds.tables?.length ?? 0), 0) ?? 0,
);

const totalTerms = computed(() => props.data.terms?.length ?? 0);

const getDbTypeLabel = (type?: string) => {
  if (!type) return "";
  return systemStore.supportedDatabaseTypes.find((item) => item.type === type)?.label || type;
};
</script>

<template>
  <div>
    <!-- Business terms section (if any) -->
    <div v-if="data.terms?.length" class="mb-6">
      <div class="result-section-header mb-3">
        <Menu class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
        <span>{{ t("mcpService.toolTest.listTermsTitle") }}</span>
        <span class="text-xs text-(--ink-secondary)">
          {{ totalTerms }} {{ t("mcpService.toolTest.terms") }}
        </span>
      </div>
      <div
        v-for="term in data.terms"
        :key="`${term.name}-${term.subject_name}`"
        class="p-3 rounded mb-2 bg-[var(--ep-fill-color-lighter)]"
      >
        <div class="flex items-center gap-2">
          <span class="font-semibold text-sm">{{ term.name }}</span>
          <span class="text-xs text-[var(--ep-text-color-placeholder)]">
            {{ term.subject_name }}
          </span>
        </div>
        <p v-if="term.description" class="text-sm mt-1 text-[var(--ep-text-color-secondary)]">
          {{ term.description }}
        </p>
      </div>
    </div>

    <!-- Data sources and tables section -->
    <div v-if="data.data_sources?.length">
      <div class="result-section-header mb-3">
        <Coins class="text-[var(--brand-link)]" :size="16" aria-hidden="true" />
        <span>{{ t("mcpService.toolTest.listTablesTitle") }}</span>
        <span class="ml-1 text-xs text-(--ink-secondary)">
          {{ totalTables }} {{ t("mcpService.toolTest.tables") }}
        </span>
      </div>

      <template v-for="ds in data.data_sources" :key="ds.id">
        <div
          class="ds-card border border-[var(--ep-border-color-lighter)] rounded-lg mb-3 overflow-hidden"
        >
          <div
            class="ds-header flex items-center justify-between bg-[var(--ep-fill-color-lighter)] px-4 py-3"
          >
            <div class="flex items-center gap-2 flex-wrap">
              <span class="font-semibold text-sm">{{ ds.name }}</span>
              <span v-if="ds.db_type" class="text-xs text-[var(--ink-secondary)]">
                {{ getDbTypeLabel(ds.db_type) }}
              </span>
            </div>
            <span class="text-xs text-(--ink-secondary)">
              {{ ds.tables.length }} {{ t("mcpService.toolTest.tables") }}
            </span>
          </div>
          <div
            v-if="ds.description"
            class="text-xs text-[var(--ep-text-color-secondary)] px-4 py-1.5 bg-[var(--ep-bg-color)]"
          >
            {{ ds.description }}
          </div>
          <div class="ds-body px-3 py-2 flex flex-col gap-2">
            <div
              v-for="tbl in ds.tables"
              :key="JSON.stringify([tbl.schema, tbl.table])"
              class="flex min-w-0 flex-wrap items-baseline gap-x-4 gap-y-1 border-b border-[var(--stroke-default)] py-2 last:border-0"
            >
              <code class="table-name min-w-0 wrap-anywhere">
                <span class="text-[var(--ep-text-color-placeholder)]">{{
                  tbl.schema ? tbl.schema + "." : ""
                }}</span>{{ tbl.table }}
              </code>
              <p
                v-if="tbl.description"
                class="text-xs text-[var(--ep-text-color-secondary)] leading-5 flex-1 min-w-0"
              >
                {{ tbl.description }}
              </p>
              <span
                v-if="tbl.aliases?.length"
                class="min-w-0 wrap-anywhere text-xs text-[var(--ink-secondary)]"
              >
                {{
                  t("subject.directory.aliasList", {
                    aliases: tbl.aliases.join(t("common.listSeparator")),
                  })
                }}
              </span>
            </div>
          </div>
        </div>
      </template>
    </div>

    <Empty v-if="!data.data_sources?.length && !data.terms?.length"
      ><EmptyHeader
        ><EmptyDescription>{{
          t("mcpService.toolTest.emptyTableAndTermList")
        }}</EmptyDescription></EmptyHeader
      ></Empty
    >
  </div>
</template>

<style scoped>
.table-name {
  font-size: var(--font-size-support);
  color: var(--ep-text-color-primary);
}
</style>
