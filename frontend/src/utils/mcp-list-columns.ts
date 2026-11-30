export function getMcpListColumns(width: number) {
  return {
    inlineEndpoint: width < 620,
    showToolCount: width >= 700,
    showMetadata: width >= 1100,
  };
}
