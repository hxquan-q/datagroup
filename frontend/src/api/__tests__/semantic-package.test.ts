import { AxiosHeaders } from "axios";
import { describe, expect, it, vi } from "vitest";
import en from "~/locales/en";
import zh from "~/locales/zh";
import { ApiError } from "../error";
import { http } from "../http";
import {
  SEMANTIC_PACKAGE_CATEGORIES,
  SEMANTIC_PACKAGE_REASON_CODES,
  applySemanticPackage,
  attachmentFilename,
  categoryLabel,
  countSemanticPackage,
  exportSemanticPackage,
  isStalePreview,
  orderCategories,
  parseSemanticPackage,
  previewSemanticPackage,
  skippedReason,
  toSemanticPackageTarget,
  type SemanticPackage,
  type SemanticPackageTargetForm,
} from "../semantic-package";

const source = {
  name: "Production copy",
  description: "MES",
  type: "MYSQL",
  jdbc_url: "jdbc:mysql://db:3306/mes",
  username: "reader",
};

const pkg = {
  format: "xiaoai.semantic-package",
  version: 1,
  exported_at: "2026-12-11T07:20:00Z",
  platform_version: "0.14.0",
  data_source: source,
  tables: [
    {
      schema: "mes",
      name: "orders",
      columns: [{ name: "id" }, { name: "status", values: [1, 2] }],
    },
    { schema: "mes", name: "lines", columns: [{ name: "id" }] },
    { schema: "mes", name: "empty" },
  ],
  subjects: [
    {
      name: "Production",
      terms: [{}, {}],
      relations: [{}],
      metrics: [{}, {}, {}],
      validation_cases: [{}],
      concepts: [{}, {}],
      concept_relations: [{}],
    },
    { name: "Quality", metrics: [{}], validation_cases: [{}, {}] },
  ],
  mcp_services: [{ code: "mes", name: "MES Q&A" }],
};

const text = (value: unknown) => JSON.stringify(value);

function flatKeys(messages: Record<string, unknown>, prefix = ""): Set<string> {
  const keys = new Set<string>();
  for (const [key, value] of Object.entries(messages)) {
    const path = prefix ? `${prefix}.${key}` : key;
    if (value && typeof value === "object")
      flatKeys(value as never, path).forEach((k) => keys.add(k));
    else keys.add(path);
  }
  return keys;
}

describe("parseSemanticPackage", () => {
  it("accepts a version 1 package and counts its contents", () => {
    const parsed = parseSemanticPackage(text(pkg));
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;
    expect(parsed.value.data_source.name).toBe("Production copy");
    expect(countSemanticPackage(parsed.value)).toEqual({
      tables: 3,
      columns: 3,
      subjects: 2,
      metrics: 4,
      terms: 2,
      relations: 1,
      validation_cases: 3,
      concepts: 2,
      concept_relations: 1,
      mcp_services: 1,
    });
  });

  it("counts omitted collections as empty", () => {
    const parsed = parseSemanticPackage(
      text({ format: "xiaoai.semantic-package", version: 1, data_source: source }),
    );
    expect(parsed.ok && countSemanticPackage(parsed.value)).toEqual({
      tables: 0,
      columns: 0,
      subjects: 0,
      metrics: 0,
      terms: 0,
      relations: 0,
      validation_cases: 0,
      concepts: 0,
      concept_relations: 0,
      mcp_services: 0,
    });
  });

  it.each([
    ["not json", "INVALID_JSON"],
    [text([pkg]), "NOT_A_PACKAGE"],
    [text({ ...pkg, format: "dbt" }), "NOT_A_PACKAGE"],
    [text({ ...pkg, version: 2 }), "UNSUPPORTED_VERSION"],
    [text({ ...pkg, version: "1" }), "UNSUPPORTED_VERSION"],
    [text({ ...pkg, data_source: undefined }), "INVALID_CONTENT"],
    [text({ ...pkg, data_source: { ...source, jdbc_url: 1 } }), "INVALID_CONTENT"],
    [text({ ...pkg, tables: {} }), "INVALID_CONTENT"],
    [text({ ...pkg, tables: [{ name: "t", columns: {} }] }), "INVALID_CONTENT"],
    [text({ ...pkg, subjects: ["Production"] }), "INVALID_CONTENT"],
    [text({ ...pkg, mcp_services: "mes" }), "INVALID_CONTENT"],
  ])("rejects %s with %s", (input, error) => {
    expect(parseSemanticPackage(input)).toEqual({ ok: false, error });
  });

  it("has a message for every rejection in both locales", () => {
    for (const code of [
      "INVALID_JSON",
      "NOT_A_PACKAGE",
      "UNSUPPORTED_VERSION",
      "INVALID_CONTENT",
      "READ_FAILED",
    ]) {
      expect(flatKeys(zh)).toContain(`semanticPackage.file.errors.${code}`);
      expect(flatKeys(en)).toContain(`semanticPackage.file.errors.${code}`);
    }
  });
});

describe("request bodies", () => {
  const form: SemanticPackageTargetForm = {
    mode: "NEW",
    connection: {
      name: " Copy ",
      description: " Imported ",
      jdbc_url: " jdbc:mysql://local:3306/mes ",
      username: " reader ",
      password: " s3cret ",
    },
    dataSourceId: "ds-1",
  };

  it("sends the trimmed connection and the unchanged password for a new data source", () => {
    expect(toSemanticPackageTarget(form)).toEqual({
      mode: "NEW",
      connection: {
        name: "Copy",
        description: "Imported",
        jdbc_url: "jdbc:mysql://local:3306/mes",
        username: "reader",
        password: " s3cret ",
      },
    });
  });

  it("sends only the data source id for an existing data source", () => {
    const target = toSemanticPackageTarget({ ...form, mode: "EXISTING" });
    expect(target).toEqual({ mode: "EXISTING", data_source_id: "ds-1" });
    expect(JSON.stringify(target)).not.toContain("s3cret");
  });

  it("previews and applies the unchanged package with the preview token", async () => {
    const request = vi
      .spyOn(http, "post")
      .mockResolvedValueOnce({ token: "preview-token" })
      .mockResolvedValueOnce({ data_source_id: "ds-1" });
    try {
      const value = pkg as unknown as SemanticPackage;
      const target = toSemanticPackageTarget({ ...form, mode: "EXISTING" });
      await previewSemanticPackage({ package: value, target });
      await applySemanticPackage({ package: value, target, token: "preview-token" });
      expect(request.mock.calls.map(([url, body]) => [url, body])).toEqual([
        ["/v1/semantic-packages/preview", { package: pkg, target }],
        ["/v1/semantic-packages/apply", { package: pkg, target, token: "preview-token" }],
      ]);
      for (const [, , config] of request.mock.calls) {
        expect(config?.timeout).toBeGreaterThan(15_000);
      }
    } finally {
      request.mockRestore();
    }
  });
});

describe("labels", () => {
  const t = (key: string) => `t:${key}`;

  it("orders categories as in the package and keeps unknown ones last", () => {
    const row = (key: string) => ({ key, created: 0, updated: 0, unchanged: 0, skipped: 0 });
    const ordered = orderCategories(
      ["future", "mcp_services", "tables", "metrics", "columns"].map(row),
    );
    expect(ordered.map((category) => category.key)).toEqual([
      "tables",
      "columns",
      "metrics",
      "mcp_services",
      "future",
    ]);
  });

  it("labels known categories through i18n and shows unknown keys as they are", () => {
    expect(categoryLabel("concept_relations", t)).toBe(
      "t:semanticPackage.categories.concept_relations",
    );
    expect(categoryLabel("future", t)).toBe("future");
  });

  it("prefers the backend reason and falls back to the code label", () => {
    const item = { category: "tables", key: "mes.tmp", reason_code: "TABLE_MISSING_IN_TARGET" };
    expect(skippedReason({ ...item, reason: " Table mes.tmp is missing " }, t)).toBe(
      "Table mes.tmp is missing",
    );
    expect(skippedReason({ ...item, reason: "" }, t)).toBe(
      "t:semanticPackage.reasons.TABLE_MISSING_IN_TARGET",
    );
    expect(skippedReason({ ...item, reason_code: "NEW_CODE", reason: null }, t)).toBe("NEW_CODE");
  });

  it("has a label for every category and reason code in both locales", () => {
    for (const messages of [zh, en]) {
      const keys = flatKeys(messages);
      for (const key of SEMANTIC_PACKAGE_CATEGORIES) {
        expect(keys).toContain(`semanticPackage.categories.${key}`);
      }
      for (const code of SEMANTIC_PACKAGE_REASON_CODES) {
        expect(keys).toContain(`semanticPackage.reasons.${code}`);
      }
    }
  });
});

describe("export and apply errors", () => {
  it("treats only the stale preview code as a stale preview", () => {
    expect(isStalePreview(new ApiError("http", 409, "stale", { code: "SM042" }))).toBe(true);
    expect(isStalePreview(new ApiError("http", 409, "taken", { code: "SM047" }))).toBe(false);
    expect(isStalePreview(new ApiError("http", 400, "bad", { code: "SM042" }))).toBe(false);
  });

  it("reads the attachment name from Content-Disposition", () => {
    expect(
      attachmentFilename(
        "attachment; filename=\"pkg.json\"; filename*=UTF-8''%E7%94%9F%E4%BA%A7.json",
      ),
    ).toBe("生产.json");
    expect(attachmentFilename('attachment; filename="pkg.json"')).toBe("pkg.json");
    expect(attachmentFilename("attachment; filename=pkg.json")).toBe("pkg.json");
    expect(attachmentFilename("attachment")).toBeUndefined();
    expect(attachmentFilename(undefined)).toBeUndefined();
  });

  it("downloads the package as a blob and keeps JSON error bodies readable", async () => {
    const request = vi.spyOn(http, "get").mockResolvedValueOnce({});
    try {
      await exportSemanticPackage("ds/1");
      const [url, config] = request.mock.calls[0]!;
      expect(url).toBe("/v1/data-sources/ds%2F1/semantic-package");
      const transform = config?.transformResponse as (
        body: string,
        headers: AxiosHeaders,
        status?: number,
      ) => unknown;
      const headers = new AxiosHeaders({
        "content-disposition": 'attachment; filename="copy.json"',
      });
      const file = transform('{"format":"xiaoai.semantic-package"}', headers, 200) as {
        blob: Blob;
        filename?: string;
      };
      expect(file.filename).toBe("copy.json");
      expect(await file.blob.text()).toBe('{"format":"xiaoai.semantic-package"}');
      expect(transform('{"code":"PM001","message":"No permission"}', headers, 403)).toEqual({
        code: "PM001",
        message: "No permission",
      });
    } finally {
      request.mockRestore();
    }
  });
});
