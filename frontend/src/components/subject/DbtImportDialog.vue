<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage } from "element-plus";
import { LoaderCircle, Upload } from "@lucide/vue";
import { Button } from "~/components/ui/button";
import { Checkbox } from "~/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { Textarea } from "~/components/ui/textarea";
import { confirm } from "~/composables/confirm";
import { applyDbtImport, previewDbtImport } from "~/api/dbt-import";
import type { DbtImportItem, DbtImportPreview } from "~/api/dbt-import";
import { notifyError } from "~/api/http";

const props = defineProps<{ subjectId: string }>();
const visible = defineModel<boolean>("visible", { required: true });
const emit = defineEmits<{ applied: [] }>();
const { t, te } = useI18n();

const maxLength = 200_000;
const yaml = ref("");
const input = ref<HTMLInputElement>();
const preview = ref<DbtImportPreview>();
const selected = ref<string[]>([]);
const reading = ref(false);
const previewing = ref(false);
const applying = ref(false);
const busy = computed(() => reading.value || previewing.value || applying.value);
const counts = computed(() => ({
  items: preview.value?.items.length ?? 0,
  selected: selected.value.length,
}));
let request = 0;
let opener: HTMLElement | null = null;

watch(visible, (open) => {
  if (open) opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
});

function invalidate() {
  request++;
  preview.value = undefined;
  selected.value = [];
  previewing.value = false;
}

watch(yaml, invalidate, { flush: "sync" });
watch(
  [visible, () => props.subjectId],
  () => {
    yaml.value = "";
    invalidate();
  },
  { flush: "sync" },
);

async function upload(event: Event) {
  const target = event.target as HTMLInputElement;
  const file = target.files?.[0];
  target.value = "";
  if (!file) return;
  const current = request;
  reading.value = true;
  try {
    if (file.size > maxLength * 4) {
      ElMessage.warning(t("dbtImport.fileTooLarge"));
      return;
    }
    const content = await file.text();
    if (current !== request) return;
    if (content.length > maxLength) {
      ElMessage.warning(t("dbtImport.fileTooLarge"));
      return;
    }
    yaml.value = content;
  } catch {
    ElMessage.error(t("dbtImport.fileReadFailed"));
  } finally {
    reading.value = false;
  }
}

async function inspect() {
  invalidate();
  const current = request;
  previewing.value = true;
  try {
    const result = await previewDbtImport(props.subjectId, yaml.value);
    if (current !== request) return;
    preview.value = result;
  } catch (error) {
    if (current === request) notifyError(error, t("dbtImport.previewFailed"));
  } finally {
    if (current === request) previewing.value = false;
  }
}

function selectable(item: DbtImportItem) {
  return item.status === "NEW" || item.status === "UPDATE";
}

function toggle(id: string, checked: boolean) {
  selected.value = checked ? [...selected.value, id] : selected.value.filter((item) => item !== id);
}

function issueLabel(issue: DbtImportItem["issues"][number]) {
  const key = `dbtImport.issues.${issue.code}`;
  return te(key) ? t(key) : issue.reason;
}

const changeFields: Record<string, string> = {
  name: "common.name",
  description: "common.description",
  fact_schema: "metric.factSchema",
  fact_table_name: "metric.factTable",
  time_field: "metric.timeField",
  grain: "metric.grain",
  time_zone: "metric.timeZone",
  sql_template: "metric.sqlTemplate",
  measure_expression: "metric.measureExpression",
  numerator_expression: "metric.numeratorExpression",
  denominator_expression: "metric.denominatorExpression",
  allowed_dimensions: "metric.allowedDimensions",
  dimension_mappings: "metric.editor.mappingTitle",
  first_pass_dedup: "dbtImport.firstPassDedup",
};
const changeLabel = (field: string) => (changeFields[field] ? t(changeFields[field]) : field);
const changeValue = (value?: string | null) => value || t("dbtImport.emptyValue");

async function apply() {
  const plan = preview.value;
  if (!plan || !selected.value.length) return;
  const current = request;
  const ids = [...selected.value];
  const replacing = plan.items.filter(
    (item) => item.status === "UPDATE" && ids.includes(item.id),
  ).length;
  applying.value = true;
  try {
    const accepted = await confirm({
      title: t("dbtImport.confirmTitle"),
      description: t("dbtImport.confirmBody", { count: ids.length, replacing }),
      confirmText: t("dbtImport.applySelected"),
    });
    if (!accepted || current !== request) return;
    const result = await applyDbtImport(props.subjectId, yaml.value, plan.token, ids);
    if (current !== request) return;
    ElMessage.success(t("dbtImport.applied", { count: result.items.length }));
    visible.value = false;
    emit("applied");
  } catch (error) {
    if (current === request) notifyError(error, t("dbtImport.applyFailed"));
  } finally {
    applying.value = false;
  }
}
</script>

<template>
  <Dialog :open="visible" @update:open="!applying && (visible = $event)">
    <DialogContent
      :aria-describedby="undefined"
      class="max-h-[92dvh] w-[calc(100%-1.5rem)] max-w-[1000px] overflow-y-auto p-4 sm:p-5"
      :class="{ '[&>button:last-child]:hidden': applying }"
      @close-auto-focus.prevent="opener?.focus()"
    >
      <DialogHeader class="pr-5 text-left">
        <DialogTitle>{{ t("dbtImport.title") }}</DialogTitle>
      </DialogHeader>
      <label class="grid gap-2 text-sm">
        {{ t("dbtImport.yamlLabel") }}
        <Textarea
          v-model="yaml"
          :rows="6"
          :maxlength="maxLength"
          :disabled="busy"
          class="font-mono"
        />
      </label>
      <div class="flex flex-wrap gap-2">
        <input
          ref="input"
          type="file"
          accept=".yml,.yaml,text/yaml,application/yaml"
          hidden
          @change="upload"
        />
        <Button type="button" variant="outline" :disabled="busy" @click="input?.click()">
          <Upload :size="16" aria-hidden="true" />
          {{ t("dbtImport.chooseFile") }}
        </Button>
        <Button type="button" variant="outline" :disabled="busy || !yaml.trim()" @click="inspect">
          <LoaderCircle v-if="previewing" class="motion-safe:animate-spin" aria-hidden="true" />
          {{ t("dbtImport.preview") }}
        </Button>
      </div>
      <PageSection v-if="preview" :level="3" :title="t('dbtImport.preview')">
        <template #actions>
          <span class="text-[var(--ep-text-color-secondary)]">
            {{ t("dbtImport.counts", counts) }}
          </span>
        </template>
        <el-table
          :data="preview.items"
          class="console-responsive-table console-list-table"
          max-height="420"
          :empty-text="t('dbtImport.empty')"
        >
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column width="54" align="center">
            <template #default="{ row }">
              <Checkbox
                v-if="selectable(row)"
                :model-value="selected.includes(row.id)"
                :disabled="busy"
                :aria-label="t('dbtImport.selectItem', { name: row.name })"
                @update:model-value="toggle(row.id, $event === true)"
              />
            </template>
          </el-table-column>
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column :label="t('dbtImport.item')" min-width="145">
            <template #default="{ row }">
              <div class="flex min-w-0 items-center gap-2">
                <ListCellText class="font-medium" :value="row.name || '—'" />
                <span class="shrink-0 text-xs text-[var(--ep-text-color-secondary)]">
                  {{ t(`dbtImport.kinds.${row.kind}`) }}
                </span>
              </div>
            </template>
          </el-table-column>
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column :label="t('dbtImport.status')" min-width="108">
            <template #default="{ row }">
              <StatusBadge
                :tone="
                  row.status === 'NEW'
                    ? 'success'
                    : row.status === 'CONFLICT'
                      ? 'danger'
                      : 'neutral'
                "
              >
                {{ t(`dbtImport.statuses.${row.status}`) }}
              </StatusBadge>
            </template>
          </el-table-column>
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column :label="t('dbtImport.changes')" min-width="245">
            <template #default="{ row }">
              <ul v-if="row.changes.length" class="grid gap-1" :aria-label="t('dbtImport.changes')">
                <li
                  v-for="change in row.changes"
                  :key="change.field"
                  class="text-xs wrap-break-word whitespace-normal"
                >
                  {{ changeLabel(change.field) }}: <code>{{ changeValue(change.before) }}</code> →
                  <code>{{ changeValue(change.after) }}</code>
                </li>
              </ul>
              <span v-else-if="row.status === 'UPDATE'" class="text-xs">
                {{ t("dbtImport.noChanges") }}
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column :label="t('dbtImport.mapping')" min-width="245">
            <template #default="{ row }">
              <ul
                v-if="row.bindings.length"
                class="console-cell-scroll"
                tabindex="0"
                :aria-label="t('dbtImport.mapping')"
              >
                <li v-for="(binding, index) in row.bindings" :key="index" class="text-xs">
                  <code
                    >{{ binding.field }} →
                    {{
                      [binding.schema, binding.table, binding.column].filter(Boolean).join(".")
                    }}</code
                  >
                </li>
              </ul>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column :label="t('dbtImport.issuesTitle')" min-width="225">
            <template #default="{ row }">
              <ul
                v-if="row.issues.length"
                class="console-cell-scroll"
                tabindex="0"
                :aria-label="t('dbtImport.issuesTitle')"
              >
                <li v-for="(issue, index) in row.issues" :key="index" class="text-xs">
                  {{ issueLabel(issue) }} <code v-if="issue.reference">{{ issue.reference }}</code>
                </li>
              </ul>
              <span v-else>—</span>
            </template>
          </el-table-column>
        </el-table>
      </PageSection>
      <DialogFooter>
        <Button type="button" variant="outline" :disabled="applying" @click="visible = false">
          {{ t("common.cancel") }}
        </Button>
        <Button type="button" :disabled="busy || !selected.length" @click="apply">
          <LoaderCircle v-if="applying" class="motion-safe:animate-spin" aria-hidden="true" />
          {{ t("dbtImport.applySelected") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
