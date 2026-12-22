/* eslint-disable vue/one-component-per-file */
import { createSSRApp, defineComponent, h, ref } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "~/locales/en";
import zh from "~/locales/zh";
import StatusBadge from "~/components/common/StatusBadge.vue";
import type { McpQaLogVO, McpQaTriageFailedItem, McpQaTriageResponse } from "~/api/mcp-qa-log";

const state = vi.hoisted(() => ({
  editable: true,
  rows: [] as McpQaLogVO[],
  total: 0,
}));

vi.mock("vue-router", () => ({
  useRoute: () => ({ params: { id: "svc-1" } }),
}));

vi.mock("@tanstack/vue-query", async () => {
  const { computed } = await import("vue");
  return {
    useQuery: (options: { queryKey?: { value?: unknown } }) => {
      const key = options?.queryKey?.value;
      const isEditAccess = Array.isArray(key) && key.includes("edit-access");
      return {
        data: computed(() =>
          isEditAccess ? state.editable : { data: state.rows, total: state.total },
        ),
        isPending: computed(() => false),
        isFetching: computed(() => false),
        isError: computed(() => false),
        error: computed(() => null),
        refetch: vi.fn(),
      };
    },
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
  };
});

vi.mock("vue-sonner", () => ({
  toast: { success: vi.fn(), warning: vi.fn(), error: vi.fn() },
}));

vi.mock("@vueuse/core", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@vueuse/core")>();
  return {
    ...actual,
    useMediaQuery: (query: string) => ref(query.includes("width < 768px")),
  };
});

vi.mock("~/components/ui/checkbox", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Checkbox: defineComponent({
      name: "MockCheckbox",
      props: {
        modelValue: { type: Boolean, default: false },
        disabled: Boolean,
        ariaLabel: { type: String, default: "" },
      },
      setup(props) {
        return () =>
          h("input", {
            type: "checkbox",
            checked: props.modelValue,
            disabled: props.disabled,
            "aria-label": props.ariaLabel,
          });
      },
    }),
  };
});

vi.mock("~/components/ui/button", async () => {
  const { defineComponent, h } = await import("vue");
  return {
    Button: defineComponent({
      name: "MockButton",
      props: {
        disabled: Boolean,
        variant: { type: String, default: "" },
        size: { type: String, default: "" },
      },
      setup(props, { slots }) {
        return () => h("button", { type: "button", disabled: props.disabled }, slots.default?.());
      },
    }),
  };
});

vi.mock("~/components/ui/select", async () => {
  const { defineComponent, h } = await import("vue");
  const slotHost = (name: string, tag = "div") =>
    defineComponent({
      name: `Mock${name}`,
      inheritAttrs: false,
      setup(_, { slots, attrs }) {
        return () => h(tag, attrs, slots.default?.());
      },
    });
  return {
    Select: slotHost("Select"),
    SelectTrigger: slotHost("SelectTrigger"),
    SelectValue: slotHost("SelectValue"),
    SelectContent: slotHost("SelectContent"),
    SelectItem: slotHost("SelectItem"),
  };
});

vi.mock("~/components/ui/dialog", async () => {
  const { defineComponent, h } = await import("vue");
  const host = (name: string, tag = "div") =>
    defineComponent({
      name: `Mock${name}`,
      inheritAttrs: false,
      props: { open: { type: Boolean, default: undefined } },
      setup(props, { slots, attrs }) {
        return () => (props.open === false ? null : h(tag, attrs, slots.default?.()));
      },
    });
  return {
    Dialog: host("Dialog"),
    DialogContent: host("DialogContent"),
    DialogDescription: host("DialogDescription", "p"),
    DialogFooter: host("DialogFooter"),
    DialogHeader: host("DialogHeader"),
    DialogTitle: host("DialogTitle", "h2"),
  };
});

import QaLogsPage, {
  assistantFixSelection,
  buildAssistantFixPrompt,
  buildBatchIgnoreRequests,
  buildIgnoreRequest,
  buildReopenRequest,
  canSubmitIgnore,
  ignoreOutcomeAfterError,
  ignoreOutcomeAfterTriage,
  internalFeedbackSummary,
  isTriageConflictFailure,
  isInternalFeedback,
  isTriageSnapshotStale,
  isSelectableTriageRow,
  isTriageStatus,
  maxTriageSelection,
  refreshedDetailRow,
  resolutionEvidenceView,
  selectedOpenTriageRows,
  selectionAfterTriage,
  shouldRefreshAfterTriage,
  toggleTriageSelection,
  triageActions,
  triageFailureFeedback,
  triageStatuses,
  triageTone,
  triageVersionText,
} from "../qa-logs.vue";

function row(overrides: Partial<McpQaLogVO> & { id: string }): McpQaLogVO {
  return {
    service_id: "svc-1",
    question: `Question ${overrides.id}`,
    answer_summary: `Answer ${overrides.id}`,
    created_at: "2026-12-20T10:00:00Z",
    updated_at: "2026-12-20T10:05:00Z",
    ...overrides,
  };
}

const openRow = (id: string, updatedAt = "2026-12-20T10:05:00Z") =>
  row({ id, triage_status: "OPEN", updated_at: updatedAt });

async function renderPage(rows: McpQaLogVO[], editable: boolean) {
  state.rows = rows;
  state.total = rows.length;
  state.editable = editable;
  const app = createSSRApp(() => h(QaLogsPage));
  app.config.warnHandler = () => {};
  app.use(
    createI18n({
      legacy: false,
      locale: "en",
      messages: { en },
      missingWarn: false,
      fallbackWarn: false,
    }),
  );
  const slotHost = (name: string) =>
    defineComponent({
      name: `Mock${name}`,
      inheritAttrs: false,
      setup(_, { slots }) {
        return () => [
          slots.heading?.(),
          slots.toolbar?.(),
          slots.toolbarActions?.(),
          slots.default?.(),
        ];
      },
    });
  for (const name of [
    "ListPageShell",
    "DataTableShell",
    "PageSection",
    "ConsoleToolbar",
    "CollectionFeedback",
    "ListCellText",
    "InfoList",
  ]) {
    app.component(name, slotHost(name));
  }
  app.component("StatusBadge", StatusBadge);
  return (await renderToString(app)).replaceAll(/<!--.*?-->| data-v-[\da-f]+(?:="")?/g, "");
}

function badgeTone(html: string, status: string): string | null {
  const match = html.match(
    new RegExp(`data-triage-status="${status}">\\s*<span[^>]*data-tone="([^"]+)"`),
  );
  return match?.[1] ?? null;
}

beforeEach(() => {
  state.rows = [];
  state.total = 0;
  state.editable = true;
});

describe("qa-logs triage rendering", () => {
  it("offers every triage status filter value plus the all sentinel", () => {
    expect(triageStatuses).toEqual(["OPEN", "RESOLVED", "IGNORED", "WITHDRAWN", "NONE"]);
    expect(isTriageStatus("OPEN")).toBe(true);
    expect(isTriageStatus("all")).toBe(false);
    expect(isTriageStatus(undefined)).toBe(false);
  });

  it("maps triage statuses to badge tones", () => {
    expect(triageTone("OPEN")).toBe("warning");
    expect(triageTone("RESOLVED")).toBe("success");
    expect(triageTone("IGNORED")).toBe("neutral");
    expect(triageTone("WITHDRAWN")).toBe("neutral");
    expect(triageTone("NONE")).toBe("neutral");
  });

  it("summarizes resolved snapshot versions concisely", () => {
    expect(
      triageVersionText({
        triage_status: "RESOLVED",
        resolved_in_version: 13,
        verified_in_version: 14,
      }),
    ).toBe("v13 → v14");
    expect(
      triageVersionText({
        triage_status: "RESOLVED",
        resolved_in_version: 13,
        verified_in_version: 13,
      }),
    ).toBe("v13");
    expect(
      triageVersionText({
        triage_status: "RESOLVED",
        resolved_in_version: null,
        verified_in_version: null,
      }),
    ).toBeNull();
    expect(
      triageVersionText({
        triage_status: "OPEN",
        resolved_in_version: 13,
        verified_in_version: 14,
      }),
    ).toBeNull();
  });

  it("renders status badges, versions and live-metadata mode in the list", async () => {
    const html = await renderPage(
      [
        row({ id: "open-1", triage_status: "OPEN", outcome: "clarification" }),
        row({
          id: "resolved-1",
          triage_status: "RESOLVED",
          resolution_mode: "PUBLISHED_SNAPSHOT",
          resolved_in_version: 13,
          verified_in_version: 14,
          outcome: "answered",
        }),
        row({
          id: "resolved-live",
          triage_status: "RESOLVED",
          resolution_mode: "LIVE_METADATA",
          outcome: "answered",
        }),
        row({ id: "ignored-1", triage_status: "IGNORED", outcome: "partial" }),
        row({ id: "none-1", triage_status: "NONE", outcome: "failed" }),
      ],
      false,
    );

    expect(badgeTone(html, "OPEN")).toBe("warning");
    expect(badgeTone(html, "RESOLVED")).toBe("success");
    expect(badgeTone(html, "IGNORED")).toBe("neutral");
    expect(badgeTone(html, "NONE")).toBe("neutral");
    expect(html).toContain("v13 → v14");
    expect(html).toContain('data-resolution-mode="LIVE_METADATA"');
  });

  it("renders internal feedback as category and metrics without exposing its JSON payload", async () => {
    const internalJson = JSON.stringify({
      category: "WRONG_ANSWER",
      metrics: [{ name: "按期交付率", code: "otd_rate", revision: 7 }],
    });
    const html = await renderPage(
      [
        row({
          id: "internal-1",
          source_type: "CHAT_FEEDBACK",
          source_category: "WRONG_ANSWER",
          question: "Internal feedback question",
          answer_summary: internalJson,
          knowledge_gaps: "Internal feedback note",
        }),
        row({
          id: "external-1",
          source_type: "MCP_CLIENT",
          question: "External question",
          answer_summary: "  External raw answer  ",
          knowledge_gaps: "External raw gap",
        }),
      ],
      true,
    );

    expect(html).toContain("Internal feedback question");
    expect(html).toContain("Wrong answer");
    expect(html).toContain("按期交付率");
    expect(html).not.toContain('{"category":"WRONG_ANSWER"');
    expect(html).toContain("External question");
    expect(html).toContain("External raw gap");
  });
});

describe("qa-logs internal feedback summary", () => {
  it("reads only internal feedback and keeps external MCP answers untouched", () => {
    const rawJson = JSON.stringify({
      category: "WRONG_ANSWER",
      metrics: [{ name: "按期交付率", code: "otd_rate", revision: 7 }, { code: "refund_rate" }],
    });
    const internal = row({
      id: "fb-1",
      source_type: "CHAT_FEEDBACK",
      source_category: "WRONG_ANSWER",
      answer_summary: rawJson,
    });

    expect(isInternalFeedback(internal)).toBe(true);
    expect(internalFeedbackSummary(internal)).toEqual({
      category: "WRONG_ANSWER",
      metrics: [
        { name: "按期交付率", code: "otd_rate", revision: 7 },
        { name: "", code: "refund_rate", revision: null },
      ],
    });
    expect(
      internalFeedbackSummary({ ...internal, source_category: null, answer_summary: "not-json" }),
    ).toEqual({ category: null, metrics: [] });

    const external = row({
      id: "ext-1",
      source_type: "MCP_CLIENT",
      answer_summary: rawJson,
    });
    expect(isInternalFeedback(external)).toBe(false);
    expect(internalFeedbackSummary(external)).toBeNull();
    expect(external.answer_summary).toBe(rawJson);
  });
});

describe("qa-logs edit permission gating", () => {
  it("offers triage actions only when the service is editable", () => {
    expect(triageActions({ triage_status: "OPEN" }, false)).toEqual([]);
    expect(triageActions({ triage_status: "RESOLVED" }, false)).toEqual([]);
    expect(triageActions({ triage_status: "OPEN" }, true)).toEqual(["fix", "ignore"]);
    expect(triageActions({ triage_status: "RESOLVED" }, true)).toEqual(["reopen"]);
    expect(triageActions({ triage_status: "IGNORED" }, true)).toEqual(["reopen"]);
    expect(triageActions({ triage_status: "NONE" }, true)).toEqual([]);
    expect(triageActions({ triage_status: "WITHDRAWN" }, true)).toEqual([]);
    expect(triageActions(null, true)).toEqual([]);
  });

  it("shows row selectors only for editable open records", async () => {
    const rows = [
      row({ id: "open-1", triage_status: "OPEN" }),
      row({ id: "resolved-1", triage_status: "RESOLVED" }),
    ];
    const editableHtml = await renderPage(rows, true);
    expect(editableHtml).toContain('data-select-log="open-1"');
    expect(editableHtml).not.toContain('data-select-log="resolved-1"');

    const readOnlyHtml = await renderPage(rows, false);
    expect(readOnlyHtml).not.toContain("data-select-log");
    expect(readOnlyHtml).toContain('data-triage-status="OPEN"');
  });
});

describe("qa-logs open-row multi-select", () => {
  const open = (id: string) => ({ id, triage_status: "OPEN" });

  it("selects at most five open records", () => {
    let selected: string[] = [];
    for (const id of ["open-1", "open-2", "open-3", "open-4", "open-5"]) {
      selected = toggleTriageSelection(selected, open(id), true, true);
    }
    expect(selected).toEqual(["open-1", "open-2", "open-3", "open-4", "open-5"]);
    expect(maxTriageSelection).toBe(5);
    expect(isSelectableTriageRow(open("open-6"), selected, true)).toBe(false);
    expect(toggleTriageSelection(selected, open("open-6"), true, true)).toEqual(selected);
    expect(isSelectableTriageRow(open("open-1"), selected, true)).toBe(true);
  });

  it("ignores non-open rows and view-only users, and unselects cleanly", () => {
    expect(toggleTriageSelection([], { id: "r-1", triage_status: "RESOLVED" }, true, true)).toEqual(
      [],
    );
    expect(toggleTriageSelection([], { id: "n-1", triage_status: "NONE" }, true, true)).toEqual([]);
    expect(toggleTriageSelection([], open("open-1"), true, false)).toEqual([]);
    expect(isSelectableTriageRow(open("open-1"), [], false)).toBe(false);
    expect(toggleTriageSelection(["open-1", "open-2"], open("open-1"), false, true)).toEqual([
      "open-2",
    ]);
  });

  it("gates batch targets by edit permission and caps selected open rows at five", () => {
    const rows = [
      ...Array.from({ length: 6 }, (_, index) =>
        openRow(`open-${index + 1}`, `2026-12-20T10:0${index + 1}:00Z`),
      ),
      row({ id: "resolved-1", triage_status: "RESOLVED" }),
    ];
    const selectedIds = rows.map((item) => item.id);
    expect(selectedOpenTriageRows(rows, selectedIds, false)).toEqual([]);
    expect(selectedOpenTriageRows(rows, selectedIds, true).map((item) => item.id)).toEqual([
      "open-1",
      "open-2",
      "open-3",
      "open-4",
      "open-5",
    ]);
    expect(selectedOpenTriageRows(rows, ["resolved-1"], true)).toEqual([]);
  });

  it("preserves selectedIds for Fix selected with assistant", () => {
    const selectedIds = ["open-1", "open-2", "open-1"];
    expect(assistantFixSelection(selectedIds, true)).toEqual(["open-1", "open-2"]);
    expect(selectedIds).toEqual(["open-1", "open-2", "open-1"]);
    expect(assistantFixSelection(["a", "b", "c", "d", "e", "f"], true)).toEqual([
      "a",
      "b",
      "c",
      "d",
      "e",
    ]);
    expect(assistantFixSelection(selectedIds, false)).toBeNull();
    expect(assistantFixSelection([], true)).toBeNull();
  });
});

describe("qa-logs assistant handoff prompt", () => {
  it("carries only the service id and log ids, never raw log content", () => {
    const prompt = buildAssistantFixPrompt("svc-1", ["log-1", "log-2", "log-1"]);
    expect(prompt).toContain("svc-1");
    expect(prompt).toContain('["log-1","log-2"]');
    expect(prompt.match(/log-1/g)).toHaveLength(1);
    expect(prompt).toContain("service_id");
    expect(prompt).toContain("log_ids");
    expect(prompt).toContain("list_qa_logs");
    expect(prompt).toContain("qa_log_triage");
    expect(prompt).not.toContain("RAW QUESTION");
    expect(prompt).not.toContain("RAW ANSWER");
    expect(prompt).not.toContain("RAW GAP");
  });

  it("caps a batch prompt at five log ids", () => {
    const prompt = buildAssistantFixPrompt("svc-1", ["a", "b", "c", "d", "e", "f"]);
    expect(prompt).toContain('["a","b","c","d","e"]');
    expect(prompt).not.toContain('"f"');
  });
});

describe("qa-logs triage requests", () => {
  const target = openRow("log-1", "2026-12-20T10:05:00Z");

  it("requires a non-blank reason and concurrency fields to ignore", () => {
    expect(buildIgnoreRequest(target, "")).toBeNull();
    expect(buildIgnoreRequest(target, "   \n\t ")).toBeNull();
    expect(buildIgnoreRequest({ ...target, triage_status: null }, "duplicate report")).toBeNull();
    expect(buildIgnoreRequest({ ...target, triage_status: "" }, "duplicate report")).toBeNull();
    expect(buildIgnoreRequest({ ...target, updated_at: null }, "duplicate report")).toBeNull();
    expect(buildIgnoreRequest({ ...target, updated_at: "   " }, "duplicate report")).toBeNull();
    expect(buildIgnoreRequest(target, "  duplicate report  ")).toEqual({
      log_id: "log-1",
      expected_status: "OPEN",
      expected_updated_at: "2026-12-20T10:05:00Z",
      target_status: "IGNORED",
      reason: "duplicate report",
    });
  });

  it("reopens resolved or ignored records with their current status and timestamp", () => {
    for (const status of ["RESOLVED", "IGNORED"] as const) {
      const current = row({
        id: "log-2",
        triage_status: status,
        updated_at: "2026-12-20T11:30:00Z",
      });
      expect(buildReopenRequest(current)).toEqual({
        log_id: "log-2",
        expected_status: status,
        expected_updated_at: "2026-12-20T11:30:00Z",
        target_status: "OPEN",
      });
    }
    expect(
      buildReopenRequest({ id: "log-2", triage_status: "RESOLVED", updated_at: null }),
    ).toBeNull();
    expect(
      buildReopenRequest({ id: "log-2", triage_status: "RESOLVED", updated_at: "  " }),
    ).toBeNull();
    expect(
      buildReopenRequest({ id: "log-2", triage_status: null, updated_at: "2026-12-20T11:30:00Z" }),
    ).toBeNull();
  });

  it("builds one ignore item per selected row, caps at five and rejects incomplete targets", () => {
    const targets = Array.from({ length: 6 }, (_, index) =>
      openRow(`open-${index + 1}`, `2026-12-20T10:0${index + 1}:00Z`),
    );
    expect(buildBatchIgnoreRequests(targets.slice(0, 2), "  \n ")).toEqual([]);
    expect(buildBatchIgnoreRequests(targets.slice(0, 2), " duplicate report ")).toEqual([
      {
        log_id: "open-1",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:01:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
      {
        log_id: "open-2",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:02:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
    ]);
    expect(
      buildBatchIgnoreRequests(targets, "duplicate report").map((item) => item.log_id),
    ).toEqual(["open-1", "open-2", "open-3", "open-4", "open-5"]);
    expect(
      buildBatchIgnoreRequests([targets[0]!, { ...targets[1]!, updated_at: null }], "duplicate"),
    ).toEqual([]);
  });

  it("removes only succeeded rows from selectedIds after a batch response", () => {
    const selectedIds = ["open-1", "open-2"];
    const partial = selectionAfterTriage(selectedIds, [
      row({ id: "open-1", triage_status: "IGNORED" }),
    ]);
    expect(partial).toEqual(["open-2"]);
    expect(selectedIds).toEqual(["open-1", "open-2"]);
    expect(
      selectionAfterTriage(selectedIds, [
        row({ id: "open-1", triage_status: "IGNORED" }),
        row({ id: "open-2", triage_status: "IGNORED" }),
      ]),
    ).toEqual([]);
  });

  it("reports updated/failed counts and each failed row's conflict or error message", () => {
    const copy = {
      partialFailed: (updated: number, failed: number) =>
        `Partial triage update (${updated} updated, ${failed} failed)`,
      conflict: "This QA record changed since you loaded it. Refresh and try again.",
      failedItem: (target: string, reason: string) => `${target}: ${reason}`,
      fallback: "Operation failed",
    };
    const targets = [openRow("open-1"), openRow("open-2")];
    const partialFailed: McpQaTriageFailedItem[] = [
      {
        log_id: "open-2",
        code: "SM_ASSISTANT_CONFLICT",
        message: "Assistant conversation or proposal has changed",
      },
    ];
    const partial = triageFailureFeedback(1, partialFailed, targets, copy);
    expect(partial).toContain("1 updated, 1 failed");
    expect(partial).toContain("Question open-2");
    expect(partial).toContain("This QA record changed since you loaded it");
    expect(partial).not.toContain("SM_ASSISTANT_CONFLICT");
    expect(partial).not.toContain("Assistant conversation or proposal has changed");

    const allFailed: McpQaTriageFailedItem[] = [
      ...partialFailed,
      { log_id: "open-1", code: "INVALID_PARAMETER", message: "reason must be valid" },
    ];
    const full = triageFailureFeedback(0, allFailed, targets, copy);
    expect(full).toContain("0 updated, 2 failed");
    expect(full).toContain("Question open-1");
    expect(full).toContain("Question open-2");
    expect(full).not.toContain("INVALID_PARAMETER");
    expect(full).toContain("reason must be valid");

    const missingTarget = triageFailureFeedback(
      0,
      [{ log_id: "internal-log-id", code: "SM_INTERNAL", message: "" }],
      [],
      copy,
    );
    expect(missingTarget).not.toContain("internal-log-id");
    expect(missingTarget).not.toContain("SM_INTERNAL");
    expect(missingTarget).toContain("Operation failed");
  });
});

describe("qa-logs resolution evidence", () => {
  const backendEvidence = {
    changes: [
      {
        object_type: "METRIC",
        object_id: "metric-1",
        before_ref: "sha256:before-metric",
        after_ref: "sha256:after-metric",
        changed_at: "2026-12-20T10:10:00Z",
        index_sync_status: "NOT_APPLICABLE",
        fixed_snapshot_id: "snapshot-13",
        fixed_version: 13,
      },
      {
        object_type: "TERM",
        object_id: "term-1",
        before_ref: "2",
        after_ref: "3",
        changed_at: "2026-12-20T10:11:00Z",
        index_sync_status: "SYNCED",
        fixed_snapshot_id: null,
        fixed_version: null,
      },
    ],
    verification: {
      verified_by: "user-1",
      verified_at: "2026-12-20T10:20:00Z",
      verified_snapshot_id: "snapshot-14",
      verified_version: 14,
      check_entry: "orders.total_amount",
    },
  };

  it("formats backend resolution evidence changes and verification", () => {
    const raw = JSON.stringify(backendEvidence);
    expect(resolutionEvidenceView(raw)).toEqual({
      changes: [
        {
          key: "METRIC:0",
          objectType: "METRIC",
          indexSyncStatus: "NOT_APPLICABLE",
          fixedInVersion: "v13",
        },
        {
          key: "TERM:1",
          objectType: "TERM",
          indexSyncStatus: "SYNCED",
          fixedInVersion: "—",
        },
      ],
      verification: {
        checkEntry: "orders.total_amount",
        verifiedVersion: "v14",
      },
    });
  });

  it("returns null for missing, malformed or empty evidence", () => {
    expect(resolutionEvidenceView(null)).toBeNull();
    expect(resolutionEvidenceView("not-json")).toBeNull();
    expect(resolutionEvidenceView("{}")).toBeNull();
    expect(resolutionEvidenceView(JSON.stringify({ changes: [], verification: null }))).toBeNull();
  });
});

describe("qa-logs triage refresh helpers", () => {
  it("detects conflict failures by business code", () => {
    expect(isTriageConflictFailure({ log_id: "a", code: "SM014", message: "" })).toBe(true);
    expect(
      isTriageConflictFailure({ log_id: "a", code: "SM_ASSISTANT_CONFLICT", message: "" }),
    ).toBe(true);
    expect(isTriageConflictFailure({ log_id: "a", code: " SM014 ", message: "" })).toBe(true);
    expect(isTriageConflictFailure({ log_id: "a", code: "SM013", message: "other" })).toBe(false);
    expect(isTriageConflictFailure({ log_id: "a", code: "", message: "other" })).toBe(false);
  });

  it("refreshes whenever any row was updated or failed", () => {
    const updated = openRow("log-a");
    const failure: McpQaTriageFailedItem = {
      log_id: "log-b",
      code: "SM014",
      message: "conflict",
    };
    expect(shouldRefreshAfterTriage({ updated: [updated], failed: [] })).toBe(true);
    expect(shouldRefreshAfterTriage({ updated: [], failed: [failure] })).toBe(true);
    expect(shouldRefreshAfterTriage({ updated: [updated], failed: [failure] })).toBe(true);
    expect(shouldRefreshAfterTriage({ updated: [], failed: [] })).toBe(false);
  });

  it("detects stale dialog snapshots from refreshed rows", () => {
    const snapshot = [openRow("log-a", "2026-12-20T10:01:00Z")];
    expect(isTriageSnapshotStale(snapshot, undefined)).toBe(false);
    expect(isTriageSnapshotStale(snapshot, [openRow("log-a", "2026-12-20T10:01:00Z")])).toBe(false);
    expect(isTriageSnapshotStale(snapshot, [openRow("log-a", "2026-12-20T10:20:00Z")])).toBe(true);
    expect(
      isTriageSnapshotStale(snapshot, [
        row({ ...snapshot[0]!, triage_status: "RESOLVED", updated_at: "2026-12-20T10:01:00Z" }),
      ]),
    ).toBe(true);
    expect(isTriageSnapshotStale(snapshot, [])).toBe(true);
  });
});

describe("qa-logs triage conflict refresh", () => {
  it("refreshes after a partial conflict and blocks resending the stale snapshot", () => {
    const rowA = openRow("log-a", "2026-12-20T10:01:00Z");
    const rowB = openRow("log-b", "2026-12-20T10:02:00Z");
    const updatedA = row({
      ...rowA,
      triage_status: "IGNORED",
      updated_at: "2026-12-20T10:10:00Z",
    });
    const refreshedB = openRow("log-b", "2026-12-20T10:20:00Z");
    const refreshedRows = [updatedA, refreshedB];
    const response: McpQaTriageResponse = {
      updated: [updatedA],
      failed: [{ log_id: "log-b", code: "SM_ASSISTANT_CONFLICT", message: "stale version" }],
    };

    expect(buildBatchIgnoreRequests([rowA, rowB], "duplicate report")).toEqual([
      {
        log_id: "log-a",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:01:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
      {
        log_id: "log-b",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:02:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
    ]);
    expect(shouldRefreshAfterTriage(response)).toBe(true);
    expect(isTriageConflictFailure(response.failed[0]!)).toBe(true);

    const selectedIds = selectionAfterTriage(["log-a", "log-b"], response.updated);
    expect(selectedIds).toEqual(["log-b"]);

    const outcome = ignoreOutcomeAfterTriage(
      [rowA, rowB],
      response,
      ["Question log-b: conflict"],
      refreshedRows,
    );
    expect(outcome.keepOpen).toBe(true);
    expect(outcome.conflictStale).toBe(true);
    expect(outcome.targets).toEqual([rowB]);
    expect(outcome.targets[0]?.updated_at).toBe("2026-12-20T10:02:00Z");
    expect(outcome.failureLines).toEqual(["Question log-b: conflict"]);
    expect(
      canSubmitIgnore(outcome.targets, "duplicate report", false, outcome.conflictStale),
    ).toEqual([]);

    const openIds = refreshedRows
      .filter((row) => row.triage_status === "OPEN")
      .map((row) => row.id);
    const remainingSelection = selectedIds.filter((id) => openIds.includes(id));
    expect(remainingSelection).toEqual(["log-b"]);

    const reopened = refreshedRows.filter(
      (row) => row.triage_status === "OPEN" && remainingSelection.includes(row.id),
    );
    expect(canSubmitIgnore(reopened, "duplicate report", false, false)).toEqual([
      {
        log_id: "log-b",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:20:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
    ]);
    expect(
      ignoreOutcomeAfterTriage(
        reopened,
        { updated: [row({ ...refreshedB, triage_status: "IGNORED" })], failed: [] },
        [],
        refreshedRows,
      ),
    ).toEqual({ keepOpen: false, targets: [], failureLines: [], conflictStale: false });
  });

  it("refreshes when every item conflicts and drops rows that are no longer open", () => {
    const rowA = openRow("log-a", "2026-12-20T10:01:00Z");
    const rowB = openRow("log-b", "2026-12-20T10:02:00Z");
    const resolvedA = row({
      ...rowA,
      triage_status: "RESOLVED",
      updated_at: "2026-12-20T10:30:00Z",
    });
    const refreshedB = openRow("log-b", "2026-12-20T10:20:00Z");
    const refreshedRows = [resolvedA, refreshedB];
    const response: McpQaTriageResponse = {
      updated: [],
      failed: [
        { log_id: "log-a", code: "SM014", message: "version changed" },
        { log_id: "log-b", code: "SM_ASSISTANT_CONFLICT", message: "stale version" },
      ],
    };

    expect(response.updated).toHaveLength(0);
    expect(shouldRefreshAfterTriage(response)).toBe(true);
    expect(response.failed.every(isTriageConflictFailure)).toBe(true);

    const selectedIds = selectionAfterTriage(["log-a", "log-b"], response.updated);
    expect(selectedIds).toEqual(["log-a", "log-b"]);

    const outcome = ignoreOutcomeAfterTriage(
      [rowA, rowB],
      response,
      ["Question log-a: conflict", "Question log-b: conflict"],
      refreshedRows,
    );
    expect(outcome.keepOpen).toBe(true);
    expect(outcome.conflictStale).toBe(true);
    expect(outcome.targets).toEqual([rowA, rowB]);
    expect(outcome.targets.map((target) => target.updated_at)).toEqual([
      "2026-12-20T10:01:00Z",
      "2026-12-20T10:02:00Z",
    ]);
    expect(
      canSubmitIgnore(outcome.targets, "duplicate report", false, outcome.conflictStale),
    ).toEqual([]);

    const openIds = refreshedRows
      .filter((row) => row.triage_status === "OPEN")
      .map((row) => row.id);
    const remainingSelection = selectedIds.filter((id) => openIds.includes(id));
    expect(remainingSelection).toEqual(["log-b"]);
    expect(isSelectableTriageRow(resolvedA, remainingSelection, true)).toBe(false);

    const reopened = refreshedRows.filter(
      (row) => row.triage_status === "OPEN" && remainingSelection.includes(row.id),
    );
    expect(canSubmitIgnore(reopened, "duplicate report", false, false)).toEqual([
      {
        log_id: "log-b",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:20:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
    ]);
  });

  it("locks the dialog after an HTTP 409 conflict and reuses the refreshed timestamp only on reopen", () => {
    const rowA = openRow("log-a", "2026-12-20T10:01:00Z");
    const refreshedA = openRow("log-a", "2026-12-20T10:20:00Z");
    const outcome = ignoreOutcomeAfterError([rowA], ["Question log-a: conflict"], true, [
      refreshedA,
    ]);
    expect(outcome.keepOpen).toBe(true);
    expect(outcome.conflictStale).toBe(true);
    expect(outcome.targets).toEqual([rowA]);
    expect(outcome.targets[0]?.updated_at).toBe("2026-12-20T10:01:00Z");
    expect(
      canSubmitIgnore(outcome.targets, "duplicate report", false, outcome.conflictStale),
    ).toEqual([]);
    expect(canSubmitIgnore([refreshedA], "duplicate report", false, false)).toEqual([
      {
        log_id: "log-a",
        expected_status: "OPEN",
        expected_updated_at: "2026-12-20T10:20:00Z",
        target_status: "IGNORED",
        reason: "duplicate report",
      },
    ]);
  });

  it("keeps the ignore dialog retryable when a non-conflict failure leaves the snapshot current", () => {
    const rowA = openRow("log-a", "2026-12-20T10:01:00Z");
    const failure: McpQaTriageResponse = {
      updated: [],
      failed: [{ log_id: "log-a", code: "INVALID_PARAMETER", message: "reason too long" }],
    };
    const failureLines = ["Question log-a: INVALID_PARAMETER: reason too long"];

    const outcome = ignoreOutcomeAfterTriage([rowA], failure, failureLines, [rowA]);
    expect(outcome.keepOpen).toBe(true);
    expect(outcome.conflictStale).toBe(false);
    expect(canSubmitIgnore(outcome.targets, "duplicate report", false, false)).toHaveLength(1);
    expect(canSubmitIgnore(outcome.targets, "duplicate report", true, false)).toEqual([]);
    expect(canSubmitIgnore(outcome.targets, "   ", false, false)).toEqual([]);

    const changed = ignoreOutcomeAfterTriage([rowA], failure, failureLines, [
      openRow("log-a", "2026-12-20T10:20:00Z"),
    ]);
    expect(changed.conflictStale).toBe(true);

    const staleError = ignoreOutcomeAfterError(
      [rowA],
      ["Question log-a: Operation failed"],
      false,
      [openRow("log-a", "2026-12-20T10:20:00Z")],
    );
    expect(staleError.conflictStale).toBe(true);
  });

  it("refreshes an open detail snapshot after a Reopen conflict instead of retrying", () => {
    const resolved = row({
      id: "log-r",
      triage_status: "RESOLVED",
      updated_at: "2026-12-20T10:01:00Z",
    });
    const refreshed = row({
      id: "log-r",
      triage_status: "IGNORED",
      updated_at: "2026-12-20T10:20:00Z",
    });
    expect(refreshedDetailRow(null, [refreshed])).toBeUndefined();
    expect(refreshedDetailRow(resolved, [refreshed])).toEqual(refreshed);
    expect(refreshedDetailRow(resolved, [])).toBeNull();
    expect(buildReopenRequest(refreshed)).toEqual({
      log_id: "log-r",
      expected_status: "IGNORED",
      expected_updated_at: "2026-12-20T10:20:00Z",
      target_status: "OPEN",
    });
  });

  it("provides real English and Chinese locale copy for conflict review hint and batch ignore", () => {
    expect(en.mcpService.qaLogs.triageConflictReviewHint).toBeTruthy();
    expect(zh.mcpService.qaLogs.triageConflictReviewHint).toBeTruthy();
    expect(en.mcpService.qaLogs.triageConflictReviewHint).not.toContain("triageConflictReviewHint");
    expect(zh.mcpService.qaLogs.triageConflictReviewHint).not.toContain("triageConflictReviewHint");
    expect(en.mcpService.qaLogs.batchIgnore).toBeTruthy();
    expect(zh.mcpService.qaLogs.batchIgnore).toBeTruthy();
    expect(zh.mcpService.qaLogs.scopeNote).toContain("内部反馈");
    expect(zh.mcpService.qaLogs.scopeNote).toContain("按原样展示");
    expect(en.mcpService.qaLogs.scopeNote).toContain("shown verbatim");
    expect(en.mcpService.qaLogs.scopeNote).toContain("internal feedback");
  });
});
