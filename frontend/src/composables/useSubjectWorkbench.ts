import { ref, watch, type Ref } from "vue";
import { getDataScope, getMcpServiceDiff, listMcpServices } from "~/api/mcp-service";
import type { McpServiceDiffVO, McpServiceVO } from "~/api/mcp-service";
import { listMetrics } from "~/api/metric";
import { getSubjectTables, getTermsBySubject } from "~/api/subject";
import { listTableRelations } from "~/api/table-relation";
import type { PageResponse } from "~/api/types";
import {
  listValidationCases,
  type ValidationCaseVO,
  type ValidationRunSummary,
} from "~/api/validation-case";

export interface WorkbenchNode {
  key: string;
  label: string;
  count?: number;
}

export function filterWorkbenchNodes(nodes: WorkbenchNode[], search: string) {
  const normalized = search.trim().toLocaleLowerCase();
  return nodes.filter((node) => node.label.toLocaleLowerCase().includes(normalized));
}

export function countDraftChanges(diff: McpServiceDiffVO) {
  if (!diff.has_changes) return 0;
  const components = new Set(diff.modified_components);
  const count = (
    key: string,
    changed: boolean | undefined,
    ...changes: (string[] | undefined)[]
  ) => {
    const listed = changes.reduce((total, values) => total + (values?.length ?? 0), 0);
    const changedComponent = components.delete(key);
    return listed || (changed || changedComponent ? 1 : 0);
  };
  const detailed =
    count("BASIC_INFO", diff.basic_info_changed) +
    count("DATA_SCOPE", diff.data_scope_changed) +
    count("TOOLS", diff.tools_changed, diff.added_tools, diff.modified_tools, diff.deleted_tools) +
    count(
      "METRICS",
      diff.metrics_changed,
      diff.added_metrics,
      diff.modified_metrics,
      diff.deleted_metrics,
    ) +
    count(
      "PROMPTS",
      diff.prompts_changed,
      diff.added_prompts,
      diff.modified_prompts,
      diff.deleted_prompts,
    );
  return Math.max(detailed + components.size, 1);
}

export function summarizeValidations(cases: Pick<ValidationCaseVO, "enabled" | "last_status">[]) {
  const enabled = cases.filter((item) => item.enabled !== false);
  const passed = enabled.filter((item) => item.last_status === "PASS").length;
  const checked = enabled.filter((item) =>
    ["PASS", "FAIL", "ERROR"].includes(item.last_status ?? ""),
  ).length;
  return {
    passed,
    checked,
    pending: enabled.length - checked,
    rate: checked ? Math.round((passed * 100) / checked) : null,
  };
}

export function summarizeValidationRun({ total, pass, fail, error }: ValidationRunSummary) {
  const checked = pass + fail + error;
  return {
    passed: pass,
    checked,
    pending: total - checked,
    rate: checked ? Math.round((pass * 100) / checked) : null,
  };
}

async function* pages<T>(fetchPage: (page: number) => Promise<PageResponse<T>>) {
  let page = 1;
  while (true) {
    const result = await fetchPage(page);
    yield result.data;
    if (page >= result.total_pages || !result.data.length) return;
    page += 1;
  }
}

async function loadPublishing(subjectId: string, signal: AbortSignal) {
  const candidates: McpServiceVO[] = [];
  let changes = 0;
  for await (const services of pages((page) =>
    listMcpServices(page, 20, undefined, undefined, signal),
  )) {
    const drafts = await Promise.all(
      services.map(async (service) => {
        const scope = await getDataScope(service.id, signal);
        if (
          !scope.items.some(
            (item) => item.scope_type === "SUBJECT" && item.reference_id === subjectId,
          )
        )
          return;
        const diff = await getMcpServiceDiff(service.id, signal);
        return { service, diff };
      }),
    );
    for (const draft of drafts) {
      if (!draft) continue;
      changes += countDraftChanges(draft.diff);
      if (draft.service.status === "DRAFT" || draft.diff.has_changes)
        candidates.push(draft.service);
    }
  }
  if (!candidates.length) return { changes, services: candidates };
  const editableIds = new Set<string>();
  for await (const services of pages((page) =>
    listMcpServices(page, 50, undefined, undefined, signal, true),
  )) {
    services.forEach((service) => editableIds.add(service.id));
    if (candidates.every((service) => editableIds.has(service.id))) break;
  }
  return { changes, services: candidates.filter((service) => editableIds.has(service.id)) };
}

type ObjectKey = "tables" | "terms" | "metrics" | "relations" | "validation";

export function useSubjectWorkbench(subjectId: Readonly<Ref<string>>) {
  const counts = ref<Partial<Record<ObjectKey, number>>>({});
  const validation = ref<ReturnType<typeof summarizeValidations>>();
  const publishing = ref<Awaited<ReturnType<typeof loadPublishing>>>();
  const loading = ref(true);
  const incomplete = ref(false);
  const revision = ref(0);

  watch(
    [subjectId, revision],
    async ([id], previous, onCleanup) => {
      const controller = new AbortController();
      const { signal } = controller;
      onCleanup(() => controller.abort());
      if (id !== previous?.[0]) {
        counts.value = {};
        validation.value = undefined;
        publishing.value = undefined;
      }
      loading.value = true;
      incomplete.value = false;

      async function loadCount(key: ObjectKey, result: Promise<{ total: number }>) {
        try {
          const { total } = await result;
          if (!signal.aborted) counts.value[key] = total;
        } catch (error) {
          if (!signal.aborted) delete counts.value[key];
          throw error;
        }
      }

      async function loadValidation() {
        const all: ValidationCaseVO[] = [];
        try {
          for await (const batch of pages((page) => listValidationCases(id, page, 100, signal)))
            all.push(...batch);
          if (!signal.aborted) {
            counts.value.validation = all.length;
            validation.value = summarizeValidations(all);
          }
        } catch (error) {
          if (!signal.aborted) {
            delete counts.value.validation;
            validation.value = undefined;
          }
          throw error;
        }
      }

      const results = await Promise.allSettled([
        loadCount("tables", getSubjectTables(id, 1, 1, undefined, signal)),
        loadCount("terms", getTermsBySubject(id, 1, 1, undefined, signal)),
        loadCount("metrics", listMetrics(id, 1, 1, undefined, signal)),
        loadCount("relations", listTableRelations(id, 1, 1, signal)),
        loadValidation(),
        loadPublishing(id, signal).then(
          (summary) => {
            if (!signal.aborted) publishing.value = summary;
          },
          (error: unknown) => {
            if (!signal.aborted) publishing.value = undefined;
            throw error;
          },
        ),
      ]);
      if (!signal.aborted) {
        incomplete.value = results.some((result) => result.status === "rejected");
        loading.value = false;
      }
    },
    { immediate: true },
  );

  return {
    counts,
    validation,
    publishing,
    loading,
    incomplete,
    applyValidationRun: (summary: ValidationRunSummary) => {
      validation.value = summarizeValidationRun(summary);
    },
    refresh: () => {
      revision.value += 1;
    },
  };
}
