/** Compare only with labels displayed beside the description on this surface. */
export function hasDistinctDescription(
  description: string | null | undefined,
  ...labels: (string | null | undefined)[]
): description is string {
  const text = description?.trim();
  return !!text && !labels.some((label) => label?.trim() === text);
}
