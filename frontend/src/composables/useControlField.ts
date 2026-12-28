import { useFormItem, useFormItemInputId } from "element-plus";
import { computed } from "vue";

/** Connect native controls to the surrounding Element Plus label and validation rules. */
export function useControlField(props: { id?: string }) {
  const { form, formItem } = useFormItem();
  if (!formItem && !form) return computed(() => ({ id: props.id }));

  const { inputId } = useFormItemInputId(props, { formItemContext: formItem });
  function validate(event: FocusEvent | Event) {
    if (!formItem?.prop) return;
    void formItem.validate(event.type, () => {});
  }

  return computed(() => ({
    id: inputId.value,
    ...(form?.disabled && { disabled: true }),
    ...(formItem?.validateState === "error" && { "aria-invalid": true }),
    onBlur: validate,
    onChange: validate,
  }));
}
