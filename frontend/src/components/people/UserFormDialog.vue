<script setup lang="ts">
import { computed, nextTick, useId, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import { useForm } from "vee-validate";

import { z } from "zod";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { createUser, listDepartmentTree, listUserGroups, type UserRole } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import SearchSelect from "~/components/common/SearchSelect.vue";
import { Button } from "~/components/ui/button";
import { Checkbox } from "~/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import {
  FormControl,
  FormDescription,
  FormField,
  FormItem,
  FormLabel,
  FormMessage,
} from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import { Label } from "~/components/ui/label";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { toTypedSchema } from "~/lib/form-schema";
import { collectDepartmentOptions } from "./departmentTree";
import { createDialogModel } from "./dialogModel";
import { PASSWORD_MIN_CHARACTERS, PASSWORD_MAX_UTF8_BYTES, passwordIssue } from "./passwordPolicy";
import { USER_ROLE_OPTIONS } from "./peopleFormat";

interface Props {
  modelValue: boolean;
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "created"): void;
}>();

const { t } = useI18n();
const formId = useId();
const form = useTemplateRef<HTMLFormElement>("form");

const {
  data: groupsData,
  isPending: groupsPending,
  isError: groupsFailed,
  refetch: refetchGroups,
} = useQuery({
  queryKey: peopleKeys.groupOptions(),
  queryFn: ({ signal }) => listUserGroups(undefined, signal),
  enabled: computed(() => props.modelValue),
  meta: { inlineError: true },
});

const assignableGroups = computed(() =>
  (groupsData.value ?? []).filter((group) => !group.built_in),
);

const { data: departmentData, isPending: departmentPending } = useQuery({
  queryKey: peopleKeys.departmentTree(),
  queryFn: ({ signal }) => listDepartmentTree(signal),
  enabled: computed(() => props.modelValue),
  staleTime: 60_000,
  meta: { inlineError: true },
});

const departmentOptions = computed(() => collectDepartmentOptions(departmentData.value ?? []));
const orgOptions = computed(() => departmentOptions.value.orgs);
const deptOptions = computed(() => departmentOptions.value.depts);

function passwordMessage(value: string) {
  const issue = passwordIssue(value);
  if (issue === "required") {
    return t("common.required", { name: t("people.fields.password") });
  }
  if (issue === "too_short") {
    return t("people.password.tooShort", { min: PASSWORD_MIN_CHARACTERS });
  }
  if (issue === "too_long") {
    return t("people.password.tooLong", { max: PASSWORD_MAX_UTF8_BYTES });
  }
  return "";
}

function requiredText(labelKey: string, max: number) {
  return z.string().superRefine((value, context) => {
    const text = value.trim();
    if (!text) {
      context.addIssue({
        code: "custom",
        message: t("common.required", { name: t(labelKey) }),
      });
    } else if (text.length > max) {
      context.addIssue({ code: "custom", message: t("common.lengthExceeded", { max }) });
    }
  });
}

function optionalText(max: number) {
  return z.string().superRefine((value, context) => {
    if (value.trim().length > max) {
      context.addIssue({ code: "custom", message: t("common.lengthExceeded", { max }) });
    }
  });
}

const validationSchema = computed(() =>
  toTypedSchema(
    z.object({
      display_name: requiredText("people.fields.name", 64),
      name: requiredText("people.fields.loginName", 64),
      password: z.string().superRefine((value, context) => {
        const issue = passwordIssue(value);
        if (issue) {
          context.addIssue({ code: "custom", message: passwordMessage(value) });
        }
      }),
      dept: optionalText(1024),
      org: optionalText(1024),
      role: z.enum(["USER", "ADMIN"]),
      group_ids: z.array(z.string()),
    }),
  ),
);

const { handleSubmit, isSubmitting, resetForm } = useForm({
  validationSchema,
  initialValues: {
    display_name: "",
    name: "",
    password: "",
    dept: "",
    org: "",
    role: "USER" as UserRole,
    group_ids: [] as string[],
  },
});

const { visible, closeAfterSuccess, close } = createDialogModel({
  open: () => props.modelValue,
  busy: () => isSubmitting.value,
  update: (value) => emit("update:modelValue", value),
});

watch(
  () => props.modelValue,
  (open) => {
    if (open) resetForm();
  },
);

const submit = handleSubmit(
  async (input) => {
    try {
      await createUser({
        name: input.name.trim(),
        display_name: input.display_name.trim(),
        password: input.password,
        role: input.role,
        org: input.org.trim() || undefined,
        dept: input.dept.trim() || undefined,
        group_ids: input.group_ids,
      });
      toast.success(t("people.create.success"));
      emit("created");
      closeAfterSuccess();
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);

function toggleGroup(
  setValue: (value: string[]) => void,
  value: string[] | undefined,
  groupId: string,
  checked: boolean,
) {
  const current = Array.isArray(value) ? value : [];
  setValue(checked ? [...new Set([...current, groupId])] : current.filter((id) => id !== groupId));
}
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent
      class="flex max-h-[90dvh] w-[min(34rem,94vw)] flex-col gap-4 overflow-hidden p-5 sm:p-6"
    >
      <DialogHeader class="shrink-0 gap-1.5 pr-6">
        <DialogTitle>{{ t("people.create.title") }}</DialogTitle>
        <DialogDescription>{{ t("people.create.description") }}</DialogDescription>
      </DialogHeader>

      <form
        :id="formId"
        ref="form"
        novalidate
        class="grid min-h-0 flex-1 content-start gap-4 overflow-y-auto pr-1"
        @submit.prevent="submit"
      >
        <FormField v-slot="{ componentField }" name="display_name">
          <FormItem>
            <FormLabel>{{ t("people.fields.name") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                autocomplete="off"
                :disabled="isSubmitting"
                :maxlength="64"
              />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ componentField }" name="name">
          <FormItem>
            <FormLabel>{{ t("people.fields.loginName") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                autocomplete="off"
                :disabled="isSubmitting"
                :maxlength="64"
              />
            </FormControl>
            <FormDescription>{{ t("people.create.loginNameHint") }}</FormDescription>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ componentField }" name="password">
          <FormItem>
            <FormLabel>{{ t("people.fields.password") }}</FormLabel>
            <FormControl>
              <Input
                v-bind="componentField"
                type="password"
                autocomplete="new-password"
                :disabled="isSubmitting"
              />
            </FormControl>
            <FormDescription>{{ t("people.create.passwordHint") }}</FormDescription>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ value, setValue }" name="org">
          <FormItem>
            <FormLabel>{{ t("people.fields.org") }}</FormLabel>
            <FormControl>
              <SearchSelect
                :model-value="typeof value === 'string' ? value : ''"
                :options="orgOptions"
                :placeholder="t('people.create.orgPlaceholder')"
                :aria-label="t('people.fields.org')"
                :loading="departmentPending"
                :disabled="isSubmitting"
                allow-create
                clearable
                @update:model-value="setValue"
              />
            </FormControl>
            <FormDescription>{{ t("people.create.orgHint") }}</FormDescription>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ value, setValue }" name="dept">
          <FormItem>
            <FormLabel>{{ t("people.fields.dept") }}</FormLabel>
            <FormControl>
              <SearchSelect
                :model-value="typeof value === 'string' ? value : ''"
                :options="deptOptions"
                :placeholder="t('people.create.deptPlaceholder')"
                :aria-label="t('people.fields.dept')"
                :loading="departmentPending"
                :disabled="isSubmitting"
                allow-create
                clearable
                @update:model-value="setValue"
              />
            </FormControl>
            <FormDescription>{{ t("people.create.deptHint") }}</FormDescription>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ value, setValue }" name="role">
          <FormItem>
            <FormLabel>{{ t("people.fields.role") }}</FormLabel>
            <Select :model-value="value" :disabled="isSubmitting" @update:model-value="setValue">
              <SelectTrigger :aria-label="t('people.fields.role')" class="w-full">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem v-for="role in USER_ROLE_OPTIONS" :key="role" :value="role">
                  {{ t(`people.role.${role}`) }}
                </SelectItem>
              </SelectContent>
            </Select>
            <FormMessage />
          </FormItem>
        </FormField>

        <FormField v-slot="{ value, setValue }" name="group_ids">
          <FormItem>
            <FormLabel>{{ t("people.fields.groups") }}</FormLabel>
            <p v-if="groupsPending" role="status" class="text-xs text-[var(--ink-secondary)]">
              {{ t("people.create.groupsLoading") }}
            </p>
            <div
              v-else-if="groupsFailed"
              class="flex items-center justify-between gap-2 text-xs text-[var(--status-danger)]"
            >
              <span>{{ t("people.create.groupsFailed") }}</span>
              <Button type="button" variant="outline" size="sm" @click="refetchGroups()">
                {{ t("common.refresh") }}
              </Button>
            </div>
            <p v-else-if="!assignableGroups.length" class="text-xs text-[var(--ink-secondary)]">
              {{ t("people.create.noGroups") }}
            </p>
            <div v-else class="user-group-options">
              <div
                v-for="group in assignableGroups"
                :key="group.id"
                class="flex items-center gap-2"
              >
                <Checkbox
                  :id="`${formId}-${group.id}`"
                  :model-value="value.includes(group.id)"
                  :disabled="isSubmitting"
                  @update:model-value="toggleGroup(setValue, value, group.id, $event === true)"
                />
                <Label :for="`${formId}-${group.id}`" class="cursor-pointer text-body">
                  {{ group.name }}
                </Label>
              </div>
            </div>
            <FormDescription>{{ t("people.create.groupsHint") }}</FormDescription>
            <FormMessage />
          </FormItem>
        </FormField>
      </form>

      <DialogFooter class="shrink-0 gap-2 border-t border-[var(--stroke-default)] pt-3">
        <Button type="button" variant="outline" :disabled="isSubmitting" @click="close">
          {{ t("common.cancel") }}
        </Button>
        <Button type="submit" :form="formId" :disabled="isSubmitting">
          <LoaderCircle
            v-if="isSubmitting"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t("people.create.action") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.user-group-options {
  display: grid;
  max-height: 10rem;
  gap: 8px;
  overflow-y: auto;
  padding: 8px 10px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: var(--surface-default);
}
</style>
