import { describe, expect, it, vi } from "vitest";
import { ApiError } from "~/api/error";
import type { UserImportPreview, UserImportResult, UserImportRowError } from "~/api/people";
import { createUserImportDialog } from "../useUserImport";

function file(name = "people.xlsx", size = 2048): File {
  return { name, size } as File;
}

function rowError(overrides: Partial<UserImportRowError> = {}): UserImportRowError {
  return {
    row_number: 2,
    column: "登录名",
    type: "NAME_EXISTS",
    message: "登录名已存在",
    ...overrides,
  };
}

function preview(overrides: Partial<UserImportPreview> = {}): UserImportPreview {
  return {
    total: 2,
    valid: 2,
    invalid: 0,
    initial_status: "ACTIVE",
    password_change_required: true,
    notice: "导入的账号首次登录须改密",
    rows: [
      {
        row_number: 2,
        name: "zhangsan",
        display_name: "张三",
        role: "USER",
        org: "",
        dept: "质量部",
        groups: [],
        errors: [],
      },
    ],
    ...overrides,
  };
}

function setup() {
  const options = {
    downloadTemplate: vi.fn(async () => new Blob(["template"])),
    preview: vi.fn(async () => preview()),
    importFile: vi.fn(async (): Promise<UserImportResult> => ({
      created: 2,
      initial_status: "ACTIVE",
      password_change_required: true,
      message: "已导入 2 个账号",
    })),
    download: vi.fn(),
    notifyError: vi.fn(),
    translate: (key: string) => key,
    onImported: vi.fn(),
  };
  return { state: createUserImportDialog(options), options };
}

describe("user import dialog", () => {
  it("downloads the template with the shared file name", async () => {
    const { state, options } = setup();

    await state.downloadTemplate();

    expect(options.downloadTemplate).toHaveBeenCalledTimes(1);
    expect(options.download).toHaveBeenCalledWith(expect.any(Blob), "user-import-template.xlsx");
    expect(state.templateDownloaded.value).toBe(true);
    expect(state.downloading.value).toBe(false);
  });

  it("previews a chosen file and enables import only when every row is valid", async () => {
    const chosen = file();
    const { state, options } = setup();
    options.preview.mockResolvedValueOnce(preview({ total: 2, valid: 2, invalid: 0 }));

    await state.selectFile(chosen);

    expect(options.preview).toHaveBeenCalledWith(chosen, expect.any(AbortSignal));
    expect(state.preview.value?.valid).toBe(2);
    expect(state.canImport.value).toBe(true);
    expect(state.step.value).toBe("confirm");

    options.importFile.mockResolvedValueOnce({
      created: 2,
      initial_status: "ACTIVE",
      password_change_required: true,
      message: "ok",
    });
    const result = await state.runImport();

    expect(options.importFile).toHaveBeenCalledWith(chosen, expect.any(AbortSignal));
    expect(result?.created).toBe(2);
    expect(options.onImported).toHaveBeenCalledWith(result);
    expect(state.file.value).toBeUndefined();
  });

  it("lists preview errors by row number and keeps confirm disabled", async () => {
    const chosen = file();
    const { state, options } = setup();
    options.preview.mockResolvedValueOnce(
      preview({
        total: 3,
        valid: 1,
        invalid: 2,
        rows: [
          {
            row_number: 4,
            name: "lisi",
            display_name: "李四",
            role: "USER",
            org: "",
            dept: "",
            groups: [],
            errors: [rowError({ row_number: 4, column: "密码", message: "密码至少 8 个字符" })],
          },
          {
            row_number: 2,
            name: "zhangsan",
            display_name: "张三",
            role: "USER",
            org: "",
            dept: "",
            groups: [],
            errors: [
              rowError({ row_number: 2, column: "姓名", message: "姓名不能为空" }),
              rowError({ row_number: 2, column: "登录名", message: "登录名已存在" }),
            ],
          },
        ],
      }),
    );

    await state.selectFile(chosen);

    expect(state.canImport.value).toBe(false);
    expect(state.step.value).toBe("preview");
    expect(state.previewErrors.value.map((error) => error.row_number)).toEqual([2, 2, 4]);
    await state.runImport();
    expect(options.importFile).not.toHaveBeenCalled();
  });

  it("rejects non-xlsx, empty and oversized files before previewing", async () => {
    const { state, options } = setup();

    await state.selectFile(file("people.csv"));
    expect(state.fileError.value).toBe("type");

    await state.selectFile(file("empty.xlsx", 0));
    expect(state.fileError.value).toBe("empty");

    await state.selectFile(file("huge.xlsx", 11 * 1024 * 1024));
    expect(state.fileError.value).toBe("too_large");
    expect(options.preview).not.toHaveBeenCalled();
    expect(state.canImport.value).toBe(false);
  });

  it("shows row errors from an AUTH013 import rejection and blocks another attempt", async () => {
    const chosen = file();
    const rejected = rowError({ row_number: 3, column: "登录名", message: "登录名已存在" });
    const error = new ApiError("http", 409, "导入文件有错误行：共 1 行，未创建任何账号", {
      code: "AUTH013",
      serverMessage: "导入文件有错误行：共 1 行，未创建任何账号",
      raw: {
        response: {
          data: {
            code: "AUTH013",
            message: "导入文件有错误行：共 1 行，未创建任何账号",
            errors: [rejected],
          },
        },
      },
    });
    const { state, options } = setup();
    options.importFile.mockRejectedValueOnce(error);

    await state.selectFile(chosen);
    expect(state.canImport.value).toBe(true);
    const result = await state.runImport();

    expect(result).toBeUndefined();
    expect(options.onImported).not.toHaveBeenCalled();
    expect(state.rejectedMessage.value).toBe("导入文件有错误行：共 1 行，未创建任何账号");
    expect(state.previewErrors.value).toEqual([rejected]);
    expect(state.canImport.value).toBe(false);
    expect(state.importing.value).toBe(false);
    expect(options.notifyError).not.toHaveBeenCalled();
  });

  it("reports a preview failure and keeps the file for another attempt", async () => {
    const chosen = file();
    const failure = new ApiError("http", 400, "请求参数错误：不是有效的 xlsx");
    const { state, options } = setup();
    options.preview.mockRejectedValueOnce(failure);

    await state.selectFile(chosen);

    expect(state.file.value).toBe(chosen);
    expect(state.preview.value).toBeUndefined();
    expect(state.canImport.value).toBe(false);
    expect(state.fileError.value).toBeNull();
    expect(options.notifyError).toHaveBeenCalledWith(failure, "people.import.previewFailed");
    expect(state.previewing.value).toBe(false);
  });

  it("ignores a late preview after the file was replaced or cleared", async () => {
    let release!: (value: UserImportPreview) => void;
    const first = file("first.xlsx");
    const second = file("second.xlsx");
    const { state, options } = setup();
    options.preview.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          release = resolve;
        }),
    );
    options.preview.mockResolvedValueOnce(preview({ total: 1, valid: 1, invalid: 0 }));

    const pending = state.selectFile(first);
    await Promise.resolve();
    await state.selectFile(second);
    release(preview({ total: 9, valid: 0, invalid: 9 }));
    await pending;

    expect(state.file.value).toBe(second);
    expect(state.preview.value?.total).toBe(1);
    expect(state.canImport.value).toBe(true);
  });
});
