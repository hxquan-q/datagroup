import { describe, expect, it } from "vitest";
import { createI18n } from "vue-i18n";
import en from "~/locales/en";
import zh from "~/locales/zh";
import { serviceVersionText } from "../serviceVersion";

describe("service version text", () => {
  const { t } = createI18n({ legacy: false, locale: "zh", messages: { zh, en } }).global;

  it("marks the version of a disabled service instead of showing it as live", () => {
    expect(serviceVersionText(t, "PUBLISHED", 3)).toBe("v3");
    expect(serviceVersionText(t, "DISABLED", 3)).toBe("v3（已停用）");
    expect(serviceVersionText(t, "DISABLED", null)).toBe("已停用");
    expect(serviceVersionText(t, "DRAFT", undefined)).toBe("未发布");
  });

  it("reads the same way in English", () => {
    const english = createI18n({ legacy: false, locale: "en", messages: { zh, en } }).global;
    expect(serviceVersionText(english.t, "DISABLED", 3)).toBe("v3 (disabled)");
    expect(serviceVersionText(english.t, "DISABLED", undefined)).toBe(
      english.t("mcpService.status.disabled"),
    );
  });
});
