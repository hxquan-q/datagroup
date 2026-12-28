# 控制台路由与验收

先按 [DESIGN.md](../../DESIGN.md) 明确任务、交互和状态归属，再选用[既有模板](../../.agents/rules/design-system.md#route-layout-ownership)。路由来自 [pages](../../frontend/src/pages)，实际 URL 查看 Vue Router 生成的 [route-map.d.ts](../../frontend/src/route-map.d.ts)。以下按用户任务归类，父页和默认子页可共享同一 URL。

## 入口与验收路径

| 入口 | 复用方式 | 从页面验证 |
| --- | --- | --- |
| `/login`、`/change-password` | `AuthShell` | 错误能纠正，成功后回到允许访问的页面 |
| `/` | 按角色选择已有工作台，共用 `ListPageShell`、`DetailPageShell` | 工作台入口和侧栏权限一致，刷新后导航保持原位 |
| `/chat` | `ConversationWorkspaceShell`、`ConversationPane` | 切换历史、服务和新会话后草稿归属不变，输入框可达 |
| `/datasources`、`/subjects`、`/mcp-services` | 同一目录模板和 [URL 查询行为](./catalog-pattern.md) | 搜索、分页、切换卡片、进详情再返回，保留条件和可见操作 |
| `/datasources/import` | `ListPageShell` 与已有导入步骤 | 预览、修改选择和失败恢复相互独立 |
| `/datasources/:id/tables` | `ObjectWorkbenchShell` 组织表树和字段表 | 两区独立滚动，矮屏能看到首行，字段深链准确定位 |
| `/subjects/:id` | 父页提供导航。概览、表、指标、术语、概念、字典导入、关系、质量校验、影响分析、成员和设置继承工作区 | 指标和概念共用 `MasterDetailWorkspace`。校验详情切换、过滤、返回列表和只读账户的可见栏目 |
| `/mcp-services/:id` | 概览、连接、访问控制、基本信息、范围、工具、提示词、调试、发布、运行观测、问答记录继承同一工作区 | 调用审计从 `stats?view=audit` 进入。问答记录的筛选、翻页、详情关闭和失败重试只影响当前区 |
| `/people`、`/people/groups`、`/people/login-logs`、`/people/audit-logs` | 同一标题与页签。人员和用户组保留列表详情联动，日志清单用整行宽度 | 逐一点击页签，标题、页签和内容边界保持一致。切换单行、满页、后退时验证分页和查询 |
| `/settings` | 默认进入 `account`。另有 `api-keys`、`assistant/providers`、`assistant/behavior`、`network-access` | 两个历史入口 `assistant` 和 `assistant/models` 重定向到模型服务。核对管理权限、取消、保存与未提交草稿 |
| 指标、校验用例、工具和提示词的独立编辑路由 | `EditorPageShell`，与栏目正文分开 | 刷新、错误定位、放弃和返回时保留来源上下文 |

同类页面优先复用父路由和既有插槽。栏目正文里不再放第二个页面外壳。需要固定表头和底部分页的分区按 [目录交互](./catalog-pattern.md) 接入。跨页调整要覆盖同类调用方和编辑器、对话、数据字典这些独立工作区。

全高与绘制核验以真实视口和交互为准。比如旧数据源页在 1024×476 轮动会把标题挤到屏外；仅固定外壳也可能把字段行藏在表头和分页之间。[#266](https://github.com/hxquan-q/datagroup/pull/266) 的回归检查首字段真实在裁切范围内、两个数据阅读区互不串滚。类似地，[#265](https://github.com/hxquan-q/datagroup/pull/265) 同时验了标签文本实际没有超出本行、弹窗取消后真实下一次 Tab 留在表单。

## 合入前的轻量复验

1. **确认真实路由与所有权。** `git ls-files frontend/src/pages` 得到源页清单，核对 `definePage` 和 RouterLink 所用 URL、重定向与查询。新路由补充模板归类和业务具体验收，修改某个组件不意味着它的所有调用方已经测过。
2. **测空间和滚动。** 用 Chromium 真走入口，在 1440、1024、390 和至少一个短桌面（615 或 476px）测代表页。量主/二级栏、列表标题/搜索/页脚、详情标题/Tabs/操作及轮前后的坐标与 `scrollTop`。确认无水平溢出和非预期第二正文；双槽要另外测左、右和边界不串滚。窄屏靠可见导航状态切换，不靠屏幕外链接。
3. **测真实状态和访问。** 目录清空、短表、满表、过滤无结果、错误重试分别看；分页带 URL 并只复位正文。不把失败当空、不把未确认权限当可写；只读/访问被拒用合法合成账号测，不触发真实写操作。表单检查输入关联、错误焦点、键盘和组合输入、取消及未保存退出；内容 Tabs 与翻页各自验证。
4. **保持门禁小。** 用现有 Playwright `.browser.mjs` 路径和可访问名称，几何阈值允许 1–2 像素舍入，不用全仓样式正则代替行为。先跑受影响的两三个旅程，再加跨页共用组件的回归。最新主线改变后复核组合树及真正相交的行为。
5. **说明未验范围。** PR 记录路径、宽度、触控/键盘、真实生产构建和合成场景，说明未覆盖路由。不要把本机预览当真实部署。

### 四项设计验收

| 参考                                                                                                                                                | 在 Datagroup 如何验                                                                                                                           |
| --------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| [Frontend Design](https://github.com/anthropics/skills/blob/main/skills/frontend-design/SKILL.md)                                                   | 标题、当前数据和首个动作有层级，不让数据被大空卡或重复装饰挤出首屏。用真实长名称与少数据对比普通/短窗，不因追求风格换工具。                   |
| [UI UX Pro Max](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill/blob/main/.claude/skills/ui-ux-pro-max/SKILL.md)                            | 常规与触屏进入登记的同一业务动作；明确加载、确实为空、失败可重试和无编辑权。取消恢复草稿和同一区域内合理焦点。                                |
| [Tailwind Design System](https://github.com/wshobson/agents/blob/main/plugins/frontend-mobile-development/skills/tailwind-design-system/SKILL.md)   | 让既有 Element / Tailwind 到语义 tokens 的映射继续生效。用浏览器 computed style 测实际前景与背景，明暗分别核，不能从设计 token 名推断对比度。 |
| [Vercel Web Interface Guidelines](https://github.com/vercel-labs/web-interface-guidelines/blob/434b7f91364665f2f733b310ec54809bf8f37937/command.md) | 语义控件与真实关联说明，键盘可达的焦点不被固定区域遮住。看对话框取消后实际的下一次 Tab，并用轮子和几何断言校验只有约定正文滚动。              |

这些是查验实际界面的参考，不是面向全仓的审美门禁。优先修不可达、隐藏数据和错误/空态误导，不因纯样式偏好阻塞已验改动。

## 自动检查

在项目开发容器的 `frontend` 目录运行。执行浏览器用例前完成一次构建，改动页面后重新构建。

```sh
pnpm install --frozen-lockfile
pnpm lint
pnpm format:check
pnpm test
pnpm build
pnpm test:layout
```

- [CI](../../.github/workflows/ci.yml) 在构建完成后安装 Playwright 对应版本的 Chromium 并运行 `pnpm test:layout`。开发容器已有浏览器时可直接复用。选入的用例见[测试入口](../../frontend/scripts/test-browser.mjs)。
- 完整浏览器回归运行 `pnpm test:browser`。定向复验可传文件，例如 `pnpm test:browser src/components/people/__tests__/people.browser.mjs`。
- 测试入口通过 Vite 在随机回环端口提供构建产物，使用合成响应，结束后关闭预览。直接用 `node --test` 调单个文件时仍可指定原有的回环地址和 Chromium 路径。
- ESLint 检查业务页是否绕开公共组件，或在工作区子路由重建标题、导航和外壳。浏览器负责验证实际尺寸、键盘焦点、权限、滚动和历史恢复。部署后从用户访问地址另行复验。
