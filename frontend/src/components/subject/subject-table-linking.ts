type BatchResult<T> = {
  linked: T[];
  alreadyLinked: T[];
} & ({ ok: true } | { ok: false; error: unknown });

export async function linkSubjectTables<T>(
  items: readonly T[],
  link: (item: T) => Promise<"linked" | "already-linked">,
): Promise<BatchResult<T>> {
  const linked: T[] = [];
  const alreadyLinked: T[] = [];
  for (const item of items) {
    try {
      const outcome = await link(item);
      (outcome === "linked" ? linked : alreadyLinked).push(item);
    } catch (error) {
      return { ok: false, linked, alreadyLinked, error };
    }
  }
  return { ok: true, linked, alreadyLinked };
}
