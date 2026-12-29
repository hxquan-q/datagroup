# XIAOAI Design System

> 页面改版先按 [DESIGN.md](../../DESIGN.md) 确认任务流程、复用对象和状态归属。
>
> **Project**: XIAOAI — Intelligent Data Q&A Platform
> **Stack**: Vue 3 + TypeScript + TailwindCSS 4 + shadcn-vue / Reka UI + Element Plus
> **Visual direction**: refined enterprise data console — crisp white chrome and working surfaces (`#ffffff`) on a cool slate-tinted canvas (`#f2f5fa`) separated by 1px hairlines without card shadows, deep slate headings (`#0f172a`) and one brand blue (`#2563eb`) for primary actions, selection and links

XIAOAI is a professional data product, not a marketing site. Use a cool slate-tinted canvas, flat white working surfaces separated by hairlines, deep slate headings, clear typographic hierarchy, and one brand blue color. Light mode has no black blocks.

## 1. Design Principles

Group each action with the object it affects. Use a semantic heading for the object and an accessible name for the action so people and agents can identify both. Remove slogans, repeated instructions and decorative labels. Keep text that explains a constraint, a consequence or how to recover from an error.

1. **Clarity before decoration**: every visual treatment must improve scanning, orientation, or confidence.
2. **One solid primary action per viewport**: use outlined, text, or icon actions for supporting actions.
3. **Use real product state**: dashboards and Hero cards should show live counts, service names, endpoints, and statuses whenever available.
4. **Density is contextual**: overview surfaces are spacious; operational tables remain compact but breathable.
5. **Use the same palette in both themes**: use dark-specific low-chroma slate surfaces and accessible brand blue contrast rather than simple inversion.

Tailwind owns layout, spacing and type; do not build page skeletons with `el-row`, `el-col` or `el-card`, and show read-only facts with `InfoList` instead of `el-descriptions`. ESLint (`vue/no-restricted-html-elements`) rejects all four in `src/pages` and `src/components`. Build controls and overlays from `components/ui` (shadcn-vue on Reka UI): buttons, inputs, selects, checkboxes, radios, switches, tag and number inputs, forms, dialogs, confirmations, sheets (drawers), popovers, menus, tooltips, empty states and skeletons. Element Plus stays for heavy data controls (tables, date pickers, trees, pagination and cascaders). Detail and settings pages list their sections in a horizontal `SectionNav` tab strip above the content; in-panel switches use `SegmentedTabs` (§6.5). Use the existing page blocks first. ESLint also rejects Element Plus buttons, empty states, skeletons, dialogs, drawers, menus, tooltips, popovers, tab implementations and the legacy card grid. CodeMirror, Vue Flow and ECharts should consume shared visual tokens rather than independently introducing a product palette.

## 2. Application Shell

The product uses one consistent shell for authenticated pages:

```
┌────────────────────────────────────────────────────────────┐
│ Header — 52px desktop / 56px mobile                      │
├───────────┬────────────────────────────────────────────────┤
│ Sidebar   │ Main workspace — scoped scrolling, not the body │
│   216px   │                                                │
└───────────┴────────────────────────────────────────────────┘
```

Rules:

- `AppShell` supplies the production app frame using Element Plus Container/Main; its main landmark and `resetContent({ preserveAnchor })` keep routing out of the layout. Fill `#header`, `#navigation`, the default route body and optional `#auxiliary`; `contentPaused` makes only the body inactive. `BaseSide` fills the navigation slot with a fixed `el-aside` whose link list scrolls inside the installed Element Plus Scrollbar ([Container](https://element-plus.org/en-US/component/container.html), [Scrollbar](https://element-plus.org/en-US/component/scrollbar.html)). Route links and workspace spacing tokens stay local; the mobile dialog comes from the existing shadcn-vue/Reka Sheet.
- Keep the header and app navigation frames fixed, full height regardless of links. The desktop top bar stays 52px on every route and page titles render on the canvas (never teleported into `#workspace-title`), so the sidebar never changes height between workbench, catalogs, detail pages, Q&A and settings. A short desktop does not collapse groups or turn links into a flyout. Only a navigation list whose links exceed the available height scrolls; its header and footer stay fixed. Ordinary content scrolls in `.app-main`; a bounded workspace uses its own body instead.
- An open Platform Assistant has fixed controls and paged history. Its full conversation is an explicit content view: reading it suspends scrolling and keyboard interaction in the page underneath until the user returns to the workspace. Do not put two vertical reading panes side by side.
- Sidebar width is fixed at `216px` (`--console-sidebar-size`) at every desktop width from 1024px up; there is no collapse control and no rail state. The Q&A conversation history lives in the content area (`ConversationWorkspaceShell`), not in the sidebar. On phones the same navigation opens in a full-height sheet.
- Sidebar navigation uses Lucide icons. Every item keeps a `title` and an accessible label.
- Sidebar order: 问数, 工作台; 数据源, 业务主题, MCP 服务, 人员与权限; 设置 (我的账号, API 密钥, 管理员另有模型服务, 助手行为, 网络访问) sits at the bottom. Entries marked `admin` and their group captions are omitted for non-administrators: regular users see only 问数 (`/chat`), 工作台 (`/`), 可问主题 (`/subjects`) and MCP 服务 (`/mcp-services`) in one uncaptioned group, with 设置 (我的账号, API 密钥) at the bottom. Every sidebar entry is a clickable link. On `/subjects` regular users see the title 可问主题 and contact-admin empty copy instead of 主题管理 and authoring controls; subject detail shows a 可问主题 breadcrumb and a 开始问数 primary link.
- Use the shared focus and selection tokens for active navigation, not gradients.
- Do not place page content inside extra nested white frames. Pages should sit directly on the canvas.
- Compose dedicated table pages with `ListPageShell`, `DataTableShell` and the shared toolbar slot. Desktop filters and pagination sit against single dividers, not separate cards; keep mobile wrapping and touch sizing.

## 3. Color Tokens

Use `frontend/src/styles/tokens.css` as the source of truth for Tailwind, Reka UI and the actual Element Plus `--ep-*` namespace. Use semantic tokens for state, text, borders and surfaces. Do not use raw hex in components.

### 3.1 Brand tokens

| Token | Purpose |
|---|---|
| `--xiaoai-canvas` | Main application canvas |
| `--brand-primary` / `--brand-hover` / `--brand-soft` | Brand blue action, hover and subtle selection colors |
| `--surface-canvas` / `--surface-default` / `--surface-subtle` | Neutral page, panel and secondary surfaces |
| `--ink-primary` / `--ink-secondary` / `--ink-muted` | Text and metadata hierarchy |
| `--brand-link` | Text links and link-style actions |
| `--status-success-dot` / `warning-dot` / `danger-dot` | Small status dots only |
| `--focus-ring` | Keyboard focus outlines |
| `--shadow-card` / `--shadow-card-hover` / `--shadow-segment` / `--shadow-overlay` | Static surfaces (`none`), card hover (`none`), segmented active thumb, floating overlays |
| `--xiaoai-header-bg` / `--xiaoai-header-border` | Header surface and border |

Light-mode values:

| Role | Value |
|---|---|
| Navigation chrome / surface / canvas | `#ffffff` / `#ffffff` / `#f2f5fa` |
| Subtle surface | `#f4f6fa` |
| Text heading / primary / secondary / muted | `#0f172a` / `#1e293b` / `#475569` / `#5b6678` |
| Hairline / strong / selection stroke | `#e4e9f2` / `#d3dce9` / `#bfdbfe` |
| Brand blue fill / hover / link / soft | `#2563eb` / `#1d4ed8` / `#2563eb` / `#eff6ff` |
| Status text (success / warning / danger) | `#166534` / `#92400e` / `#b91c1c` |
| Status dots | `#16a34a` / `#d97706` / `#dc2626` |
| Static surface elevation (`--shadow-card` / `--shadow-card-hover`) | `none` / `none` (shadows are reserved for overlays via `--shadow-overlay`) |

### 3.2 Element Plus tokens

| Token | Purpose |
|---|---|
| `--ep-color-primary` | Primary action, links, active controls |
| `--ep-color-success` / `warning` / `danger` / `error` | Semantic states |
| `--ep-bg-color` | Cards, dialogs, tables, panels |
| `--ep-fill-color-light` / `lighter` | Subtle fills and hover surfaces |
| `--ep-fill-color-blank` | Table rows, pagination and input fills; mapped to `--surface-default` so dark mode never falls back to Element's own dark gray |
| `--ep-text-color-primary` / `regular` / `secondary` | Text hierarchy |
| `--ep-border-color` / `lighter` | Borders and separators |

Rules:

- Primary actions use `--ep-color-primary`; never introduce page-specific primary colors. One filled primary button per screen.
- Links, focus indicators and selected tabs use the theme-specific interaction blue (`--brand-link`).
- Use `--ink-muted` for non-essential text such as placeholders and timestamps. Required secondary text uses `--ink-secondary`.
- Vivid status colors appear only as small dots; status text uses the AA `--status-*` / `--ep-color-*` tokens.
- Destructive actions use `--ep-color-danger` and require confirmation.
- Status must not depend on color alone; pair color with a label or icon.
- No decorative gradients or colorful backplates on ordinary icons, stats or non-status labels. Red, amber and green indicate semantic states only.

## 4. Typography

Fonts are bundled locally through npm `@fontsource-variable` packages (`inter` and `noto-sans-sc`, imported in `src/main.ts`); never load fonts from a CDN. Variable weights (100–900) support true 500/600 emphasis, and CJK woff2 files are sliced by `unicode-range` so browsers only download slices in use:

```css
'Inter Variable', 'Noto Sans SC Variable', 'PingFang SC', 'Microsoft YaHei UI', 'Microsoft YaHei', system-ui, sans-serif
'Cascadia Code', 'Cascadia Mono', Consolas, 'Liberation Mono', Menlo, monospace
```

Scale (`--font-size-page` / `section` / `body` / `support`):

| Level | Size | Weight | Usage |
|---|---:|---:|---|
| Page title | 24px | 600 | Page headings (`letter-spacing: -0.025em`) |
| Section and panel title | 17px | 600 | Section, card and panel headings |
| Body | 14px | 400 | Form controls, navigation and table content |
| Supporting text | 12px | 400 | Captions, labels and endpoints |

Rules:

- Page titles and section titles use 600, body text 400, and short labels/field captions may use 500. All weights resolve natively through the bundled variable fonts on every OS.

- Use sentence hierarchy through weight and color, not excessive uppercase text. Uppercase is reserved for small eyebrows/labels.
- Technical endpoints, IDs, and SQL fragments use monospace.
- Long text truncates in tables and cards; never overflow the shell.
- In Tailwind classes use `text-body` for 14px body text and `text-xs` for 12px supporting text. Arbitrary sizes such as `text-[13px]` are rejected by ESLint (`vue/no-restricted-class`).
- When text truncates with `overflow: hidden`, give it a line-height above the font size (for example 20px for 13–14px text) so descenders such as `_` are not clipped.

## 5. Spacing, Radius, and Elevation

Spacing uses the Tailwind 4px scale. Typical values:

| Context | Spacing |
|---|---|
| Icon-to-text | 6–10px |
| Dense control groups | 8–12px |
| Form rows and actions | 12–16px |
| Card internal padding | 24–32px |
| Dashboard section gaps | 20–24px |
| Major Hero padding | 32–40px |

Shape and elevation:

- Use 8px for controls, 12px for object cards, work surfaces and dialogs, 6px for read-only status badges, and fully round ends for status dots. In Tailwind `rounded-sm` maps to `--radius-control`, `rounded-md` / `rounded-lg` to `--radius-panel` and `rounded-xl` to `--radius-card`; ESLint rejects `rounded-2xl` and larger, which fall outside the scale.
- Collection pages (home, service cards, subject and data source cards) use object cards: white, 12px radius and a single outline. Interactive cards highlight the border on hover without adding a shadow.
- Work pages (detail, editor, tree-and-table) use one work surface: 12px radius, 1px hairline, no shadow. Do not nest cards inside it. The workbench KPI band (`.workbench-facts`) is one continuous framed strip with 1px vertical dividers between metrics.
- Overlays use `--shadow-overlay`. Dialogs (Reka `DialogContent` / `DialogScrollContent` and shared `AlertDialogContent`) use 12px radius, `--surface-default` background and a 1px `--stroke-default` border; close buttons share the same ghost hover and visible focus ring. Dialog footers align actions right with 12px gaps and at most one filled primary button; dialog inputs stay on white background with 1px stroke and 8px radius. Do not use Tailwind `shadow-*` utilities or literal shadows.
- `components/ui` overlays take their z-index from Element Plus's counter when they open (`useOverlayZIndex` in `lib/overlay.ts`), so mixed Reka and Element Plus stacks layer in opening order. Do not give them `z-*` classes. Inside a Reka dialog, sheet or popover, Element Plus popper controls (date picker, cascader, tree select) need `:teleported="false"`: a teleported panel lands outside the Reka focus trap and, under a modal, cannot take clicks. Keep such controls out of scrolling containers there, which would clip the panel.
- Motion uses `--xiaoai-motion` and respects `prefers-reduced-motion`.
- Tables use flat rows with 1px dividers; ESLint rejects `stripe` on `el-table`.
- Put static sizes in Tailwind classes; ESLint rejects static `style` attributes. Bound `:style` stays for computed sizes and positions.
- Element Plus styles sit outside Tailwind's layers and win over plain utilities, so widths on Element Plus controls need the `!` suffix (`w-30!`).

## 6. Core Component Patterns

### 6.1 Header

- Brand lockup on the left: logo, product name and tagline. The product version shows only in the account menu.
- Breadcrumbs (`WorkspaceBreadcrumbs`) after the brand on detail pages; below 768px the detail header shows them instead.
- Actions on the right: platform assistant, theme, locale, help/docs, user menu.
- Use quiet ghost buttons for icon actions with `aria-label` and `title`.

### 6.2 Sidebar

- The sidebar is a white navigation rail in light mode and a dark slate rail in dark mode; the active item uses a `--brand-soft` rounded fill with `--brand-link` label and icon.
- 设置 sits at the bottom. Icons and labels stay legible in both themes.

### 6.3 Workbench (home)

The home page is a governance workbench that answers "what needs me now" from live APIs. It is not a landing page and shows no product pitch or capability cards.

1. Heading: `ListPageShell` with `DetailPageShell` on the canvas (breadcrumb in the fixed 52px top bar, `工作台` title on the canvas, last update time and an outline refresh button on the right). No primary button. Page titles never teleport into the top bar, so top bar and sidebar geometry stay constant across routes.
2. Four flat surfaces on a `2fr / 1fr` `WorkspaceColumns` (one column below 1024px): **Needs attention** (metadata sync failures, failing or stale validations, other publish blockers, unpublished services and draft changes; a tab switch in the card's actions filters to objects the user created), **Recent releases**, **Service runtime · today** and **Recent visits** (per user, in `localStorage`; list rows with type icon, name, type and relative time, not a table).
3. Attention items are grouped by kind in the order their kinds first appear after sorting. Each group header has a status dot and a localized label carrying the full count for that kind (`workbench.attention.groups.<kind>`); rows are separated by whitespace and hover tint rather than per-row rules, and carry a status dot, the object name (capped and ellipsized), a one-line detail, and a blue action with a chevron that opens the tab where the problem is fixed. Items sort by tone (danger, then warning, then neutral setup hints), then by kind in the `AttentionKind` declaration order, then by count descending with a missing count treated as zero.
4. Card tables use `.summary-table`: `12px` headers on a hairline, `44px` rows, numbers right-aligned in tabular figures. Clickable attention rows use `--list-row-height` (44px) on desktop; recent visit rows are 56px two-line links.

Only show what the API can back. Stats are per natural day, so the runtime card says "today", not "24h". Each card loads its list and per-object details in one query and shows its own loading and failure state; a failed check never reads as an empty "all clear". When a collection has more objects than the workbench reads, the attention card says which objects were checked.

### 6.4 Tables and list pages

- Directory pages render the flat `DetailPageShell` heading on the canvas: a breadcrumb in the top bar, then page title, one-line description and primary actions above the directory surface, never an elevated or gradient header card.
- Directory and embedded workspace tables fill the available desktop height below their heading; pagination sits in normal flow at the bottom of the table area. When rows exceed that height only the table body scrolls; short windows and phones keep natural height with the footer after the last row.
- Toolbar controls belong in `DataTableShell`'s `toolbar` slot so search/filter, table, and pagination read as one workbench surface.
- Page tables sit directly on the canvas with a hairline toolbar divider, table header/row separators, and footer divider; first and last cells align with the toolbar edges. Tables inside dialogs or pickers keep the flat neutral panel frame (1px border, `12px` radius). Do not box a table inside another card.
- Tables use quiet light-gray headers, horizontal row separators, compact action links, and no zebra striping.
- Desktop: `14px` table body; data rows `40px` (`--table-row-min`); desktop schema tree and field rows `28px`, field table header `32px` and field text `12px`; clickable list rows and single-row toolbars `44px` (`--list-row-height`); controls `30px / 26px`. Below 768px retain existing touch target sizes, stacked rows and wrapping tools.
- Tables load with `v-loading`; cards and panels with `Skeleton`. A view-level empty state — a tab body or a collection grid — uses `Empty` (`components/ui/empty`) with contextual copy and at most one action that fixes the state; a single line inside a panel keeps `.surface-empty`.

### 6.5 Detail pages

- Start with a flat breadcrumb/title/action header directly on the canvas. Do not wrap it in a card.
- MCP service, subject, people and settings routes mount `WorkspaceShell`: `#header` or `catalogTitle` reuses the existing heading, `#navigation` supplies authorized links, and the default slot gives the active section its one body. When the resource is unavailable, set `ready=false` and render `#state` without a navigation or phantom scrollbar.
- Sections are links in `SectionNav` rendered as one flat row of sibling tabs at the top of `.section-layout` on a strip with a minimum tab height of 44px (`--list-row-height`) above the body taking the full content lane; each section is its own route segment and the active one has `aria-current="page"` (underline and label in `--brand-link`). There are no groups, hover flyouts or count/preview badges. Overflowing links scroll horizontally inside the strip only. The strip fits every tab on one row at 1366px on the MCP service, subject, people and settings pages. Below 768px opening navigation displays the same flat links in a full-height sheet. The workspace header and navigation do not move with `[data-section-scroll]`. Keep this minimum height on short desktops. Allow the section body to scroll and reduce spacing around the header. Below 30rem secondary workspace facts may be hidden.
- `SegmentedTabs` is for in-panel switches: use the shared blue underline and Reka UI roving focus for arrow-key navigation.
- Complex edits of a child object (metric, validation case, prompt, custom tool) open as a nested route with a breadcrumb and back link, not in a dialog or a card.
- Content panels are independent quiet surfaces; avoid multiple nested frames and avoid colored gradient panel borders.
- MCP service detail sections (11): 概览, 连接客户端, 访问控制, 基本信息, 数据范围, 工具, 提示词, 验证调试, 发布与版本, 运行观测, 问答记录. `/mcp-services/:id` opens 概览. The service key panel and access policy form share 访问控制; 运行观测 switches inline between 运行概况 and 调用审计 with `SegmentedTabs` and remembers the choice in `?view=audit`. `/mcp-services/:id/key` and `/mcp-services/:id/audit` routes do not exist. Publishing, release check and rollback live only on 发布与版本, which also owns the page's single primary button; enable/disable (`Power`/`PowerOff`) live in 基本信息 under service availability. Tool tests use `Play`.
- Semantic subject workspace sections: non-administrators see 概览, 表, 指标, 术语, 概念; administrators also see 字典导入, 关系建模, 质量校验, 发布影响, 成员与权限, 主题设置. `/subjects/:id` opens 概览: asset counts, the validation summary and the services using the subject. Metrics use three columns (object list | definition | release check and services using the metric) with the selection in `?metric=`; edits open the nested metric route. 发布影响 lists each referencing service's status and links to its 发布与版本 tab; publishing itself stays on the service. The header's 运行校验 is the page's single primary button.
- Detail headers carry only the title, status, actions and the constraints a reader needs; they do not repeat the title as a description or show version numbers or draft-change counts. Versions and draft counts live only on 发布与版本 and 问答记录; lists show 已发布 / 未发布 / 已停用.
- Release-check lists (MCP 发布与版本, subject 发布影响, metric evidence) share the global `.check-list` / `.check-row` / `.check-lines` / `.check-fix` classes; placeholder and empty states use `.surface-placeholder` / `.surface-empty`.
- Page-level section navigation (settings, detail pages) is one `SectionNav`. Do not add a second section nav or a page-level tab rail inside a section. Settings sections: 我的账号, API 密钥; administrators also get 模型服务, 助手行为, 网络访问. The MCP service and subject detail headers show only the title, status and actions; their descriptions render as the first block of the overview section so every section has the same header height.

### Route layout ownership

| Route family | Page template | Content layout |
|---|---|---|
| Login | `AuthShell` | Authentication form |
| Workbench | `ListPageShell` with `DetailPageShell` heading | `WorkspaceColumns` and `WorkSurface` |
| Data sources, subjects, MCP directories | `ListPageShell` with `DetailPageShell` heading | `DataTableShell` with toolbar and pagination or a resource grid |
| Data dictionary | `ObjectWorkbenchShell` | Schema tree and field panel |
| Subject, MCP service, people and settings sections | Parent `WorkspaceShell` with `SectionNav` | Sections inherit the parent header and scroll region. Lists use `DataTableShell`, forms use `PageSection` and `FormActionBar`, overviews use `WorkspaceColumns` and `WorkSurface`. |
| Subject metrics and concepts | `MasterDetailWorkspace` inside the subject section | Independent list and detail bodies; narrow screens select a record and return to the list. |
| Metric, validation case, tool and prompt editors | `EditorPageShell` | Fields, optional aside, save and cancel actions |
| Data Q&A and MCP playground | `ConversationPane` | Toolbar, transcript and composer. Q&A adds `ConversationWorkspaceShell`: above 960px its 260px history column sits at the start of the content area, and from 1280px the artifact preview joins as a third column; the playground inherits its service section. |

Redirect routes use the destination's template.

For paginated directories inside a section, give `DataTableShell` a localized `viewport-label` and an applied `viewport-key`. Intermediate column wrappers use `section-catalog`. The table claims its section on desktop, keeps the toolbar and pagination visible, and returns scrolling to the section on phones and short windows. Store submitted filters and pagination in the URL so reload and browser Back restore the directory. For a primary form in a section, use `WorkSurface fill-available` so the surface fills the desktop lane and grows with long content. Full-row text fields follow the surface width, while bounded values such as a timeout may use shorter controls. Editable settings use the shared leave guard for route changes, browser refresh and explicit sign-out until a save or discard clears the draft.

### 组件与交互

| 场景 | 复用入口 | 必须保留的行为 |
| --- | --- | --- |
| 目录与详情 | `ListPageShell`、`DetailPageShell`、`WorkspaceShell` | 由父级提供标题和主操作。正文使用主区可用宽度，桌面沿用外壳的 24px 边距。禁止给整页加居中限宽、嵌套外壳或重复内边距。 |
| 路由与视图切换 | `SectionNav`、`SegmentedTabs`、`ViewModeToggle` | 可收藏的栏目用路由链接，返回时恢复当前项。面板内切换用方向键，已有 Reka `TabsRoot` 和 `TabsContent` 时用 `embedded` 保留关联。互斥设置值保留单选语义，取消切换时保留原值、草稿和焦点。 |
| 列表与卡片 | `DataTableShell`、`ListToolbar`、`ResourceCardGrid` | 搜索与筛选进 `#toolbar`，刷新和附加操作进 `#toolbarActions`。输入防抖，回车立即提交，清空和新筛选回第一页。远程查询按最后一次请求展示。表格和卡片共用筛选、分页、权限和行操作。短列表也要填满桌面内容区，不按行数收缩。 |
| 选项与检索 | `Select`、`SearchSelect` | 固定值与每页条数使用前者。后者复用 Reka Combobox，按[选择字段接入](../../DESIGN.md#给新的选择字段接线)处理分组、多选、远程结果、清除和键盘操作。 |
| 内容与操作 | `PageSection`、`InfoList`、`StatusBadge`、`ListIdentityCell`、`ListRowActions`、`CopyButton` | 名称定位对象，技术标识可复制，长值能查看全文。复制、菜单和行点击各只触发自己的动作。页面只有一个实心主操作，危险操作独立确认。 |
| 编辑与反馈 | `FormFieldRows`、`FormFieldRow`、`FormActionBar`、`useLeaveGuard` | 对齐标签和错误信息。校验失败定位字段，保存中防重入，失败保留草稿，保存成功或明确放弃后才清除。密钥只在必要时显示，关闭即清空。 |
| 浮层与确认 | `Dialog`、`Sheet`、`Popover`、`DropdownMenu`、`confirm()` | 短表单用弹窗，辅助详情用抽屉，关联摘要用浮层，行操作用菜单，复杂编辑走子路由。打开时焦点进入，Esc 只关闭最上层，退出还焦点。确认时复查当前对象，切换对象后不提交过期操作。 |
| 专用工作区 | 复用上表的数据字典、主从详情、对话和编辑器模板 | 保留树与字段的独立滚动、当前记录、会话历史和草稿。窄屏切换视图时有返回路径。加载、首次为空、筛选无匹配、读取失败分别呈现，失败提供重试。 |

### 6.6 Page building blocks

Compose page content from the shared blocks in `components/common` instead of hand-styled headings, fact grids, button rows and tags.

| Block | Use for | Rules |
|---|---|---|
| `PageSection` | Every titled region of a page, tab or settings panel | `17px` semibold title, optional `12px` description, actions on the right. Sibling sections in one block container are separated by a single divider; do not wrap a section in `console-card`, add icons to its title, or put a section inside another frame. |
| `WorkSurface` | Every content panel: its frame, heading and description | One `12px` hairline surface with no shadow, or `variant="card"` for the collection cards on the workbench. The heading is a `PageSection`; trailing links, badges and switches go in `#actions`. Without a `title` the panel only frames content that brings its own head. Do not hand-write `section.work-surface` or a `surface-header` title row. |
| `WorkspaceColumns` | Every multi-column workspace | Declares the column template once, so no page writes `grid-template-columns`. Ordinary overview cards start at the top. Side-by-side subject release-impact panels stretch to the same bottom edge. The one page that lays out its own columns is MCP release and version, whose balanced card board is described below. A child spans tracks with `data-span="full"`, `"rest"` or `"second"` (see below). |
| `ResourceCardGrid` | Card view of any collection (data sources, subjects, MCP services) | Three cards across, two below `64rem` and one below `40rem` of actual collection width. Short cards keep their natural height. `count` and `empty` render the shared empty state. Do not redeclare the grid or its breakpoints per feature. |
| `ResourceCard` | 数据源、业务主题和 MCP 目录卡片 | 传入 `name` 和 `to`。标题链接覆盖卡片，支持键盘和中键。图标放在 `#icon`，行操作放在独立的 `#actions`，统计或描述放在默认插槽。正文中的交互控件用相对定位保持可点击。 |
| `InfoList` | Read-only facts: IDs, codes, paths, addresses, ports | `stack` for a label/value column, `inline` for two to four short facts on one row. Technical values use `mono`; identifiers people paste elsewhere use `copyable`; long values such as lists or JSON use `wrap` instead of truncating. Never show read-only facts as disabled form fields. |
| `FormActionBar` | The action row under an editable form | Buttons first, then the unsaved-changes hint; `updated-at` sits at the far end. One bar per form, directly under its fields, never split across columns. |
| `StatusBadge` | Workflow and health states (`variant="status"`, default) and short read-only categories (`variant="tag"`) | Default `status` renders a 6px dot with label (success in ink with green dot, neutral in secondary grey, warning/danger in status text color). `variant="tag"` renders a neutral `--surface-subtle` chip without a dot for types, SQL operations or categories — never apply success/primary tones to non-state types. Do not stack multiple colored pills in one cell. |
| `ListIdentityCell` | The name column of a list table | Name on the first line, technical identifier (ID, code, schema via `#meta`) on a copyable second line. Add `copyable-label` when the name itself is what users paste elsewhere, such as physical table names. Give the column at least `240px`. |
| `CopyButton` | Any other copy affordance | Icon-only, with an accessible label naming what is copied. |

**Column templates.** `WorkspaceColumns` owns natural-height overview grids and its breakpoints. Pass `columns` as CSS tracks, `collapse` as one of the supported widths, and `stacked` when the collapsed layout keeps more than one track:

| `collapse` | Used by |
|---|---|
| `640` | Subject overview (`1fr / 1fr`); every layout is a single column below the same width |
| `900` | Subject release impact (`2fr / 1fr`) |
| `1024` | Workbench (`2fr / 1fr`), MCP service overview (`1fr / 1fr`), MCP release (`2fr / 1fr`) |

The component writes one static `@container` query per width, because a query condition cannot read a custom property. Below `640px` every workspace is one column and `data-span` falls back to normal flow.

**Balanced release board.** The MCP release and version page (`pages/mcp-services/[id]/version.vue`) lays out its own two equal-width columns instead of using `WorkspaceColumns`. Use this pattern only for a small, fixed set of cards (currently 发布检查、待发布变更、版本记录、线上接入) whose natural heights vary with data and whose two columns must end on the same bottom edge. The board is a CSS multi-column container (`column-count: 2`, 16px column gap) whose cards sit in `break-inside: avoid` cells with 16px bottom padding for the gap; it never sets a height or maximum height. The script measures each card's natural height after data settles, picks the split whose column heights are closest (the DOM order is the left column top to bottom, then the right column top to bottom, so keyboard and reading order match the visual order; never use CSS `order`), and gives the shorter column's last card at most 128px of extra bottom space when the best split is within that limit. Beyond 128px the cards keep their natural heights. While a request is in flight after the first arrangement, the current card order stays in place and only the bottom stretch is recomputed from the measured heights; a new split is chosen only for the first arrangement, when a request settles, or when the layout crosses the 900px breakpoint. The 待发布变更 list scrolls inside a viewport capped at 648px (and scrolls horizontally at narrow widths), and 版本记录 shows 10 versions per page, newest first, with previous/next controls, so long change and version lists keep the board balanced instead of growing their cards. Below a 900px content width the board is one column in the fixed order 发布检查、待发布变更、版本记录、线上接入. The other three cards stay hidden until the first settled arrangement is ready; the 发布检查 card stays visible because it carries loading progress and the deep-link focus target.

**Content height.** Collection cards follow their content. On desktop, subject settings fill the content lane, validation results fill the lane with pagination at the bottom, the concept view switch sits below its expanding canvas or detail area, and side-by-side impact panels stretch to the same bottom edge. Stacked panels retain natural height. Use the shared section workspace scroll region or `.app-main` on ordinary pages. Chat, the metric/subject/tool editors and the datasource tables workbench are app-style screens with their own viewport height; they keep their internal scrolling.

For a **bounded master/detail workbench** (subject metrics and concepts), use `MasterDetailWorkspace` instead of the natural-height grid. Its list and detail headers, filters, tabs, and action footers do not scroll. Only its two named body regions do; the shared `SectionWorkspace` delegates vertical ownership and does not become a third scrollbar. At narrow content widths show either the list or the selected detail, and retain the data flow, return route, and focus. Do not use this pattern for ordinary single-content pages.

### 6.7 Semantic chips and overflow

- Alias chips use `.semantic-alias-tag`: neutral gray fill, neutral border, non-monospace text.
- Linked-entity chips use `.semantic-entity-tag`: pale blue fill, blue text, monospace only for technical entity references.
- Table cells use `.semantic-chip-row` with fixed column proportions. Chips truncate instead of stretching columns or rows.
- Show a small representative set (normally three aliases or one linked entity), then collapse count overflow into a keyboard-accessible `+N` control. When there is no count overflow, keep a compact detail control so clipped text remains keyboard/touch accessible.
- Overflow/detail controls open a detail card that exposes every item and the supported edit/remove/add actions. Never hide information behind a bare count.
- Prefer the shared `AliasOverflowCell` for alias columns; use feature-specific detail cards only when the cell needs custom entity actions.

### 6.8 Tree-and-table workbench

Use this layout where users pick one object from a large hierarchy and work on its children, as in `/datasources/:id/tables`: a tree on the left, the selected object's rows on the right. Size it with the `--workbench-*` tokens.

- The tree is an object picker inside the page's single content surface, not a second sidebar (§6.5). It groups tables by schema, filters by name, comment and alias, virtualizes rows, and supports Arrow, Home, End, Enter and Space through `aria-activedescendant`. Below 768px it becomes a native select.
- The workbench is one surface: `12px` radius, 1px border, no shadow. Tree column `300px`, desktop field panel inset `16px`.
- Right panel title `17px` monospace; desktop field rows `28px`. The right panel's title, search field, table header and first column share one left edge. Search fields and header controls share the control radius. Section switches use the shared underline.
- Reuse `DatasourceTableTree` for a two-level picker loaded at once. Use `el-tree` for lazy loading, checkboxes or drag; `el-tree-v2` for thousands of nodes loaded at once.
- The section switch (structure, governance, value matching) is a segmented control inside the right panel, not a second tab rail.
- Columns the API cannot fill yet (nullable, semantic mapping, referenced by) stay hidden rather than showing placeholders.

## 7. Icons

- Use `@lucide/vue` for new or restyled product icons and import each icon under its real Lucide name; legacy aliases such as `*Filled` are not allowed. Use `Pencil` for edit actions and `Ellipsis` for overflow menus.
- Never use emoji as structural icons.
- Sizes follow an even-pixel grid: `12 / 14 / 16 / 20px` (default 16px for new or restyled inline icons). Lucide icons default to a `1.75` stroke width; override it only when a specific glyph needs it.
- Decorative icons that sit beside visible text or inside a labelled button carry `aria-hidden="true"`.
- Icon-only buttons require accessible names and visible focus states.

## 8. Dark Mode

- Test every page in light and dark mode.
- Dark mode uses a low-chroma slate canvas (`#0b1120`), `#131e33` working surfaces (`#0f172a` chrome, `#1a2942` subtle), a `#2563eb` primary fill (white label ≥ 4.5:1), `#1d4ed8` hover, `#60a5fa` link color, and `rgb(37 99 235 / 22%)` soft selection; text runs `#f1f5f9` / `#e2e8f0` / `#cbd5e1` / `#94a3b8` over `#243554` / `#3a517d` strokes, status text uses `#86efac` / `#fcd34d` / `#fca5a5`, and static card elevation is `none` (only overlays use `--shadow-overlay`).
- Avoid pure black cards and overly bright saturated backgrounds.
- Verify foreground contrast on primary actions and focus rings in both themes.

## 9. Accessibility

- Provide a skip link to the main content.
- All interactive elements must be reachable and operable by keyboard.
- Focus rings must remain visible in both themes.
- Icon-only buttons need `aria-label` or equivalent accessible text.
- Destructive actions require `confirm({ ..., tone: "danger" })` from `~/composables/confirm`. The dialog focuses Cancel first.
- Do not communicate status by color alone.

## 10. Anti-patterns

Avoid:

- Nested frames around every page.
- Dense toolbars crowded against tables.
- Large static/mock dashboard numbers when live data is available.
- Raw hex colors in component templates or scoped styles.
- Different primary colors or unrelated accent colors per page.
- Emoji, inconsistent icon families, or unclear repeated icons for different actions.
- Full-page spinners for small sections.
- Text below 12px.
- Relying on 500 alone to mark emphasis, or weights other than 400, 500 and 600.
