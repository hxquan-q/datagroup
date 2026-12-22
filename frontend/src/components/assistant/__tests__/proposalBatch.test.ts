import { describe, expect, it, vi } from "vitest";
import type { AssistantProposal } from "~/api/assistantChat";
import { executeProposalBatch, isDependentOnFailed } from "../proposalBatch";

function proposal(
  id: string,
  kind: string,
  targetId: string,
  proposedValue = "{}",
): AssistantProposal {
  return {
    id,
    status: "PENDING",
    result_id: null,
    secret: null,
    last_error: null,
    change: {
      kind,
      target_id: targetId,
      target_name: targetId,
      field: "update",
      proposed_value: proposedValue,
      reason: "test",
    },
  };
}

describe("assistant proposal batch dependency execution", () => {
  it("continues independent qa_log_triage proposals when an earlier sibling fails (e.g. 409)", async () => {
    const qa1 = proposal(
      "p1",
      "qa_log_triage",
      "log-1",
      JSON.stringify({ service_id: "svc-1", target_status: "RESOLVED" }),
    );
    const qa2 = proposal(
      "p2",
      "qa_log_triage",
      "log-2",
      JSON.stringify({ service_id: "svc-1", target_status: "RESOLVED" }),
    );
    const decide = vi.fn(async (item: AssistantProposal) => item.id === "p2");

    const outcome = await executeProposalBatch([qa1, qa2], ["p1", "p2"], "apply", decide);

    expect(decide).toHaveBeenCalledTimes(2);
    expect(outcome).toEqual({
      changed: true,
      appliedIds: ["p2"],
      failedIds: ["p1"],
      skippedIds: [],
    });
  });

  it("does not skip Service B publish or IGNORED/OPEN triage when Service A enable or publish fails", async () => {
    const enableA = proposal("en-a", "mcp_service_enable", "svc-A", "{}");
    const publishB = proposal("pub-b", "mcp_publish", "svc-B", '{"release_note":"v2"}');
    const ignoreB = proposal(
      "ign-b",
      "qa_log_triage",
      "log-b",
      JSON.stringify({ service_id: "svc-B", target_status: "IGNORED", reason: "out of scope" }),
    );
    const publishA = proposal("pub-a", "mcp_publish", "svc-A", '{"release_note":"v2"}');
    const ignoreA = proposal(
      "ign-a",
      "qa_log_triage",
      "log-a1",
      JSON.stringify({ service_id: "svc-A", target_status: "IGNORED", reason: "duplicate" }),
    );
    const reopenA = proposal(
      "open-a",
      "qa_log_triage",
      "log-a2",
      JSON.stringify({ service_id: "svc-A", target_status: "OPEN" }),
    );
    const resolveA = proposal(
      "res-a",
      "qa_log_triage",
      "log-a3",
      JSON.stringify({
        service_id: "svc-A",
        target_status: "RESOLVED",
        changes: [{ object_type: "METRIC", object_id: "m-1", after_ref: "2" }],
      }),
    );

    const decide = vi.fn(async (item: AssistantProposal) => item.id !== "en-a");
    const outcome = await executeProposalBatch(
      [enableA, publishB, ignoreB, publishA, ignoreA, reopenA, resolveA],
      ["en-a", "pub-b", "ign-b", "pub-a", "ign-a", "open-a", "res-a"],
      "apply",
      decide,
    );

    expect(decide.mock.calls.map(([item]) => item.id)).toEqual([
      "en-a",
      "pub-b",
      "ign-b",
      "ign-a",
      "open-a",
    ]);
    expect(outcome).toEqual({
      changed: true,
      appliedIds: ["pub-b", "ign-b", "ign-a", "open-a"],
      failedIds: ["en-a"],
      skippedIds: ["pub-a", "res-a"],
    });
  });

  it("does not skip Service A IGNORED triage when Service A mcp_publish fails, but skips Service A RESOLVED triage", async () => {
    const publishA = proposal("pub-a", "mcp_publish", "svc-A", "{}");
    const ignoreA = proposal(
      "ign-a",
      "qa_log_triage",
      "log-a1",
      JSON.stringify({ service_id: "svc-A", target_status: "IGNORED", reason: "noise" }),
    );
    const resolveA = proposal(
      "res-a",
      "qa_log_triage",
      "log-a2",
      JSON.stringify({
        service_id: "svc-A",
        target_status: "RESOLVED",
        changes: [{ object_type: "METRIC", object_id: "m-1", after_ref: "2" }],
      }),
    );

    const decide = vi.fn(async (item: AssistantProposal) => item.id !== "pub-a");
    const outcome = await executeProposalBatch(
      [publishA, ignoreA, resolveA],
      ["pub-a", "ign-a", "res-a"],
      "apply",
      decide,
    );

    expect(decide.mock.calls.map(([item]) => item.id)).toEqual(["pub-a", "ign-a"]);
    expect(outcome).toEqual({
      changed: true,
      appliedIds: ["ign-a"],
      failedIds: ["pub-a"],
      skippedIds: ["res-a"],
    });
  });

  it("stops dependent mcp_publish and downstream RESOLVED triage when a catalog edit fails, while running unrelated triage", async () => {
    const editMetric = proposal("p-edit", "metric", "metric-1", '{"description":"new"}');
    const publish = proposal("p-pub", "mcp_publish", "svc-1", '{"release_note":"v2"}');
    const triageDependent = proposal(
      "p-qa-dep",
      "qa_log_triage",
      "log-1",
      JSON.stringify({
        service_id: "svc-1",
        target_status: "RESOLVED",
        changes: [{ object_type: "METRIC", object_id: "metric-1", after_ref: "2" }],
      }),
    );
    const triageIndependent = proposal(
      "p-qa-other",
      "qa_log_triage",
      "log-2",
      JSON.stringify({
        service_id: "svc-2",
        target_status: "RESOLVED",
        changes: [{ object_type: "COLUMN_VALUE", object_id: "col-9", after_ref: "abc" }],
      }),
    );
    const triageIgnore = proposal(
      "p-qa-ign",
      "qa_log_triage",
      "log-3",
      JSON.stringify({
        service_id: "svc-1",
        target_status: "IGNORED",
        reason: "no fix needed",
      }),
    );

    const decide = vi.fn(async (item: AssistantProposal) => item.id !== "p-edit");
    const outcome = await executeProposalBatch(
      [editMetric, publish, triageDependent, triageIndependent, triageIgnore],
      ["p-edit", "p-pub", "p-qa-dep", "p-qa-other", "p-qa-ign"],
      "apply",
      decide,
    );

    expect(decide.mock.calls.map(([item]) => item.id)).toEqual([
      "p-edit",
      "p-qa-other",
      "p-qa-ign",
    ]);
    expect(outcome).toEqual({
      changed: true,
      appliedIds: ["p-qa-other", "p-qa-ign"],
      failedIds: ["p-edit"],
      skippedIds: ["p-pub", "p-qa-dep"],
    });
  });

  it("blocks qa_log_triage(RESOLVED) for the same service when mcp_publish fails, but not another service's triage or IGNORED", () => {
    const failedPublish = proposal("pub-1", "mcp_publish", "svc-1", "{}");
    const sameServiceResolve = proposal(
      "qa-1",
      "qa_log_triage",
      "log-1",
      JSON.stringify({ service_id: "svc-1", target_status: "RESOLVED" }),
    );
    const sameServiceIgnore = proposal(
      "qa-2",
      "qa_log_triage",
      "log-2",
      JSON.stringify({ service_id: "svc-1", target_status: "IGNORED", reason: "dup" }),
    );
    const otherServiceResolve = proposal(
      "qa-3",
      "qa_log_triage",
      "log-3",
      JSON.stringify({ service_id: "svc-2", target_status: "RESOLVED" }),
    );

    expect(isDependentOnFailed(failedPublish, sameServiceResolve)).toBe(true);
    expect(isDependentOnFailed(failedPublish, sameServiceIgnore)).toBe(false);
    expect(isDependentOnFailed(failedPublish, otherServiceResolve)).toBe(false);
  });
});
