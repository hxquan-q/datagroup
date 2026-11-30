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
开发环境默认激活 `spring.profiles.active=dev`，提供了以下零配置开发支持：
- **H2 文件数据库**：使用本地文件数据库（路径 `${user.dir}/db/dati`）持久化平台元数据，启动自动维护表结构（`ddl-auto: update`），**无需在本地安装 MySQL**。
- **H2 Web 控制台**：默认开启，访问路径 `http://localhost:8085/h2-console/dati`（JDBC URL: `jdbc:h2:file:./db/dati`，账号 `sa`，密码留空，直接点击「Connect」即可进入）。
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

2. **切换外部数据库（可选）**
   - 当前 `application-dev.yaml` 直接指定了 H2 驱动和 dialect。本地开发切换到 MySQL 或 PostgreSQL 时，请把 `spring.datasource.driver-class-name` 与 `spring.jpa.database-platform` 改为对应数据库的值。使用 `prod` profile 时，设置 `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD` 与 `SPRING_JPA_DATABASE_PLATFORM`。

3. **ES 交互调试日志（可选）**
   - 若需排查 ES 查询 DSL 或底层 HTTP 报文交互，可解开注释：
     ```yaml
     logging:
       level:
         org.apache.http.wire: DEBUG
     ```

### 启动后端服务
- **IDE 启动**：直接运行 `com.dati.DatIApplication` 主类即可。
- **命令行启动**：
  ```bash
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

---

## 注意点

1. **首次管理员初始化规则**
   - Docker Compose / 生产环境（`prod` profile）请在 `.env` 中配置 `ADMIN_PASSWORD`，首次启动时会自动初始化 `admin` 超级管理员账号。
   - 本地 `dev` 环境未配置 `ADMIN_PASSWORD` 时，首次访问使用用户名 `admin` 注册即可自动获得超级管理员权限（与 `ADMIN_USERS=admin` 一致）。
2. **JSON 命名风格**
   - 后端 Dev 环境全局启用 `SNAKE_CASE` 蛇形命名策略。新增 Controller / DTO 时请保持字段为驼峰（代码），前后端交互自动转为蛇形下划线。
