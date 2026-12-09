import { beforeEach, describe, expect, it, vi } from "vitest";
import { getDataScope } from "~/api/mcp-service";
import { listTools } from "~/api/mcp-tool";
import { getSubjectPublishCheck } from "~/api/validation-case";
import {
  loadServiceReleaseCheck,
  retryMissingServiceReleaseSubjects,
  uniqueServiceScope,
} from "../useServiceRelease";

vi.mock("~/api/mcp-service", () => ({ getDataScope: vi.fn() }));
vi.mock("~/api/mcp-tool", () => ({ listTools: vi.fn() }));
vi.mock("~/api/validation-case", () => ({ getSubjectPublishCheck: vi.fn() }));

const items = [
  { scope_type: "SUBJECT" as const, reference_id: "a", reference_name: "Assembly" },
  { scope_type: "SUBJECT" as const, reference_id: "b", reference_name: "Returns" },
  { scope_type: "DATA_SOURCE" as const, reference_id: "d", reference_name: "Inventory" },
];
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(getDataScope).mockResolvedValue({ items, resolved_data_sources: [] });
  vi.mocked(listTools).mockResolvedValue({ prebuilt: [], custom: [] });
});
describe("service release multi-scope preflight", () => {
  it("preserves subject identity even when both reports have identical failure text", async () => {
    vi.mocked(getSubjectPublishCheck).mockResolvedValue({
      blockers: [{ code: "VALIDATION_FAILED", message: "Same case label" }],
      warnings: [],
    });
    const report = await loadServiceReleaseCheck("service");
    expect(report.complete).toBe(true);
    expect(report.blockers).toBe(2);
    expect(report.subjects.map(({ id, rows }) => [id, rows[0]?.lines[0]?.subjectId])).toEqual([
      ["a", "a"],
      ["b", "b"],
    ]);
    expect(report.sources).toEqual([{ id: "d", name: "Inventory" }]);
    expect(getSubjectPublishCheck).toHaveBeenCalledTimes(2);
  });

  it("keeps a verified subject but marks a failed neighbor incomplete", async () => {
    vi.mocked(getSubjectPublishCheck)
      .mockResolvedValueOnce({
        blockers: [],
        warnings: [],
      })
      .mockRejectedValueOnce(new Error("403: synthetic denied"));
    const report = await loadServiceReleaseCheck("service");
    expect(report.complete).toBe(false);
    expect(report.subjects.map(({ check }) => check === null)).toEqual([false, true]);
    expect(report.blockers).toBe(0);
  });

  it("retries only missing subjects and preserves prior topic and scope objects", async () => {
    vi.mocked(getSubjectPublishCheck)
      .mockResolvedValueOnce({ blockers: [], warnings: [] })
      .mockRejectedValueOnce(new Error("Temporary outage"));
    const original = await loadServiceReleaseCheck("service");
    vi.clearAllMocks();
    vi.mocked(getSubjectPublishCheck).mockResolvedValue({ blockers: [], warnings: [] });
    const refreshed = await retryMissingServiceReleaseSubjects(original);
    expect(refreshed.complete).toBe(true);
    expect(getSubjectPublishCheck).toHaveBeenCalledExactlyOnceWith("b", undefined);
    expect(getDataScope).not.toHaveBeenCalled();
    expect(listTools).not.toHaveBeenCalled();
    expect(refreshed.subjects[0]).toBe(original.subjects[0]);
    expect(refreshed.serviceRows).toBe(original.serviceRows);
  });

  it("does not start queued topic GETs after aborting a large full preflight", async () => {
    vi.mocked(getDataScope).mockResolvedValue({
      items: Array.from({ length: 8 }, (_, i) => ({
        scope_type: "SUBJECT",
        reference_id: `subject-${i}`,
      })),
      resolved_data_sources: [],
    });
    vi.mocked(getSubjectPublishCheck).mockImplementation(
      (_id, signal) =>
        new Promise((_resolve, reject) => {
          signal?.addEventListener("abort", () => reject(signal.reason), { once: true });
        }),
    );
    const controller = new AbortController();
    const progress = vi.fn();
    const loading = loadServiceReleaseCheck("service", controller.signal, progress);
    await vi.waitFor(() => expect(getSubjectPublishCheck).toHaveBeenCalledTimes(4));
    const canceled = expect(loading).rejects.toMatchObject({ name: "AbortError" });
    controller.abort();
    await canceled;
    expect(getSubjectPublishCheck).toHaveBeenCalledTimes(4);
    expect(progress).toHaveBeenCalledExactlyOnceWith({ completed: 0, total: 8 });
  });

  it("deduplicates by reference and never mixes a direct source with a subject", () => {
    expect(uniqueServiceScope([...items, items[0]!], "SUBJECT").map(({ id }) => id)).toEqual([
      "a",
      "b",
    ]);
  });
});
