import { afterEach, expect, it, vi } from "vitest";
import { computed, effectScope, nextTick } from "vue";
import { useRelationGraph } from "../useRelationGraph";

vi.mock("../useRelationColumnMetadata", () => ({
  useRelationColumnMetadata: () => computed(() => new Map()),
}));
vi.mock("../relationGraphLayout", () => ({
  nodeWidth: 240,
  portId: (...parts: string[]) => parts.join("-"),
  useRelationGraphLayout: () => ({
    heightFor: () => 60,
    positionsFor: async () => new Map(),
  }),
}));

const scopes: ReturnType<typeof effectScope>[] = [];
afterEach(() => {
  for (const scope of scopes.splice(0)) scope.stop();
});

async function graphFixture() {
  const scope = effectScope();
  scopes.push(scope);
  const graph = scope.run(() =>
    useRelationGraph({
      subjectId: "subject",
      tables: ["orders", "customers", "stores", "archived-orders"].map((id) => ({
        id,
        name: id,
        schema: "sales",
        datasource_id: "source",
      })),
      relations: ["customers", "stores"].map((id) => ({
        id,
        name: id,
        subject_id: "subject",
        fact_table_id: "orders",
        fact_column: id + "_id",
        dimension_table_id: id,
        dimension_column: "id",
        cardinality: "MANY_TO_ONE",
      })),
      recommendations: [],
    }),
  )!;
  await nextTick();
  return graph;
}

it("unhides other search matches when the query still matches a previously pinned table", async () => {
  const graph = await graphFixture();
  graph.onNodeClick({ node: graph.flowNodes.value[0] });
  graph.toggleShowAll();
  expect(graph.flowNodes.value.find((node) => node.id === "archived-orders")?.hidden).toBe(true);

  graph.searchQuery.value = "orders";
  await nextTick();
  await nextTick();
  expect(graph.focusedTableId.value).toBe("");
  expect(graph.flowNodes.value.find((node) => node.id === "archived-orders")?.hidden).toBe(false);
});

it("dims links to other fields immediately even while the table is hovered", async () => {
  const graph = await graphFixture();
  graph.hoveredTableId.value = "orders";
  await nextTick();
  graph.focusColumn("orders", "customers_id");
  expect(graph.flowEdges.value.find((edge) => edge.target === "stores")?.class).toContain(
    "relation-edge-dimmed",
  );
  expect(graph.flowEdges.value.find((edge) => edge.target === "customers")?.class).toBe(
    "relation-edge",
  );
});
