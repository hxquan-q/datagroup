/* eslint-disable vue/one-component-per-file */
import { createSSRApp, defineComponent, h, mergeProps, type Component } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import zh from "~/locales/zh";

export async function renderSsr(
  component: Component,
  props: Record<string, unknown>,
  listeners: Record<string, unknown> = {},
): Promise<string> {
  const app = createSSRApp({ render: () => h(component, { ...props, ...listeners }) });
  app.use(createI18n({ legacy: false, locale: "zh", messages: { zh, en } }));
  return (await renderToString(app)).replaceAll(/<!--.*?-->| data-v-[0-9a-f]+/g, "");
}

export const Dialog = defineComponent({
  name: "MockDialog",
  props: { open: Boolean },
  emits: ["update:open"],
  setup(props, { emit, slots }) {
    return () =>
      props.open
        ? h("div", { "data-test": "dialog", open: "" }, [
            h("button", {
              type: "button",
              "data-test": "dialog-close",
              onClick: () => emit("update:open", false),
            }),
            slots.default?.(),
          ])
        : null;
  },
});

export const DialogContent = defineComponent({
  name: "MockDialogContent",
  setup(_, { attrs, slots }) {
    return () => h("div", mergeProps(attrs, { "data-test": "dialog-content" }), slots.default?.());
  },
});

export const DialogHeader = defineComponent({
  name: "MockDialogHeader",
  setup(_, { attrs, slots }) {
    return () => h("div", attrs, slots.default?.());
  },
});

export const DialogFooter = defineComponent({
  name: "MockDialogFooter",
  setup(_, { attrs, slots }) {
    return () => h("div", attrs, slots.default?.());
  },
});

export const DialogTitle = defineComponent({
  name: "MockDialogTitle",
  setup(_, { attrs, slots }) {
    return () => h("h2", attrs, slots.default?.());
  },
});

export const DialogDescription = defineComponent({
  name: "MockDialogDescription",
  setup(_, { attrs, slots }) {
    return () => h("p", attrs, slots.default?.());
  },
});

export const Button = defineComponent({
  name: "MockButton",
  props: {
    disabled: Boolean,
    type: { type: String, default: "button" },
  },
  setup(props, { attrs, slots }) {
    return () =>
      h(
        "button",
        mergeProps(attrs, { type: props.type, disabled: props.disabled }),
        slots.default?.(),
      );
  },
});

export const Input = defineComponent({
  name: "MockInput",
  inheritAttrs: false,
  props: {
    modelValue: { type: [String, Number], default: "" },
    disabled: Boolean,
  },
  emits: ["update:modelValue"],
  setup(props, { attrs, emit }) {
    return () =>
      h(
        "input",
        mergeProps(attrs, {
          value: props.modelValue,
          disabled: props.disabled,
          onInput: (event: { target: { value: string } }) =>
            emit("update:modelValue", event.target.value),
        }),
      );
  },
});

export const Textarea = defineComponent({
  name: "MockTextarea",
  inheritAttrs: false,
  props: {
    modelValue: { type: [String, Number], default: "" },
    disabled: Boolean,
  },
  emits: ["update:modelValue"],
  setup(props, { attrs, emit }) {
    return () =>
      h(
        "textarea",
        mergeProps(attrs, {
          value: props.modelValue,
          disabled: props.disabled,
          onInput: (event: { target: { value: string } }) =>
            emit("update:modelValue", event.target.value),
        }),
      );
  },
});

export const Label = defineComponent({
  name: "MockLabel",
  setup(_, { attrs, slots }) {
    return () => h("label", attrs, slots.default?.());
  },
});

export const Checkbox = defineComponent({
  name: "MockCheckbox",
  props: {
    modelValue: Boolean,
    disabled: Boolean,
  },
  emits: ["update:modelValue"],
  setup(props, { attrs, emit }) {
    return () =>
      h(
        "input",
        mergeProps(attrs, {
          type: "checkbox",
          checked: props.modelValue,
          disabled: props.disabled,
          onChange: (event: { target: { checked: boolean } }) =>
            emit("update:modelValue", event.target.checked),
        }),
      );
  },
});

export const Select = defineComponent({
  name: "MockSelect",
  inheritAttrs: false,
  props: {
    modelValue: { type: [String, Number], default: "" },
    disabled: Boolean,
  },
  emits: ["update:modelValue"],
  setup(props, { attrs, emit, slots }) {
    return () =>
      h(
        "select",
        mergeProps(attrs, {
          value: props.modelValue ?? "",
          disabled: props.disabled,
          onChange: (event: { target: { value: string } }) =>
            emit("update:modelValue", event.target.value),
        }),
        slots.default?.(),
      );
  },
});

export const SelectContent = defineComponent({
  name: "MockSelectContent",
  setup(_, { slots }) {
    return () => slots.default?.();
  },
});

export const SelectItem = defineComponent({
  name: "MockSelectItem",
  props: { value: { type: [String, Number], required: true } },
  setup(props, { slots }) {
    return () => h("option", { value: props.value }, slots.default?.());
  },
});

export const SelectTrigger = defineComponent({
  name: "MockSelectTrigger",
  setup() {
    return () => null;
  },
});

export const SelectValue = defineComponent({
  name: "MockSelectValue",
  setup() {
    return () => null;
  },
});

export const FormField = defineComponent({
  name: "MockFormField",
  props: { name: { type: String, required: true } },
  setup(_, { slots }) {
    return () =>
      slots.default?.({
        componentField: {},
        value: undefined,
        setValue: () => undefined,
        errorMessage: "",
      });
  },
});

export const FormItem = defineComponent({
  name: "MockFormItem",
  setup(_, { attrs, slots }) {
    return () => h("div", attrs, slots.default?.());
  },
});

export const FormLabel = defineComponent({
  name: "MockFormLabel",
  setup(_, { attrs, slots }) {
    return () => h("label", attrs, slots.default?.());
  },
});

export const FormControl = defineComponent({
  name: "MockFormControl",
  setup(_, { slots }) {
    return () => slots.default?.();
  },
});

export const FormDescription = defineComponent({
  name: "MockFormDescription",
  setup(_, { attrs, slots }) {
    return () => h("p", attrs, slots.default?.());
  },
});

export const FormMessage = defineComponent({
  name: "MockFormMessage",
  setup() {
    return () => null;
  },
});

export const Skeleton = defineComponent({
  name: "MockSkeleton",
  setup(_, { attrs }) {
    return () => h("div", attrs);
  },
});

export const dialogStubs = {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
};

export const buttonStubs = { Button };
export const inputStubs = { Input };
export const textareaStubs = { Textarea };
export const labelStubs = { Label };
export const checkboxStubs = { Checkbox };
export const selectStubs = { Select, SelectContent, SelectItem, SelectTrigger, SelectValue };
export const formStubs = {
  FormControl,
  FormDescription,
  FormField,
  FormItem,
  FormLabel,
  FormMessage,
};
export const skeletonStubs = { Skeleton };
