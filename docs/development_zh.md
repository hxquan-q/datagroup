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
    docker run -d --name dati-es-dev -p 127.0.0.1:9200:9200 \
      -e "discovery.type=single-node" \
      -e "xpack.security.enabled=false" \
      -e "ES_JAVA_OPTS=-Xms512m -Xmx512m" \
      elasticsearch:9.5.5
    ```
  - 需要中文词级分词：使用已预置 IK 插件的镜像（与 `docker-compose.yml` 默认保持一致），并在启动后端时注入分析器配置：
    ```bash
    docker run -d --name dati-es-dev -p 127.0.0.1:9200:9200 \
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
打包后的默认 profile 是 `prod`。`backend/app/pom.xml` 为 `mvn -pl app spring-boot:run` 设置了 `spring-boot.run.profiles=dev`，所以下面的命令行启动无需额外参数就是 `dev`；在 IDE 中直接运行 `com.dati.DatIApplication` 需要设置 `SPRING_PROFILES_ACTIVE=dev`。若要让 `spring-boot:run` 使用其他 profile，传入 `-Dspring-boot.run.profiles=prod`，该 Maven 属性会覆盖 `SPRING_PROFILES_ACTIVE`。

`dev` profile 提供：
- **PostgreSQL 元数据库**：默认连接 `jdbc:postgresql://127.0.0.1:5432/dati`，用户名为 `dati`，无默认密码。启动时 Flyway 执行迁移，Hibernate 验证表结构。自动化测试使用内存 H2。
- **接口文档（Swagger）**：默认开启，访问地址 `http://localhost:8085/swagger-ui.html`。
- **安全与管理员**：未设置 `JWT_SECRET` 时，`application-dev.yaml` 为每个进程生成随机 `JWT_SECRET`，因此本地 token 重启后失效；需要跨重启保留登录时自行设置 `JWT_SECRET`。`prod` 等其他 profile 启动时必须提供 `JWT_SECRET`。所有 profile 都拒绝本仓库历史上公开过的示例密钥。`ADMIN_USERS`（默认 `admin`）只用于空库首次启动创建首个管理员，或库里已有账号但没有管理员时提升其中的账号一次；库内已有管理员后以数据库中的角色为准。
- **凭据加密密钥**：数据源密码和 MCP 服务密钥使用由 `DATI_ENCRYPTION_KEY` 派生的密钥加密；未设置该变量时读取 `DATI_ENCRYPTION_KEY_FILE` 指向的文件（首次使用时自动生成）。`mvn -pl app spring-boot:run` 把 `DATI_ENCRYPTION_KEY_FILE` 设为 `${project.basedir}/db/.encryption-key`，即 `backend/app/db/.encryption-key`。IDE 启动需要设置这两个变量之一，并同时设置 `SPRING_PROFILES_ACTIVE=dev`。应用在 Flyway 迁移之前会先解密已有密文，密钥不匹配时拒绝启动。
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
在仓库根目录的 `.env` 中设置 `POSTGRES_PASSWORD`，然后运行 `docker compose up -d --wait postgres`。Compose 会校验整份 `.env` 里的必填变量，即使只启动 `postgres`，也要先填好 `JWT_SECRET`、`DATI_ENCRYPTION_KEY`、`ADMIN_PASSWORD` 与 `SPRING_ELASTICSEARCH_PASSWORD`，或按 README 的准备 `.env` 步骤执行。在 Maven 或 IDE 进程环境中将 `SPRING_DATASOURCE_PASSWORD` 设置为相同的密码；Maven 不会自动读取 Compose 的 `.env`。如需通过界面或 API 登录，在后端进程环境中设置 `ADMIN_PASSWORD`，以便首次启动时初始化管理员。

- **IDE 启动**：运行 `com.dati.DatIApplication` 主类，并设置 `SPRING_PROFILES_ACTIVE=dev` 和 `DATI_ENCRYPTION_KEY_FILE`（指向 `backend/app/db/.encryption-key`），或改设 `DATI_ENCRYPTION_KEY`。
- **命令行启动**：
  ```bash
  mvn -DskipTests install
  cd backend
  mvn -pl app spring-boot:run
  ```
启动后访问 `http://localhost:8085/actuator/health`；仅 Elasticsearch 模式会报告 Elasticsearch 健康状态。

#### 已有本地开发库的迁移
加密密钥不再回退到 `JWT_SECRET`，也不再使用隐含的相对路径：
- 以前未设置 `JWT_SECRET`、按命令行启动过的开发库，密钥文件在 `backend/app/backend/app/db/.encryption-key`（相对插件的工作目录 `backend/app`）。先把它复制到 `backend/app/db/.encryption-key` 再启动新版本。
- 以前设置过 `JWT_SECRET`（例如通过 source `.env`）的开发库，把该原值填入 `DATI_ENCRYPTION_KEY`，已有密文即可继续解密；之后可以更换 `JWT_SECRET`。
- 已导出的空 `JWT_SECRET` 也会被当作一个值；取消该变量才能使用 dev profile 的随机默认值。e2e 辅助脚本会取消从 `.env` 读到的空值。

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

从仓库根目录执行。Java 21、Maven、Python 3、Node.js 24 和锁定版本的 pnpm 是完整检查的前提。前端布局测试还需要 Playwright 对应的 Chromium，见[浏览器验收](architecture/frontend-layout-rollout.md#自动检查)。

```bash
python3 scripts/set-version.py --check
mvn -B package
pnpm --dir frontend install --frozen-lockfile
pnpm --dir frontend api:types --check
pnpm --dir frontend lint
pnpm --dir frontend format:check
pnpm --dir frontend test
pnpm --dir frontend build
pnpm --dir frontend test:layout
```

MySQL 集成测试使用一次性空库。CI 和发布流程在全新的 MySQL 服务上执行 `bash scripts/prepare-test-mysql.sh`，用普通测试账号创建样例表，在容器内单独为站内问数创建只读账号。手动复验时沿用 `.github/workflows/ci.yml` 的服务和环境变量，把 `GITHUB_ENV` 指向私有临时文件，将文件中的 JDBC 地址和只读口令作为环境变量传给 Maven。每个容器只初始化一次，用完销毁，切勿指向业务库。

接口修改先跑下面的定向测试。它使用隔离的 H2 和 MockMvc，在应用中启用 SpringDoc，无需启动开发服务。测试先生成实际契约，再按 JSON 结构对比文档，并检查技能快照逐字节一致。只有确认接口变化符合预期后，才执行同步命令。

```bash
mvn -B -pl backend/app -am -Dtest=OpenApiContractTest -Dsurefire.failIfNoSpecifiedTests=false test
```

确认后用同一份输出刷新文档、dati-ops 和前端类型，再复跑上面的定向测试和前端检查。

```bash
bash scripts/fetch-openapi.sh backend/app/target/openapi.json
git diff -- docs/api/openapi.json skills/dati-ops/openapi.json frontend/src/api/openapi.types.ts
```

不传文件时，脚本从开发服务的 `/v3/api-docs` 读取，默认端口为 8085，可用 `XIAOAI_API_DOCS_URL` 指定地址。生产环境保持文档端点关闭。若接口有手写类型或请求转换，另行核对 `frontend/src/api` 中的调用方。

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
   - 本地 `dev` 环境需要配置 `ADMIN_PASSWORD`（以及可选的 `ADMIN_USERS`）才会在空库上初始化首个管理员；平台不提供自行创建账号的入口，账号由管理员在「人员与权限」中新建或通过 Excel 导入。
2. **JSON 命名风格**
   - 后端 Dev 环境全局启用 `SNAKE_CASE` 蛇形命名策略。新增 Controller / DTO 时请保持字段为驼峰（代码），前后端交互自动转为蛇形下划线。
