import { afterEach, expect, it, vi } from "vitest";
import { computed, effectScope, nextTick } from "vue";
import { useRelationGraph } from "../useRelationGraph";

vi.mock("../useRelationColumnMetadata", () => ({
  useRelationColumnMetadata: () => computed(() => new Map()),
}));
vi.mock("vue-i18n", () => ({ useI18n: () => ({ t: (key: string) => key }) }));
vi.mock("../relationGraphLayout", () => ({
  nodeWidth: 240,
  portId: (...parts: string[]) => parts.join("-"),
  useRelationGraphLayout: () => ({
    heightFor: () => 60,
    layoutFor: () => ({ positions: new Map(), routes: new Map(), labelAt: new Map() }),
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

it("draws collapsed table edges until an edge click focuses and expands its fact table", async () => {
  const graph = await graphFixture();
  expect(graph.flowNodes.value.some((node) => node.data.expanded)).toBe(false);
  expect(graph.flowEdges.value.map((edge) => edge.id)).toEqual([
    "table|orders|customers",
    "table|orders|stores",
  ]);

  graph.onEdgeClick({ edge: graph.flowEdges.value[0] });
  expect(graph.focusedTableId.value).toBe("orders");
  expect(graph.selectedEdge.value?.dimensionTableId).toBe("customers");
  await new Promise((resolve) => setTimeout(resolve));
  expect(graph.flowNodes.value.filter((node) => node.data.expanded).map((node) => node.id)).toEqual(
    ["orders", "customers", "stores"],
  );
  expect(graph.flowEdges.value.map((edge) => edge.id)).toEqual([
    "orders|customers_id|customers|id",
    "orders|stores_id|stores|id",
  ]);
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

it("retains VueFlow model positions when highlighting replaces the nodes", async () => {
  const graph = await graphFixture();
  const moved = { x: 280, y: 120 };
  const model = graph.flowNodes.value.map((node) =>
    node.id === "orders" ? { ...node, position: moved } : node,
  );
  graph.flowNodes.value = model;
  expect(graph.flowNodes.value).toBe(model);

  graph.hoveredTableId.value = "orders";
  await nextTick();

  const orders = graph.flowNodes.value.find((node) => node.id === "orders");
  expect(orders?.position).toBe(moved);
  expect(orders?.class).toBe("relation-node relation-node-focused");
});

it("names same-named tables by schema and lets the search match the schema", async () => {
  const scope = effectScope();
  scopes.push(scope);
  const graph = scope.run(() =>
    useRelationGraph({
      subjectId: "subject",
      tables: [
        { id: "live", name: "orders", schema: "sales", datasource_id: "source" },
        { id: "staged", name: "orders", schema: "staging", datasource_id: "source" },
        { id: "customers", name: "customers", schema: "sales", datasource_id: "source" },
      ],
      relations: ["live", "staged"].map((id) => ({
        id,
        name: id,
        subject_id: "subject",
        fact_table_id: id,
        fact_table_name: "orders",
        fact_column: "customer_id",
        dimension_table_id: "customers",
        dimension_column: "id",
        cardinality: "MANY_TO_ONE",
      })),
      recommendations: [],
    }),
  )!;
  await nextTick();

  graph.searchQuery.value = "staging.";
  await nextTick();
  expect(graph.visibleTables.value.map((table) => table.id)).toEqual(["staged", "customers"]);
  graph.onEdgeClick({ edge: graph.flowEdges.value[0] });
  expect(graph.selectedEdge.value?.factTableName).toBe("staging.orders");
  expect(graph.selectedEdge.value?.dimensionTableName).toBe("sales.customers");
  expect(graph.tableName("live")).toBe("sales.orders");
});
