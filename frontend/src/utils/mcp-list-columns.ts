export function getMcpListColumns(width: number) {
  return {
    showToolCount: width >= 700,
    showMetadata: width >= 1100,
  };
}
