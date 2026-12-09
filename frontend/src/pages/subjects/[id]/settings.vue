<script setup lang="ts">
import { computed, nextTick, ref, useId, watch } from "vue";
import { X } from "@lucide/vue";
import { ElMessage } from "element-plus";
import { useI18n } from "vue-i18n";
import { useQueryClient } from "@tanstack/vue-query";
import { notifyError } from "~/api/http";
import { subjectKeys } from "~/api/query-keys";
import { updateSubject, type SubjectVO } from "~/api/subject";
import type { InfoListItem } from "~/components/common/InfoList.vue";
import { useSubjectDetail } from "~/composables/useSubjectWorkbench";
import { useLeaveGuard } from "~/composables/useWorkspaceRoute";
import FormFieldRow from "~/components/common/FormFieldRow.vue";
import FormFieldRows from "~/components/common/FormFieldRows.vue";
import { Button } from "~/components/ui/button";
import { Input } from "~/components/ui/input";
import { Textarea } from "~/components/ui/textarea";

defineOptions({ inheritAttrs: false });
const props = defineProps<{ subjectId: string }>();
const emit = defineEmits<{ refresh: [] }>();

const { t } = useI18n();
const queryClient = useQueryClient();
const detail = useSubjectDetail(() => props.subjectId);
const subject = computed(() => detail.data.value);

const facts = computed<InfoListItem[]>(() => [
  {
    key: "id",
    label: t("subject.subjectId"),
    value: props.subjectId,
    mono: true,
    copyable: true,
  },
  {
    key: "datasource",
    label: t("subject.datasource"),
    value: subject.value?.datasource_name || subject.value?.datasource_id,
  },
  {
    key: "createdBy",
    label: t("common.createdBy"),
    value: subject.value?.created_user_name,
  },
]);

const form = ref({ name: "", description: "", aliases: [] as string[] });
const saving = ref(false);

const differs = (value: SubjectVO) =>
  form.value.name !== value.name ||
  form.value.description.trim() !== (value.description || "") ||
  form.value.aliases.join("\n") !== (value.aliases || []).join("\n");
const isDirty = computed(() => !!subject.value && differs(subject.value));
useLeaveGuard(isDirty);

// A reload after save takes the saved values; other reloads keep unsaved edits.
watch(
  subject,
  (value, previous) => {
    if (value && (!previous || !differs(previous))) {
      form.value = {
        name: value.name,
        description: value.description || "",
        aliases: [...(value.aliases || [])],
      };
    }
  },
  { immediate: true },
);

const nameId = useId();
const nameChecked = ref(false);
const nameError = computed(() =>
  nameChecked.value && !form.value.name.trim()
    ? t("common.required", { name: t("common.name") })
    : undefined,
);

const aliasInput = ref("");
const aliasEditing = ref(false);
const aliasInputId = useId();
const addAliasId = useId();

async function startAlias() {
  aliasEditing.value = true;
  await nextTick();
  document.getElementById(aliasInputId)?.focus();
}

async function finishAlias({ add, refocus }: { add: boolean; refocus?: boolean }) {
  if (!aliasEditing.value) return;
  const value = aliasInput.value.trim();
  if (add && value && !form.value.aliases.includes(value)) form.value.aliases.push(value);
  aliasInput.value = "";
  aliasEditing.value = false;
  if (refocus) {
    await nextTick();
    document.getElementById(addAliasId)?.focus();
  }
}

function handleAliasKey(event: KeyboardEvent, add: boolean) {
  // Enter/Escape while choosing IME candidates belong to the input method, not this editor.
  if (event.isComposing || event.keyCode === 229) return;
  event.preventDefault();
  event.stopPropagation();
  void finishAlias({ add, refocus: true });
}

async function removeAlias(index: number, event: MouseEvent) {
  form.value.aliases.splice(index, 1);
  if (event.detail === 0) {
    await nextTick();
    const targetId = index < form.value.aliases.length ? `${addAliasId}-${index}` : addAliasId;
    document.getElementById(targetId)?.focus();
  }
}

async function save() {
  if (!isDirty.value || saving.value) return;
  nameChecked.value = true;
  if (nameError.value) {
    document.getElementById(nameId)?.focus();
    return;
  }
  saving.value = true;
  try {
    const saved = {
      name: form.value.name.trim(),
      // An empty string clears the description; undefined would leave the old one in place.
      description: form.value.description.trim(),
      aliases: [...form.value.aliases],
    };
    await updateSubject(props.subjectId, saved);
    // The saved values become the baseline at once, so the form reads as clean while the
    // reload runs, and stays clean if the reload fails.
    queryClient.setQueryData<SubjectVO>(
      subjectKeys.detail(props.subjectId),
      (old) => old && { ...old, ...saved, aliases: [...saved.aliases] },
    );
    form.value = saved;
    ElMessage.success(t("subject.updateSuccess"));
    emit("refresh");
  } catch (error) {
    notifyError(error, t("common.operationFailed"));
  } finally {
    saving.value = false;
  }
}

const authVisible = ref(false);
</script>

<template>
  <WorkSurface fill-available density="compact" class="settings-column">
    <PageSection :title="t('subject.subjectInfo')">
      <InfoList :items="facts" />
    </PageSection>

    <PageSection :title="t('subject.nameAliasesDescription')">
      <form novalidate @submit.prevent="save">
        <fieldset :disabled="saving" class="m-0 min-w-0 border-0 p-0">
          <FormFieldRows>
            <FormFieldRow
              :control-id="nameId"
              :label="t('common.name')"
              required
              :error="nameError"
            >
              <template #default="{ id, describedBy, invalid }">
                <Input
                  :id="id"
                  v-model="form.name"
                  required
                  :placeholder="t('common.placeholder.name')"
                  :aria-describedby="describedBy"
                  :aria-invalid="invalid || undefined"
                />
              </template>
            </FormFieldRow>
            <FormFieldRow :label="t('common.aliases')" group>
              <div class="flex flex-wrap items-center gap-2">
                <span
                  v-for="(alias, index) in form.aliases"
                  :key="alias"
                  class="inline-flex min-w-0 max-w-full items-center gap-1 rounded-control border border-[var(--stroke-default)] bg-[var(--surface-subtle)] pl-2 text-sm"
                >
                  <span class="truncate" :title="alias">{{ alias }}</span>
                  <Button
                    :id="`${addAliasId}-${index}`"
                    type="button"
                    variant="ghost"
                    size="icon"
                    class="size-6 shrink-0 max-md:size-11"
                    :aria-label="t('common.removeAlias', { alias })"
                    :title="t('common.removeAlias', { alias })"
                    @click="removeAlias(index, $event)"
                  >
                    <X :size="15" :stroke-width="1.75" aria-hidden="true" />
                  </Button>
                </span>
                <Input
                  v-if="aliasEditing"
                  :id="aliasInputId"
                  v-model="aliasInput"
                  :aria-label="t('common.addAlias')"
                  class="max-w-48"
                  @keydown.enter="handleAliasKey($event, true)"
                  @keydown.esc="handleAliasKey($event, false)"
                  @blur="finishAlias({ add: true })"
                />
                <Button
                  v-else
                  :id="addAliasId"
                  type="button"
                  variant="outline"
                  size="sm"
                  class="max-md:min-h-11"
                  @click="startAlias"
                >
                  + {{ t("common.addAlias") }}
                </Button>
              </div>
            </FormFieldRow>
            <FormFieldRow :label="t('common.description')">
              <template #default="{ id }">
                <Textarea
                  :id="id"
                  v-model="form.description"
                  :rows="3"
                  :placeholder="t('common.placeholder.description')"
                />
              </template>
            </FormFieldRow>
          </FormFieldRows>
        </fieldset>
        <FormActionBar :dirty="isDirty" :updated-at="subject?.updated_at ?? null">
          <Button type="submit" :disabled="!isDirty || saving" :aria-busy="saving">
            {{ t("common.save") }}
          </Button>
        </FormActionBar>
      </form>
    </PageSection>

    <PageSection
      :title="t('permission.title')"
      :description="t('subjectWorkspace.settings.accessSubtitle')"
    >
      <template #actions>
        <Button type="button" variant="outline" @click="authVisible = true">
          {{ t("permission.button") }}
        </Button>
      </template>
    </PageSection>
  </WorkSurface>

  <AuthDialog v-model:visible="authVisible" resource-type="SUBJECT" :resource-id="subjectId" />
</template>
