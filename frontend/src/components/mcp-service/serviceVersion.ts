type Translate = (key: string, named?: Record<string, unknown>) => string;

/**
 * The released version of a service as every page shows it: `v{n}` while it serves, `v{n}` marked
 * disabled while it is disabled, and the status alone when no version was released.
 */
export function serviceVersionText(
  t: Translate,
  status: string | undefined,
  version: number | null | undefined,
): string {
  const released = typeof version === "number" && Number.isSafeInteger(version) && version > 0;
  if (status === "DISABLED") {
    return released
      ? t("mcpService.versionDisabled", { version })
      : t("mcpService.status.disabled");
  }
  return released ? `v${version}` : t("mcpService.notPublished");
}
