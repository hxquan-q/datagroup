export interface ChangeField {
  key: string;
  before?: unknown;
  after?: unknown;
}

const FIELD_KEYS = [
  "name",
  "description",
  "code",
  "data_source_name",
  "schema",
  "table_name",
  "scope_type",
  "access_mode",
  "allowed_schemas",
  "resolved_tables",
  "reference_name",
  "tool_type",
  "enabled",
  "config",
  "title",
  "content",
  "parameters",
  "aliases",
  "owner",
  "grain",
  "time_field",
  "time_zone",
  "allowed_dimensions",
  "dimension_mappings",
  "measure_expression",
  "numerator_expression",
  "denominator_expression",
  "permission_dimension",
  "fact_schema",
  "fact_table_name",
  "sql_template",
  "timeout",
  "max_rows",
  "revision",
  "first_pass_dedup",
  "subject_name",
  "fact_data_source_name",
  "fact_column",
  "dimension_data_source_name",
  "dimension_schema",
  "dimension_table_name",
  "dimension_column",
  "cardinality",
  "fact_key_unique",
  "dimension_key_unique",
  "definition",
  "synonyms",
  "primary_key_column",
  "display_column",
  "metric_tags",
  "from_concept",
  "to_concept",
  "table_relation",
] as const;

const FIELD_LABELS = new Map<string, string>(
  FIELD_KEYS.map((field) => [field, `mcpService.release.fields.${field}`]),
);

/** i18n key of a change field label, or undefined when the field has no localized label. */
export function changeFieldLabelKey(field: string): string | undefined {
  return FIELD_LABELS.get(field);
}

function sameValue(left: unknown, right: unknown): boolean {
  if (Object.is(left, right)) return true;
  if (left === null || right === null || typeof left !== "object" || typeof right !== "object") {
    return false;
  }
  if (Array.isArray(left) || Array.isArray(right)) {
    if (!Array.isArray(left) || !Array.isArray(right) || left.length !== right.length) {
      return false;
    }
    return left.every((item, index) => sameValue(item, right[index]));
  }
  const leftObject = left as Record<string, unknown>;
  const rightObject = right as Record<string, unknown>;
  const leftKeys = Object.keys(leftObject);
  if (leftKeys.length !== Object.keys(rightObject).length) return false;
  return leftKeys.every(
    (key) => Object.hasOwn(rightObject, key) && sameValue(leftObject[key], rightObject[key]),
  );
}

/**
 * Fields to show when one change is opened: the changed fields of a modification, or every
 * field when one side is added or deleted. A modification with identical sides lists every field.
 */
export function changeDetailFields(
  before: Record<string, unknown> | null | undefined,
  after: Record<string, unknown> | null | undefined,
): ChangeField[] {
  if (before && after) {
    const keys = [...new Set([...Object.keys(before), ...Object.keys(after)])];
    const changed = keys.filter((key) => {
      const inBefore = Object.hasOwn(before, key);
      const inAfter = Object.hasOwn(after, key);
      return inBefore !== inAfter || !sameValue(before[key], after[key]);
    });
    return (changed.length ? changed : keys).map((key) => ({
      key,
      before: Object.hasOwn(before, key) ? before[key] : undefined,
      after: Object.hasOwn(after, key) ? after[key] : undefined,
    }));
  }
  if (after) return Object.keys(after).map((key) => ({ key, after: after[key] }));
  if (before) return Object.keys(before).map((key) => ({ key, before: before[key] }));
  return [];
}

/** Plain-text value for a change field; nested values are pretty-printed JSON. */
export function formatChangeValue(value: unknown): string {
  if (value === null || value === undefined) return "—";
  if (typeof value === "string") return value.trim() === "" ? "—" : value;
  if (typeof value === "boolean" || typeof value === "number") return String(value);
  if (Array.isArray(value)) {
    if (!value.length) return "—";
    if (value.every((item) => ["string", "number", "boolean"].includes(typeof item))) {
      return value.join(", ");
    }
  }
  return JSON.stringify(value, null, 2);
}
