import { existsSync, symlinkSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const frontendModules = join(dirname(fileURLToPath(import.meta.url)), "..", "node_modules");
const docsModules = join(process.cwd(), "node_modules");
if (existsSync(frontendModules) && !existsSync(docsModules)) {
  symlinkSync(frontendModules, docsModules, "dir");
}
if (!existsSync(docsModules)) {
  console.error(
    "docs-link: frontend/node_modules not found; run `pnpm install` in frontend/ first.",
  );
  process.exit(1);
}
