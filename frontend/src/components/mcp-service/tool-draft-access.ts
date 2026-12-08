export type ToolDraftAccess = "checking" | "edit" | "view" | "unconfirmed";

/** A cached positive result is not an edit decision while access is being rechecked. */
export function resolveToolDraftAccess(
  allowed: boolean | undefined,
  checking: boolean,
  failed: boolean,
): ToolDraftAccess {
  if (checking) return "checking";
  if (failed || allowed === undefined) return "unconfirmed";
  return allowed ? "edit" : "view";
}
