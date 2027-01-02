import { createSSRApp, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { describe, expect, it } from "vitest";
import type { AssistantResult, AssistantSqlEvidence, AssistantTurn } from "~/api/assistantChat";
import ChatTurn from "~/components/chat/ChatTurn.vue";
import en from "~/locales/en";
import zh from "~/locales/zh";
import AssistantQueryResult from "../AssistantQueryResult.vue";

const table = { columns: ["line"], rows: [["L1"]], truncated: false, row_filtered: false };
const metricResult: AssistantResult = {
  ...table,
  kind: "metric",
  evidence: { name: "Yield", code: "yield", dimensions: [], filters: {} },
  sql_evidence: null,
};
const sqlResult = (join_check: AssistantSqlEvidence["join_check"]): AssistantResult => ({
  ...table,
  kind: "sql",
  evidence: null,
  sql_evidence: {
    sql: "SELECT line FROM output",
    data_source_name: "MES",
    tables: ["output", "line_info"],
    executed_at: "2026-01-02T03:04:05Z",
    row_limit: 200,
    service_version: 4,
    join_check,
  },
});

async function render(
  component: unknown,
  props: Record<string, unknown>,
  locale: "zh" | "en" = "zh",
) {
  const app = createSSRApp({ render: () => h(component as never, props) });
  app.use(createI18n({ legacy: false, locale, messages: { zh, en } }));
  return (await renderToString(app)).replaceAll(/<!--.*?-->/g, "");
}

describe("query result origin", () => {
  it.each([
    ["zh", zh],
    ["en", en],
  ] as const)("labels metric and ad hoc results differently in %s", async (locale, messages) => {
    const copy = messages.assistantChat;
    const metric = await render(AssistantQueryResult, { result: metricResult }, locale);
    expect(metric).toContain(copy.governedMetric);
    expect(metric).toContain("Yield (yield)");
    expect(metric).not.toContain(copy.adHocQuery);
    expect(metric).not.toContain(copy.viewSql);

    const sql = await render(AssistantQueryResult, { result: sqlResult("verified") }, locale);
    expect(sql).toContain(copy.adHocQuery);
    expect(sql).toContain(copy.adHocNotice);
    expect(sql).not.toContain("·");
    expect(sql.match(new RegExp(copy.adHocQuery, "g"))).toHaveLength(1);
    expect(sql).not.toContain(copy.governedMetric);
    expect(sql).toContain("MES");
    expect(sql).toContain("output, line_info");
    expect(sql).toContain('datetime="2026-01-02T03:04:05Z"');
  });

  it("keeps the SQL collapsed until the reader opens it", async () => {
    const html = await render(AssistantQueryResult, { result: sqlResult("not_needed") });
    expect(html).toMatch(/<button[^>]*aria-expanded="false"/);
    expect(html).toContain(zh.assistantChat.viewSql);
    expect(html).not.toContain("SELECT line FROM output");
    expect(html).not.toContain("sql-viewer");
  });

  it("warns about joins only when they could not be checked", async () => {
    const note = zh.assistantChat.joinUnverified;
    expect(await render(AssistantQueryResult, { result: sqlResult("unverified") })).toContain(note);
    for (const check of ["verified", "not_needed"] as const) {
      expect(await render(AssistantQueryResult, { result: sqlResult(check) })).not.toContain(note);
    }
  });
});

it("re-runs an ad hoc query that has no metric name", async () => {
  const turn: AssistantTurn = {
    id: "turn",
    message: "Output by line",
    reply: null,
    reply_id: null,
    status: "SUCCEEDED",
    feedback: null,
    gap_reportable: false,
    proposals: [],
    artifacts: {
      sources: [],
      results: [],
      queries: [
        {
          id: "m",
          kind: "metric",
          service_id: "s",
          subject_id: "b",
          arguments: { metric: "yield" },
        },
        { id: "q", kind: "sql", service_id: "s", subject_id: "b", arguments: {} },
      ],
    },
  };
  const html = await render(ChatTurn, {
    turn,
    showFailure: false,
    rerunning: new Set<string>(),
    rerunResults: { q: { results: [sqlResult("unverified")], denied: false } },
  });
  expect(html).toContain(zh.assistantChat.rerunQuery);
  expect(html).toContain(zh.assistantChat.rerunAdHocQuery);
  expect(html).toContain(zh.assistantChat.adHocNotice);
  expect(html).toContain(zh.assistantChat.joinUnverified);
});

describe("result table", () => {
  const rows = (count: number) => Array.from({ length: count }, (_, i) => [`L${i}`]);
  const show = (patch: Partial<AssistantResult>, locale: "zh" | "en" = "en") =>
    render(AssistantQueryResult, { result: { ...metricResult, ...patch } }, locale);

  it("uses the published metric name and localized time heading only for governed columns", async () => {
    const input = {
      columns: ["bucket_start", "metric_value"],
      rows: [
        ["2026-12-18", 12],
        ["2026-12-19", 18],
      ],
    };
    const html = await show(
      {
        ...input,
        evidence: { name: "Yield", code: "yield", dimensions: [], filters: {}, time_grain: "day" },
      },
      "zh",
    );
    expect(html).toContain("Yield变化趋势");
    expect(html).toContain('title="bucket_start"');
    expect(html).toContain('title="metric_value"');
    expect(html).toContain(">日期<");
    expect(html).toContain(">Yield<");
    const sql = await render(AssistantQueryResult, {
      result: { ...sqlResult("verified"), ...input },
    });
    expect(sql).toContain(">bucket_start<");
    expect(sql).toContain(">metric_value<");
    expect(await show({ ...input, evidence: null })).toContain(">metric_value<");
    expect(await show(input)).toContain(">bucket_start<");
  });

  it.each([
    ["day", "Date", "Grouped by day"],
    ["week", "Week starting", "Grouped by week (Monday start)"],
    ["month", "Month starting", "Grouped by month"],
  ] as const)(
    "explains the %s window without shifting offsets or dropping other filters",
    async (grain, heading, label) => {
      const start = "2026-11-30T16:00:00Z";
      const end = "2027-01-01T00:00:00+08:00";
      const html = await show({
        columns: ["bucket_start", "metric_value"],
        rows: [["2026-12-01", 12]],
        evidence: {
          name: "Yield",
          code: "fpy",
          dimensions: [],
          time_zone: "Asia/Shanghai",
          time_grain: grain,
          filters: { start_time: start, end_time: end, line: ["A", "B"] },
        },
      });
      expect(html).toContain(label);
      expect(html).toContain(">" + heading + "<");
      expect(html).not.toContain("<figure");
      expect(html).toContain(start + " (inclusive) to " + end + " (exclusive)");
      expect(html).toContain("Asia/Shanghai");
      expect(html).toContain("line = A, B");
      expect(html).not.toContain("start_time =");
      expect(html).not.toContain("end_time =");
    },
  );

  it("names the metric and grouping without counting dates as omitted rows", async () => {
    const html = await show({
      columns: ["bucket_start", "line", "metric_value"],
      rows: [
        ["2026-12-18", 1001, 12],
        ["2026-12-18", 1002, 17],
        ["2026-12-19", 1001, 18],
      ],
      evidence: {
        name: "Output",
        code: "units",
        dimensions: ["line"],
        filters: {},
        time_grain: "day",
      },
    });
    expect(html).toContain("Output over time by line");
    expect(html).not.toContain("only 2 rows");
    expect(html).toContain("3 rows returned");
  });

  it("keeps literal filter names when a window or the executed grouping is missing", async () => {
    const base = {
      name: "Yield",
      code: "fpy",
      dimensions: [],
      filters: { start_time: "2026-12-01" },
    };
    const partial = await show({ evidence: { ...base, time_grain: "day" } });
    expect(partial).toContain("start_time = 2026-12-01");
    expect(partial).not.toContain("(exclusive)");
    const ordinary = await show({
      evidence: { ...base, filters: { ...base.filters, end_time: "2027-01-01" } },
    });
    expect(ordinary).toContain("start_time = 2026-12-01");
    expect(ordinary).toContain("end_time = 2027-01-01");
    expect(ordinary).not.toContain("Grouped by");
  });

  it("keeps raw columns and shows the code when the metric name is missing", async () => {
    const details = { code: "units", dimensions: [], filters: {} };
    for (const evidence of [details, { ...details, name: null }, { ...details, name: "  " }]) {
      const html = await show({ columns: ["metric_value"], rows: [[7]], evidence });
      expect(html).toContain(">units<");
      expect(html).toContain(">metric_value<");
      expect(html).not.toContain("Copy metric value");
    }
  });

  it("does not relabel a user-defined time dimension or produce duplicate display names", async () => {
    const rows = [
      ["Left", 1],
      ["Right", 2],
    ];
    const withDimension = await show({
      columns: ["bucket_start", "metric_value"],
      rows,
      evidence: { name: "Yield", code: "yield", dimensions: ["bucket_start"], filters: {} },
    });
    expect(withDimension).toContain(">bucket_start<");
    expect(withDimension).toContain(">Yield<");
    const duplicate = await show({ columns: ["yield", "metric_value"], rows });
    expect(duplicate).toContain(">metric_value<");
  });

  it("shows a complete numeric total directly and leaves ambiguous values in the table", async () => {
    const input = { columns: ["metric_value"], rows: [[0]] };
    const total = await show(input);
    expect(total).toContain('aria-label="Copy metric value"');
    expect(total).toContain('title="0"');
    expect(total).not.toContain("<table");
    for (const patch of [
      { rows: [[null]] },
      { rows: [[""]] },
      { truncated: true },
      { evidence: null },
      { columns: ["custom_value"] },
    ]) {
      expect(await show({ ...input, ...patch })).toContain("<table");
    }
  });

  it.each([
    ["zh", "返回 1 行"],
    ["en", "1 row returned"],
  ] as const)("always states the number of returned rows in %s", async (locale, text) => {
    expect(await show({}, locale)).toContain(text);
    expect(await show({ rows: [] }, "en")).toContain("0 rows returned");
    expect(await show({ rows: rows(50) }, "en")).toContain("50 rows returned");
  });

  it("limits sorting, copying and export to the returned rows only when truncated", async () => {
    expect(await show({ truncated: true })).toContain(en.assistantChat.truncated);
    expect(await show({ truncated: true }, "zh")).toContain(zh.assistantChat.truncated);
    expect(await show({})).not.toContain(en.assistantChat.truncated);
  });

  it("offers expansion only for long results", async () => {
    expect(await show({ rows: rows(12) })).not.toContain("Show all");
    const long = await show({ rows: rows(13) });
    expect(long).toContain(en.assistantChat.expandRows);
    expect(long.match(/13 rows/g)).toHaveLength(1);
  });

  it("tells zero, empty text and null apart and keeps the raw value in the title", async () => {
    const html = await show({
      columns: ["amount", "note"],
      rows: [
        [0, ""],
        [1234567, null],
      ],
    });
    expect(html).toMatch(/<td[^>]*title="0"[^>]*>0<\/td>/);
    expect(html).toMatch(/<td[^>]*title="1234567"[^>]*>1,234,567<\/td>/);
    expect(html).toContain(`>${en.assistantChat.cellEmpty}<`);
    expect(html).toContain(`aria-label="${en.assistantChat.cellNull}"`);
  });

  it("puts a sort button in every header", async () => {
    const html = await show({ columns: ["a", "b"], rows: [[1, 2]] });
    expect(html.match(/<th[^>]*aria-sort="none"[^>]*><button[^>]*type="button"/g)).toHaveLength(2);
  });
});
