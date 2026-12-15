# XIAOAI Windows Server 一键部署包

面向具备公网 IP 的 Windows Server 单机部署：解压后双击 `deploy.cmd`，在可视化窗口中确认公网地址与端口，即可完成 Java 21、PostgreSQL 17、XIAOAI 应用服务、Windows 防火墙与开机自启动的全部配置。

## 目标环境

- Windows Server 2016 / 2019 / 2022 / 2025，64 位桌面体验版，Windows PowerShell 5.1。
- 部署需要管理员权限；安装包会把应用与 PostgreSQL 注册为两个 Windows 服务。
- 单机部署使用内置检索 `embedded`，免 Elasticsearch、免额外配置数据库连接；在 Edge / Chrome 等现代浏览器访问控制台。

## 部署包内容

```
xiaoai-windows-server-<version>/
├── deploy.cmd                         # 双击启动可视化一键部署
├── README.txt                         # 给部署人员的使用说明
├── package-manifest.json              # 版本、提交号与依赖清单
├── app/dati-app-<version>.jar         # standalone 应用包（前端、帮助文档、后端）
├── deps/OpenJDK21...zip               # Eclipse Temurin JRE 21 Windows x64
├── deps/postgresql-17.6-1-windows-x64-binaries.zip  # PostgreSQL 17 Windows x64
├── tools/nssm.exe                     # NSSM 2.24 服务管理器（含原始 README）
└── scripts/
    ├── Common.ps1                     # 公共函数：校验、密钥、YAML、ACL、健康检查
    ├── Deploy-Core.ps1                # 安装/更新核心流程
    ├── Deploy-GUI.ps1                 # WinForms 可视化部署窗口
    ├── Manage-Core.ps1                # 启动/停止/重启/卸载
    ├── Manage-GUI.ps1                 # 安装后的服务管理窗口
    ├── Start-Silent.ps1               # 后台静默启动脚本
    ├── start.cmd                      # 部署完成后复制到安装目录的静默启动入口
    └── manage.cmd                     # 部署完成后复制到安装目录
```

依赖版本和 SHA256 固定在 [deps.env](deps.env)，打包脚本下载时逐项校验。更新依赖时同步修改版本号、下载地址、文件名与 SHA256。NSSM 2.24 为公有领域软件，归档同时保存在 `vendor/nssm-2.24.zip`，打包时直接校验复用，避免上游站点限流影响构建；JRE 与 PostgreSQL 体积较大，首次构建下载后缓存在 `--cache` 目录。

## 安装后的目录

默认安装到 `C:\XIAOAI`（可在视觉界面的“高级选项”修改安装目录、PostgreSQL 端口和 Java 内存；安装目录使用英文路径且不含空格）：

```
C:\XIAOAI\
├── app\dati-app-<version>.jar
├── runtime\jre\                       # Java 21 运行时
├── runtime\postgresql\                # PostgreSQL 17
├── tools\nssm.exe
├── scripts\                           # 服务管理脚本
├── config\
│   ├── deployment.json                # 部署状态与密钥（仅 SYSTEM、管理员、NetworkService 可读）
│   └── application-prod.yaml          # Spring Boot 外部配置，工作目录自动加载
├── data\
│   ├── postgres\                      # 数据库文件与数据库日志
│   └── tmp\                           # JVM 临时目录
├── logs\app.log、app-error.log        # 应用日志（NSSM 按 10 MB 轮转）
├── logs\deploy.log、start.log         # 部署记录与后台静默启动记录
├── start.cmd                          # 后台静默一键启动服务
├── scripts\Start-Silent.ps1           # 静默启动逻辑
├── manage.cmd                         # 服务管理窗口
└── README.txt
```

`start.cmd` 通过隐藏窗口启动 PowerShell，自动提权后调用 `Manage-Core` 启动 PostgreSQL 与 XIAOAI 服务并等待健康检查，结果追加到 `logs\start.log`。`deploy.cmd` 与 `manage.cmd` 也使用隐藏窗口启动 WinForms 界面，桌面只保留可视窗口。两个 Windows 服务默认开机自启；应用与 PostgreSQL 日志分别由 NSSM 与 PostgreSQL 自身轮转。

## 部署流程

1. 校验管理员权限、64 位系统、输入项、端口占用与安装目录。
2. 创建目录并设置 ACL：程序目录授予 `NetworkService` 只读执行；`config` 移除继承并仅保留 SYSTEM、Administrators 与 `NetworkService` 只读；`data`、`logs` 授予 `NetworkService` 修改权限。
3. 释放 JRE 21 与 PostgreSQL 17 到 `runtime`（PostgreSQL 仅解压服务器运行所需的 `bin`、`lib`、`share`，跳过 pgAdmin 与文档，节省磁盘与解压时间），复制应用包、脚本与 NSSM。
4. 首次部署生成随机 JWT 密钥、数据库密码与管理员密码，写入仅管理员可读的 `deployment.json`。再次运行部署包时识别已有记录，保留数据库密码、JWT 密钥与登录凭据，仅更新程序与可编辑配置。
5. 以 `NetworkService` 身份注册并启动 PostgreSQL 服务 `XIAOAIPostgresql`，仅监听 `127.0.0.1`，初始化 `dati` 数据库。
6. 写入 `config\application-prod.yaml`，由 Spring Boot 工作目录外部配置覆盖打包默认值；NSSM 注册 `XIAOAI` 应用服务，指定 `--spring.profiles.active=prod --server.port=<端口>`，运行身份为 `NetworkService`。
7. 添加或刷新 Windows 防火墙入站规则 `XIAOAI HTTP (<端口>)`。
8. 等待 `/actuator/health` 返回 `UP`，首次部署调用 `/v1/auth/login` 验证管理员凭据；已完成部署的更新保留原账号并跳过登录验证。最后在完成窗口展示访问地址、账号与密码。

部署流程按组件幂等：中途失败后重试会沿用已生成的凭据与已初始化数据；更新版本或修改公网地址/端口时停止应用、更新配置并重启，数据库数据保持不变。更新完成后才写入新的部署状态，失败时保留原有状态记录；已完成部署的更新跳过初始管理员登录验证，已在控制台修改过的管理员密码继续生效。首次部署中途失败时状态标记为未完成，界面提示继续部署并允许更换安装目录。

## 构建部署包

构建机需要 bash、curl、unzip、zip、sha256sum、python3、Maven 3.9+、JDK 21、Node.js 24+ 与 pnpm 12+。

```bash
# 首次构建前安装前端与文档依赖
cd frontend
pnpm install --frozen-lockfile
cd ..

# 构建 standalone JAR 并生成部署包（默认输出 dist/windows）
deploy/windows/build-package.sh 0.14.0

# 复用已有 standalone JAR，跳过 Maven 构建
deploy/windows/build-package.sh 0.14.0 \
  --jar backend/app/target/dati-app-0.14.0.jar \
  --out dist/windows \
  --cache /path/to/windows-deps-cache
```

脚本会：

- 校验版本与根 `pom.xml` 一致。
- 使用 `mvn -B -DskipTests -Pstandalone package -pl app -am -f backend/pom.xml` 生成包含前端与用户帮助文档的 standalone JAR。
- 将依赖下载到缓存目录并校验 SHA256；重复构建直接复用缓存（NSSM 直接复用 `vendor` 归档）。
- 组装 `xiaoai-windows-server-<version>/` 目录结构，生成 `package-manifest.json`。
- 统一 Windows 文本编码：`.ps1` 使用 UTF-8 BOM + CRLF（Windows PowerShell 5.1 中文解析所需），`.txt` 使用 UTF-8 BOM + CRLF，`.cmd` 使用 ASCII + CRLF。
- 输出 `dist/windows/xiaoai-windows-server-<version>.zip` 与同名 `.sha256` 校验文件。

## 验证说明

- PowerShell 脚本已通过 PowerShell 解析器语法检查，公共函数在 PowerShell 7 下完成纯函数校验（密钥生成、地址与端口校验、YAML 引号转义、公网 URL 生成、安装目录校验、受管配置块幂等）。
- 运行时解压逻辑已在 Linux 容器中实测：JRE 归档正确展开到 `bin/java.exe`；PostgreSQL 归档按 `bin`、`lib`、`share` 筛选解压，跳过 pgAdmin 与文档，生成物包含 `bin/pg_ctl.exe` 且不含 pgAdmin。
- `Write-AppConfig` 生成的 `application-prod.yaml` 已在 Linux 容器中对照 PostgreSQL 17 验证：外部配置覆盖数据源、管理员账号、JWT 密钥、内置检索与 MCP 地址；应用启动后 Flyway 迁移、管理员初始化和 `/v1/auth/login` 返回 200。
- 部署包已实际构建并解包检查：清单路径齐全、`.ps1` 为 UTF-8 BOM + CRLF 且解析通过、`.cmd` 为 ASCII + CRLF、`README.txt` 为 UTF-8 BOM + CRLF。
- `start.cmd` 与 `Start-Silent.ps1` 已在 PowerShell 7 下通过语法解析与模拟启动测试：成功、启动失败、健康异常三条路径均正确写入 `logs\start.log` 并返回对应退出码；模拟部署确认安装目录生成 `start.cmd` 与 `scripts\Start-Silent.ps1`。
- Windows 服务注册、NSSM、ACL 与 WinForms 交互依赖真实 Windows 环境，发布前建议在一台 Windows Server 测试机执行一遍 `deploy.cmd`，核对健康检查、管理员登录、`start.cmd` 静默启动与 `manage.cmd` 的服务启停。
