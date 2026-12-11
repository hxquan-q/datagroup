<script setup lang="ts">
import { useQuery } from "@tanstack/vue-query";
import { refDebounced } from "@vueuse/core";
import { LoaderCircle } from "@lucide/vue";
import { useForm } from "vee-validate";
import { computed, nextTick, onScopeDispose, ref, useId, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { z } from "zod";
import { listDataSources, testConnection } from "~/api/datasource";
import { normalizeError, resolveErrorMessage } from "~/api/error";
import { datasourceKeys } from "~/api/query-keys";
import {
  toSemanticPackageTarget,
  type SemanticPackageConnection,
  type SemanticPackageDataSource,
  type SemanticPackageTarget,
} from "~/api/semantic-package";
import { Button } from "~/components/ui/button";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import { Label } from "~/components/ui/label";
import { RadioGroup, RadioGroupItem } from "~/components/ui/radio-group";
import { Textarea } from "~/components/ui/textarea";
import { useDatasourceDetail, useDatasourceEditAccess } from "~/composables/useDatasourceTables";
import { toTypedSchema } from "~/lib/form-schema";

const props = defineProps<{
  source: SemanticPackageDataSource;
  /** Data source opened from its detail page; preselects an import onto it. */
  initialTargetId?: string;
  previewing: boolean;
}>();
const emit = defineEmits<{ back: []; submit: [target: SemanticPackageTarget] }>();

const { t } = useI18n();
const formElement = useTemplateRef<HTMLFormElement>("form");
const pickerId = useId();
const modeId = useId();
const mode = ref<"NEW" | "EXISTING">(props.initialTargetId ? "EXISTING" : "NEW");
const modeOptions = computed(() => [
  {
    value: "NEW" as const,
    title: t("semanticPackage.target.newMode"),
    hint: t("semanticPackage.target.newHint"),
  },
  {
    value: "EXISTING" as const,
    title: t("semanticPackage.target.existingMode"),
    hint: t("semanticPackage.target.existingHint"),
  },
]);

const validationSchema = computed(() =>
  toTypedSchema(
    z.object({
      name: z
        .string()
        .trim()
        .min(1, t("common.required", { name: t("datasource.connectionName") }))
        .max(64, t("common.nameLengthError")),
      description: z.string().max(1024, t("common.lengthExceeded", { max: 1024 })),
      jdbc_url: z
        .string()
        .trim()
        .min(1, t("common.required", { name: t("datasource.jdbcUrl") }))
        .max(256, t("common.lengthExceeded", { max: 256 })),
      username: z
        .string()
        .trim()
        .min(1, t("common.required", { name: t("common.username") }))
        .max(64, t("common.lengthExceeded", { max: 64 })),
      password: z
        .string()
        .min(1, t("common.required", { name: t("common.password") }))
        .max(512, t("common.lengthExceeded", { max: 512 })),
    }),
  ),
);

const prefill = (source: SemanticPackageDataSource): SemanticPackageConnection => ({
  name: source.name,
  description: source.description ?? "",
  jdbc_url: source.jdbc_url,
  username: source.username ?? "",
  password: "",
});

const { handleSubmit, values, validateField, resetForm } = useForm({
  validationSchema,
  initialValues: prefill(props.source),
});

watch(
  () => props.source,
  (source) => resetForm({ values: prefill(source) }),
);

// Connection probe for the NEW target. The password stays in this form and the probe request.
const testing = ref(false);
const tested = ref<"ok" | "failed" | null>(null);
const testError = ref("");
let probe: AbortController | undefined;

function cancelProbe() {
  probe?.abort();
  probe = undefined;
  testing.value = false;
}
onScopeDispose(cancelProbe);

watch(
  [() => values.jdbc_url, () => values.username, () => values.password, () => props.source, mode],
  () => {
    cancelProbe();
    tested.value = null;
    testError.value = "";
  },
  { flush: "sync" },
);

async function runTest() {
  if (testing.value || props.previewing) return;
  const checks = await Promise.all(
    (["jdbc_url", "username", "password"] as const).map((field) => validateField(field)),
  );
  if (checks.some((check) => !check.valid)) return;
  const controller = new AbortController();
  probe = controller;
  testing.value = true;
  try {
    const ok = await testConnection(
      {
        type: props.source.type,
        jdbc_url: (values.jdbc_url ?? "").trim(),
        username: (values.username ?? "").trim(),
        password: values.password ?? "",
      },
      controller.signal,
    );
    if (probe !== controller) return;
    tested.value = ok === true ? "ok" : "failed";
    if (ok !== true) testError.value = t("datasource.testFailed");
  } catch (error) {
    if (probe !== controller) return;
    tested.value = "failed";
    testError.value = resolveErrorMessage(normalizeError(error), t("datasource.testFailed"));
  } finally {
    if (probe === controller) {
      probe = undefined;
      testing.value = false;
    }
  }
}

// Existing data source picker: server-side search, like the subject dialog.
const dataSourceId = ref(props.initialTargetId ?? "");
const pickerError = ref("");
const search = ref("");
const searchSources = (value: string) => (search.value = value.trim());
const keyword = refDebounced(search, 300);
const searchPending = computed(() => search.value !== keyword.value);
const sources = useQuery({
  queryKey: computed(() => datasourceKeys.list(1, 20, keyword.value)),
  queryFn: ({ queryKey: [, , { page, size, keyword }], signal }) =>
    listDataSources(page, size, keyword || undefined, signal),
  enabled: computed(() => mode.value === "EXISTING" && !searchPending.value),
  meta: { inlineError: true },
  staleTime: 0,
});
const options = computed(() => (searchPending.value ? [] : (sources.data.value?.data ?? [])));
const listed = computed(() => options.value.some((option) => option.id === dataSourceId.value));
const selectedDetail = useDatasourceDetail(
  () => dataSourceId.value,
  () => Boolean(dataSourceId.value) && !listed.value,
);
const { query: access } = useDatasourceEditAccess(() =>
  mode.value === "EXISTING" ? dataSourceId.value : "",
);
const accessDenied = computed(() => access.data.value === false && !access.isFetching.value);
const accessChecking = computed(() => Boolean(dataSourceId.value) && access.isFetching.value);
const accessUnknown = computed(() => access.isError.value && !access.isFetching.value);

watch(dataSourceId, () => (pickerError.value = ""));

const submitNew = handleSubmit(
  (connection) =>
    emit("submit", toSemanticPackageTarget({ mode: "NEW", connection, dataSourceId: "" })),
  async () => {
    await nextTick();
    formElement.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);

function submit() {
  if (props.previewing) return;
  if (mode.value === "NEW") return void submitNew();
  if (!dataSourceId.value) {
    pickerError.value = t("semanticPackage.target.pickRequired");
    return;
  }
  if (accessDenied.value || accessChecking.value) return;
  emit(
    "submit",
    toSemanticPackageTarget({
      mode: "EXISTING",
      dataSourceId: dataSourceId.value,
      connection: prefill(props.source),
    }),
  );
}
</script>

<template>
  <WorkSurface
    :title="t('semanticPackage.steps.target')"
    :description="t('semanticPackage.target.description')"
    focusable-title
  >
    <form ref="form" novalidate class="grid max-w-2xl gap-5" @submit.prevent="submit">
      <RadioGroup
        v-model="mode"
        class="target-modes"
        :aria-label="t('semanticPackage.steps.target')"
        :disabled="previewing"
      >
        <label
          v-for="option in modeOptions"
          :key="option.value"
          class="target-mode"
          :data-checked="mode === option.value || undefined"
        >
          <RadioGroupItem
            :value="option.value"
            class="mt-0.5"
            :aria-labelledby="`${modeId}-${option.value}`"
            :aria-describedby="`${modeId}-${option.value}-hint`"
          />
          <span class="grid gap-0.5">
            <span :id="`${modeId}-${option.value}`" class="target-mode-title">
              {{ option.title }}
            </span>
            <span :id="`${modeId}-${option.value}-hint`" class="target-mode-hint">
              {{ option.hint }}
            </span>
          </span>
        </label>
      </RadioGroup>

      <fieldset v-if="mode === 'NEW'" class="grid gap-4" :disabled="previewing">
        <InfoList
          :items="[{ key: 'type', label: t('datasource.databaseType'), value: source.type }]"
        />
        <FormField v-slot="{ componentField }" name="name">
          <FormItem>
            <FormLabel>{{ t("datasource.connectionName") }}</FormLabel>
            <FormControl>
              <Input v-bind="componentField" maxlength="64" autocomplete="off" />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <FormField v-slot="{ componentField }" name="jdbc_url">
          <FormItem>
            <FormLabel>{{ t("datasource.jdbcUrl") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                maxlength="256"
                spellcheck="false"
                autocomplete="off"
                class="font-mono text-xs"
              />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <FormField v-slot="{ componentField }" name="username">
          <FormItem>
            <FormLabel>{{ t("common.username") }}</FormLabel>
            <FormControl>
              <Input v-bind="componentField" maxlength="64" autocomplete="off" />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <FormField v-slot="{ componentField }" name="password">
          <FormItem>
            <FormLabel>{{ t("common.password") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                type="password"
                maxlength="512"
                autocomplete="new-password"
                :placeholder="t('semanticPackage.target.passwordHint')"
              />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <FormField v-slot="{ componentField }" name="description">
          <FormItem>
            <FormLabel>{{ t("common.description") }}</FormLabel>
            <FormControl>
              <Textarea v-bind="componentField" rows="3" maxlength="1024" />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
        <p v-if="tested === 'ok'" role="status" class="m-0 text-xs text-status-success">
          {{ t("datasource.testSuccess") }}
        </p>
        <p v-else-if="tested === 'failed'" role="alert" class="m-0 text-xs text-destructive">
          {{ testError }}
        </p>
      </fieldset>

      <div v-else class="grid gap-2">
        <Label :for="pickerId">{{ t("semanticPackage.target.pickSource") }}</Label>
        <el-select
          :id="pickerId"
          v-model="dataSourceId"
          class="w-full"
          filterable
          remote
          :debounce="0"
          :disabled="previewing"
          :remote-method="searchSources"
          :loading="searchPending || sources.isFetching.value"
          :placeholder="t('semanticPackage.target.pickSource')"
          :no-data-text="
            t(
              sources.isError.value
                ? 'common.loadFailed'
                : search
                  ? 'common.noSearchResults'
                  : 'datasource.emptyList',
            )
          "
        >
          <el-option
            v-if="dataSourceId && !listed && selectedDetail.data.value"
            :value="dataSourceId"
            :label="selectedDetail.data.value.name"
          />
          <el-option v-for="ds in options" :key="ds.id" :label="ds.name" :value="ds.id" />
        </el-select>
        <p v-if="pickerError" role="alert" class="m-0 text-xs text-destructive">
          {{ pickerError }}
        </p>
        <p v-else-if="accessChecking" role="status" class="target-note">
          <LoaderCircle
            :size="14"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("semanticPackage.target.checkingAccess") }}
        </p>
        <p v-else-if="accessDenied" role="alert" class="m-0 text-xs text-destructive">
          {{ t("semanticPackage.target.noAccess") }}
        </p>
        <p v-else-if="accessUnknown" role="status" class="target-note">
          {{ t("semanticPackage.target.accessUnknown") }}
        </p>
      </div>

      <FormActionBar class="mt-0!">
        <Button type="button" variant="outline" :disabled="previewing" @click="emit('back')">
          {{ t("semanticPackage.actions.back") }}
        </Button>
        <Button
          v-if="mode === 'NEW'"
          type="button"
          variant="outline"
          :disabled="previewing || testing"
          :aria-busy="testing || undefined"
          @click="runTest"
        >
          <LoaderCircle
            v-if="testing"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("common.testConnection") }}
        </Button>
        <Button
          type="submit"
          :disabled="previewing || (mode === 'EXISTING' && (accessDenied || accessChecking))"
          :aria-busy="previewing || undefined"
        >
          <LoaderCircle
            v-if="previewing"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("semanticPackage.actions.preview") }}
        </Button>
        <span v-if="previewing" role="status" class="target-note">
          {{ t("semanticPackage.preview.running") }}
        </span>
      </FormActionBar>
    </form>
  </WorkSurface>
</template>

<style scoped>
.target-modes {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(16rem, 1fr));
  gap: 8px;
}

.target-mode {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  cursor: pointer;
}

.target-mode[data-checked] {
  border-color: var(--brand-primary);
  background: var(--brand-soft);
}

.target-mode-title {
  color: var(--ink-primary);
  font-weight: 600;
}

.target-mode-hint {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.5;
}

.target-note {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

fieldset {
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}
</style>
