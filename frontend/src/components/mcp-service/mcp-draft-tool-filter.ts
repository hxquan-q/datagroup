import { computed } from "vue";
import type { McpToolVO } from "~/api/mcp-tool";
import { useQueryState } from "~/composables/useWorkspaceRoute";

export type DraftToolActivation = "all" | "enabled" | "disabled";

export function readDraftToolActivation(value: unknown): DraftToolActivation {
  return value === "enabled" || value === "disabled" ? value : "all";
}

function foldText(value: string) {
  return value.normalize("NFKC").toLowerCase();
}

export function filterDraftTools(
  tools: readonly McpToolVO[],
  query: string,
  activation: DraftToolActivation,
  displayName: (tool: McpToolVO) => string = (tool) => tool.title || tool.name,
): McpToolVO[] {
  const term = foldText(query.trim());
  return tools.filter((tool) => {
    if (activation !== "all" && tool.enabled !== (activation === "enabled")) return false;
    return (
      !term ||
      [displayName(tool), tool.name, tool.description].some(
        (value) => typeof value === "string" && foldText(value).includes(term),
      )
    );
  });
}

/** Only the draft catalogue is filtered; this does not describe published invocations. */
export function useDraftToolFilters(
  getTools: () => readonly McpToolVO[],
  displayName?: (tool: McpToolVO) => string,
) {
  const { q: search, state } = useQueryState("tool", { q: "", state: "" });
  const activation = computed<DraftToolActivation>({
    get: () => readDraftToolActivation(state.value),
    set: (value) => {
      state.value = value === "all" ? "" : value;
    },
  });
  const isFiltered = computed(() => Boolean(search.value) || activation.value !== "all");
  const filteredTools = computed(() =>
    filterDraftTools(getTools(), search.value, activation.value, displayName),
  );
  return { search, activation, isFiltered, filteredTools };
}
