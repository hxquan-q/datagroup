# 目录页交互规范

- 页面标题旁只放主要动作。筛选、表格／卡片切换和刷新放进现有的 `ListToolbar catalog` 与 `DataTableShell catalog`。桌面保留关键信息列；手机用原生列表，不在每条记录前重复列名。
- 目录以 URL 为筛选、预设页容量和页码的事实来源。应用筛选时回到第 1 页；服务端确认页码超出范围后替换为最后一页。详情链接用 RouterLink 保留目录参数，支持回退和在新标签中打开。
- 请求按已应用筛选建立独立查询键、传递取消信号。首屏加载用骨架；区分无记录、筛选无匹配、加载失败。仅在同筛选刷新失败时保留上次结果并显示重试；关键操作不依赖这份旧数据。
- MCP 目录默认浏览所有可查看服务。「可管理」使用已有 `editable=true` 接口，只有最新请求成功且服务在该响应中才显示授权和删除。切换前后服务端权限检查不变；失败时仍可看已有记录，不能用它们判断编辑权限。
- 区分已发布、草稿和停用。只在已发布服务行提供端点引用复制；连接配置仍由详情页生成，目录不保证端点外部可达。工具列只表示已配置数量，不代表发布版本对外暴露的工具数。调用统计失败显示不可用，不填造 0。
- 表格和分页使用 [Element Plus](https://element-plus.org/en-US/component/table)，行为与 [shadcn-vue 的表格指南](https://www.shadcn-vue.com/docs/components/data-table) 一致，筛选和行菜单复用 [Reka UI Dropdown Menu](https://reka-ui.com/docs/components/dropdown-menu)。
