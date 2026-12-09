# 前端布局工程化迁移清单

基线：`main@fc2f9bad`（截至 [#266](https://github.com/hxquan-q/datagroup/pull/266)）。清单覆盖 `frontend/src/pages` 的 39 个路由文件、38 条不同的 URL 模式（含布局父路由与兼容重定向）。表中「已合」表示列出的能力已经进入主线，不代表该路由的全部子功能或全站均已迁移。后续在改动对应页面的 PR 内更新状态和验证入口。

## 模板职责

| 模板          | 用途                       | 结构与成熟组件                                                                                                                                                                                                                        |
| ------------- | -------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| App / Landing | 应用顶栏、全局导航、首页   | App 管权限入口和移动导航状态；给 AppShell 提供顶栏、主导航、路由正文与助手插槽。全高修订用现有 Element Plus Container / Aside / Main / Scrollbar，移动全高导航用 Dialog / Sheet。首页沿用共享工作区与资源入口，不为首页单独发明壳层。 |
| List          | 目录、浏览和选择           | ListPageShell + DataTableShell 管标题、工具栏、内容、分页。Element Plus Table / Pagination 承担桌面表和分页，手机保留标签明确的原生列表。定位在列表容器底的是分页，不是业务子页签。                                                   |
| Workspace     | 详情和带固定分区导航的设置 | WorkspaceShell 组合 DetailPageShell 或标准目录标题与 SectionWorkspace；权限、读取和重试留在业务页，WorkSurface / PageSection 只负责分区。单正文只允许一个阅读区；没有内容溢出时不出现额外的滚动容器。                                 |
| Master-detail | 并列列表条目与所选详情     | 标题、搜索、页脚、详情页签及操作固定；仅列表条目和详情正文可以分别滚动，滚到边界不带动另一槽或外层。窄宽只显示当前槽，返回列表恢复原查询、选择和焦点。这是明确的数据阅读例外。                                                        |
| Form / Editor | 配置、新建或编辑           | FormFieldRows / FormFieldRow 每行承载一项标签和值，窄宽纵向排列。标签关联输入；说明、错误、保存反馈归属明确区块。需要多个内容面板再使用真正的底部 Tabs，保存操作不替代 Tabs。                                                         |
| Standalone    | 登录、专用会话和重定向     | 登录不继承授权后导航。问数会话保留自己的业务状态，长期逐区落实同一布局边界。兼容重定向沿用现有 URL 和参数。                                                                                                                           |

组件选型优先使用仓库现有的 Element Plus（本基线解析到 2.14.9）和 Reka / shadcn-vue，见 [Element Plus Container](https://element-plus.org/en-US/component/container)、[Scrollbar](https://element-plus.org/en-US/component/scrollbar)、[Tabs](https://element-plus.org/en-US/component/tabs) 与 [Reka Dialog](https://reka-ui.com/docs/components/dialog)。[Vben Admin 的 Element Plus 示例](https://github.com/vbenjs/vue-vben-admin/blob/main/apps/web-ele/src/layouts/basic.vue) 是组织方式参考；其 [布局包](https://github.com/vbenjs/vue-vben-admin/blob/main/packages/effects/layouts/package.json) 连带工作区模块、状态和偏好，本基线没有导入 Vben 框架。验收实际导入、编译出来的组件和交互，不能只比较名称或截图风格。

当前最新的导航约定：桌面主栏、二级栏均为全高平铺；短窗口也不把实际路由改成小下拉。空间不足时只让固定框内的菜单列表滚动，不移动栏头、栏尾、相邻栏或正文。手机由用户进入全高导航状态，能列出所有允许入口，退出后还原焦点。[#258](https://github.com/hxquan-q/datagroup/pull/258) 的早期短屏下拉已由 [#261](https://github.com/hxquan-q/datagroup/pull/261) 的全高平铺替代。最新真实 Element Plus 壳已验 1024×476 / 400、390×667 / 790、少量和溢出导航、触控、键盘退出与焦点。右助手历史分页固定；显式进入会话阅读状态才接管当前正文，退出恢复原工作区。

## 路由与状态

「有回归入口」表示仓库有该方向的真实 Chromium 场景可运行，不等于它已在所有宽度、章节和最新提交上跑过。一个文件式布局父路由可能与它的 index 子路由共享实际 URL。

| 路由                                                                     | 当前模式                            | 已合能力与待做事项                                                                                                                                                                                                                                                                                                                                 |
| ------------------------------------------------------------------------ | ----------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `/`                                                                      | App / Landing                       | 已用共享壳、资源卡和入口。首页各区仍需按全高/紧凑合同单独实测，未宣称统一迁完。                                                                                                                                                                                                                                                                    |
| `/chat`                                                                  | Standalone / Workspace              | [#264](https://github.com/hxquan-q/datagroup/pull/264) 接入 AppShell；问数专用会话、历史与参考信息不等同于右侧助手。导航与滚动边界列为单独迁移项；现有 `workspace.browser.mjs` 提供会话回归。                                                                                                                                                      |
| `/login`                                                                 | Standalone / Form                   | 独立身份页。公共状态、验证码及异常不得因为布局重构改变；待独立验证。                                                                                                                                                                                                                                                                               |
| `/subjects`、`/datasources`、`/mcp-services`                             | List                                | [#259](https://github.com/hxquan-q/datagroup/pull/259) 三目录已验 0 / 5 / 满页、底部分页、长列表、翻页回正文顶和 390px 自然流；`catalogViewport.browser.mjs`。卡片列随容器适配见 [#255](https://github.com/hxquan-q/datagroup/pull/255)。                                                                                                          |
| `/datasources/:id/tables`                                                | Workspace / Object workbench        | [#266](https://github.com/hxquan-q/datagroup/pull/266) 接入 ObjectWorkbenchShell：桌面复用目录树与字段表两个数据阅读区，外壳/标题固定；实际 1024×476、615 验可见真实字段、独立滚、选择、导入反馈；手机保留单阅读流与原生选表。不是三目录分页模式。                                                                                                 |
| `/datasources/:id/tables/:tableId/columns`                               | Redirect                            | 转到 `/datasources/:id/tables?table=:tableId`，保留仍适用的查询参数。检测旧链接定位字段页，不增加一套页面壳。                                                                                                                                                                                                                                      |
| `/subjects/:id`（父、概览）                                              | Workspace                           | [#264](https://github.com/hxquan-q/datagroup/pull/264) 已接入 WorkspaceShell。[#261](https://github.com/hxquan-q/datagroup/pull/261) 已验主题短窗全高平铺和移动全高导航；各业务子页的异常、权限和内容模式仍单独验收。                                                                                                                              |
| `/subjects/:id/{tables,terms,concepts,dictionary}`                       | Workspace / embedded List           | 在主题二级框内，业务状态和查询已经各自存在。等待按标准列表/正文浮动边界逐页核；不因引用共用表格就标为底部完成。                                                                                                                                                                                                                                    |
| `/subjects/:id/{relations,validation,impact}`                            | Workspace                           | 图、条件与发布预检各保留业务操作；链接定位、只读、空/失败状态需逐页验证。部分路径已有 `relationEditor.browser.mjs` 与主题工作区回归。                                                                                                                                                                                                              |
| `/subjects/:id/metrics`                                                  | Master-detail                       | [#262](https://github.com/hxquan-q/datagroup/pull/262) 已合 MasterDetailWorkspace、两边独立数据正文、固定搜索/操作与真实 Reka 底部 Tabs。已验 32 条目录和长定义、滚边界、选择、搜索、导入/新建、移动列表到详情及焦点返回；`metricWorkbench.browser.mjs`。                                                                                          |
| `/subjects/:id/settings`                                                 | Workspace / Form                    | [#256](https://github.com/hxquan-q/datagroup/pull/256) 紧凑工作面，[#260](https://github.com/hxquan-q/datagroup/pull/260) 共享字段行、Enter/Escape 焦点和中文组合输入已合。底部内容 Tabs 与其余表单的接入需另验。                                                                                                                                  |
| `/subjects/:id/metrics/:metricId`、`/subjects/:id/validation/:caseId`    | Form / Editor                       | 独立编辑路径，不仅是列表右侧面板。保留草稿、返回列表查询、失败表单字段定位；部分模式已有 `metricEditor.browser.mjs`，统一字段壳待覆盖。                                                                                                                                                                                                            |
| `/mcp-services/:id`                                                      | Workspace                           | [#264](https://github.com/hxquan-q/datagroup/pull/264) 已接入 WorkspaceShell；已有配置总览、发布连接与锚点。创建、保存重试、只读、深链和复制有 `mcpServiceLifecycle.browser.mjs`；[#261](https://github.com/hxquan-q/datagroup/pull/261) 补验短高平铺，总览/编辑能力仍按各命名面板验收。                                                           |
| `/mcp-services/:id/{basic,scope,version,playground}`                     | Workspace / Form / embedded history | [#265](https://github.com/hxquan-q/datagroup/pull/265) 已统一 `basic` 的真实 Element 字段行和只读/验证焦点。[#254](https://github.com/hxquan-q/datagroup/pull/254) 已压紧面板，[#257](https://github.com/hxquan-q/datagroup/pull/257) 已区分数据范围读失败和真正为空、可在原处只读重试。发布/历史/试运行各有回归，底部内容 Tabs 不据此标为全做完。 |
| `/mcp-services/:id/{tools,prompts,stats,audit}`                          | Workspace / embedded List           | 工具目录、提示词和查看入口保留独立数据与权限；尚待逐页统一列表/状态/边界。审计不为无读权限的入口生成页面动作。                                                                                                                                                                                                                                     |
| `/mcp-services/:id/tools/:toolId`、`/mcp-services/:id/prompts/:promptId` | Form / Editor                       | 专用编辑器是独立路径；保留未保存确认、错误反馈、返回发布上下文，按 Form 模式接入并验证。                                                                                                                                                                                                                                                           |
| `/settings`、`/settings/api-keys`                                        | Workspace / embedded List           | 默认进 API 密钥；[#264](https://github.com/hxquan-q/datagroup/pull/264) 已接入 WorkspaceShell。API 密钥有自己列表与权限，尚未按三目录的 opt-in 底部分页宣称迁移。                                                                                                                                                                                  |
| `/settings/assistant`、`/settings/assistant/{providers,behavior,models}` | Workspace / Form / Redirect         | `assistant` 与兼容 `models` 链接默认进入 providers。助手配置独立确认管理权限，编辑域必须保留只读、未经确认与失败；[#265](https://github.com/hxquan-q/datagroup/pull/265) 已接入 `assistant/behavior` 原生字段行、可关联帮助及未保存确认的 scoped radio / Tab 回归；providers 不算已迁。                                                            |
| `/settings/network-access`                                               | Workspace / Form                    | 独立管理授权；该状态不得沿用助手权限。按状态和访问边界补验共享行和阅读区。                                                                                                                                                                                                                                                                         |

> **壳层与业务不是同一次迁移。** [#264](https://github.com/hxquan-q/datagroup/pull/264) 在真实应用挂载 AppShell；带二级导航的主题详情、MCP 详情及设置共用 WorkspaceShell。Ask Data 和数据源表工作台随全局壳接入，但没有被强塞入二级导航，专有正文模式仍各自维护。浏览器应验证实际挂载、唯一 main landmark、深链与焦点，不能从通用 class 推断已迁移。

全高与绘制核验以真实视口和交互为准。比如旧数据源页在 1024×476 轮动会把标题挤到屏外；仅固定外壳也可能把字段行藏在表头和分页之间。[#266](https://github.com/hxquan-q/datagroup/pull/266) 的回归检查首字段真实在裁切范围内、两个数据阅读区互不串滚。类似地，[#265](https://github.com/hxquan-q/datagroup/pull/265) 同时验了标签文本实际没有超出本行、弹窗取消后真实下一次 Tab 留在表单。

## 合入前的轻量复验

1. **确认真实路由与所有权。** `git ls-files frontend/src/pages` 得到源页清单，核对 `definePage` 和 RouterLink 所用 URL、重定向与查询。新路由补充模板归类和业务具体验收，修改某个组件不意味着它的所有调用方已经测过。
2. **测空间和滚动。** 用 Chromium 真走入口，在 1440、1024、390 和至少一个短桌面（615 或 476px）测代表页。量主/二级栏、列表标题/搜索/页脚、详情标题/Tabs/操作及轮前后的坐标与 `scrollTop`。确认无水平溢出和非预期第二正文；双槽要另外测左、右和边界不串滚。窄屏靠可见导航状态切换，不靠屏幕外链接。
3. **测真实状态和访问。** 目录清空、短表、满表、过滤无结果、错误重试分别看；分页带 URL 并只复位正文。不把失败当空、不把未确认权限当可写；只读/访问被拒用合法合成账号测，不触发真实写操作。表单检查输入关联、错误焦点、键盘和组合输入、取消及未保存退出；内容 Tabs 与翻页各自验证。
4. **保持门禁小。** 用现有 Playwright `.browser.mjs` 路径和可访问名称，几何阈值允许 1–2 像素舍入，不用全仓样式正则代替行为。先跑受影响的两三个旅程，再加跨页共用组件的回归。最新主线改变后复核组合树及真正相交的行为。
5. **说明未验范围。** PR 记录路径、宽度、触控/键盘、真实生产构建和合成场景，清单写确切已合链接与未覆盖路由。不要把本机预览当真实部署。

### 四项设计验收

| 参考                                                                                                                                                | 在 Datagroup 如何验                                                                                                                           |
| --------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| [Frontend Design](https://github.com/anthropics/skills/blob/main/skills/frontend-design/SKILL.md)                                                   | 标题、当前数据和首个动作有层级，不让数据被大空卡或重复装饰挤出首屏。用真实长名称与少数据对比普通/短窗，不因追求风格换工具。                   |
| [UI UX Pro Max](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill/blob/main/.claude/skills/ui-ux-pro-max/SKILL.md)                            | 常规与触屏进入登记的同一业务动作；明确加载、确实为空、失败可重试和无编辑权。取消恢复草稿和同一区域内合理焦点。                                |
| [Tailwind Design System](https://github.com/wshobson/agents/blob/main/plugins/frontend-mobile-development/skills/tailwind-design-system/SKILL.md)   | 让既有 Element / Tailwind 到语义 tokens 的映射继续生效。用浏览器 computed style 测实际前景与背景，明暗分别核，不能从设计 token 名推断对比度。 |
| [Vercel Web Interface Guidelines](https://github.com/vercel-labs/web-interface-guidelines/blob/434b7f91364665f2f733b310ec54809bf8f37937/command.md) | 语义控件与真实关联说明，键盘可达的焦点不被固定区域遮住。看对话框取消后实际的下一次 Tab，并用轮子和几何断言校验只有约定正文滚动。              |

这些是查验实际界面的参考，不是面向全仓的审美门禁。优先修不可达、隐藏数据和错误/空态误导，不因纯样式偏好阻塞已验改动。

### 参考技能与实际 CI

- [vue-review checklist](https://github.com/KIMJINWOO4/vue-skills/blob/main/skills/vue-review/references/checklist.md) 和 [vue-clean-components](https://github.com/KIMJINWOO4/vue-skills/blob/main/skills/vue-clean-components/references/component-levels.md)：先审实际 route、组件职责、异步状态/清理、错误与空态和键盘流程。壳层不要接管业务请求或权限，不以组件行数为门禁。
- [vue-ci 文档](https://github.com/KIMJINWOO4/vue-skills-ci/tree/main/skills/vue-ci) 可参考门禁顺序，不安装它的 CLI 或注入外部 workflow。[本仓 CI](../../.github/workflows/ci.yml) 已用冻结 lockfile 安装，执行 `pnpm lint`、`pnpm format:check`、`pnpm test` 和包含 vue-tsc 与 Vite 的 `pnpm build`。针对当前 Vue 3.5 / Vitest 4 / VueUse 13 的 Vite SPA 验证，不把 Nuxt SSR 或尚未采用的版本规则列为失败条件。

在 `frontend` 先运行 `pnpm build`，再以 `pnpm preview --host 127.0.0.1 --port 5173` 打开本机生产预览。现有浏览器文件各自提供预览地址与可选执行器：

```sh
CATALOG_VIEWPORT_ORIGIN=http://127.0.0.1:5173 \
  node --test src/components/common/__tests__/catalogViewport.browser.mjs

SECTION_SCROLL_ORIGIN=http://127.0.0.1:5173 \
  node --test src/components/common/__tests__/sectionWorkspaceScroll.browser.mjs

DG_METRIC_URL=http://127.0.0.1:5173 \
  node --test src/components/subject/__tests__/metricWorkbench.browser.mjs

NATIVE_FORM_ORIGIN=http://127.0.0.1:5173 \
  node --test src/components/common/__tests__/nativeFormRows.browser.mjs

DS_WORKSPACE_ORIGIN=http://127.0.0.1:5173 \
  node --test src/components/datasource/__tests__/datasourceWorkspaceLayout.browser.mjs
```

这些测试使用本机合成响应；如需绑定具体 Chromium，可分别设置文件中声明的 `*_CHROMIUM` 环境变量。应用故障/权限细则另见 [控制台壳层](./console-shell-design.md)、[目录交互](./catalog-pattern.md)、[编辑器](./editor.md) 与 [权限](./permission.md)。
