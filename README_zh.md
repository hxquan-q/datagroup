# XIAOAI — 企业级智能问数与 MCP 语义治理平台

[English](README.md) | [简体中文](README_zh.md)

**XIAOAI（小爱智能问数平台）** 是面向企业业务数据库的智能问数与 [Model Context Protocol (MCP)](https://modelcontextprotocol.io/) 语义治理平台。系统将业务数据库发布为语义增强、权限隔离、基于不可变已发布快照运行的标准 MCP 服务，让内部 AI 对话与外部 MCP 客户端（Claude、Cursor 等）在受治理范围内安全查数和分析，而不是直接执行不受控的原始 SQL。

本仓库是基于上游开源项目 [DatI](https://github.com/yimindev/dati) 二次开发的独立下游项目；上游版权与许可信息见 [NOTICE](NOTICE) 和 [LICENSE](LICENSE)。

---

## 核心能力

- **受治理语义层**：按业务主题组织表范围，统一维护业务术语、字段别名、枚举值抽取、表关联关系、结构化指标口径、dbt 语义模型导入以及发布前校验断言。
- **快照化 MCP 发布**：基于标准 MCP Streamable HTTP（`POST /{code}/mcp`）对外发布服务，运行时严格读取已发布不可变快照，内置语义工具、参数化自定义 SQL 工具、Prompt 模板与近 15 日调用统计。
- **双 AI 能力架构（模型共用、行为隔离）**：
  - **体验对话（`/chat`）**：面向受治理 MCP 服务与指标口径的流式问答工作台，支持趋势图表、公式/Mermaid 渲染与会话历史管理。
  - **悬浮平台助手**：可拖动的右下角悬浮配置助手，支持查看数据源、解析表结构与外键、查看表关系、导入数据字典，并通过自然语言生成主题、术语、表关系、列说明及模型提供商/模型的受控变更提案（所有写操作均需界面确认后落库）。
  - **供应商 → 多模型统一管理**：统一管理 OpenAI 兼容模型提供商及其下属模型（连通测试、模型发现、默认模型、思考强度档位），体验对话与平台助手各自维护独立的行为配置。
- **多数据源接入**：支持 PostgreSQL、MySQL、MariaDB、ClickHouse、Doris、H2，凭据集中加密托管，SQL 经 JSqlParser AST 安全校验。
- **企业级安全与运维**：可插拔 JWT / API Key 认证、管理员与普通用户两级角色、按用户 / 用户组 / 全员授予主题可问数、列表静默过滤、数据范围隔离，以及网络访问与连通性自检设置。

---

## 系统架构与技术栈

系统采用 **前后端分离 + 后端模块化单体（DDD 分层：`domain` / `repository` / `server`）** 架构：

| 层级 | 组件与版本 | 职责 |
|---|---|---|
| **后端核心** | Java 21、Spring Boot 4.2.0、Spring Data JPA / JDBC | 模块化单体（`dati-core`、`dati-app`、`ext/auth-local`、`ext/auth-apikey`） |
| **MCP 与安全** | MCP Java SDK 2.2.0、JSqlParser 5.1、JJWT 0.12.6、Caffeine 3.1.8 | Streamable HTTP MCP 服务、SQL AST 校验、JWT 鉴权与内存缓存 |
| **检索与存储** | Elasticsearch 9.5.5、PostgreSQL 17（默认元数据库）、H2（可选轻量元数据库） | 语义检索索引与平台元数据存储 |
| **契约与导入** | SpringDoc OpenAPI 3.1.1、Apache POI、Victools JSON Schema 4.38 | OpenAPI 文档生成、Excel/数据字典导入、工具 Schema 生成 |
| **前端核心** | Vue 3.5、TypeScript 5.9、Vite 8.4、pnpm 12（Node >= 24） | 响应式管理控制台与对话工作台 |
| **UI 与状态** | Element Plus 2.14、Tailwind CSS 4.3、Reka UI 2.12、Lucide Vue、Pinia 4.1、TanStack Vue Query 5 | 设计系统、状态管理、请求缓存、Vue Router 5.5、Vue I18n 11（中英双语） |
| **AI 与可视化** | Vercel AI SDK 7、`vue-stream-markdown`（Shiki / KaTeX / Mermaid）、ECharts 6、Vue Flow + ELKjs、CodeMirror 6 | 流式 Markdown/图表渲染、表关系图、SQL 与模板编辑器 |

---

## 仓库目录结构

```text
datagroup/
├── backend/
│   ├── core/               # 核心领域模型、服务、JPA/ES 仓储、REST 与 MCP 控制器
│   ├── app/                # Spring Boot 启动模块（默认端口 8085）
│   └── ext/
│       ├── auth-local/     # 本地账号 + JWT 认证扩展
│       └── auth-apikey/    # API Key 认证扩展
├── frontend/               # Vue 3 + Vite + TypeScript 控制台（开发端口 5173）
├── docs/
│   ├── architecture/       # 模块与 AI 子系统架构文档
│   ├── user-guide/         # 中英双语 VitePress 用户帮助中心
│   └── api/openapi.json    # 生成的 OpenAPI 接口契约
├── e2e-tests/              # HTTP 集成与接口行为测试用例
├── examples/               # 端到端实战案例（AdventureWorks DW、家庭记账）
├── skills/                 # Agent Skill 定义（dati-ops）
├── scripts/                # OpenAPI 同步与版本号更新脚本
├── docker-compose.yml      # 单机编排（XIAOAI + PostgreSQL + Elasticsearch）
└── AGENTS.md               # 工程规范、TDD 要求与设计系统约定
```

---

## 快速开始（Docker Compose）

```bash
git clone https://github.com/hxquan-q/datagroup.git
cd datagroup
cp .env.example .env
# 在 .env 中配置 POSTGRES_PASSWORD、JWT_SECRET、DATI_ENCRYPTION_KEY、ADMIN_PASSWORD 与 SPRING_ELASTICSEARCH_PASSWORD
docker compose up -d --build
```

启动后访问 `http://localhost:8085`，使用用户名 `admin` 与 `.env` 中配置的 `ADMIN_PASSWORD` 登录（全新空库启动时会自动初始化该管理员账号）。生产配置、外接 MySQL/PostgreSQL 及运维排障见 [服务器部署手册](docs/deployment_zh.md)。

---

## 本地开发与质量门禁

环境要求：**Java 21**、**Maven 3.9+**、**Node.js 24+**、**pnpm 12+**。语义检索默认使用 `embedded`，无需 Elasticsearch 服务；设置 `XIAOAI_SEARCH_ENGINE=elasticsearch` 可使用 Elasticsearch 9.5.5。详见 [本地开发指南](docs/development_zh.md)。

```bash
# 后端：按上文准备 .env；保留默认的 PostgreSQL 宿主机端口、库名和用户名
docker compose up -d --wait postgres
mvn -DskipTests install                   # 首次启动前从仓库根目录安装 Maven 多模块依赖
cd backend
mvn test                                  # 使用内存 H2
# 在提示符处输入 .env 中设置的 POSTGRES_PASSWORD
read -rsp 'PostgreSQL password: ' SPRING_DATASOURCE_PASSWORD; echo
export SPRING_DATASOURCE_PASSWORD
mvn -pl app spring-boot:run

# 前端：安装依赖 / 启动开发服务（端口 5173）/ 质量检查
cd frontend
pnpm install
pnpm dev
pnpm typecheck && pnpm lint && pnpm format:check && pnpm test && pnpm build

# 同步 OpenAPI 契约（需本地 8085 后端运行中）
./scripts/fetch-openapi.sh
```

---

## 文档导航

| 文档 | 说明 |
|---|---|
| [本地开发指南](docs/development_zh.md) | 环境准备、Dev 默认配置、前后端启动与测试规范 |
| [服务器部署手册](docs/deployment_zh.md) | 生产架构组成、Docker Compose 部署与运维排障 |
| [Windows Server 一键部署包](deploy/windows/README.md) | 内置 Java 21 与 PostgreSQL 17 的可视化部署包构建与说明 |
| [架构总览](docs/architecture/overview_zh.md) | 系统分层架构、核心模块索引与接口约定 |
| [AI 助手架构说明](docs/architecture/assistant.md) | 双模式 AI 架构、供应商→多模型目录与受控提案机制 |
| [用户帮助中心](docs/user-guide/index.md) | VitePress 中英双语使用手册（快速上手、助手对话、模板语法、FAQ） |
| [API 接口契约](docs/api/openapi.json) | 供前端类型生成与 E2E 测试工具链使用的 OpenAPI 3 契约 |
| [扩展开发指南](docs/extension-guide.md) | 自定义认证与平台扩展开发说明 |
| [工程与 AI 编码规范](AGENTS.md) | 后端 TDD、DDD 分层、前端规范与设计系统标准 |

### 实战案例与 Agent Skills

- [企业级零售 BI 分析 (AdventureWorks DW)](examples/adventureworks-dw/README.md)
- [家庭共享记账助手](examples/family-finance/README.md)
- [dati-ops](skills/dati-ops/SKILL.md)：通过 HTTP API 完成平台配置与操作
- [e2e-tester](.agents/skills/e2e-tester/SKILL.md)：E2E HTTP 集成测试与 API 行为验证

---

## 版权与许可

XIAOAI / 小爱智能问数平台是 DatI 的独立下游衍生项目。

- 上游项目：[yimindev/dati](https://github.com/yimindev/dati)
- 上游版权：`Copyright 2026 DatI Contributors`
- 下游修改版权：`Copyright 2026 XIAOAI Contributors`
- 许可证：[Apache License 2.0](LICENSE)

完整的归属声明见 [NOTICE](NOTICE)。使用 XIAOAI 名称或标识不代表上游 DatI 项目或其贡献者的认可或隶属关系。
