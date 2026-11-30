import { describe, expect, it } from "vitest";
import { getMcpListColumns } from "../mcp-list-columns";

describe("getMcpListColumns", () => {
  it.each([
    [358, true, false, false],
    [619, true, false, false],
    [620, false, false, false],
    [700, false, true, false],
    [896, false, true, false],
    [1099, false, true, false],
    [1100, false, true, true],
  ])(
    "uses the usable table width (%i px)",
    (width, inlineEndpoint, showToolCount, showMetadata) => {
      expect(getMcpListColumns(width)).toEqual({ inlineEndpoint, showToolCount, showMetadata });
    },
  );
});
