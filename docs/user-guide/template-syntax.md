# 模板语法

::: v-pre
在 MCP 服务的自定义工具（参数化 SQL）和 Prompt 中，可以使用模板语法动态生成 SQL 或文本内容。

## 基本语法

使用 `{{参数名}}` 作为占位符，运行时替换为实际值。

参数名可包含中文等文字、数字、下划线和英文句点。名称内部不能有空格或连字符。模板中的名称应与参数列表保持一致。下面的查询在传入班次时按班次筛选。

```sql
SELECT production_line, SUM(unit_count)
FROM inspections
{{#where}}
  {{#if 班次}}AND shift_no = {{班次}}{{/if}}
{{/where}}
GROUP BY production_line
```

点击 **提取参数** 添加“班次”，再用 **测试渲染** 查看传入不同班次的效果。在 SQL 和 Prompt 编辑器中，输入 `{{` 和名称开头即可补全已有变量。

单个参数也可以直接放入查询条件。

```sql
SELECT * FROM users WHERE id = {{userId}}
```

当 `userId` = `123` 时，SQL 模式渲染为（参数绑定，防 SQL 注入）：

```sql
SELECT * FROM users WHERE id = ?
```

## 参数类型

| 类型 | 说明 | 示例 |
|------|------|------|
| String | 字符串 | `'华东'` |
| Number | 数值 | `42` |
| Boolean | 布尔 | `true` / `false` |
| DateTime | 日期时间（ISO 8601） | `2026-08-14T10:00:00` |
| Array | 数组 | `[1, 2, 3]` |

SQL 模式下，参数值通过 JDBC 参数绑定执行，不会被拼进 SQL 文本：

- **执行**：`{{var}}` 转为 `?` 占位符 + 一条参数绑定；数组展开为多个 `?`；引号、反斜杠等字符由 JDBC 驱动处理，无需也不应手工转义。
- **预览（测试渲染）**：为了便于阅读和复制，会把绑定值内联成 SQL 字面量展示（字符串加引号且内部 `'` 转义为 `''`，纯数字字符串裸输出，null → `NULL`，数组逐元素展开）。预览 SQL 仅用于展示，不会被执行，也不保证跨数据库方言可执行。

SQL 模板中，直接绑定的数组至少需要一个元素。如果空列表表示跳过筛选，可将整个条件放在 `{{#if ids}} AND id IN ({{ids}}){{/if}}` 中。

## 变量语法

### 安全变量 `{{var}}`

- **SQL 模式**：转为 `?` 占位符 + 参数绑定，防止 SQL 注入（推荐用于值）
- **文本模式**（Prompt）：直接替换为字符串；无值 → 空字符串

### 原始变量 `{{{var}}}`

直接内联到输出文本，不做参数绑定。仅用于无法参数化的 SQL 标识符（表名、列名等）：

```sql
SELECT * FROM {{{tableName}}}
```

> [!WARNING]
> `{{{var}}}` 在预览和执行时都会原样拼入 SQL 文本，不经过参数绑定。只能用于表名、列名等可信标识符，不要用于用户输入的值。

### 默认值 `{{var:default}}`

参数无值时使用默认值：

```sql
LIMIT {{limit:100}}
```

## 系统内置参数

在参数化 SQL 和 Prompt 模板中，支持使用以 `_` 开头的内置系统参数，运行时由服务端自动注入（无需在参数列表中定义，LLM 也无法干预）：

| 系统参数 | 说明 | 示例 |
| :--- | :--- | :--- |
| `{{_user.id}}` | 当前调用者的用户 ID | `usr_0194a2b3...` |
| `{{_user.name}}` | 当前调用者的用户名 / 账号 | `admin` |
| `{{_user.display_name}}` | 当前调用者的显示名称 | `张三` |
| `{{_now}}` | 当前日期时间（`yyyy-MM-dd HH:mm:ss`） | `2026-08-22 15:30:00` |
| `{{_date}}` | 当前日期（`yyyy-MM-dd`） | `2026-08-22` |

**使用示例：**
```sql
SELECT * FROM orders
WHERE owner_id = {{_user.id}}
  AND created_at <= {{_now}}
```

> [!TIP]
> - 系统参数同样支持默认值语法，如 `{{_user.id:anonymous}}`。在没有用户上下文的系统任务中会使用默认值。
> - 外部客户端用服务密钥调用 MCP 服务时，服务密钥不代表任何用户：读取 `_user.*` 的工具或 Prompt（带默认值的写法也一样）会被拒绝，返回 `USER_IDENTITY_REQUIRED`。`_now`、`_date` 不受影响。需要区分「谁在调用」时，把人作为显式工具参数传入。
> - 在 SQL 编辑器中键入 `{{_` 会自动触发系统参数代码补全。

## 条件渲染

`{{#if 参数名}}...{{/if}}` 根据参数是否有值决定是否渲染。参数缺失、为 `null`、空字符串或空数组时跳过正文。`0` 和 `false` 会保留。条件可以嵌套，内层条件仅在外层成立时生效。

```sql
SELECT * FROM products
WHERE 1=1
{{#if categoryId}}AND category_id = {{categoryId}}{{/if}}
```

当 `categoryId` 未传值时渲染为：

```sql
SELECT * FROM products
WHERE 1=1
```

## 智能 WHERE

`{{#where}}...{{/where}}`（仅 SQL 模式生效）：块内全部条件被跳过时整块消失；有内容时自动添加 `WHERE` 前缀并裁剪开头的 `AND` / `OR`：

```sql
SELECT * FROM orders
{{#where}}
{{#if status}}AND status = {{status}}{{/if}}
{{#if minPrice}}AND price >= {{minPrice}}{{/if}}
{{/where}}
```

当 `status` 未传值、`minPrice` = `100` 时渲染为：

```sql
SELECT * FROM orders
WHERE price >= ?
```

## 转义

`\{{` 输出字面量 `{{`。

## Prompt 模板

Prompt 模板使用文本模式渲染，语法相同：

```
你是一个数据分析助手。
请分析 {{tableName}} 表的数据：
{{#if focusFields}}
重点关注字段：{{focusFields}}
{{/if}}
```

## 注意事项

- 参数名区分大小写
- 参数缺失不报错，等同于 null
- 可在 Tool 编辑器中点击「测试渲染」验证模板效果
:::
