import { expect, it } from "vitest";
import { assistantPage, assistantSourcePath, subjectTab } from "../assistantRoute";

it("extracts all supported route contexts from current route parameters", () => {
  expect(assistantPage("/subjects/s/terms", { id: "s" }).context).toEqual({ subject_id: "s" });
  expect(assistantPage("/subjects/s/terms", { id: "s" }, { metric: "m" }).context).toEqual({
    subject_id: "s",
  });
  expect(assistantPage("/subjects/s/metrics", { id: "s" }, { metric: "m" }).context).toEqual({
    subject_id: "s",
    metric_id: "m",
  });
  expect(assistantPage("/mcp-services/m/tools", { id: "m" }).context).toEqual({
    mcp_service_id: "m",
  });
  expect(assistantPage("/datasources/d/tables", { id: "d" }).context).toEqual({
    datasource_id: "d",
  });
  expect(assistantPage("/datasources/d/tables", { id: "d" }, { table: "t" }).context).toEqual({
    datasource_id: "d",
    table_id: "t",
  });
  expect(assistantPage("/datasources/d", { id: "d" }, { table: "t" }).context).toEqual({
    datasource_id: "d",
  });
  expect(assistantPage("/", { id: "ignored" }).context).toBeUndefined();
});

it("reads canonical citation tabs and an alternate tab from the URL", () => {
  expect(subjectTab("/subjects/s/metrics", "tables")).toBe("metrics");
  expect(subjectTab("/subjects/s/terms", undefined)).toBe("terms");
  expect(subjectTab("/subjects/s", "tables")).toBe("tables");
});

it("builds an encoded subject catalog link from a tool source", () => {
  expect(assistantSourcePath({ kind: "metric", id: "m", subject_id: "s#1", label: "Yield" })).toBe(
    "/subjects/s%231/metrics?metric=m",
  );
  expect(
    assistantSourcePath({ kind: "term", id: "a/b&c", subject_id: "s#1", label: "Batch" }),
  ).toBe("/subjects/s%231/terms?term=a%2Fb%26c");
  expect(
    assistantSourcePath({ kind: "subject", id: "s#1", subject_id: "s#1", label: "Yield" }),
  ).toBe("/subjects/s%231");
});
