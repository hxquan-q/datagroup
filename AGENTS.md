# AGENTS.md

This file guides agentic coding assistants working on the XIAOAI repository.

## Git workflow

Develop directly on `main`. Keep `main` as the only local branch and the only branch on `origin`.

## Project Overview

**XIAOAI** is an intelligent data Q&A platform that provides **unified data access capabilities** for large language models (LLMs).
- **Core Features**: Quickly connect to various data sources (databases, APIs, files) and automatically generate interfaces complying with the [Model Context Protocol (MCP)](https://modelcontextprotocol.io/) standard.
- **Use Cases**: Building NL2SQL applications, data analysis assistants, and rapid deployment of data query MCP services.

## General Principles

1. **Code should be simple and clean, never over-complicate things.**
2. **Write a detailed test suite as you add more features.** The test must be re-executed at every major change.
3. **Stage new files to git before running tests.** Uncommitted changes make it harder to verify what was added or modified.
4. **English in code, Chinese in docs.** Log messages, test `@DisplayName`, console output, and comments use English; Chinese is reserved for user-facing text (i18n) and PRD docs.
5. **No legacy compatibility during beta.** Unless explicitly required, do not support legacy APIs, fields, or metadata databases without Flyway history. Every metadata schema change requires a new versioned Flyway migration; Hibernate validates the schema and never updates it.
6. **Comments describe the code, not the change behind it.** A comment states what a class, method, or field *is* or guarantees, in the present tense, for a reader who never saw the diff. Change notes — what broke, what was rejected, which bug it fixed — belong in the commit message, the PR, or `e2e-tests/BUGS*.yaml`. Do not define code by absence ("intentionally unvalidated", "deliberately free of X") or by history ("used to be", "before the fix"), and never cite bug IDs in code: a negative or historical remark rots the moment someone legitimately changes the code, and it makes a global class look like it exists to fight one past decision. When a reason must outlive the change, promote it to a rule here or in `.agents/rules/` and let a test enforce it.
   - Good: `/** Every field is optional: omitted fields keep their stored value. */`
   - Bad: `/** Deliberately no @NotBlank here — it broke partial updates in BUG-20261023-008. */`

## 工程入口

从[架构总览](docs/architecture/overview_zh.md#变更范围与验收)确认模块职责和直接消费方，按[开发指南](docs/development_zh.md#质量检查与接口契约同步)复验。前端按 [DESIGN.md](DESIGN.md) 选择已有布局和交互。发布与部署分开，参考[发布与回滚](docs/releases/upgrade-rollback-runbook.md)。

本工作区在 Windows 上只读写源码和使用 Git。项目构建、运行、测试及浏览器截图在 183 的 `datagroup-devbox` 独立目录执行，见父工作区 `../DEV.md` 的「开发容器」和「推送部署」。验证使用隔离数据。更新 `main` 后不自动部署 8087。

## Commands

### Backend (Java/Spring Boot)
```bash
docker compose up -d --wait postgres      # From repo root, after configuring .env per README
mvn -DskipTests install                   # From repo root, before the first app run
mvn -f backend/pom.xml test                                  # Run all tests across modules (H2 metadata)
mvn -f backend/pom.xml -pl core -Dtest=ClassName#MethodName test # Run specific test in module
mvn -B -DskipTests package                # Build all modules without tests
mvn -f backend/pom.xml -pl app spring-boot:run               # Run app (port 8085), with SPRING_DATASOURCE_PASSWORD set per README
scripts/fetch-openapi.sh backend/app/target/openapi.json  # Sync reviewed SpringDoc output, skill and TS
scripts/set-version.sh --check            # Verify all version declarations without modifying them
scripts/set-version.sh <version>          # Bump version across all modules (backend POMs, frontend, SpringDoc, OpenAPI)
```

### Frontend (Vue 3 + TypeScript)
```bash
cd frontend
pnpm install --frozen-lockfile            # Install deps
pnpm api:types --check                    # Compare generated types with the API snapshot
pnpm build                                # Type check + Build
pnpm test:layout                          # Run console journeys against the build
pnpm test:browser                         # Full browser regression suite
pnpm dev                                  # Dev server
pnpm test                                 # Vitest
pnpm lint                                 # ESLint (lint:fix to autofix)
pnpm format                               # Prettier write (format:check in CI)
```

## Testing Requirements (CRITICAL)

- **Backend**: New features **MUST** be developed using **TDD**. Write a failing test first, then implement the minimal code to pass it.
- **Frontend**: Unit tests use Vitest.
- Always verify changes by running relevant tests before submission.

## Backend at a Glance

**Package structure (DDD):**
```
com.dati.<module>/
├── domain/{ model, service }          # Domain entities + business logic
├── repository/{ dao, po, mapper }     # Persistence + PO↔Model conversion
└── server/{ controller, pojo, assembler }  # REST + Model↔VO conversion
```

- **Mapper**: static methods, PO↔Model, handles encryption. **Assembler**: `@Component extends BaseAssembler`, Model↔VO, fills user info.
- **Naming**: `PascalCase` classes, `camelCase` methods, `lowercase` packages.
- **Injection**: Constructor injection only (`private final`).
- **Lombok**: POs use `@Getter/@Setter`, optional `@FieldNameConstants` (PO-only), `@Slf4j` as needed.
- **Response**: `IdResponse` for mutations, `PageResponse<T>` for paginated lists, raw `List<T>` for metadata queries.
- **Exception**: Use `DatiException` with `ErrorCode` enum (prefixes: `CM` common, `DS` datasource, `SM` semantic, `MS` mcp, `AUTH` auth, `PM` permission).
- **JSON**: Dev profile uses `SNAKE_CASE`.

→ Full details: [.agents/rules/backend.md](.agents/rules/backend.md)

## Frontend at a Glance

```
src/
├── pages/          # File-based routing (unplugin-vue-router)
├── components/     # Auto-imported, grouped by <feature> (ui/ and ai-elements/ are vendored)
├── api/            # http.ts (axios) + types.ts + <feature>.ts
├── composables/    # Reusable composition functions
├── stores/         # Pinia (setup syntax)
├── locales/        # i18n (zh.ts, en.ts)
└── styles/         # TailwindCSS 4 + Element Plus
```

- **SFC**: `<script setup lang="ts">`, components use `PascalCase`.
- **Types**: `snake_case` for API JSON, `camelCase` for local variables.
- **API**: All calls via `api/http.ts`, interceptor returns `resp.data` directly.
- **State**: Pinia with setup syntax (see `stores/system.ts`).
- **Styling**: TailwindCSS 4 + Element Plus, prefer atomic utility classes.
- **I18n**: `t('key')` for all user-facing text, keys nested by feature.

→ Full details: [.agents/rules/frontend.md](.agents/rules/frontend.md)

## Design System

The project follows an **enterprise data-console** style: white chrome and working surfaces on a cool slate-tinted canvas (`#f2f5fa`), deep slate headings (`--ink-heading`) and one brand blue (`#2563eb`) for primary actions, selection and links. Static surfaces separate by tone and 1px hairlines rather than shadows.

**Key rules (always apply):**

| Rule | Standard |
|------|----------|
| **Colors** | Use the light/dark semantic tokens in `frontend/src/styles/tokens.css`. Neutral surfaces (`--surface-*`), deep slate headings (`--ink-heading`), one brand blue (`--brand-primary` fill, `--brand-link` text links), and red/amber/green only for semantic states, vivid only as small dots. Prefer quiet status text or a dot over colored pills; badges stay read-only and counts stay neutral. `--ink-muted` is for non-essential text only and stays AA (≥4.5:1) on white. No raw hex in component styles or templates. |
| **Typography** | Page title `24px`, section title `17px`, body `14px`, supporting text `12px` (`--font-size-*`). Headings 600, emphasis 500, body 400. Inter Variable + Noto Sans SC Variable bundled locally via `@fontsource-variable` npm packages (never load from CDN). |
| **Spacing** | Tailwind 4px base unit: `gap-1`=`4px`, `gap-2`=`8px`, `gap-4`=`16px`. |
| **Page layout** | Fixed 52px header + fixed 216px sidebar (问数 first, 设置 at the bottom; never collapses, and the Q&A conversation history sits in the content area); only main content scrolls. List/detail pages use flat headings. Toolbar controls belong in `DataTableShell`'s toolbar slot; detail and settings pages list their sections as one row of sibling tabs in a `SectionNav` above the content (no groups, flyout or counts), in-panel switches use `SegmentedTabs`; complex child-object edits open as nested routes with a breadcrumb, not dialogs; avoid nested page frames. A route with `meta.admin` is for administrators only: the guard sends other users to `/`, and admin-only entries and their sidebar group captions are omitted for them (regular users see 问数, 工作台, 可问主题, MCP 服务 and 设置). Versions and draft-change counts appear only on 发布与版本, 问答记录 and the account menu; lists show status only. |
| **Buttons** | At most one filled primary action per visible viewport; use outlines, text, or icon buttons for supporting actions. Use compact links for table actions. |
| **Icons** | Lucide Vue, even-pixel sizes 12 / 14 / 16 / 20px (default 16px) and 1.75 stroke for new or restyled icons. No colored backplates on ordinary icons or non-status labels; no structural emoji. |
| **Loading** | Tables: `v-loading="loading"`. Cards and panels: `Skeleton` from `components/ui`. A busy `components/ui` Button is disabled and shows a spinning `LoaderCircle` before its label. |
| **Empty states** | Use `Empty` from `components/ui/empty` with contextual copy via i18n `t('xxx.emptyList')`. |
| **Components** | Controls and overlays come from `components/ui` (shadcn-vue on Reka UI); Element Plus stays for tables, date pickers, trees, pagination and cascaders. Toasts use `vue-sonner`, confirmations `confirm()` from `~/composables/confirm`, forms vee-validate with zod. |
| **Dark mode** | `useDark()` switches the shared palette on `html.dark`. Test both modes for contrast and focus visibility. |
| **Page blocks** | Build page content from `PageSection`, `InfoList`, `FormActionBar`, `StatusBadge`, `ListIdentityCell` and `CopyButton` instead of hand-styled headings, fact grids, button rows and tags. |
| **Accessibility** | Give icon-only buttons an accessible name. Destructive actions require confirmation. Do not introduce purely explanatory overlays. |
| **Responsive** | Desktop: 30/26px controls, 40px data rows (28px for the desktop schema tree and field grid), 44px clickable list rows and single-row filter toolbar where controls fit. Check 1366×768. Preserve mobile touch targets, wrapping toolbars, and stacked rows below 768px. |

- SAP-style controls use 8px corners. Object cards and work surfaces use 12px corners and a single flat outline with no drop shadow; shadows belong to overlays and floating layers only. Keep status dots circular. No cards inside cards, decorative gradients or `bg-gradient-*`. Use shadow tokens, never Tailwind `shadow-*` utilities or literal shadows.
- Tailwind 4 owns layout, spacing and typography; do not use `el-row`, `el-col` or `el-card` as the page skeleton. Reka UI owns new or rebuilt dialogs, drawers, popovers, dropdowns, tabs, tooltips and command palettes. Retain Element Plus for heavy data controls (tables, date pickers, tree, pagination, cascader); align its `--ep-*` theme with the shared tokens.
- CodeMirror, Vue Flow and ECharts must consume the shared palette and type system when themed, not introduce independent product skins.

**Existing page templates to reuse**
- List page (table) — MCP Services / Data Sources pattern
- List page (card grid) — Subjects pattern
- Detail page (section nav) — Subject / MCP Service detail pattern

→ Full design system details (colors, typography scale, spacing, component patterns, anti-patterns): [.agents/rules/design-system.md](.agents/rules/design-system.md)
