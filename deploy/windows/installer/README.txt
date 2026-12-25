XIAOAI Windows Server 一键部署包
================================

适用环境
- Windows Server 2016 / 2019 / 2022 / 2025（64 位，桌面体验）
- 建议内存 4 GB 及以上，预留 2 GB 以上磁盘空间
- 公网 IP 或已解析域名；云服务器需在安全组放行所选访问端口（默认 TCP 80）

一键部署
1. 把整个压缩包解压到服务器本地目录（例如 D:\xiaoai-package），请先完整解压。
2. 双击 deploy.cmd，在权限提示中点击“是”。
3. 确认“公网 IP / 域名”和“访问端口”（默认 80）。管理员密码默认随机生成，可直接使用，也可自行填写（8-72 位不含空格的英文、数字和常见符号）或点击“重新生成”。
4. 点击“一键部署”，等待进度完成。首次部署约 3-8 分钟，取决于服务器磁盘速度。
5. 在完成窗口记录访问地址、管理员账号和密码，使用 Edge / Chrome 等现代浏览器打开访问地址即可登录使用。

安装内容
- 程序目录：默认 C:\XIAOAI（可在“高级选项”修改安装目录、PostgreSQL 端口和 Java 内存；安装目录需为英文路径且不含空格）
- 内置依赖：Java 21 运行时、PostgreSQL 17、NSSM 服务管理器、XIAOAI 应用包（已包含前端与使用文档）
- Windows 服务：XIAOAI（应用）、XIAOAIPostgresql（数据库），均设置为开机自动启动
- 数据目录：C:\XIAOAI\data\postgres；数据库备份：C:\XIAOAI\data\backups；日志落盘目录：C:\XIAOAI\data\spool；应用日志：C:\XIAOAI\logs\app.log、app-error.log（NSSM 按 10 MB 轮转）；启停日志：C:\XIAOAI\logs\start.log、deploy.log；数据库日志：C:\XIAOAI\data\postgres\log\postgresql-YYYY-MM-DD.log
- 配置文件：C:\XIAOAI\config 目录，含 deployment.json（数据库密码、JWT 密钥和登录密码）、application-prod.yaml 与 .encryption-key（加密密钥文件；服务只读取该文件，密钥不写入注册表）；目录权限仅管理员、SYSTEM 与服务账号可读
- 旧程序：C:\XIAOAI\app\previous\<版本>-<时间>\，保存上次部署成功的程序
- 搜索模式：内置检索（embedded），免 Elasticsearch 部署

日常管理
- 部署完成后安装目录会生成 manage.cmd，双击可启动、停止、重启服务、打开网页、查看日志目录或卸载。
- 一键启动：双击安装目录下的 start.cmd，后台静默运行（无控制台窗口），自动启动 XIAOAIPostgresql 与 XIAOAI 服务并等待健康检查，结果写入 C:\XIAOAI\logs\start.log。
- 也可在“Windows 服务”中管理 XIAOAI 与 XIAOAIPostgresql。
- 更新版本或修改公网地址/端口：解压新部署包后双击 deploy.cmd，安装目录保持 C:\XIAOAI，程序会识别已有部署并保留数据库与登录凭据，按提示更新即可。若已在控制台修改过管理员密码，更新后继续使用新密码。
- 更新时，部署程序先停止应用，在数据库已初始化的情况下用 pg_dump 自动备份到 C:\XIAOAI\data\backups\dati-pre-<新版本>-<时间>.dump；备份先写入 .partial 临时文件，成功后才改名为正式文件，失败会清理临时文件并中止更新，不覆盖现有程序和数据。若备份失败，部署程序会尝试重新启动更新前正在运行的 XIAOAI 服务。备份成功后才会替换程序，并把上次部署成功的程序保留到 C:\XIAOAI\app\previous\<版本>-<时间>\；服务启动参数指向新程序后旧程序才完成归档，升级中途失败不会让服务指向缺失的 jar。
- 卸载：运行安装目录的 manage.cmd，点击“卸载服务...”。选择“是”删除整个安装目录和数据，选择“否”保留数据（之后可重新部署继续使用）。

备份建议
- 备份时请保留整个 C:\XIAOAI\config 目录（含 deployment.json、application-prod.yaml 与 .encryption-key 加密密钥文件）以及 C:\XIAOAI\data\postgres（或整个 data 目录）。密钥文件丢失后，已保存的数据源密码和服务密钥无法解密。
- 升级前部署程序会自动把数据库备份到 C:\XIAOAI\data\backups；手工备份可在命令行执行（按提示输入 config\deployment.json 中的数据库密码）：
  C:\XIAOAI\runtime\postgresql\bin\pg_dump.exe -h 127.0.0.1 -p 5432 -U dati -Fc -f C:\backup\dati.dump dati

更新失败如何还原
- 升级失败时，原 deployment.json 不会被改写，上次部署成功的程序在 C:\XIAOAI\app\previous\<旧版本>-<时间>\，升级前的数据库备份在 C:\XIAOAI\data\backups\dati-pre-<新版本>-<时间>.dump。
- 还原前先校验备份文件完整（能列出对象清单才可用于还原；报错说明备份不完整，请勿使用）。在 PowerShell 中执行：
  & C:\XIAOAI\runtime\postgresql\bin\pg_restore.exe --list C:\XIAOAI\data\backups\dati-pre-<新版本>-<时间>.dump
- 只还原程序（数据库保留新版本数据；新版本只增加表、列和数据，旧程序可直接启动）：
  1. 在“Windows 服务”中停止 XIAOAI 服务，XIAOAIPostgresql 保持运行。
  2. 把 C:\XIAOAI\app\previous\<旧版本>-<时间>\dati-app-<旧版本>.jar 复制到 C:\XIAOAI\app\。
  3. 用管理员身份打开 PowerShell，把 XIAOAI 服务启动参数中的程序文件名换成旧版本（把 0.14.0 换成实际的旧版本号）：
     $nssm = 'C:\XIAOAI\tools\nssm.exe'
     $params = (& $nssm get XIAOAI AppParameters) -replace '-jar "[^"]+"', '-jar "C:\XIAOAI\app\dati-app-0.14.0.jar"'
     & $nssm set XIAOAI AppParameters $params
  4. 启动 XIAOAI 服务，打开 http://127.0.0.1:<访问端口>/actuator/health 确认返回 UP。
  也可以运行保留的旧版本部署包并保持安装目录不变，由部署程序把服务指向旧程序。
- 程序和数据都回到升级前（备份之后写入的数据会丢失）：
  1. 在“Windows 服务”中停止 XIAOAI 服务，XIAOAIPostgresql 保持运行。
  2. 按上面的步骤 2、3 换回旧程序，先不要启动 XIAOAI 服务。
  3. 用管理员身份打开 PowerShell，按提示输入数据库密码后恢复数据库：
     & C:\XIAOAI\runtime\postgresql\bin\pg_restore.exe -h 127.0.0.1 -p 5432 -U dati -d dati --clean --if-exists C:\XIAOAI\data\backups\dati-pre-<新版本>-<时间>.dump
  4. 启动 XIAOAI 服务并确认健康检查通过。
- 加密密钥文件保存在 C:\XIAOAI\config\.encryption-key，还原旧程序后继续使用；旧位置 backend\app\db\.encryption-key 保留不动。

常见问题
- 防火墙：部署程序会自动添加 Windows 入站规则“XIAOAI HTTP (端口)”。使用云服务器时，请在云控制台安全组放行同一 TCP 端口。
- 端口占用：访问端口或 PostgreSQL 端口被占用时，程序会提示；在“高级选项”改用其他端口后重试。
- 管理员密码以首次部署写入数据库的值为准；登录后请在系统内修改密码。
- 模型服务：登录后在 XIAOAI 控制台配置可用的大模型服务，即可使用问数、助手与试玩台功能。
