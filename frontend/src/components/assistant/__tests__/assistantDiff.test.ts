import { describe, expect, it } from "vitest";
import {
  collectSecrets,
  dictionaryAfter,
  fieldLabel,
  isVisibleField,
  lastErrorIsConflict,
  lastErrorText,
  mapAssistantDiff,
  readCurrentDiffField,
  secretLabel,
} from "../assistantDiff";

const change = {
  kind: "metric",
  target_name: "First pass yield",
  field: "aliases",
  proposed_value: "FPY",
  reason: "Use the standard abbreviation",
};

describe("assistant proposal diffs", () => {
  it("renders a create proposal as one row per field and hides machine references", () => {
    const result = mapAssistantDiff({
      kind: "subject_create",
      target_name: "销售分析",
      field: "create",
      proposed_value: JSON.stringify({
        name: "销售分析",
        description: "按月汇总销售额",
        datasource_id: "ds-1",
        table_ids: ["t-1", "t-2"],
        tables: ["public.orders"],
      }),
      reason: "新建主题",
    });
    expect(result).toMatchObject({
      kind: "subject_create",
      target: "销售分析",
      action: "create",
      remove: false,
      fields: [
        { field: "name", label: "common.name", after: "销售分析" },
        { field: "description", label: "common.description", after: "按月汇总销售额" },
        { field: "tables", label: "subjectWorkspace.assets.tables", after: "public.orders" },
      ],
    });
  });

  it("keeps an unknown field name as its own label and never shows id suffixes", () => {
    const result = mapAssistantDiff({
      kind: "datasource_create",
      target_name: "warehouse",
      field: "create",
      proposed_value: JSON.stringify({ host: "db.internal", port: 5432, subject_id: "s-1" }),
      reason: "",
    });
    expect(result.fields.map(({ field }) => field)).toEqual(["host", "port"]);
    expect(result.fields.map(({ label }) => label)).toEqual([undefined, undefined]);
    expect(isVisibleField("concept_id")).toBe(false);
    expect(isVisibleField("table_ids")).toBe(false);
    expect(isVisibleField("code")).toBe(true);
  });

  it("maps column_value_upsert and qa_log_triage proposals with readable labels and status keys", () => {
    const cv = mapAssistantDiff({
      kind: "column_value_upsert",
      target_name: "t_order.status",
      field: "upsert",
      proposed_value: JSON.stringify({ value: "3", synonyms: ["返工待检"] }),
      reason: "补充码值",
    });
    expect(cv.fields).toEqual([
      expect.objectContaining({
        field: "value",
        label: "assistantChat.fields.columnValue",
        after: "3",
      }),
      expect.objectContaining({
        field: "synonyms",
        label: "ontology.synonyms",
        after: "返工待检",
      }),
    ]);

    const triage = mapAssistantDiff({
      kind: "qa_log_triage",
      target_name: "MES / QA log-1",
      field: "triage_status",
      current_value: "OPEN",
      proposed_value: JSON.stringify({
        service_id: "svc-1",
        target_status: "RESOLVED",
        check_entry: "query_metric",
        verified_snapshot_id: "snap-14",
        changes: [{ object_type: "METRIC", object_id: "m-1", after_ref: "2" }],
      }),
      reason: "已复验",
    });
    expect(triage.fields).toEqual([
      expect.objectContaining({
        field: "target_status",
        label: "mcpService.qaLogs.triageStatus",
        afterKey: "mcpService.qaLogs.triageStatuses.RESOLVED",
      }),
      expect.objectContaining({
        field: "check_entry",
        label: "assistantChat.fields.checkEntry",
        after: "query_metric",
      }),
      expect.objectContaining({
        field: "changes",
        after: "METRIC:m-1 (2)",
      }),
    ]);
  });

  it("marks delete proposals so the card can say what will be removed", () => {
    const result = mapAssistantDiff({
      kind: "term_delete",
      target_name: "一次通过率",
      field: "delete",
      proposed_value: "DELETE",
      reason: "",
    });
    expect(result.remove).toBe(true);
    expect(result.fields).toEqual([]);
  });

  it("maps the target and a localized field with its before and after values", () => {
    expect(mapAssistantDiff({ ...change, current_value: "Yield" })).toMatchObject({
      kind: "metric",
      target: "First pass yield",
      reason: change.reason,
      fields: [{ field: "aliases", label: "common.aliases", before: "Yield", after: "FPY" }],
    });
  });

  it("labels the concept of a metric create proposal", () => {
    const result = mapAssistantDiff({
      kind: "metric_create",
      target_name: "销售额",
      field: "create",
      proposed_value: JSON.stringify({
        name: "销售额",
        concept: "订单",
        timeout: 30,
        max_rows: 1000,
      }),
      reason: "",
    });
    expect(result.fields.map(({ field, label }) => [field, label])).toEqual([
      ["name", "common.name"],
      ["concept", "ontology.concept"],
      ["timeout", "metric.timeout"],
      ["max_rows", "metric.maxRows"],
    ]);
  });

  it("lists what a delete takes with it in the fixed key order", () => {
    const result = mapAssistantDiff({
      kind: "subject_delete",
      target_name: "销售分析",
      field: "delete",
      current_value: JSON.stringify({
        concept_relations: 4,
        concepts: 6,
        table_relations: 2,
        validation_cases: 3,
        metrics: 5,
        term_relations: 1,
        terms: 12,
        tables: 3,
        empty_relations: 0,
      }),
      proposed_value: "DELETE",
      reason: "",
    });
    expect(result.remove).toBe(true);
    expect(result.fields).toEqual([]);
    expect(result.cascade).toEqual([
      { field: "tables", label: "assistantChat.fields.relatedTables", count: 3 },
      { field: "terms", label: "subjectWorkspace.assets.terms", count: 12 },
      { field: "term_relations", label: "assistantChat.fields.termRelations", count: 1 },
      { field: "metrics", label: "subjectWorkspace.assets.metrics", count: 5 },
      { field: "validation_cases", label: "assistantChat.fields.validationCases", count: 3 },
      { field: "table_relations", label: "assistantChat.fields.tableRelations", count: 2 },
      { field: "concepts", label: "subjectWorkspace.assets.concepts", count: 6 },
      { field: "concept_relations", label: "assistantChat.fields.conceptRelations", count: 4 },
    ]);
  });

  it("shows no cascade line when a remove_tables draft has nothing to remove", () => {
    const result = mapAssistantDiff({
      kind: "subject_tables_remove",
      target_name: "销售分析",
      field: "remove_tables",
      current_value: "{}",
      proposed_value: JSON.stringify({ tables: ["public.orders"], table_ids: ["t-1"] }),
      reason: "",
    });
    expect(result.cascade).toEqual([]);
    expect(result.fields.map(({ field }) => field)).toEqual(["tables"]);
  });

  it("drops an empty table list from a subject that picks no table", () => {
    const result = mapAssistantDiff({
      kind: "subject_create",
      target_name: "空主题",
      field: "create",
      proposed_value: JSON.stringify({ name: "空主题", tables: [], table_ids: [] }),
      reason: "",
    });
    expect(result.fields).toEqual([{ field: "name", label: "common.name", after: "空主题" }]);
  });

  it("keeps a remove_tables cascade in the shared order", () => {
    const result = mapAssistantDiff({
      kind: "subject_tables_remove",
      target_name: "销售分析",
      field: "remove_tables",
      current_value: JSON.stringify({
        concept_relations: 3,
        term_relations: 1,
        concepts: 2,
        table_relations: 2,
      }),
      proposed_value: JSON.stringify({ tables: ["public.orders"] }),
      reason: "",
    });
    expect(result.cascade.map(({ field }) => field)).toEqual([
      "term_relations",
      "table_relations",
      "concepts",
      "concept_relations",
    ]);
  });

  it("keeps the table list on a remove_tables card and lists its cascade", () => {
    const result = mapAssistantDiff({
      kind: "subject_tables_remove",
      target_name: "销售分析",
      field: "remove_tables",
      current_value: JSON.stringify({ table_relations: 2, term_relations: 1 }),
      proposed_value: JSON.stringify({ tables: ["public.orders"], table_ids: ["t-1"] }),
      reason: "",
    });
    expect(result.remove).toBe(false);
    expect(result.fields).toEqual([
      {
        field: "tables",
        label: "subjectWorkspace.assets.tables",
        before: undefined,
        after: "public.orders",
      },
    ]);
    expect(result.cascade.map(({ count }) => count)).toEqual([1, 2]);
  });

  it("renders dimension mappings as one named row each instead of JSON", () => {
    const result = mapAssistantDiff({
      kind: "metric_create",
      target_name: "销售额",
      field: "create",
      proposed_value: JSON.stringify({
        name: "销售额",
        measure_expression: "SUM(amount)",
        dimension_mappings: [
          { name: "日期", schema: "public", table_name: "dim_date", column: "date_key" },
          { name: "门店", schema: "public", table_name: "dim_store", column: "store_id" },
        ],
      }),
      reason: "",
    });
    expect(result.fields.find(({ field }) => field === "dimension_mappings")?.after).toBe(
      "日期（public.dim_date.date_key）\n门店（public.dim_store.store_id）",
    );
  });

  it("only falls back to fetched values when the payload omits a before value", () => {
    const current = readCurrentDiffField({ aliases: ["Yield", "First pass"] }, "aliases");
    expect(mapAssistantDiff(change, current).fields[0]?.before).toBe("Yield, First pass");
    expect(mapAssistantDiff({ ...change, current_value: "" }, current).fields[0]?.before).toBe("");
    expect(mapAssistantDiff(change).fields[0]?.before).toBeUndefined();
    expect(readCurrentDiffField({ aliases: { value: "Yield" } }, "aliases")).toBeUndefined();
  });

  it("shows an MCP service create with scopes on separate lines and no scope refs", () => {
    const result = mapAssistantDiff({
      kind: "mcp_service_create",
      target_name: "sales-mcp",
      field: "create",
      proposed_value: JSON.stringify({
        code: "sales-mcp",
        name: "销售服务",
        scopes: ["主题 销售分析 · 生产执行", "数据源 MES库 · schema public"],
        scope_refs: ["s-1", "s-2"],
      }),
      reason: "",
    });
    expect(result.fields.map(({ field }) => field)).toEqual(["code", "name", "scopes"]);
    expect(result.fields.at(-1)?.after).toBe(
      "主题 销售分析 · 生产执行\n数据源 MES库 · schema public",
    );
    expect(isVisibleField("scope_refs")).toBe(false);
  });

  it("compares the data scope before and after", () => {
    const result = mapAssistantDiff({
      kind: "mcp_scope_update",
      target_name: "sales-mcp",
      field: "scopes",
      current_value: JSON.stringify({ scopes: ["主题 销售分析", "数据源 MES"] }),
      proposed_value: JSON.stringify({ scopes: ["主题 销售分析", "主题 库存"], scope_refs: ["a"] }),
      reason: "",
    });
    expect(result.fields).toEqual([
      {
        field: "scopes",
        label: "mcpService.create.dataScopeSection",
        before: "主题 销售分析\n数据源 MES",
        after: "主题 销售分析\n主题 库存",
        beforeKey: undefined,
        afterKey: undefined,
        afterItems: undefined,
      },
    ]);
  });

  it("shows a tool toggle as enabled or disabled", () => {
    const result = mapAssistantDiff({
      kind: "mcp_tool_toggle",
      target_name: "sales-mcp / execute_sql",
      field: "tool_state",
      current_value: "enabled",
      proposed_value: "disabled",
      reason: "",
    });
    expect(result.fields).toEqual([
      {
        field: "tool_state",
        label: "assistantChat.fields.toolState",
        before: "enabled",
        after: "disabled",
        beforeKey: "assistantChat.values.enabled",
        afterKey: "assistantChat.values.disabled",
      },
    ]);
  });

  it("names a code after the object it identifies", () => {
    expect(fieldLabel("code", "metric_create")).toBe("metric.code");
    expect(fieldLabel("code", "mcp_service_create")).toBe("mcpService.serviceCode");
    expect(fieldLabel("code", "concept_create")).toBe("ontology.code");
  });

  it("shows a publish with the release note, translated changes, warnings and a fixed notice", () => {
    const result = mapAssistantDiff({
      kind: "mcp_publish",
      target_name: "sales-mcp",
      field: "publish",
      current_value: JSON.stringify({ active_version: 2, changes: ["TOOLS"] }),
      proposed_value: JSON.stringify({
        release_note: "更新 SQL 工具限制",
        changes: ["TOOLS", "DATA_UNKNOWN"],
        warnings: ["样例校验未运行"],
      }),
      reason: "",
    });
    expect(result.fields.map(({ field }) => field)).toEqual(["release_note", "changes"]);
    expect(result.fields[1]?.afterItems?.map(({ key }) => key)).toEqual([
      "mcpService.release.components.TOOLS",
      "mcpService.release.components.DATA_UNKNOWN",
    ]);
    expect(result.warnings).toEqual(["样例校验未运行"]);
    expect(result.notices).toEqual(["assistantChat.notice.mcpPublish"]);
  });

  it("shows a first release as one translated initial change instead of component names", () => {
    const components = [
      "BASIC_INFO",
      "DATA_SCOPE",
      "TOOLS",
      "METRICS",
      "TABLE_RELATIONS",
      "ONTOLOGY",
      "PROMPTS",
    ];
    const result = mapAssistantDiff({
      kind: "mcp_publish",
      target_name: "sales-mcp",
      field: "publish",
      current_value: JSON.stringify({ active_version: null, changes: components }),
      proposed_value: JSON.stringify({
        release_note: "",
        changes: components,
        warnings: [],
      }),
      reason: "",
    });
    expect(result.fields.map(({ field }) => field)).toEqual(["release_note", "changes"]);
    expect(result.fields[1]?.afterItems).toEqual([
      { text: "Initial release", key: "mcpService.release.firstReleaseChange" },
    ]);
    expect(result.warnings).toEqual([]);
  });

  it("does not present a publish without a current snapshot as a first release", () => {
    const components = ["BASIC_INFO", "TOOLS"];
    const proposed = JSON.stringify({
      release_note: "",
      changes: components,
      warnings: [],
    });
    const missing = mapAssistantDiff({
      kind: "mcp_publish",
      target_name: "sales-mcp",
      field: "publish",
      proposed_value: proposed,
      reason: "",
    });
    expect(missing.fields.map(({ field }) => field)).toEqual(["release_note", "changes"]);
    expect(missing.fields[1]?.afterItems?.map(({ key }) => key)).toEqual([
      "mcpService.release.components.BASIC_INFO",
      "mcpService.release.components.TOOLS",
    ]);
    const malformed = mapAssistantDiff({
      kind: "mcp_publish",
      target_name: "sales-mcp",
      field: "publish",
      current_value: "not-json",
      proposed_value: proposed,
      reason: "",
    });
    expect(malformed.fields[1]?.afterItems?.map(({ key }) => key)).toEqual([
      "mcpService.release.components.BASIC_INFO",
      "mcpService.release.components.TOOLS",
    ]);
  });

  it("labels each secret kind and asks for nothing when a proposal has none", () => {
    expect(secretLabel("api_key")).toBe("assistantChat.secret.api_key");
    expect(secretLabel("database_password")).toBe("assistantChat.secret.database_password");
    expect(secretLabel(null)).toBeNull();
    expect(secretLabel(undefined)).toBeNull();
  });

  it("shows the message of a failed apply without its error code", () => {
    expect(lastErrorText("DS_DATA_SOURCE_UNREACHABLE: 无法连接到数据库")).toBe("无法连接到数据库");
    expect(lastErrorText("SOME_CODE:连接超时")).toBe("连接超时");
  });

  it("shows nothing for a proposal that never failed or failed on a conflict", () => {
    expect(lastErrorText(null)).toBeNull();
    expect(lastErrorText(undefined)).toBeNull();
    expect(lastErrorText("")).toBeNull();
    expect(lastErrorText("SM_ASSISTANT_CONFLICT: 该对象已被修改")).toBeNull();
  });

  it("recognizes a stored conflict so the card keeps its conflict notice after a reload", () => {
    expect(lastErrorIsConflict("SM_ASSISTANT_CONFLICT: 该对象已被修改")).toBe(true);
    expect(lastErrorIsConflict("DS_AUTH_FAILED: Authentication failed")).toBe(false);
    expect(lastErrorIsConflict(null)).toBe(false);
  });

  it("shows the reason a datasource create or metadata sync was drafted", () => {
    const created = mapAssistantDiff({
      kind: "datasource_create",
      target_name: "warehouse",
      field: "create",
      proposed_value: JSON.stringify({
        name: "warehouse",
        type: "POSTGRESQL",
        jdbc_url: "jdbc:postgresql://db:5432/wh",
        username: "analyst",
      }),
      reason: "",
    });
    expect(created.fields.map(({ field, label }) => [field, label])).toEqual([
      ["name", "common.name"],
      ["type", "datasource.databaseType"],
      ["jdbc_url", "datasource.jdbcUrl"],
      ["username", "common.username"],
    ]);
    const sync = mapAssistantDiff({
      kind: "metadata_sync",
      target_name: "warehouse",
      field: "sync",
      proposed_value: "warehouse",
      reason: "",
    });
    expect(sync.fields).toEqual([
      { field: "sync", label: "assistantChat.fields.dataSource", after: "warehouse" },
    ]);
    const imported = mapAssistantDiff({
      kind: "tables_import",
      target_name: "warehouse",
      field: "import_tables",
      proposed_value: JSON.stringify({ schema: "public", tables: ["orders", "items"] }),
      reason: "",
    });
    expect(imported.fields.map(({ field }) => field)).toEqual(["schema", "tables"]);
  });

  it("labels the concept of a metric create proposal", () => {
    const result = mapAssistantDiff({
      kind: "metric_create",
      target_name: "销售额",
      field: "create",
      proposed_value: JSON.stringify({
        name: "销售额",
        concept: "订单",
        timeout: 30,
        max_rows: 1000,
      }),
      reason: "",
    });
    expect(result.fields.map(({ field, label }) => [field, label])).toEqual([
      ["name", "common.name"],
      ["concept", "ontology.concept"],
      ["timeout", "metric.timeout"],
      ["max_rows", "metric.maxRows"],
    ]);
  });

  it("sends only the non-empty secrets, keyed by proposal id", () => {
    expect(collectSecrets(["a", "b", "c"], { a: " sk-1 ", b: "", c: "hunter2" })).toEqual({
      a: " sk-1 ",
      c: "hunter2",
    });
  });

  it("shows the merged aliases that the dictionary apply API will save", () => {
    expect(
      dictionaryAfter({
        field: "aliases",
        current_value: "Old Name, FPY",
        suggested_value: "FPY, Yield",
      }),
    ).toBe("Old Name, FPY, Yield");
  });
});
