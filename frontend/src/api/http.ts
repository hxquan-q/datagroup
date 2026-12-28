import axios, { type AxiosInstance } from "axios";
import { toast } from "vue-sonner";
import { i18n } from "~/plugins/i18n";
import {
  ApiError,
  isHandledError,
  normalizeError,
  notifyError,
  resolveErrorMessage,
} from "./error";

export { ApiError, isHandledError, normalizeError, notifyError };
export type { ApiErrorKind } from "./error";
import type { PageResponse } from "./types";

declare module "axios" {
  interface AxiosRequestConfig {
    /** Lets the caller render index_sync_warning instead of the global warning toast. */
    suppressIndexSyncWarningToast?: boolean;
  }
}

// 可从 import.meta.env 加载
const BASE_URL = import.meta.env.VITE_API_BASE_URL as string | undefined;

export const http: AxiosInstance = axios.create({
  baseURL: BASE_URL ?? "",
  timeout: 15000,
  withCredentials: true,
});

function getAccessToken(): string | null {
  return localStorage.getItem("access_token");
}

/** Reports the language of the console UI to the backend for error messages. */
export function acceptLanguageHeader(locale = i18n.global.locale.value): string {
  return locale === "zh" ? "zh-CN" : "en";
}

/** Login requests handle their own 401 errors; every other request redirects. */
export function isAuthEntryUrl(url: string | undefined): boolean {
  return Boolean(url && /\/auth\/login(?:$|[?])/.test(url));
}

http.interceptors.request.use((config) => {
  const token = getAccessToken();
  if (token && config.headers) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  if (config.headers) {
    config.headers["Accept-Language"] = acceptLanguageHeader();
  }
  return config;
});

let redirectingToLogin = false;

function handleUnauthorized(apiError: ApiError): void {
  localStorage.removeItem("access_token");
  if (typeof window === "undefined" || window.location.pathname === "/login") {
    return;
  }
  if (!redirectingToLogin) {
    redirectingToLogin = true;
    const message = resolveErrorMessage(apiError, i18n.global.t("error.http401"));
    toast.error(message, { id: message, duration: 4500 });
    window.setTimeout(() => {
      window.location.href = "/login";
    }, 1200);
    window.setTimeout(() => {
      redirectingToLogin = false;
    }, 5000);
  }
}

http.interceptors.response.use(
  (resp) => {
    const data = resp.data;
    if (
      !resp.config?.suppressIndexSyncWarningToast &&
      data &&
      typeof data === "object" &&
      "index_sync_warning" in data &&
      typeof (data as { index_sync_warning?: unknown }).index_sync_warning === "string" &&
      (data as { index_sync_warning: string }).index_sync_warning.trim()
    ) {
      const code = (data as { index_sync_warning: string }).index_sync_warning.trim();
      const message = i18n.global.t("common.indexSyncWarning");
      toast.warning(message, { id: `index-sync-warning:${code}`, duration: 6000 });
    }
    return data;
  },
  (error) => {
    const apiError = normalizeError(error);

    if (apiError.kind === "canceled") {
      return Promise.reject(apiError);
    }

    if (apiError.status === 403 && apiError.code === "AUTH010") {
      // The stored session belongs to an account that must change its password first (for
      // example, another tab signed in with such an account). Reload so the route guard
      // re-reads the account and shows the change-password page; suppress the caller's toast.
      apiError.handled = true;
      if (typeof window !== "undefined") {
        window.location.assign("/change-password");
      }
      return Promise.reject(apiError);
    }

    if (apiError.status === 401) {
      const url = error?.config?.url as string | undefined;
      if (!isAuthEntryUrl(url)) {
        apiError.handled = true;
        handleUnauthorized(apiError);
      }
      return Promise.reject(apiError);
    }

    // Other 403 and API failures are shown by the caller through notifyError() so the
    // precise backend code/message is preserved.
    return Promise.reject(apiError);
  },
);

// 统一导出带类型的方法
export async function get<T, P extends object = object>(
  url: string,
  params?: P,
  signal?: AbortSignal,
): Promise<T> {
  return http.get<unknown, T, unknown, P>(url, { params, signal }) as Promise<T>;
}

/** Reads the JSON error body that a blob request receives as a Blob; already reported failures pass through. */
async function readableBlobFailure(error: unknown): Promise<unknown> {
  const failure = normalizeError(error);
  if (failure.handled) return failure;
  const raw = failure.raw as { response?: { data?: unknown } } | undefined;
  const data = raw?.response?.data;
  if (failure.kind !== "http" || typeof Blob === "undefined" || !(data instanceof Blob)) {
    return failure;
  }
  try {
    const parsed = JSON.parse(await data.text()) as { code?: unknown; message?: unknown } | null;
    if (!parsed || typeof parsed !== "object") return failure;
    const message = typeof parsed.message === "string" ? parsed.message.trim() : "";
    if (!message) return failure;
    return new ApiError("http", failure.status, message, {
      code: typeof parsed.code === "string" ? parsed.code : failure.code,
      serverMessage: message,
      raw: failure.raw,
    });
  } catch {
    // A non-JSON error body keeps the normalized status message.
    return failure;
  }
}

/** Downloads a file; a failure carries the backend message like any other request. */
export async function getBlob(
  url: string,
  signal?: AbortSignal,
  timeoutMs?: number,
): Promise<Blob> {
  try {
    return await http.get<unknown, Blob>(url, {
      signal,
      responseType: "blob",
      timeout: timeoutMs,
    });
  } catch (error) {
    throw await readableBlobFailure(error);
  }
}

export async function post<T, B = unknown>(
  url: string,
  body?: B,
  signal?: AbortSignal,
  timeoutMs?: number,
): Promise<T> {
  return http.post<unknown, T, B>(url, body, { signal, timeout: timeoutMs }) as Promise<T>;
}

export async function put<T, B = unknown>(url: string, body?: B, signal?: AbortSignal): Promise<T> {
  return http.put<unknown, T, B>(url, body, { signal }) as Promise<T>;
}

export async function patch<T, B = unknown>(
  url: string,
  body?: B,
  signal?: AbortSignal,
): Promise<T> {
  return http.patch<unknown, T, B>(url, body, { signal }) as Promise<T>;
}

export async function del<T, P extends object = object>(
  url: string,
  params?: P,
  signal?: AbortSignal,
): Promise<T> {
  return http.delete<unknown, T, unknown, P>(url, { params, signal }) as Promise<T>;
}

/** Load every page of a paged list endpoint: the first page, then the rest in parallel. */
export async function allPages<T>(fetchPage: (page: number) => Promise<PageResponse<T>>) {
  const first = await fetchPage(1);
  const rest = await Promise.all(
    Array.from({ length: Math.max(first.total_pages - 1, 0) }, (_, index) => fetchPage(index + 2)),
  );
  return [first, ...rest].flatMap((response) => response.data);
}
