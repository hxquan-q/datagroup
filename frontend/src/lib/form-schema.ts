import type { TypedSchema, TypedSchemaError } from "vee-validate";
import type { z } from "zod";

/**
 * Wraps a zod schema for vee-validate's `validation-schema` / `useForm({ validationSchema })`.
 * @vee-validate/zod only supports zod 3, and the app is on zod 4.
 * Issue paths use vee-validate field names, e.g. `columns[0].name`.
 */
export function toTypedSchema<TSchema extends z.ZodType>(
  schema: TSchema,
): TypedSchema<z.input<TSchema>, z.output<TSchema>> {
  return {
    __type: "VVTypedSchema",
    async parse(values) {
      const result = await schema.safeParseAsync(values);
      if (result.success) return { value: result.data, errors: [] };

      const errors = new Map<string, string[]>();
      for (const issue of result.error.issues) {
        const path = toFieldPath(issue.path);
        errors.set(path, [...(errors.get(path) ?? []), issue.message]);
      }
      return {
        errors: [...errors].map(([path, messages]): TypedSchemaError => ({
          path,
          errors: messages,
        })),
      };
    },
  };
}

function toFieldPath(path: readonly PropertyKey[]): string {
  return path.reduce<string>((field, key) => {
    if (typeof key === "number") return `${field}[${key}]`;
    return field ? `${field}.${String(key)}` : String(key);
  }, "");
}
