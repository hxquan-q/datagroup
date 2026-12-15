# 控制台壳层设计与后续规范

工作台、数据资产、MCP 服务与问数共用固定顶栏和可折叠导航。路由页面负责标题、操作和会话状态，桌面端通过 Vue 的 `Teleport` 将它们放入对应区域。

## 布局与组件

- **顶栏**在桌面默认高 52px，手机高 56px。窗口宽度达到 960px 时，工作台和三个目录页将标题与操作移入 64px 高的顶栏。更窄时标题与操作在页面内换行。详情页保留面包屑，宽屏下标题与关键属性同排，描述独占一行。
- **导航**展开宽度为 208px，收起后为 64px。当前项使用浅蓝底、细轮廓和语义状态，设置固定在底部。
- **问数**在宽度超过 960px 时将快捷导航和会话历史合入 272px 的侧栏，会话标题与历史开关放在顶栏。窄屏在会话区内切换历史与正文。输入框常驻底部，选择示例后可编辑再发送。侧栏在手机上会卸载，恢复桌面时须重新绑定历史区域，输入草稿由会话页保留。
- **工作台**将数据源、业务主题和已发布服务汇总在同一行，每项名称链接到相应目录。主列显示待处理事项和今日服务运行情况，侧列显示最近发布和最近访问。内容区不足 1024px 时改为单列。
- **工作区**：标准内边距桌面 24px / 手机 16px，内容上限 1440px；顶栏标题和面包屑与内容左缘对齐。只有主内容需要独立滚动；历史较长时导航分组可局部滚动。保持既有表格的本地滚动措施，不用于裁剪宽表。
- **交互**：复用仓库 shadcn-vue 的按钮、Avatar、DropdownMenu、Breadcrumb、Reka Sheet。移动菜单为有标题的模态，Escape 关闭还焦点；键盘跳转到主内容。无需另一套控件库或字体。

参考：[shadcn-vue Sidebar](https://www.shadcn-vue.com/docs/components/sidebar) 的导航分组和独立内容区域、[shadcn-vue Breadcrumb](https://www.shadcn-vue.com/docs/components/breadcrumb) 的中间折叠与组合用法，以及 [Reka Dialog](https://reka-ui.com/docs/components/dialog) 的焦点和模态语义。

## 后续顺序

1. 数据源、主题和 MCP 列表使用 `ListPageShell` 放置标题和新建操作，使用 `DataTableShell` 组织筛选、视图、刷新和分页。短表的分页紧跟末行，长表只滚动表体。
2. 按 `DetailPageShell` / `WorkspaceColumns` 逐组整合详情的只读事实、编辑与发布；纵向边界统一，不新增套卡、裸颜色或自造浮层。
3. 复杂表单沿用指标编辑器的分区、未保存提示与错误字段定位；React 风格组件拷贝前先检查项目已有 Vue 实现。窄宽以 390px 实测，不仅依据断点推测。

## 已落地的目录模式：数据源

- 主操作放页标题（新建），真实服务端搜索、视图方式和刷新留在表格工具栏。搜索与分页写入 URL；详情使用原生链接并携带目录参数。后台刷新不盖住上一批数据；换筛选或翻页时不把旧行当成新结果。
- 加载、未建源、筛选无匹配、请求失败独立展示。失败提供重试；同一查询刷新失败时显示未更新提示并保留上次结果。结果脚注显示当前条目范围，越界页由真实总数恢复。
- 桌面保留 Element Plus Table 和分页。手机使用有独立标签与操作菜单的列表，只显示名称、ID、类型、已导入表数和关键描述；修改、授权、打开表、删除由同一个 Reka 菜单提供。
- 主题和 MCP 服务列表复用 `ListToolbar` 与 `DataTableShell` 的 `catalog` 模式，筛选项与列跟随各自的 API。

参考 [Element Plus Table](https://element-plus.org/en-US/component/table)、[Pagination](https://element-plus.org/en-US/component/pagination) 和 [shadcn-vue Empty](https://www.shadcn-vue.com/docs/components/empty) 的职责边界，继续使用本地组件与已有主题令牌。
