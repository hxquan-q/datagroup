<script setup lang="ts">
import { computed, nextTick, useId, useTemplateRef, watch } from "vue";
import { useI18n } from "vue-i18n";
import { useForm } from "vee-validate";
import { z } from "zod";
import { toast } from "vue-sonner";
import { LoaderCircle } from "@lucide/vue";
import { notifyError } from "~/api/http";
import { createUserGroup, updateUserGroup, type UserGroupVO } from "~/api/people";
import { Button } from "~/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "~/components/ui/dialog";
import { FormControl, FormField, FormItem, FormLabel, FormMessage } from "~/components/ui/form";
import { Input } from "~/components/ui/input";
import { Textarea } from "~/components/ui/textarea";
import { toTypedSchema } from "~/lib/form-schema";

interface Props {
  modelValue: boolean;
  group?: UserGroupVO | null;
}

const props = withDefaults(defineProps<Props>(), { group: null });
const emit = defineEmits<{
  (e: "update:modelValue", value: boolean): void;
  (e: "saved", id: string): void;
}>();

const { t } = useI18n();
const formId = useId();
const form = useTemplateRef<HTMLFormElement>("form");
const editing = computed(() => Boolean(props.group));

const validationSchema = computed(() =>
  toTypedSchema(
    z.object({
      name: z.string().superRefine((value, context) => {
        const text = value.trim();
        if (!text) {
          context.addIssue({
            code: "custom",
            message: t("common.required", { name: t("people.groups.name") }),
          });
        } else if (text.length > 64) {
          context.addIssue({ code: "custom", message: t("common.lengthExceeded", { max: 64 }) });
        }
      }),
      description: z.string().superRefine((value, context) => {
        if (value.trim().length > 256) {
          context.addIssue({ code: "custom", message: t("common.lengthExceeded", { max: 256 }) });
        }
      }),
    }),
  ),
);

const initialValues = () => ({
  name: props.group?.name ?? "",
  description: props.group?.description ?? "",
});

const { handleSubmit, isSubmitting, resetForm } = useForm({
  validationSchema,
  initialValues: initialValues(),
});

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => {
    if (!value && isSubmitting.value) return;
    emit("update:modelValue", value);
  },
});

watch(
  () => [props.modelValue, props.group?.id] as const,
  ([open]) => {
    if (open) resetForm({ values: initialValues() });
  },
  { immediate: true },
);

const submit = handleSubmit(
  async (input) => {
    const name = input.name.trim();
    const description = input.description.trim();
    try {
      let id: string;
      if (props.group) {
        id = props.group.id;
        await updateUserGroup(id, { name, description });
        toast.success(t("people.groups.updateSuccess"));
      } else {
        const created = await createUserGroup(description ? { name, description } : { name });
        id = created.id;
        toast.success(t("people.groups.createSuccess"));
      }
      emit("saved", id);
      visible.value = false;
    } catch (error) {
      notifyError(error, t("common.operationFailed"));
    }
  },
  async () => {
    await nextTick();
    form.value?.querySelector<HTMLElement>("[aria-invalid=true]")?.focus();
  },
);

function close() {
  if (isSubmitting.value) return;
  visible.value = false;
}
</script>

<template>
  <Dialog v-model:open="visible">
    <DialogContent class="max-h-[92dvh] w-[min(34rem,94vw)] gap-5 overflow-y-auto p-5 sm:p-6">
      <DialogHeader class="gap-1.5 pr-6">
        <DialogTitle>
          {{ t(editing ? "people.groups.editTitle" : "people.groups.createTitle") }}
        </DialogTitle>
        <DialogDescription>
          {{ t(editing ? "people.groups.editDescription" : "people.groups.createDescription") }}
        </DialogDescription>
      </DialogHeader>

      <form :id="formId" ref="form" novalidate class="grid gap-4" @submit.prevent="submit">
        <FormField v-slot="{ componentField }" name="name">
          <FormItem>
            <FormLabel>{{ t("people.groups.name") }}</FormLabel>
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

        <FormField v-slot="{ componentField }" name="description">
          <FormItem>
            <FormLabel>{{ t("common.description") }}</FormLabel>
            <FormControl>
              <Textarea
                v-bind="componentField"
                rows="3"
                :disabled="isSubmitting"
                :maxlength="256"
              />
            </FormControl>
            <FormMessage />
          </FormItem>
        </FormField>
      </form>

      <DialogFooter class="gap-2 pt-1">
        <Button type="button" variant="outline" :disabled="isSubmitting" @click="close">
          {{ t("common.cancel") }}
        </Button>
        <Button type="submit" :form="formId" :disabled="isSubmitting">
          <LoaderCircle
            v-if="isSubmitting"
            class="animate-spin motion-reduce:animate-none"
            aria-hidden="true"
          />
          {{ t(editing ? "common.save" : "people.groups.createAction") }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
