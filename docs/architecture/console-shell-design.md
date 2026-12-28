# 控制台壳层与路由

[DESIGN.md](../../DESIGN.md) 是页面设计入口。尺寸、断点和路由模板统一以[设计系统](../../.agents/rules/design-system.md#route-layout-ownership)为准。

## 布局职责

- `AppShell` 和 `BaseSide` 负责固定顶栏、导航和主内容区。路由通过 `DetailPageShell` 提供面包屑，在画布上显示标题和主操作。
- 数据源、业务主题和 MCP 目录复用 `ListPageShell`。业务主题详情、MCP 服务详情、人员与权限、设置由父路由挂载 `WorkspaceShell`，通过 `SectionNav` 切换栏目。主体铺满可用宽度，滚动留在内容区。
- 问数的会话历史属于 `ConversationWorkspaceShell`，由对话页保留输入草稿。工作台通过 `WorkspaceColumns` 编排概览。数据字典由 `ObjectWorkbenchShell` 分配树与字段表的独立滚动区。

## 已落地的目录模式：数据源

- 主操作放页标题（新建），真实服务端搜索、视图方式和刷新留在表格工具栏。搜索与分页写入 URL；详情使用原生链接并携带目录参数。后台刷新不盖住上一批数据；换筛选或翻页时不把旧行当成新结果。
- 加载、未建源、筛选无匹配、请求失败独立展示。失败提供重试；同一查询刷新失败时显示未更新提示并保留上次结果。结果脚注显示当前条目范围，越界页由真实总数恢复。
- 桌面保留 Element Plus Table 和分页。手机使用有独立标签与操作菜单的列表，只显示名称、ID、类型、已导入表数和关键描述；修改、授权、打开表、删除由同一个 Reka 菜单提供。
- 主题和 MCP 服务列表复用 `ListToolbar` 与 `DataTableShell` 的 `catalog` 模式，筛选项与列跟随各自的 API。

参考 [Element Plus Table](https://element-plus.org/en-US/component/table)、[Pagination](https://element-plus.org/en-US/component/pagination) 和 [shadcn-vue Empty](https://www.shadcn-vue.com/docs/components/empty) 的职责边界，继续使用本地组件与已有主题令牌。
