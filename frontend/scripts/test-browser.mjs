import { spawn } from "node:child_process";
import { once } from "node:events";
import { preview } from "vite";

const layout = [
  "src/components/common/__tests__/nativeFormRows.browser.mjs",
  "src/components/settings/__tests__/settings.browser.mjs",
  "src/components/subject/__tests__/qualityWorkbench.browser.mjs",
  "src/components/mcp-service/__tests__/mcpOverviewGuide.browser.mjs",
  "src/components/mcp-service/__tests__/mcpToolsCatalog.browser.mjs",
  "src/components/workbench/__tests__/workbench.browser.mjs",
  "src/components/layouts/consoleShell.browser.mjs",
  "src/components/common/__tests__/catalogViewport.browser.mjs",
  "src/components/common/__tests__/sectionNavigation.browser.mjs",
  "src/components/common/__tests__/sectionWorkspaceScroll.browser.mjs",
  "src/components/people/__tests__/people.browser.mjs",
  "src/components/datasource/__tests__/sourceCatalog.browser.mjs",
  "src/components/datasource/__tests__/datasourceWorkspaceLayout.browser.mjs",
  "src/components/subject/__tests__/subjectDirectory.browser.mjs",
  "src/components/subject/__tests__/subjectWorkspace.browser.mjs",
  "src/components/mcp-service/__tests__/mcpDirectory.browser.mjs",
  "src/components/mcp-service/__tests__/mcpPersonal.browser.mjs",
  "src/components/mcp-service/__tests__/mcpConfigurationLayout.browser.mjs",
];

const args = process.argv.slice(2);
const files = args[0] === "--layout" ? layout : args.length ? args : ["src/**/*.browser.mjs"];

// Serve only the production build. Never inherit the development server's API proxy.
const server = await preview({
  configFile: false,
  preview: { host: "127.0.0.1", port: 0, strictPort: true },
});
try {
  const origin = server.resolvedUrls.local[0];
  const child = spawn(process.execPath, ["--test", "--test-concurrency=2", ...files], {
    stdio: "inherit",
    env: { ...process.env, XIAOAI_TEST_ORIGIN: origin },
  });
  const [code] = await once(child, "exit");
  process.exitCode = code ?? 1;
} finally {
  await server.close();
}
