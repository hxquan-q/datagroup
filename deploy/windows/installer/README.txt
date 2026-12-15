XIAOAI Windows Server 一键部署包
================================

适用环境
- Windows Server 2016 / 2019 / 2022 / 2025（64 位，桌面体验）
- 建议内存 4 GB 及以上，预留 2 GB 以上磁盘空间
- 公网 IP 或已解析域名；云服务器需在安全组放行所选访问端口（默认 TCP 80）

一键部署
1. 把整个压缩包解压到服务器本地目录（例如 D:\xiaoai-package），请先完整解压。
2. 双击 deploy.cmd，在权限提示中点击“是”。
3. 确认“公网 IP / 域名”和“访问端口”（默认 80）。管理员密码默认随机生成，可直接使用，也可自行填写或点击“重新生成”。
4. 点击“一键部署”，等待进度完成。首次部署约 3-8 分钟，取决于服务器磁盘速度。
5. 在完成窗口记录访问地址、管理员账号和密码，使用 Edge / Chrome 等现代浏览器打开访问地址即可登录使用。

安装内容
- 程序目录：默认 C:\XIAOAI（可在“高级选项”修改安装目录、PostgreSQL 端口和 Java 内存；安装目录需为英文路径且不含空格）
- 内置依赖：Java 21 运行时、PostgreSQL 17、NSSM 服务管理器、XIAOAI 应用包（已包含前端与使用文档）
- Windows 服务：XIAOAI（应用）、XIAOAIPostgresql（数据库），均设置为开机自动启动
- 数据目录：C:\XIAOAI\data\postgres；应用日志：C:\XIAOAI\logs\app.log、app-error.log（NSSM 按 10 MB 轮转）；启停日志：C:\XIAOAI\logs\start.log、deploy.log；数据库日志：C:\XIAOAI\data\postgres\log\postgresql-YYYY-MM-DD.log
- 配置文件：C:\XIAOAI\config\deployment.json（含数据库密码、JWT 密钥和登录密码，目录权限仅管理员、SYSTEM 与服务账号可读）
- 搜索模式：内置检索（embedded），免 Elasticsearch 部署

日常管理
- 部署完成后安装目录会生成 manage.cmd，双击可启动、停止、重启服务、打开网页、查看日志目录或卸载。
- 一键启动：双击安装目录下的 start.cmd，后台静默运行（无控制台窗口），自动启动 XIAOAIPostgresql 与 XIAOAI 服务并等待健康检查，结果写入 C:\XIAOAI\logs\start.log。
- 也可在“Windows 服务”中管理 XIAOAI 与 XIAOAIPostgresql。
- 更新版本或修改公网地址/端口：解压新部署包后双击 deploy.cmd，安装目录保持 C:\XIAOAI，程序会识别已有部署并保留数据库与登录凭据，按提示更新即可。若已在控制台修改过管理员密码，更新后继续使用新密码。
- 卸载：运行安装目录的 manage.cmd，点击“卸载服务...”。选择“是”删除整个安装目录和数据，选择“否”保留数据（之后可重新部署继续使用）。

备份建议
- 重要数据在 C:\XIAOAI\data\postgres 与 C:\XIAOAI\config\deployment.json；备份时请一并保留这两处。
- 数据库完整备份可在命令行执行（把密码替换为实际值）：
  C:\XIAOAI\runtime\postgresql\bin\pg_dump.exe -h 127.0.0.1 -p 5432 -U dati -Fc -f C:\backup\dati.dump dati

常见问题
- 防火墙：部署程序会自动添加 Windows 入站规则“XIAOAI HTTP (端口)”。使用云服务器时，请在云控制台安全组放行同一 TCP 端口。
- 端口占用：访问端口或 PostgreSQL 端口被占用时，程序会提示；在“高级选项”改用其他端口后重试。
- 管理员密码以首次部署写入数据库的值为准；登录后请在系统内修改密码。
- 模型服务：登录后在 XIAOAI 控制台配置可用的大模型服务，即可使用问数、助手与试玩台功能。
