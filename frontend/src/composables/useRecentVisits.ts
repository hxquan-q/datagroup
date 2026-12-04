import { computed, ref, watch, type MaybeRefOrGetter, toValue } from "vue";
import { useAuthStore } from "~/stores/auth";

export type RecentVisitType = "subject" | "mcp-service" | "datasource";

export interface RecentVisit {
  type: RecentVisitType;
  id: string;
  name: string;
  visitedAt: number;
}

const LIMIT = 8;
const storageKey = (userId: string) => `xiaoai.recentVisits.${userId}`;
// Bumped on every write so open readers re-read localStorage.
const version = ref(0);

export function recentVisitPath(visit: Pick<RecentVisit, "type" | "id">) {
  const id = encodeURIComponent(visit.id);
  if (visit.type === "subject") return `/subjects/${id}`;
  if (visit.type === "mcp-service") return `/mcp-services/${id}`;
  return `/datasources/${id}/tables`;
}

function read(userId: string): RecentVisit[] {
  try {
    const parsed = JSON.parse(localStorage.getItem(storageKey(userId)) || "[]");
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    // A hand-edited or truncated entry should not break the workbench; start the list again.
    return [];
  }
}

/** The current user's recently opened subjects, services and data sources, newest first. */
export function useRecentVisits() {
  const auth = useAuthStore();
  return computed(() => {
    void version.value;
    return auth.user?.id ? read(auth.user.id) : [];
  });
}

/** Records a visit once the object's name and the signed-in user are known. */
export function useRecordVisit(
  type: RecentVisitType,
  id: MaybeRefOrGetter<string>,
  name: MaybeRefOrGetter<string | undefined | null>,
) {
  const auth = useAuthStore();
  watch(
    () => [auth.user?.id, toValue(id), toValue(name)] as const,
    ([userId, visitId, visitName]) => {
      if (!userId || !visitId || !visitName) return;
      const next = [
        { type, id: visitId, name: visitName, visitedAt: Date.now() },
        ...read(userId).filter((item) => item.type !== type || item.id !== visitId),
      ].slice(0, LIMIT);
      localStorage.setItem(storageKey(userId), JSON.stringify(next));
      version.value += 1;
    },
    { immediate: true },
  );
}
