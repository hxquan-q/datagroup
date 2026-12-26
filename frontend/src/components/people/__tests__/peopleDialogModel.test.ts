import { describe, expect, it } from "vitest";
import { ref } from "vue";
import { createDialogModel } from "../dialogModel";

function setup(initialOpen = true) {
  const open = ref(initialOpen);
  const busy = ref(false);
  const updates: boolean[] = [];
  const model = createDialogModel({
    open: () => open.value,
    busy: () => busy.value,
    update: (value) => {
      updates.push(value);
      open.value = value;
    },
  });
  return { open, busy, updates, model };
}

describe("people dialog model", () => {
  it("blocks user dismissal while the action is busy", () => {
    const { model, busy } = setup();

    busy.value = true;
    model.visible.value = false;
    model.close();
    expect(model.visible.value).toBe(true);

    busy.value = false;
    model.visible.value = false;
    expect(model.visible.value).toBe(false);
  });

  it("lets the user cancel once the action is idle", () => {
    const { model, updates } = setup();

    model.close();

    expect(model.visible.value).toBe(false);
    expect(updates).toEqual([false]);
  });

  it("closes after a successful action even while busy is still set", () => {
    const { model, busy, updates } = setup();

    busy.value = true;
    model.closeAfterSuccess();

    expect(model.visible.value).toBe(false);
    expect(updates).toEqual([false]);
  });
});
