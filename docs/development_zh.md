# 本地开发指南（Development）

[English](development.md) | [简体中文](development_zh.md)

本文档用于指导 XIAOAI 系统的本地开发环境搭建与调试。

---

## 先决条件与依赖

### 基础环境
- **Java 21**
- **Maven 3.9+**
- **Node.js 24+** 与 **pnpm 12+**

### 语义检索引擎
- **内嵌（默认）**：`xiaoai.search.engine=embedded` 使用进程内索引，启动时从元数据库重建。运行应用或测试无需 Elasticsearch。
- **Elasticsearch（可选）**：启动前设置 `XIAOAI_SEARCH_ENGINE=elasticsearch` 或 `xiaoai.search.engine=elasticsearch`，使用 Elasticsearch 9.5.5 和 Elasticsearch 9.x Java Client。仓库提供的 Compose 编排显式选用此模式。
- **分词器（可配置，IK 非必需）**：语义索引的分词器类型通过 `XIAOAI_ELASTICSEARCH_INDEX_ANALYZER` / `XIAOAI_ELASTICSEARCH_SEARCH_ANALYZER` 配置，默认 `standard`（ES 内置，任何 ES 实例开箱即用）。中文词级分词可设为 `ik_max_word` / `ik_smart`（需 ES 安装 IK 插件）。
  - 分词器仅在 `semantic_search` 索引**首次创建**时生效。已有索引如需更改分词器配置，应安排索引重建。删除索引前需要准备数据恢复计划，因为删除会清除当前语义数据，下一次同步不保证恢复全部数据。
- **本地快速拉起**：
  - 默认（无需中文分词，官方镜像即可）：
    ```bash
    docker run -d --name dati-es-dev -p 9200:9200 \
      -e "discovery.type=single-node" \
      -e "xpack.security.enabled=false" \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" \
      elasticsearch:9.5.5
    ```
  - 需要中文词级分词：使用已预置 IK 插件的镜像（与 `docker-compose.yml` 默认保持一致），并在启动后端时注入分析器配置：
    ```bash
    docker run -d --name dati-es-dev -p 9200:9200 \
      -e "discovery.type=single-node" \
      -e "xpack.security.enabled=false" \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" \
      davyinsa/elasticsearch-ik:9.5.5
    
    XIAOAI_SEARCH_ENGINE=elasticsearch XIAOAI_ELASTICSEARCH_INDEX_ANALYZER=ik_max_word \
      XIAOAI_ELASTICSEARCH_SEARCH_ANALYZER=ik_smart \
      mvn -pl app spring-boot:run
    ```

---

## 后端启动与配置说明

### Dev Profile 默认提供的开箱即用配置
开发环境默认激活 `spring.profiles.active=dev`：
- **PostgreSQL 元数据库**：默认连接 `jdbc:postgresql://127.0.0.1:5432/dati`，用户名为 `dati`，无默认密码。启动时 Flyway 执行迁移，Hibernate 验证表结构。自动化测试使用内存 H2。
- **接口文档（Swagger）**：默认开启，访问地址 `http://localhost:8085/swagger-ui.html`。
- **安全与管理员**：`JWT_SECRET` 的默认值只存在于 `application-dev.yaml`（本地 token 重启后仍有效）；其他 profile 未注入 `JWT_SECRET` 会启动失败。管理员标识 `ADMIN_USERS` 默认为 `admin`。
- **MCP 端点**：`dati.mcp.endpoint-base-url` 自动推导为 `http://localhost:8085`。

### 启动前关键需要修改/确认的配置（`application-dev.yaml`）
在启动后端前，请根据您的本地环境检查 `backend/app/src/main/resources/application-dev.yaml`：

1. **Elasticsearch 连接与凭据（仅 Elasticsearch 模式）**
   ```yaml
   spring:
     elasticsearch:
       uris: ${SPRING_ELASTICSEARCH_URIS:http://localhost:9200}
       username: ${SPRING_ELASTICSEARCH_USERNAME:elastic}
       password: ${SPRING_ELASTICSEARCH_PASSWORD:}
   ```
   - **默认行为**：密码默认为空，配合上述免密模式拉起的 ES 容器，**无需修改任何配置直接启动**。

2. **覆盖元数据库连接配置（可选）**
   - 如果修改了 PostgreSQL 端口、库名或用户名，还需在后端进程环境中设置对应的 `SPRING_DATASOURCE_URL` 和 `SPRING_DATASOURCE_USERNAME`。

3. **ES 交互调试日志（可选）**
   - 若需排查 ES 查询 DSL 或底层 HTTP 报文交互，可解开注释：
     ```yaml
     logging:
       level:
         org.apache.http.wire: DEBUG
     ```

### 启动后端服务
在仓库根目录的 `.env` 中设置 `POSTGRES_PASSWORD`，然后运行 `docker compose up -d --wait postgres`。在 Maven 或 IDE 进程环境中将 `SPRING_DATASOURCE_PASSWORD` 设置为相同的密码；Maven 不会自动读取 Compose 的 `.env`。如需通过界面或 API 登录，在后端进程环境中设置 `ADMIN_PASSWORD`，以便首次启动时初始化管理员。

- **IDE 启动**：直接运行 `com.dati.DatIApplication` 主类即可。
- **命令行启动**：
  ```bash
  mvn -DskipTests install
  cd backend
  mvn -pl app spring-boot:run
  ```
启动后访问 `http://localhost:8085/actuator/health`；仅 Elasticsearch 模式会报告 Elasticsearch 健康状态。

---

## 前端与帮助文档启动

前端采用 Vue 3 + TypeScript + Vite 构建，并内嵌了基于 VitePress 的用户帮助中心：

```bash
cd frontend
pnpm install

# 启动前端控制台（端口 5173）
pnpm dev

# （可选）启动帮助中心文档服务（端口 5174）
pnpm docs:dev
```

- 前端开发服务器运行在 `http://localhost:5173`。
- **接口代理**：已自动将 `/v1`、`/api` 转发至本地后端 `http://localhost:8085`。
- **帮助文档联调**：页面顶部的「帮助文档」链接指向 `/docs`（反向代理至 `5174`）。若需本地编辑或预览帮助文档，保持 `pnpm docs:dev` 运行即可。
- **全量生产打包**：使用 `pnpm build:all`（先编译文档再打包前端）。

---

## 质量检查与接口契约同步

提交 PR 前建议运行以下标准化校验命令：

```bash
# 后端单元测试与切片测试（后端新功能遵循 TDD）
cd backend
mvn test

# 前端类型检查、Lint、格式校验、单元测试与生产构建
cd frontend
pnpm typecheck && pnpm lint && pnpm format:check && pnpm test && pnpm build

# 接口变更后同步 docs/api/openapi.json（需本地 8085 后端运行中）
./scripts/fetch-openapi.sh
```

### 本地 MCP 问数验收

用 Java 21、Maven 3.9+ 在仓库根目录运行，不要注入指向外部服务的配置：

```bash
mvn -pl backend/app -am -Dtest=McpMetricInputRecoveryTest -Dsurefire.failIfNoSpecifiedTests=false test
```

这是一个测试类的回归，不用预先启动应用。它用官方 Java MCP SDK 连到本机随机端口上的真实 Spring 服务，发布临时指标，并查询合成的内存 H2 数据。无需提供真实数据、现有服务地址或任何密钥。通过时，Maven 输出必须显示 `McpMetricInputRecoveryTest` 确实运行且零失败、零错误、零跳过；只看到 `BUILD SUCCESS` 不算通过。

按以下顺序看结果：

1. **连接与发现**：初始化命中已发布版本，工具列表包含 `inspect_metric`、`query_metric`，且标为只读；不是控制台草稿测试。
2. **查看定义并查询**：从 `inspect_metric` 取可复制示例。`query_metric` 的 `applied_defaults` 只说明实际使用的可选默认；定义的 `metric.grain` 不等于本次查询的时间分组，没应用时间分桶时 `time_grain` 为 `null`。读取结果列请以 `execution.results[].columns` 为准；合法空结果仍有列。
3. **缺参后修正**：省略必填日期应收到 `isError: true` 和 `PARAM_MISSING`。定义中的建议值不会代填，按示例显式传入后查询成功。
4. **来源恢复后重试**：测试停掉并重建自己的 H2 来源。不可用时应返回 `DATA_SOURCE_UNAVAILABLE`，不是成功空结果；恢复后，同一客户端重试原请求成功，不用重新发布。

工具错误码在 MCP 结果的 `_meta["datagroup/errorCode"]`，同时有可读提示。这条验收只证明合成 H2 上的普通只读问数，不证明真实数据口径、外部客户端可达性或 MySQL 时间分桶。远端上线后的握手和目录核验另见[外部 Agent 接入](user-guide/quickstart.md#在-agent-所在机器核验已发布服务)；那个检查不执行查询。

---

## 注意点

1. **首次管理员初始化规则**
   - Docker Compose / 生产环境（`prod` profile）请在 `.env` 中配置 `ADMIN_PASSWORD`，首次启动时会自动初始化 `admin` 超级管理员账号。
   - 本地 `dev` 环境未配置 `ADMIN_PASSWORD` 时，首次访问使用用户名 `admin` 注册即可自动获得超级管理员权限（与 `ADMIN_USERS=admin` 一致）。
2. **JSON 命名风格**
   - 后端 Dev 环境全局启用 `SNAKE_CASE` 蛇形命名策略。新增 Controller / DTO 时请保持字段为驼峰（代码），前后端交互自动转为蛇形下划线。
