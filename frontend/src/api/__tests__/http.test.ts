import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AxiosError } from "axios";
import type { AxiosResponse, InternalAxiosRequestConfig } from "axios";

vi.mock("vue-sonner", () => ({ toast: { error: vi.fn(), warning: vi.fn() } }));

import { i18n } from "~/plugins/i18n";
import en from "~/locales/en";
import zh from "~/locales/zh";
import { decideAssistantProposal } from "../assistantChat";
import { saveColumnMetadata } from "../column";
import { ApiError } from "../error";
import { acceptLanguageHeader, http, isAuthEntryUrl, isHandledError, notifyError } from "../http";
import { applySemanticWorkbook } from "../semantic-workbook";

const originalAdapter = http.defaults.adapter;

function adapterReturning(data: unknown) {
  return async (config: InternalAxiosRequestConfig): Promise<AxiosResponse> => ({
    data,
    status: 200,
    statusText: "OK",
    headers: {},
    config,
  });
}

function adapterFailing(status: number, code: string, message: string) {
  return async (config: InternalAxiosRequestConfig): Promise<AxiosResponse> => {
    throw new AxiosError(message, "ERR_BAD_REQUEST", config, undefined, {
      data: { code, message },
      status,
      statusText: status === 403 ? "Forbidden" : "Unauthorized",
      headers: {},
      config,
    });
  };
}

beforeEach(() => {
  vi.clearAllMocks();
  i18n.global.setLocaleMessage("en", en);
  i18n.global.setLocaleMessage("zh", zh);
  i18n.global.locale.value = "en";
  vi.stubGlobal("localStorage", {
    getItem: vi.fn(() => "token-123"),
    removeItem: vi.fn(),
  });
});

afterEach(() => {
  http.defaults.adapter = originalAdapter;
  vi.unstubAllGlobals();
});

describe("http helpers", () => {
  it("maps the console locale to a standard Accept-Language value", () => {
    expect(acceptLanguageHeader("zh")).toBe("zh-CN");
    expect(acceptLanguageHeader("en")).toBe("en");
  });

  it("detects auth endpoints", () => {
    expect(isAuthEntryUrl("/v1/auth/login")).toBe(true);
    expect(isAuthEntryUrl("/v1/auth/api-keys")).toBe(false);
    expect(isAuthEntryUrl("/v1/auth/me")).toBe(false);
    expect(isAuthEntryUrl("/v1/data-sources")).toBe(false);
    expect(isAuthEntryUrl(undefined)).toBe(false);
  });

  it("checks the handled flag on ApiError", () => {
    const error = new ApiError("http", 403, "No permission");
    expect(isHandledError(error)).toBe(false);
    error.handled = true;
    expect(isHandledError(error)).toBe(true);
    expect(isHandledError(null)).toBe(false);
  });
});

describe("http interceptors", () => {
  it("adds the bearer token, Accept-Language, and unwraps response data", async () => {
    let captured: any;
    const adapter = async (config: any) => {
      captured = config;
      return {
        data: { ok: true },
        status: 200,
        statusText: "OK",
        headers: {},
        config,
      };
    };

    i18n.global.locale.value = "zh";
    const result = await http.get("/ping", { adapter });

    expect(result).toEqual({ ok: true });
    expect(captured.headers.get("Authorization")).toBe("Bearer token-123");
    expect(captured.headers.get("Accept-Language")).toBe("zh-CN");
  });

  it("shows a localized recovery warning toast when a response carries index_sync_warning", async () => {
    const { toast } = await import("vue-sonner");
    const adapter = async (config: any) => ({
      data: { id: "tbl-1", index_sync_warning: "INDEX_SYNC_FAILED" },
      status: 200,
      statusText: "OK",
      headers: {},
      config,
    });

    const result = await http.put("/v1/data-sources/ds-1/tables/tbl-1", {}, { adapter });

    expect(result).toEqual({ id: "tbl-1", index_sync_warning: "INDEX_SYNC_FAILED" });
    expect(toast.warning).toHaveBeenCalledWith(
      en.common.indexSyncWarning,
      expect.objectContaining({ id: "index-sync-warning:INDEX_SYNC_FAILED", duration: 6000 }),
    );
  });

  it("returns the workbook apply response as-is without a global toast when the request opts out", async () => {
    const { toast } = await import("vue-sonner");
    const body = {
      created: 2,
      updated: 1,
      skipped: 3,
      index_sync_warning: "INDEX_SYNC_FAILED",
    };
    let captured: InternalAxiosRequestConfig | undefined;
    http.defaults.adapter = async (config: InternalAxiosRequestConfig) => {
      captured = config;
      return {
        data: body,
        status: 200,
        statusText: "OK",
        headers: {},
        config,
      };
    };
    const signal = new AbortController().signal;
    const file = new File(["xlsx"], "semantic.xlsx");

    const result = await applySemanticWorkbook("sub/1", file, "preview-alpha", signal);

    expect(result).toEqual(body);
    expect(result.index_sync_warning).toBe("INDEX_SYNC_FAILED");
    expect(toast.warning).not.toHaveBeenCalled();
    expect(captured?.method).toBe("post");
    expect(captured?.url).toBe("/v1/subjects/sub%2F1/semantic-workbook/apply");
    expect(captured?.timeout).toBe(120_000);
    expect(captured?.signal).toBe(signal);
    expect(captured?.suppressIndexSyncWarningToast).toBe(true);
    expect(captured?.headers.get("Authorization")).toBe("Bearer token-123");
    expect(captured?.headers.get("Accept-Language")).toBe("en");
    expect(captured?.data).toBeInstanceOf(FormData);
    expect((captured?.data.get("file") as File).name).toBe("semantic.xlsx");
    expect(captured?.data.get("preview_token")).toBe("preview-alpha");
  });

  it("returns a normal workbook apply response without any toast", async () => {
    const { toast } = await import("vue-sonner");
    http.defaults.adapter = adapterReturning({ created: 1, updated: 0, skipped: 0 });

    const result = await applySemanticWorkbook(
      "sub-1",
      new File(["xlsx"], "semantic.xlsx"),
      "preview-beta",
    );

    expect(result).toEqual({ created: 1, updated: 0, skipped: 0 });
    expect(toast.warning).not.toHaveBeenCalled();
  });

  it("keeps localized warning toasts for ordinary edits and proposal requests with known or unknown codes", async () => {
    const { toast } = await import("vue-sonner");
    for (const [locale, expected] of [
      ["en", en.common.indexSyncWarning],
      ["zh", zh.common.indexSyncWarning],
    ] as const) {
      i18n.global.locale.value = locale;
      for (const code of ["INDEX_SYNC_FAILED", "UNEXPECTED_SYNC_CODE_42"]) {
        http.defaults.adapter = adapterReturning({ id: "col-1", index_sync_warning: code });
        await saveColumnMetadata(1, "tbl-1", { id: "col-1", name: "status", description: "state" });
        expect(toast.warning).toHaveBeenLastCalledWith(
          expected,
          expect.objectContaining({
            id: `index-sync-warning:${code}`,
            duration: 6000,
          }),
        );
        const editMessage = vi.mocked(toast.warning).mock.calls.at(-1)?.[0];
        expect(editMessage).toBe(expected);
        expect(editMessage).not.toContain(code);

        http.defaults.adapter = adapterReturning({
          id: "proposal-1",
          index_sync_warning: code,
        });
        await decideAssistantProposal("proposal-1", "apply");
        expect(toast.warning).toHaveBeenLastCalledWith(
          expected,
          expect.objectContaining({
            id: `index-sync-warning:${code}`,
            duration: 6000,
          }),
        );
        const proposalMessage = vi.mocked(toast.warning).mock.calls.at(-1)?.[0];
        expect(proposalMessage).toBe(expected);
        expect(proposalMessage).not.toContain(code);
      }
    }
  });

  it("does not toast for ordinary requests without an index sync warning", async () => {
    const { toast } = await import("vue-sonner");
    http.defaults.adapter = adapterReturning({ id: "col-1" });

    await saveColumnMetadata(1, "tbl-1", { id: "col-1", name: "status" });
    http.defaults.adapter = adapterReturning({ id: "proposal-1", status: "APPLIED" });
    await decideAssistantProposal("proposal-1", "apply");

    expect(toast.warning).not.toHaveBeenCalled();
  });

  it("sends a 403 AUTH010 failure to the change-password page and marks it handled", async () => {
    const assign = vi.fn();
    vi.stubGlobal("window", { location: { assign } });
    const { toast } = await import("vue-sonner");
    http.defaults.adapter = adapterFailing(
      403,
      "AUTH010",
      "Change your password before continuing",
    );

    const failure = await http.get("/v1/system/config").catch((error) => error);

    expect(failure).toBeInstanceOf(ApiError);
    expect(failure.code).toBe("AUTH010");
    expect(failure.handled).toBe(true);
    expect(assign).toHaveBeenCalledTimes(1);
    expect(assign).toHaveBeenCalledWith("/change-password");
    notifyError(failure, "fallback");
    expect(toast.error).not.toHaveBeenCalled();
  });

  it("does not navigate or mark other 403 failures as handled", async () => {
    const assign = vi.fn();
    vi.stubGlobal("window", { location: { assign } });
    http.defaults.adapter = adapterFailing(403, "PM001", "No permission");

    const failure = await http.get("/v1/users").catch((error) => error);

    expect(failure).toBeInstanceOf(ApiError);
    expect(failure.code).toBe("PM001");
    expect(failure.handled).toBe(false);
    expect(isHandledError(failure)).toBe(false);
    expect(assign).not.toHaveBeenCalled();
  });

  it("keeps a 401 failure redirecting to the login page outside auth entries", async () => {
    const locations: string[] = [];
    const timeouts: Array<() => void> = [];
    vi.stubGlobal("window", {
      location: {
        pathname: "/",
        assign: (value: string) => locations.push(`assign:${value}`),
        get href() {
          return "";
        },
        set href(value: string) {
          locations.push(`href:${value}`);
        },
      },
      setTimeout: (callback: () => void) => {
        timeouts.push(callback);
        return timeouts.length;
      },
    });
    const { toast } = await import("vue-sonner");
    http.defaults.adapter = adapterFailing(401, "AUTH002", "Unauthorized");

    const failure = await http.get("/v1/subjects").catch((error) => error);

    expect(failure.handled).toBe(true);
    expect(localStorage.removeItem).toHaveBeenCalledWith("access_token");
    expect(toast.error).toHaveBeenCalledTimes(1);
    timeouts.forEach((callback) => callback());
    expect(locations).toEqual(["href:/login"]);
    notifyError(failure, "fallback");
    expect(toast.error).toHaveBeenCalledTimes(1);
  });
});
