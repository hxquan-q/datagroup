import type { AssistantProposal } from "~/api/assistantChat";

/**
 * Semantic / catalog edits whose changes feed into a subject or service draft (not service-scoped mutations
 * whose target is a single MCP service id).
 */
const CATALOG_EDIT_KINDS = new Set([
  "metric",
  "metric_create",
  "metric_delete",
  "term",
  "term_create",
  "term_delete",
  "table_update",
  "column",
  "column_update",
  "column_value_upsert",
  "relation_create",
  "relation_update",
  "relation_delete",
  "concept_create",
  "concept_update",
  "concept_delete",
  "concept_relation_create",
  "concept_relation_update",
  "concept_relation_delete",
]);

/** Service-scoped draft/availability changes whose target_id is the MCP service id itself. */
const SERVICE_SCOPED_EDIT_KINDS = new Set([
  "mcp_scope_update",
  "mcp_tool_toggle",
  "mcp_service_enable",
  "mcp_service_disable",
]);

function parseObject(raw?: string | null): Record<string, unknown> | null {
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

function triageTargetStatus(proposal: AssistantProposal): string | null {
  const spec = parseObject(proposal.change.proposed_value);
  const raw =
    typeof spec?.target_status === "string" ? spec.target_status.trim().toUpperCase() : "";
  return raw || null;
}

function triageServiceId(proposal: AssistantProposal): string | null {
  const spec = parseObject(proposal.change.proposed_value);
  const raw = typeof spec?.service_id === "string" ? spec.service_id.trim() : "";
  return raw || null;
}

function triageChangeObjectIds(proposal: AssistantProposal): Set<string> {
  const spec = parseObject(proposal.change.proposed_value);
  const changes = Array.isArray(spec?.changes) ? spec.changes : [];
  const ids = new Set<string>();
  for (const entry of changes) {
    if (entry && typeof entry === "object") {
      const objectId = (entry as Record<string, unknown>).object_id;
      if (typeof objectId === "string" && objectId.trim()) {
        ids.add(objectId.trim());
      }
    }
  }
  return ids;
}

/**
 * Determines whether a failed proposal should block a later proposal in the same apply batch.
 * Only explicit dependencies block downstream steps; independent actions keep executing:
 * - `qa_log_triage` with `IGNORED` or `OPEN` never depends on an earlier edit or publish.
 * - A failed `mcp_publish` or service-scoped edit (`mcp_scope_update`, `mcp_tool_toggle`, `mcp_service_enable`,
 *   `mcp_service_disable`) blocks later `mcp_publish` or `qa_log_triage(RESOLVED)` ONLY for the SAME MCP service.
 * - A failed catalog edit blocks a later `mcp_publish` only when no explicit cross-service isolation applies
 *   (or same batch repair chain) and blocks `qa_log_triage(RESOLVED)` ONLY when `changes[]` explicitly cites
 *   the failed proposal's `target_id`.
 */
export function isDependentOnFailed(failed: AssistantProposal, later: AssistantProposal): boolean {
  const failedKind = failed.change.kind;
  const laterKind = later.change.kind;

  if (laterKind === "qa_log_triage") {
    // IGNORED and OPEN (reopen) do not require any prior semantic fix or snapshot publish.
    if (triageTargetStatus(later) !== "RESOLVED") {
      return false;
    }
    if (failedKind === "mcp_publish" || SERVICE_SCOPED_EDIT_KINDS.has(failedKind)) {
      const failedServiceId = failed.change.target_id?.trim() || null;
      const laterServiceId = triageServiceId(later);
      return Boolean(failedServiceId && laterServiceId && failedServiceId === laterServiceId);
    }
    if (CATALOG_EDIT_KINDS.has(failedKind)) {
      const failedTargetId = failed.change.target_id?.trim() || null;
      if (!failedTargetId) return false;
      return triageChangeObjectIds(later).has(failedTargetId);
    }
    return false;
  }

  if (laterKind === "mcp_publish") {
    const laterServiceId = later.change.target_id?.trim() || null;
    if (SERVICE_SCOPED_EDIT_KINDS.has(failedKind)) {
      const failedServiceId = failed.change.target_id?.trim() || null;
      return Boolean(failedServiceId && laterServiceId && failedServiceId === laterServiceId);
    }
    if (CATALOG_EDIT_KINDS.has(failedKind)) {
      const failedSpec = parseObject(failed.change.proposed_value);
      const failedServiceId =
        typeof failedSpec?.service_id === "string" && failedSpec.service_id.trim()
          ? failedSpec.service_id.trim()
          : null;
      // When both carry explicit different service IDs, they belong to separate services.
      if (failedServiceId && laterServiceId && failedServiceId !== laterServiceId) {
        return false;
      }
      return true;
    }
  }

  return false;
}

export interface BatchDecisionOutcome {
  changed: boolean;
  appliedIds: string[];
  failedIds: string[];
  skippedIds: string[];
}

/**
 * Executes a batch of proposal apply/reject actions in order.
 * On `apply`, skips only downstream proposals that explicitly depend on an earlier failed proposal while letting
 * independent proposals continue and report their own outcomes.
 */
export async function executeProposalBatch(
  proposals: AssistantProposal[],
  ids: readonly string[],
  action: "apply" | "reject",
  decide: (proposal: AssistantProposal, action: "apply" | "reject") => Promise<boolean>,
): Promise<BatchDecisionOutcome> {
  const appliedIds: string[] = [];
  const failedIds: string[] = [];
  const skippedIds: string[] = [];
  const failedProposals: AssistantProposal[] = [];

  for (const proposal of proposals) {
    if (!ids.includes(proposal.id)) continue;
    if (
      action === "apply" &&
      failedProposals.some((failed) => isDependentOnFailed(failed, proposal))
    ) {
      skippedIds.push(proposal.id);
      continue;
    }
    const ok = await decide(proposal, action);
    if (ok) {
      if (action === "apply") appliedIds.push(proposal.id);
    } else {
      failedIds.push(proposal.id);
      if (action === "apply") failedProposals.push(proposal);
    }
  }

  return {
    changed: appliedIds.length > 0,
    appliedIds,
    failedIds,
    skippedIds,
  };
}
