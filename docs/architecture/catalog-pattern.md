# 目录页交互规范

- 页面标题旁只放主要动作。筛选、表格／卡片切换和刷新放进现有的 `ListToolbar catalog` 与 `DataTableShell catalog`。桌面保留关键信息列；手机用原生列表，不在每条记录前重复列名。
- 目录以 URL 为筛选、预设页容量和页码的事实来源。应用筛选时回到第 1 页；服务端确认页码超出范围后替换为最后一页。详情链接用 RouterLink 保留目录参数，支持回退和在新标签中打开。
- 请求按已应用筛选建立独立查询键、传递取消信号。首屏加载用骨架；区分无记录、筛选无匹配、加载失败。仅在同筛选刷新失败时保留上次结果并显示重试；关键操作不依赖这份旧数据。
- MCP 服务目录的状态筛选由 `readMcpDirectoryOptions` 解析。管理开关只在管理员拿到有效列表时显示管理操作，切换开关不改变查询结果的业务范围。
- 业务主题目录由服务端搜索，表格和卡片共用同一份管理员权限判断。关联表数量缺失时不显示为 0。
- 区分已发布、草稿和停用。只在已发布服务行提供端点引用复制；连接配置仍由详情页生成，目录不保证端点外部可达。工具列只表示已配置数量，不代表发布版本对外暴露的工具数。调用统计失败显示不可用，不填造 0。
- 表格和分页使用 [Element Plus](https://element-plus.org/en-US/component/table)，行为与 [shadcn-vue 的表格指南](https://www.shadcn-vue.com/docs/components/data-table) 一致，筛选和行菜单复用 [Reka UI Dropdown Menu](https://reka-ui.com/docs/components/dropdown-menu)。

## 搜索和分页的职责

- `ListToolbar` 处理输入防抖、回车和清空。目录通过 `useSectionCatalog` 读取和更新地址栏的 `q`、`page` 和 `size`，保留其他参数和锚点。主题的表、术语分别使用 `table` 和 `term` 前缀。相同关键词再次提交时由调用方决定是否刷新。
- 服务端分页目录把结果、加载和错误状态传给 `serverPagination`。只有请求完成且成功后才纠正越界页，用替换历史的方式避免后退再次进入无效页。API 密钥在客户端筛选，术语保留上次可用总数，各自处理总数和越界时机。
- `DataTableShell` 管工具栏、表体、空状态和分页的空间分配。工作区栏目内有中间容器时使用 `section-catalog`，由表格的 `viewport-label` 和 `viewport-key` 控制独立滚动和复位。业务筛选、权限与请求继续留在业务页。

## 主题关联表

- 关联表搜索与分页使用 `table_q`、`table_page` 和 `table_size`，不覆盖主题目录的参数。只有确认主题 EDIT 权限后显示添加或移除。
- 选表侧遵循 [Reka Dialog](https://reka-ui.com/docs/components/dialog) 焦点及键盘行为，复用数据源导入的选择队列。候选只读取当前 schema 中尚未关联的已导入表，按表 ID 保留跨 schema 的选择；同名表不会合并。
- 关联按现有单表 API 顺序请求，不把多次请求描述成事务。服务端确认已关联的项不重复发送。遇到未确认的失败即停止，刷新已提交的列表和计数，保留未完成的选择。无论添加或移除，都不修改源数据库记录。

## 表关系编辑

- 事实表和维表按独立端点组织：表名使用 schema 限定，切换一侧只清空该侧字段，字段读请求按主题和表 ID 分开且可取消。
- 新建关系只允许选择已同步字段；编辑已保存的关系不能改表，保留未改的已存字段。基数显示从事实到维度的业务含义，预览不声称执行数据库查询。
- 表和图都能定位关系；有主题 EDIT 权限才可编辑、删除或确认建议。表格和图的读错分开处理。编辑失败时保留草稿。
- 对话框使用 [Reka Dialog](https://reka-ui.com/docs/components/dialog)，选择器沿用 [Element Plus Select](https://element-plus.org/en-US/component/select.html)。选择框展开时先用 Escape 关闭其选项，关闭后再用 Escape 退出表单并恢复焦点；手机保存操作固定在可视区。
