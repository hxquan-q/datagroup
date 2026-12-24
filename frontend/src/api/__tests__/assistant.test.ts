import { afterEach, describe, expect, it, vi } from "vitest";
import { downloadDictionaryTemplate } from "../assistant";
import { ApiError } from "../error";
import { http } from "../http";

describe("dictionary template download", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("requests the subject's blank template as a blob", async () => {
    const blob = new Blob(["xlsx"]);
    const getSpy = vi.spyOn(http, "get").mockResolvedValueOnce(blob);

    await expect(downloadDictionaryTemplate("sub/1")).resolves.toBe(blob);

    expect(getSpy).toHaveBeenCalledWith(
      "/v1/subjects/sub%2F1/semantic-assistant/dictionary-template",
      expect.objectContaining({ responseType: "blob" }),
    );
  });

  it("surfaces the backend reason when the download is rejected", async () => {
    const data = new Blob([JSON.stringify({ code: "SM001", message: "Subject not found" })]);
    const raw = { response: { data } };
    vi.spyOn(http, "get").mockRejectedValueOnce(new ApiError("http", 404, "Not Found", { raw }));

    await expect(downloadDictionaryTemplate("s1")).rejects.toMatchObject({
      status: 404,
      code: "SM001",
      serverMessage: "Subject not found",
    });
  });

  it("keeps an expired session marked as handled so it is reported once", async () => {
    const data = new Blob([JSON.stringify({ code: "AUTH002", message: "Token expired" })]);
    const raw = { response: { data } };
    const expired = new ApiError("http", 401, "Unauthorized", { raw });
    expired.handled = true;
    vi.spyOn(http, "get").mockRejectedValueOnce(expired);

    await expect(downloadDictionaryTemplate("s1")).rejects.toBe(expired);
  });
});
