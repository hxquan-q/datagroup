import assert from "node:assert/strict";

function step(id, from, to, key) {
  return {
    table_relation_id: id,
    relation_name: "via " + id,
    from_concept: from,
    to_concept: to,
    fact_schema: "dw",
    fact_table: from.toLowerCase(),
    fact_column: key,
    dimension_schema: "dw",
    dimension_table: to.toLowerCase(),
    dimension_column: "id",
    cardinality: "MANY_TO_ONE",
  };
}

const product = step("r1", "Sales", "Product", "product_id");
const sub = step("r2", "Product", "Subcategory", "sub_id");
const category = step("r3", "Subcategory", "Category", "category_id");
const alternative = step("r4", "Product", "Category", "other_id");

export const joinPlan = {
  join_paths: [{ dimension: "category", steps: [product, sub, category] }],
  join_rejections: [
    {
      dimension: "other",
      code: "AMBIGUOUS_PATH",
      message: "Multiple paths",
      candidates: [
        { dimension: "other", steps: [product, sub, category] },
        { dimension: "other", steps: [product, alternative] },
      ],
    },
    {
      dimension: "unsafe",
      code: "UNPROVEN_UNIQUENESS",
      message: "Missing key evidence",
      failed_step: 2,
      candidates: [{ dimension: "unsafe", steps: [product, sub] }],
    },
  ],
};

export async function assertJoinPlan(dialog) {
  const paths = dialog.locator("[data-join-path]");
  await paths.first().waitFor();
  assert.equal(await paths.count(), 4);
  const expected = [
    ...joinPlan.join_paths,
    ...joinPlan.join_rejections.flatMap((r) => r.candidates),
  ];
  for (const [index, path] of expected.entries()) {
    const block = paths.nth(index);
    const toggle = block.getByRole("button");
    const labels = ["Sales", ...path.steps.map((item) => item.to_concept)];
    assert.ok((await toggle.innerText()).includes(labels.join(" → ")));
    assert.equal(await toggle.getAttribute("aria-expanded"), "false");
    await toggle.press("Enter");
    const rows = block.locator("li");
    await rows.first().waitFor();
    assert.ok(await block.evaluate((el) => el.scrollWidth <= el.clientWidth + 1));
    assert.equal(await rows.count(), path.steps.length);
    for (const [i, item] of path.steps.entries()) {
      const text = await rows.nth(i).innerText();
      if (path.dimension === "unsafe") assert.equal(text.includes("Step 2"), i === 1);
      assert.ok(text.includes(item.relation_name));
      assert.ok(text.includes(item.table_relation_id));
      assert.ok(text.includes("dw." + item.fact_table + "." + item.fact_column));
      assert.ok(text.includes("dw." + item.dimension_table + ".id"));
      assert.ok(text.includes(item.cardinality));
    }
    await toggle.press("Space");
    assert.equal(await toggle.getAttribute("aria-expanded"), "false");
  }
}
