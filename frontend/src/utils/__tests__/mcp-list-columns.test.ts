import { describe, expect, it } from "vitest";
import { getMcpListColumns } from "../mcp-list-columns";

describe("getMcpListColumns", () => {
  it.each([
    [358, false, false],
    [699, false, false],
    [700, true, false],
    [896, true, false],
    [1099, true, false],
    [1100, true, true],
  ])("uses the usable table width (%i px)", (width, showToolCount, showMetadata) => {
    expect(getMcpListColumns(width)).toEqual({ showToolCount, showMetadata });
  });
});
