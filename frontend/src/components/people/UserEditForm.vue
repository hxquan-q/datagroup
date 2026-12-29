<script setup lang="ts">
import { computed, nextTick, useTemplateRef } from "vue";
import { useI18n } from "vue-i18n";
import { useQuery } from "@tanstack/vue-query";
import { useForm } from "vee-validate";
import { z } from "zod";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { listDepartmentTree, updateUser, type UserAccountVO, type UserRole } from "~/api/people";
import { peopleKeys } from "~/api/query-keys";
import SearchSelect from "~/components/common/SearchSelect.vue";
import { Button } from "~/components/ui/button";
import {
  FormControl,
  FormDescription,
  FormField,
  FormItem,
  FormLabel,
  FormMessage,
} from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select";
import { toTypedSchema } from "~/lib/form-schema";
import { collectDepartmentOptions } from "./departmentTree";
import { USER_ROLE_OPTIONS } from "./peopleFormat";

interface Props {
  user: UserAccountVO;
  roleLocked?: boolean;
}

const props = withDefaults(defineProps<Props>(), { roleLocked: false });
const emit = defineEmits<{
  (e: "saved"): void;
  (e: "cancel"): void;
}>();

const { t } = useI18n();
const form = useTemplateRef<HTMLFormElement>("form");

const { data: departmentData, isPending: departmentPending } = useQuery({
  queryKey: peopleKeys.departmentTree(),
  queryFn: ({ signal }) => listDepartmentTree(signal),
  staleTime: 60_000,
  meta: { inlineError: true },
});

const departmentOptions = computed(() => collectDepartmentOptions(departmentData.value ?? []));
const orgOptions = computed(() => departmentOptions.value.orgs);
const deptOptions = computed(() => departmentOptions.value.depts);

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
      dept: optionalText(1024),
      org: optionalText(1024),
      role: z.enum(["USER", "ADMIN"]),
    }),
  ),
);

const { handleSubmit, isSubmitting } = useForm({
  validationSchema,
  initialValues: {
    display_name: props.user.display_name || props.user.name,
    dept: props.user.dept ?? "",
    org: props.user.org ?? "",
    role: props.user.role,
  },
});

const submit = handleSubmit(
  async (input) => {
    try {
      await updateUser(props.user.id, {
        display_name: input.display_name.trim(),
        ...(props.roleLocked ? {} : { role: input.role as UserRole }),
        dept: input.dept.trim(),
        org: input.org.trim(),
      });
      toast.success(t("people.edit.success"));
      emit("saved");
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);
</script>

<template>
  <form ref="form" novalidate class="grid gap-3" @submit.prevent="submit">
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

    <div class="people-edit-static">
      <span class="people-edit-label">{{ t("people.fields.loginName") }}</span>
      <span class="font-mono text-xs">{{ user.name }}</span>
    </div>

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
        <Select
          :model-value="value"
          :disabled="isSubmitting || roleLocked"
          @update:model-value="setValue"
        >
          <SelectTrigger :aria-label="t('people.fields.role')" class="w-full">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem v-for="role in USER_ROLE_OPTIONS" :key="role" :value="role">
              {{ t(`people.role.${role}`) }}
            </SelectItem>
          </SelectContent>
        </Select>
        <FormDescription v-if="roleLocked">
          {{ t("people.detail.roleLockedHint") }}
        </FormDescription>
        <FormMessage />
      </FormItem>
    </FormField>

    <div class="flex flex-wrap justify-end gap-2 pt-1">
      <Button type="button" variant="outline" :disabled="isSubmitting" @click="emit('cancel')">
        {{ t("common.cancel") }}
      </Button>
      <Button type="submit" :disabled="isSubmitting">
        <LoaderCircle
          v-if="isSubmitting"
          class="animate-spin motion-reduce:animate-none"
          aria-hidden="true"
        />
        {{ t("common.save") }}
      </Button>
    </div>
  </form>
</template>

<style scoped>
.people-edit-static {
  display: flex;
  align-items: baseline;
  gap: 12px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.people-edit-label {
  min-width: 4.5rem;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}
</style>
