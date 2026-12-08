# 控制台壳层设计与后续规范

工作台、数据资产与外部 MCP 统一走一套壳层。问数保留独立会话布局，仅共享框架；当前会话来源、筛选参数与权限不由视觉重构修改。

## 布局与组件

- **顶栏**：52px 桌面 / 56px 手机，桌面品牌区对齐左导航轨道，面包屑对齐页面标题。面包屑保留首项、直接父项和当前页面，中间项可由键盘打开菜单，不省略访问路径。
- **导航**：桌面 208px 展开 / 64px 轨道，已保存的折叠选择、问数固定轨道与路由保持不变。开始、数据资产与服务交付三组；设置固定在下方。当前项用现有淡蓝品牌令牌 + 文字/语义状态表达。
- **工作区**：标准内边距桌面 24px / 手机 16px，内容上限 1680px。只有主内容需要独立滚动；历史较长时导航分组可局部滚动。保持既有表格的本地滚动措施，不用于裁剪宽表。
- **交互**：复用仓库 shadcn-vue 的按钮、Avatar、DropdownMenu、Breadcrumb、Reka Sheet。移动菜单为有标题的模态，Escape 关闭还焦点；键盘跳转到主内容。无需另一套控件库或字体。

参考：[shadcn-vue Sidebar](https://www.shadcn-vue.com/docs/components/sidebar) 的导航分组和独立内容区域、[shadcn-vue Breadcrumb](https://www.shadcn-vue.com/docs/components/breadcrumb) 的中间折叠与组合用法，以及 [Reka Dialog](https://reka-ui.com/docs/components/dialog) 的焦点和模态语义。

## 后续顺序

1. 数据源、主题和 MCP 列表统一使用 `ListPageShell` + `DataTableShell`：筛选、数量、刷新、唯一主操作应落到同一工具栏；首次加载、空数据、筛选空结果、加载失败分别显示。
2. 按 `DetailPageShell` / `WorkspaceColumns` 逐组整合详情的只读事实、编辑与发布；纵向边界统一，不新增套卡、裸颜色或自造浮层。
3. 复杂表单沿用指标编辑器的分区、未保存提示与错误字段定位；React 风格组件拷贝前先检查项目已有 Vue 实现。窄宽以 390px 实测，不仅依据断点推测。

## 已落地的目录模式：数据源

- 主操作放页标题（新建），真实服务端搜索、视图方式和刷新留在表格工具栏。搜索与分页写入 URL；详情使用原生链接并携带目录参数。后台刷新不盖住上一批数据；换筛选或翻页时不把旧行当成新结果。
- 加载、未建源、筛选无匹配、请求失败独立展示。失败提供重试；同一查询刷新失败时显示未更新提示并保留上次结果。结果脚注显示当前条目范围，越界页由真实总数恢复。
- 桌面保留 Element Plus Table 和分页。手机使用有独立标签与操作菜单的列表，只显示名称、ID、类型、已导入表数和关键描述；修改、授权、打开表、删除由同一个 Reka 菜单提供。
- 可复用 `ListToolbar` 和 `DataTableShell` 的 `catalog` 模式与 `CollectionFeedback`，下一步移植到主题和 MCP 服务列表。只复用视觉结构和状态，筛选项与列必须跟随各自的现有 API。

参考 [Element Plus Table](https://element-plus.org/en-US/component/table)、[Pagination](https://element-plus.org/en-US/component/pagination) 和 [shadcn-vue Empty](https://www.shadcn-vue.com/docs/components/empty) 的职责边界，继续使用本地组件与已有主题令牌。
