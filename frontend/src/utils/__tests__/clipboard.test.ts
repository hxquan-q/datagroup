import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { copyToClipboard } from "../clipboard";

describe("copyToClipboard", () => {
  const originalNavigator = globalThis.navigator;
  const originalDocument = globalThis.document;

  beforeEach(() => {
    vi.restoreAllMocks();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    Object.defineProperty(globalThis, "navigator", {
      value: originalNavigator,
      configurable: true,
      writable: true,
    });
    Object.defineProperty(globalThis, "document", {
      value: originalDocument,
      configurable: true,
      writable: true,
    });
  });

  it("should return false when text is empty string", async () => {
    const result = await copyToClipboard("");
    expect(result).toBe(false);
  });

  it("should use navigator.clipboard.writeText when available and successful", async () => {
    const writeTextMock = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(globalThis, "navigator", {
      value: { clipboard: { writeText: writeTextMock } },
      configurable: true,
      writable: true,
    });

    const result = await copyToClipboard("test content");
    expect(result).toBe(true);
    expect(writeTextMock).toHaveBeenCalledWith("test content");
  });

  it("should fallback to document.execCommand when navigator.clipboard is undefined (HTTP environment)", async () => {
    // navigator without clipboard (typical in non-secure HTTP context)
    Object.defineProperty(globalThis, "navigator", {
      value: {},
      configurable: true,
      writable: true,
    });

    const execCommandMock = vi.fn().mockReturnValue(true);
    const appendChildMock = vi.fn();
    const mockTextarea = {
      value: "",
      setAttribute: vi.fn(),
      style: {},
      focus: vi.fn(),
      select: vi.fn(),
      setSelectionRange: vi.fn(),
      remove: vi.fn(),
    };

    Object.defineProperty(globalThis, "document", {
      value: {
        createElement: vi.fn().mockReturnValue(mockTextarea),
        body: {
          appendChild: appendChildMock,
        },
        execCommand: execCommandMock,
      },
      configurable: true,
      writable: true,
    });

    const result = await copyToClipboard("endpoint url");
    expect(result).toBe(true);
    expect(mockTextarea.value).toBe("endpoint url");
    expect(appendChildMock).toHaveBeenCalledWith(mockTextarea);
    expect(execCommandMock).toHaveBeenCalledWith("copy");
    expect(mockTextarea.remove).toHaveBeenCalledOnce();
  });

  it("should fallback to document.execCommand when navigator.clipboard.writeText throws", async () => {
    const writeTextMock = vi.fn().mockRejectedValue(new Error("Permission denied"));
    Object.defineProperty(globalThis, "navigator", {
      value: { clipboard: { writeText: writeTextMock } },
      configurable: true,
      writable: true,
    });

    const execCommandMock = vi.fn().mockReturnValue(true);
    const appendChildMock = vi.fn();
    const mockTextarea = {
      value: "",
      setAttribute: vi.fn(),
      style: {},
      focus: vi.fn(),
      select: vi.fn(),
      setSelectionRange: vi.fn(),
      remove: vi.fn(),
    };

    Object.defineProperty(globalThis, "document", {
      value: {
        createElement: vi.fn().mockReturnValue(mockTextarea),
        body: {
          appendChild: appendChildMock,
        },
        execCommand: execCommandMock,
      },
      configurable: true,
      writable: true,
    });

    const result = await copyToClipboard("api-key-secret");
    expect(result).toBe(true);
    expect(writeTextMock).toHaveBeenCalledWith("api-key-secret");
    expect(execCommandMock).toHaveBeenCalledWith("copy");
  });

  it("should return false when fallback document.execCommand fails", async () => {
    Object.defineProperty(globalThis, "navigator", {
      value: {},
      configurable: true,
      writable: true,
    });

    const execCommandMock = vi.fn().mockReturnValue(false);
    const mockTextarea = {
      value: "",
      setAttribute: vi.fn(),
      style: {},
      focus: vi.fn(),
      select: vi.fn(),
      setSelectionRange: vi.fn(),
      remove: vi.fn(),
    };

    Object.defineProperty(globalThis, "document", {
      value: {
        createElement: vi.fn().mockReturnValue(mockTextarea),
        body: {
          appendChild: vi.fn(),
        },
        execCommand: execCommandMock,
      },
      configurable: true,
      writable: true,
    });

    const result = await copyToClipboard("test");
    expect(result).toBe(false);
  });

  it("removes the temporary field and restores focus if fallback copying throws", async () => {
    class Focusable {
      isConnected = true;
      focus = vi.fn();
    }
    const previousFocus = new Focusable();
    vi.stubGlobal("HTMLElement", Focusable);
    vi.stubGlobal("navigator", {});
    const textarea = {
      value: "",
      setAttribute: vi.fn(),
      style: {},
      focus: vi.fn(),
      select: vi.fn(),
      setSelectionRange: vi.fn(),
      remove: vi.fn(),
    };
    vi.stubGlobal("document", {
      activeElement: previousFocus,
      createElement: vi.fn().mockReturnValue(textarea),
      body: { appendChild: vi.fn() },
      execCommand: vi.fn(() => {
        throw new Error("Clipboard not allowed");
      }),
    });
    expect(await copyToClipboard("test")).toBe(false);
    expect(textarea.remove).toHaveBeenCalledOnce();
    expect(previousFocus.focus).toHaveBeenCalledWith({ preventScroll: true });
  });
});
