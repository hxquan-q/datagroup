import assert from "node:assert/strict";

// A managed run always uses its own preview. A single file may target an existing local server.
export function browserOrigin(standalone, defaultPort = 5173) {
  const origin = new URL(
    process.env.XIAOAI_TEST_ORIGIN || standalone || `http://127.0.0.1:${defaultPort}`,
  );
  assert.ok(
    ["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname),
    "Browser fixtures require a loopback preview",
  );
  return origin;
}
