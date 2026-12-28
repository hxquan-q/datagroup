# XIAOAI 前端设计

改页面前先设计任务流程，再从已有页面和组件中选择实现。[设计系统](.agents/rules/design-system.md)维护布局、尺寸、交互和组件清单。[控制台架构](docs/architecture/console-shell-design.md)说明路由如何接入。[路由与验收](docs/architecture/frontend-layout-rollout.md)列出各类入口、操作路径和自动检查命令。

## 动手前确定四件事

1. **用户要完成什么**。从实际入口走到任务结束，列出能看、能改、能提交的人，以及成功、取消、失败后的落点。先看线上整页，再找一个已落地的同类入口做基准。
2. **谁负责布局**。按[路由模板表](.agents/rules/design-system.md#route-layout-ownership)确定唯一外壳。标出标题、主操作、页签、工具栏、滚动区和分页分别由哪个现有插槽承载。子路由只填自己的内容。
3. **谁负责状态**。对照[组件与交互](.agents/rules/design-system.md#组件与交互)，明确数据源、受控值、事件、键盘操作和焦点返回位置。先复用同类页面的组件、组合式函数和设计令牌。现有插槽、属性或组合能完成时，直接使用，禁止复制模板、另包一层、在业务页重写公共组件的尺寸或交互。确有能力缺口时，先说明现有调用方、缺失行为和验证方式，优先补齐原组件。
4. **怎么验收**。从同类页面的真实入口对照，分别检查正常、加载、空结果、无权限、失败重试和草稿保护。键盘和鼠标都要走到操作结果。检查桌面、宽屏和矮屏，复验明暗主题与窄屏，记录实际覆盖尺寸。仅截图相似或引入了同名组件，不能证明行为一致。

## 新功能从哪里接入

在设计稿或任务描述里写出同类入口、操作人、主操作和失败后的恢复方式。先读下表的现有调用方，再改业务内容。组件名均可在 [公共组件目录](frontend/src/components/common) 或 [基础控件目录](frontend/src/components/ui) 找到。

| 要做的功能 | 直接复用 | 对照入口与交互 |
| --- | --- | --- |
| 可切换表格和卡片的目录 | `ListPageShell`、`DataTableShell`、`ListToolbar`、`ResourceCardGrid`、`ResourceCard` | [数据源目录](frontend/src/pages/datasources/index.vue)使用同一份数据、权限判断和操作事件。将对象名称和地址传给 `ResourceCard`，操作菜单放在 `#actions`，菜单关闭后焦点回到按钮。 |
| 带页签的详情或设置 | `WorkspaceShell`、`SectionNav`、`PageSection` | [业务主题](frontend/src/pages/subjects/%5Bid%5D.vue)由父路由控制标题、导航、可用状态和主操作。子页面只填正文。区域内的模式切换用 `SegmentedTabs`。 |
| 列表、日志和筛选 | `useSectionCatalog`、`ListToolbar`、`DataTableShell`、`CollectionFeedback` | [登录日志](frontend/src/pages/people/login-logs.vue)区分首次为空、筛选无匹配和读取失败。清除后回到第一页并恢复输入焦点。 |
| 配置与子对象编辑 | `FormFieldRows`、`FormFieldRow`、`FormActionBar`、`useLeaveGuard` | 普通设置沿用同级标签与保存栏。复杂编辑沿用[指标编辑器](frontend/src/pages/subjects/%5Bid%5D.metrics.%5BmetricId%5D.vue)的 `EditorPageShell`、面包屑和 `footer-actions`。 |
| 行操作与多值信息 | `ListRowActions`、`AliasEditor`、`AliasOverflowCell`、`StatusBadge` | 操作状态由对象 ID 和动作共同确定。长列表值按可用宽度折叠，更多内容可用键盘打开。别名输入支持中文候选、回车确认、Esc 取消和删除后恢复焦点。 |

### 页面与状态的归属

- 标题、导航、工作面和底部分页使用同一组外边界。导入步骤、表单容器、长文本与结果表随工作区展开。仅对短值输入或阅读段落限宽。列表在只有一条记录时也应占满可用高度。
- 同一视口最多一个实心主操作。进入编辑或建模任务后，保留当前任务的主操作，父级的跨页操作使用次级样式。保留树表、主从、关系图、对话及发布双栏各自的滚动和选择行为。
- 首次读取未完成时显示骨架。详情不可用时由父级的 `ready` 和 `#state` 接管，按原因提供重试或返回。已有内容刷新失败时保留可用数据和草稿。空结果只在成功返回后展示。操作反馈用 `vue-sonner`，接口错误沿用 `notifyError`。同一失败只提示一次，需用户修正的字段在原位置持续显示原因。
- 已提交的普通筛选条件与分页使用现有路由查询契约。问答关键词和客户端信息仅在当前浏览器标签页按用户及服务隔离恢复。切换结果集后清除勾选，不自动重放批量操作。
- 新表单使用项目现有的 vee-validate 与 zod。字段使用 `Input`、`Textarea`、`Select`、`NumberField`、`TagsInput`、`Switch` 或 `Checkbox`，按已有插槽关联标签、说明和错误。重复参数填入后仍须看得见字段名。表格、树、日期、分页继续使用现有重型控件。分页条数和固定选项用 `Select`，业务对象搜索、联动、多选和可创建值用 [SearchSelect](frontend/src/components/common/SearchSelect.vue)。
- 校验失败时将焦点移到首个错误，保存中阻止重复提交，失败后保留草稿。长结果可以先给摘要，但须能查看已返回的全文。展开 SQL 详情不得再次执行查询。

### 给新的选择字段接线

- 选项是字符串数组或包含 `value`、`label` 的对象数组。需要区分同名对象时提供 `description` 或 `group`。单选绑定字符串，多选同时传 `multiple` 并绑定字符串数组。只有业务允许录入新值时才传 `allow-create`。
- [远程数据源](frontend/src/components/subject/SubjectDialog.vue)通过 `@search` 接收关键词，由调用方防抖和取消过期请求，使用 `loading`、`empty-text`、`error` 和 `@retry` 表达加载与失败。已选名称在切换搜索结果后仍可核对。成员授权弹窗使用 `inline`，让多选列表留在弹窗内。
- [表和字段联动](frontend/src/components/mcp-service/tool-test/params/GetTableInfoParams.vue)只在已提交的选项改变后清理下游值。键盘输入、中文候选、选项高亮都不能提交表单。Esc 先关选项列表，再次按下才关闭上层弹窗。
- 测试按字段标签找 `combobox`，用 `aria-controls` 核对 `listbox`。检查无匹配、重试、清空、重选、键盘确认、长名称和提交载荷。用 `pnpm lint` 检查新增调用，警告数量须为零。

### 怎么证明新增页面可以复用

在同类入口的现有浏览器用例里同时验证新旧调用方。至少覆盖有数据、无匹配、首次失败与恢复，以及从键盘进入和退出操作的路径。切换视图要比较可用操作，切换页签要比较内容边界、主按钮和滚动位置。数据写入使用测试夹具。按[路由验收清单](docs/architecture/frontend-layout-rollout.md)在开发容器执行类型检查、单测、lint 和构建，再用生产构建运行 `pnpm test:layout` 和受影响模块的浏览器用例。部署后用真实入口复验只读路径。

## 以人员与权限为例

四个页签共享一个父工作区。人员和用户组需要同时查看列表与详情，登录日志和变更记录只需要清单。切换时标题、页签、内容左右边界保持对齐。单条记录也要让列表占满可用高度，分页留在底部。详情内容变长时，焦点和滚动留在当前工作区。共用组件调整后，同时验证业务主题、MCP 服务和设置的对应入口。
