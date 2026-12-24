/* eslint-disable vue/one-component-per-file, vue/require-default-prop */
import { QueryClient } from "@tanstack/vue-query";
import { createSSRApp, defineComponent, h } from "vue";
import { renderToString } from "vue/server-renderer";
import { createI18n } from "vue-i18n";
import { afterEach, describe, expect, it, vi } from "vitest";

const queryClientStub = vi.hoisted(() => ({
  invalidateQueries: vi.fn(() => Promise.resolve()),
}));

vi.mock("@tanstack/vue-query", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@tanstack/vue-query")>();
  return { ...actual, useQueryClient: () => queryClientStub };
});

import {
  mcpReleaseKeys,
  ontologyKeys,
  relationColumnKeys,
  subjectKeys,
  tableInfoKeys,
  workbenchKeys,
} from "~/api/query-keys";
import en from "~/locales/en";
import zh from "~/locales/zh";
import { semanticWorkbookEn, semanticWorkbookZh } from "~/locales/semantic-workbook";
import DictionaryPage, { invalidateWorkbookQueries, type DictionaryTab } from "../dictionary.vue";

const zhMessages = zh;
const enMessages = en;

const ElUploadStub = defineComponent({
  name: "ElUploadStub",
  inheritAttrs: false,
  props: {
    autoUpload: Boolean,
    showFileList: Boolean,
    accept: String,
    disabled: Boolean,
    onChange: Function,
  },
  setup(_props, { slots }) {
    return () => h("div", { "data-stub": "el-upload" }, slots.default?.());
  },
});

const ElButtonStub = defineComponent({
  name: "ElButtonStub",
  inheritAttrs: false,
  props: {
    icon: [Object, Function],
    link: Boolean,
    plain: Boolean,
    loading: Boolean,
    disabled: Boolean,
    nativeType: String,
    type: String,
  },
  setup(props, { attrs, slots }) {
    return () =>
      h(
        "button",
        {
          ...attrs,
          type: props.nativeType === "submit" ? "submit" : "button",
          disabled: props.disabled || props.loading,
        },
        slots.default?.(),
      );
  },
});

const ElInputStub = defineComponent({
  name: "ElInputStub",
  inheritAttrs: false,
  props: { modelValue: String, disabled: Boolean, type: String, rows: Number },
  setup(props, { attrs }) {
    return () =>
      h("textarea", {
        ...attrs,
        value: props.modelValue ?? "",
        disabled: props.disabled,
        rows: props.rows,
      });
  },
});

const ElSlotStub = defineComponent({
  name: "ElSlotStub",
  inheritAttrs: false,
  setup(_props, { attrs, slots }) {
    return () => h("div", attrs, slots.default?.());
  },
});

async function renderDictionary(
  options: { subjectId?: string; datasourceId?: string; tab?: DictionaryTab; locale?: string } = {},
) {
  const app = createSSRApp(
    defineComponent({
      setup() {
        return () =>
          h(DictionaryPage, {
            subjectId: options.subjectId ?? "subject-1",
            datasourceId: options.datasourceId,
            tab: options.tab,
          });
      },
    }),
  );
  app.component("ElUpload", ElUploadStub);
  app.component("ElButton", ElButtonStub);
  app.component("ElInput", ElInputStub);
  app.component("ElTable", ElSlotStub);
  app.component("ElTableColumn", ElSlotStub);
  app.use(
    createI18n({
      legacy: false,
      locale: options.locale ?? "zh",
      fallbackLocale: "zh",
      messages: { zh: zhMessages, en: enMessages },
    }),
  );
  return (await renderToString(app)).replaceAll(/<!--.*?-->| data-v-[0-9a-f]+(?:="")?/g, "");
}

function workSurfaceCount(html: string) {
  return (html.match(/class="work-surface(?:\s|")/g) ?? []).length;
}

describe("dictionary page tabs", () => {
  afterEach(() => {
    vi.clearAllMocks();
    vi.restoreAllMocks();
  });

  it("defaults to the business workbook segment with one WorkSurface and both tabs", async () => {
    const html = await renderDictionary({ subjectId: "subject-1", datasourceId: "ds-1" });

    expect(html).toContain('role="tablist"');
    expect(html).toContain('aria-label="字典导入方式"');
    expect(html).toMatch(/aria-selected="true"[^>]*>[\s\S]*?业务工作簿/);
    expect(html).toMatch(/aria-selected="false"[^>]*>[\s\S]*?AI 非标准字典/);
    expect(html.indexOf('role="tablist"')).toBeLessThan(html.indexOf("导出工作簿"));
    expect(html).toContain("业务工作簿");
    expect(html).toContain("导出工作簿");
    expect(html).toContain("选择工作簿文件");
    expect(html).toContain("尚未选择文件");
    expect(workSurfaceCount(html)).toBe(1);
    expect(html).toContain("work-surface--fill");
    expect(html.match(/<button[^>]*class="[^"]*bg-primary/g) ?? []).toHaveLength(1);
    expect(html).not.toContain("上传字段字典");
    expect(html).not.toContain("导入字段字典");
    expect(html).not.toContain("生成配置草稿");
  });

  it("keeps the original AI dictionary upload form on the second segment", async () => {
    const html = await renderDictionary({ tab: "ai-dictionary" });

    expect(html).toMatch(/aria-selected="true"[^>]*>[\s\S]*?AI 非标准字典/);
    expect(html).toMatch(/aria-selected="false"[^>]*>[\s\S]*?业务工作簿/);
    expect(html).toContain("导入字段字典");
    expect(html).toContain("上传字段字典 (.xlsx)");
    expect(html).toContain("下载空白模板");
    expect(html).toContain("首行须为表头");
    expect(html).toContain("业务口径（可选）");
    expect(html).toContain("生成配置草稿");
    expect(html).toContain('class="dictionary-form');
    expect(html).toContain('data-stub="el-upload"');
    expect(workSurfaceCount(html)).toBe(1);
    expect(html.match(/<button[^>]*class="[^"]*bg-primary/g) ?? []).toHaveLength(0);
    expect(html).not.toContain("导出工作簿");
    expect(html).not.toContain("选择工作簿文件");
  });

  it("renders the localized tabs and workbook segment in English", async () => {
    const html = await renderDictionary({ locale: "en" });

    expect(html).toContain('aria-label="Dictionary import method"');
    expect(html).toContain("Business workbook");
    expect(html).toContain("AI non-standard dictionary");
    expect(html).toContain("Export workbook");
    expect(html).not.toContain("上传字段字典");
  });
});

describe("workbook cache invalidation", () => {
  function seedClient(keys: Record<string, readonly unknown[]>) {
    const client = new QueryClient();
    for (const key of Object.values(keys)) client.setQueryData(key, { seeded: true });
    return client;
  }

  function invalidated(client: QueryClient, key: readonly unknown[]) {
    return client.getQueryState(key)?.isInvalidated === true;
  }

  it("invalidates subject, table/column, workbench and release-check caches for the datasource", async () => {
    const keys = {
      subject: subjectKeys.subject("s1"),
      subjectList: subjectKeys.lists(),
      subjectCheck: subjectKeys.check("s1"),
      tableList: tableInfoKeys.list("ds1"),
      tableColumns: tableInfoKeys.columns("ds1", "t1"),
      relationColumns: relationColumnKeys.subject("s1"),
      ontologyTables: ontologyKeys.tables("s1"),
      workbench: workbenchKeys.overview(),
      releaseCheck: mcpReleaseKeys.check("svc-1"),
      otherDatasourceColumns: tableInfoKeys.columns("ds2", "t1"),
    };
    const client = seedClient(keys);

    await invalidateWorkbookQueries(client, "s1", "ds1");

    for (const name of [
      "subject",
      "subjectList",
      "subjectCheck",
      "tableList",
      "tableColumns",
      "relationColumns",
      "ontologyTables",
      "workbench",
      "releaseCheck",
    ] as const) {
      expect(invalidated(client, keys[name]), `${name} should be invalidated`).toBe(true);
    }
    expect(invalidated(client, keys.otherDatasourceColumns)).toBe(false);
  });

  it("falls back to invalidating datasource table caches when the datasource id is unavailable", async () => {
    const keys = {
      tableColumns: tableInfoKeys.columns("ds1", "t1"),
      otherColumns: tableInfoKeys.columns("ds2", "t1"),
      workbench: workbenchKeys.overview(),
    };
    const client = seedClient(keys);

    await invalidateWorkbookQueries(client, "s1");

    expect(invalidated(client, keys.tableColumns)).toBe(true);
    expect(invalidated(client, keys.otherColumns)).toBe(true);
    expect(invalidated(client, keys.workbench)).toBe(true);
  });
});

describe("dictionary locale keys", () => {
  it("provides bilingual labels for the dictionary tabs", () => {
    expect(semanticWorkbookZh.semanticWorkbook.dictionary).toEqual({
      label: "字典导入方式",
      workbook: "业务工作簿",
      aiDictionary: "AI 非标准字典",
    });
    expect(semanticWorkbookEn.semanticWorkbook.dictionary).toEqual({
      label: "Dictionary import method",
      workbook: "Business workbook",
      aiDictionary: "AI non-standard dictionary",
    });
  });
});
