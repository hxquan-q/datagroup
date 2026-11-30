<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useI18n } from "vue-i18n";
import { ElMessage, ElMessageBox } from "element-plus";
import { Upload } from "@lucide/vue";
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
    await ElMessageBox.confirm(
      t("dbtImport.confirmBody", { count: ids.length, replacing }),
      t("dbtImport.confirmTitle"),
      {
        type: "warning",
        confirmButtonText: t("dbtImport.applySelected"),
        cancelButtonText: t("common.cancel"),
      },
    );
    if (current !== request) return;
    const result = await applyDbtImport(props.subjectId, yaml.value, plan.token, ids);
    if (current !== request) return;
    ElMessage.success(t("dbtImport.applied", { count: result.items.length }));
    visible.value = false;
    emit("applied");
  } catch (error) {
    if (current === request && error !== "cancel" && error !== "close") {
      notifyError(error, t("dbtImport.applyFailed"));
    }
  } finally {
    applying.value = false;
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="t('dbtImport.title')"
    width="min(1000px, calc(100vw - 24px))"
    :close-on-click-modal="!applying"
    :close-on-press-escape="!applying"
    :show-close="!applying"
  >
    <div class="flex flex-col gap-4">
      <el-form-item :label="t('dbtImport.yamlLabel')" label-position="top" class="!mb-0">
        <el-input
          v-model="yaml"
          type="textarea"
          :rows="6"
          :maxlength="maxLength"
          :disabled="busy"
          class="font-mono"
        />
      </el-form-item>
      <div class="flex flex-wrap gap-2">
        <input
          ref="input"
          type="file"
          accept=".yml,.yaml,text/yaml,application/yaml"
          hidden
          @change="upload"
        />
        <el-button :icon="Upload" :disabled="busy" @click="input?.click()">{{
          t("dbtImport.chooseFile")
        }}</el-button>
        <el-button
          type="primary"
          :loading="previewing"
          :disabled="busy || !yaml.trim()"
          @click="inspect"
        >
          {{ t("dbtImport.preview") }}
        </el-button>
      </div>
      <template v-if="preview">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <h3 class="text-base font-semibold">{{ t("dbtImport.preview") }}</h3>
          <p class="text-xs text-[var(--ep-text-color-secondary)]">
            {{ t("dbtImport.counts", counts) }}
          </p>
        </div>
        <el-table
          :data="preview.items"
          class="console-responsive-table console-list-table"
          max-height="420"
          :empty-text="t('dbtImport.empty')"
        >
          <!-- @vue-generic {DbtImportItem} -->
          <el-table-column width="54" align="center">
            <template #default="{ row }">
              <el-checkbox
                v-if="selectable(row)"
                :model-value="selected.includes(row.id)"
                :disabled="busy"
                :aria-label="t('dbtImport.selectItem', { name: row.name })"
                @change="toggle(row.id, $event === true)"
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
              <el-tag
                :type="
                  row.status === 'NEW' ? 'success' : row.status === 'CONFLICT' ? 'danger' : 'info'
                "
                size="small"
              >
                {{ t(`dbtImport.statuses.${row.status}`) }}
              </el-tag>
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
      </template>
    </div>
    <template #footer>
      <el-button :disabled="applying" @click="visible = false">{{ t("common.cancel") }}</el-button>
      <el-button
        type="primary"
        :disabled="busy || !selected.length"
        :loading="applying"
        @click="apply"
      >
        {{ t("dbtImport.applySelected") }}
      </el-button>
    </template>
  </el-dialog>
</template>
