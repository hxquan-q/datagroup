# Core deployment routine for the XIAOAI Windows Server deployment package.
# Called by Deploy-GUI.ps1; also usable from a PowerShell console for diagnostics.

. (Join-Path $PSScriptRoot 'Common.ps1')

$script:AppServiceName = 'XIAOAI'
$script:PgServiceName = 'XIAOAIPostgresql'
$script:DbName = 'dati'
$script:DbUser = 'dati'

function Test-RuntimeMarker {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Version
    )
    $marker = Join-Path $Path '.version'
    if (-not (Test-Path -LiteralPath $marker)) { return $false }
    try {
        $value = [System.IO.File]::ReadAllText($marker, [System.Text.Encoding]::UTF8).Trim()
        return ($value -eq $Version)
    } catch {
        return $false
    }
}

function Write-ManagedBlock {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [Parameter(Mandatory = $true)][string]$StartMarker,
        [Parameter(Mandatory = $true)][string]$EndMarker,
        [Parameter(Mandatory = $true)][string]$Content
    )
    $outLines = @()
    if (Test-Path -LiteralPath $FilePath) {
        $inside = $false
        foreach ($line in [System.IO.File]::ReadAllLines($FilePath, [System.Text.Encoding]::UTF8)) {
            if ($line -eq $StartMarker) { $inside = $true; continue }
            if ($line -eq $EndMarker) { $inside = $false; continue }
            if (-not $inside) { $outLines += $line }
        }
    }
    while ($outLines.Count -gt 0 -and $outLines[$outLines.Count - 1] -eq '') {
        $outLines = @($outLines | Select-Object -First ($outLines.Count - 1))
    }
    if ($outLines.Count -gt 0) { $outLines += '' }
    $outLines += $StartMarker
    $outLines += @($Content.TrimEnd() -split "`r?`n")
    $outLines += $EndMarker
    Write-TextFile -Path $FilePath -Content (($outLines -join "`r`n") + "`r`n")
}

function Expand-RuntimeArchive {
    param(
        [Parameter(Mandatory = $true)][string]$Archive,
        [Parameter(Mandatory = $true)][string]$TargetDir,
        [Parameter(Mandatory = $true)][string]$MarkerRelative,
        [Parameter(Mandatory = $true)][string]$Description,
        [string[]]$IncludeRootDirs = @(),
        [scriptblock]$OnLog = $null
    )
    if (-not (Test-Path -LiteralPath $Archive)) {
        throw "部署包缺少依赖压缩包：$Archive"
    }
    $temp = $TargetDir + '.extracting'
    if (Test-Path -LiteralPath $temp) {
        Remove-Item -LiteralPath $temp -Recurse -Force
    }
    New-Item -ItemType Directory -Path $temp -Force | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    try {
        Write-DeployLog -Message "正在解压 $Description，请稍候..." -OnLog $OnLog
        if ($IncludeRootDirs.Count -gt 0) {
            $tempFull = [System.IO.Path]::GetFullPath($temp)
            $tempPrefix = $tempFull.TrimEnd([System.IO.Path]::DirectorySeparatorChar) + [System.IO.Path]::DirectorySeparatorChar
            $zip = [System.IO.Compression.ZipFile]::OpenRead($Archive)
            try {
                foreach ($entry in $zip.Entries) {
                    $entryName = $entry.FullName.Replace('\', '/')
                    $selected = $false
                    foreach ($rootDir in $IncludeRootDirs) {
                        if ($entryName -match ("(?i)^[^/]+/" + [regex]::Escape($rootDir) + "/")) {
                            $selected = $true
                            break
                        }
                    }
                    if (-not $selected) { continue }
                    if ($entryName.EndsWith('/')) { continue }
                    $relative = $entryName.Replace('/', [System.IO.Path]::DirectorySeparatorChar)
                    $destFull = [System.IO.Path]::GetFullPath([System.IO.Path]::Combine($tempFull, $relative))
                    if (-not $destFull.StartsWith($tempPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
                        throw "依赖压缩包包含无效路径：$($entry.FullName)"
                    }
                    $destParent = Split-Path -Parent $destFull
                    if (-not (Test-Path -LiteralPath $destParent)) {
                        New-Item -ItemType Directory -Path $destParent -Force | Out-Null
                    }
                    [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destFull, $true)
                }
            } finally {
                $zip.Dispose()
            }
        } else {
            [System.IO.Compression.ZipFile]::ExtractToDirectory($Archive, $temp)
        }
        $markerPath = $MarkerRelative.Replace('\', [System.IO.Path]::DirectorySeparatorChar)
        $root = $null
        if (Test-Path -LiteralPath (Join-Path $temp $markerPath)) {
            $root = $temp
        } else {
            $dirs = @(Get-ChildItem -LiteralPath $temp -Directory)
            if ($dirs.Count -eq 1 -and (Test-Path -LiteralPath (Join-Path $dirs[0].FullName $markerPath))) {
                $root = $dirs[0].FullName
            }
        }
        if ($null -eq $root) {
            throw "解压 $Description 后未找到 $MarkerRelative"
        }
        if (Test-Path -LiteralPath $TargetDir) {
            Remove-Item -LiteralPath $TargetDir -Recurse -Force
        }
        $parent = Split-Path -Parent $TargetDir
        if (-not (Test-Path -LiteralPath $parent)) {
            New-Item -ItemType Directory -Path $parent -Force | Out-Null
        }
        Move-Item -LiteralPath $root -Destination $TargetDir
        Write-DeployLog -Message "$Description 已就绪。" -OnLog $OnLog
    } finally {
        if (Test-Path -LiteralPath $temp) {
            Remove-Item -LiteralPath $temp -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}

function Stop-DeployService {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$Description,
        [int]$TimeoutSeconds = 60,
        [scriptblock]$OnLog = $null,
        [scriptblock]$OnPulse = $null
    )
    $svc = Get-ServiceSafe -Name $Name
    if ($null -eq $svc) { return }
    if ($svc.Status.ToString() -eq 'Stopped') { return }
    Write-DeployLog -Message "正在停止$Description服务 $Name..." -OnLog $OnLog
    $oldPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        Stop-Service -Name $Name -Force -ErrorAction Stop
    } catch {
        Write-DeployLog -Message ("停止服务 {0} 时返回：{1}" -f $Name, $_.Exception.Message) -OnLog $OnLog
    } finally {
        $ErrorActionPreference = $oldPref
    }
    if (-not (Wait-ServiceStatus -Name $Name -Target 'Stopped' -TimeoutSeconds $TimeoutSeconds -OnPulse $OnPulse)) {
        throw "服务 $Name 在 $TimeoutSeconds 秒内未停止，请先在 Windows 服务中结束该服务后重试"
    }
}

function Get-EncryptionKeyFilePath {
    param([Parameter(Mandatory = $true)][string]$InstallDir)
    return (Join-Path (Join-Path $InstallDir 'config') '.encryption-key')
}

function Get-LegacyEncryptionKeyFilePath {
    param([Parameter(Mandatory = $true)][string]$InstallDir)
    return (Join-Path (Join-Path (Join-Path (Join-Path $InstallDir 'backend') 'app') 'db') '.encryption-key')
}

function Resolve-EncryptionKeyFile {
    param(
        [Parameter(Mandatory = $true)][string]$InstallDir,
        [scriptblock]$OnLog = $null
    )
    $target = Get-EncryptionKeyFilePath -InstallDir $InstallDir
    if (Test-Path -LiteralPath $target) {
        Write-DeployLog -Message "保留现有加密密钥文件：$target" -OnLog $OnLog
        return $target
    }
    $legacy = Get-LegacyEncryptionKeyFilePath -InstallDir $InstallDir
    if (Test-Path -LiteralPath $legacy) {
        $configDir = Split-Path -Parent $target
        if (-not (Test-Path -LiteralPath $configDir)) {
            New-Item -ItemType Directory -Path $configDir -Force | Out-Null
        }
        Copy-Item -LiteralPath $legacy -Destination $target -Force
        Write-DeployLog -Message "已从旧位置复制加密密钥文件：$target" -OnLog $OnLog
        return $target
    }
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($bytes)
    } finally {
        $rng.Dispose()
    }
    Write-TextFile -Path $target -Content ([Convert]::ToBase64String($bytes))
    Write-DeployLog -Message "已生成新的加密密钥文件：$target" -OnLog $OnLog
    return $target
}

function Test-PreUpgradeBackupRequired {
    param(
        $ExistingState,
        [Parameter(Mandatory = $true)][string]$DataDir
    )
    if ($null -eq $ExistingState) { return $false }
    if (-not [bool](Get-PropertyValue $ExistingState 'completed' $true)) { return $false }
    return (Test-Path -LiteralPath (Join-Path (Join-Path $DataDir 'postgres') 'PG_VERSION'))
}

function Get-PreviousApplicationJarName {
    param($ExistingState)
    if ($null -eq $ExistingState) { return '' }
    if (-not [bool](Get-PropertyValue $ExistingState 'completed' $true)) { return '' }
    $version = [string](Get-PropertyValue $ExistingState 'version' '')
    $jarName = [string](Get-PropertyValue $ExistingState 'jarName' '')
    if (-not $jarName -and $version) {
        $jarName = "dati-app-$version.jar"
    }
    if (-not $version -or -not $jarName) { return '' }
    return $jarName
}

function New-PreviousApplicationDirectory {
    param(
        [Parameter(Mandatory = $true)][string]$InstallDir,
        [Parameter(Mandatory = $true)][string]$Version
    )
    $previousRoot = Join-Path (Join-Path $InstallDir 'app') 'previous'
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $name = "{0}-{1}" -f $Version, $stamp
    $targetDir = Join-Path $previousRoot $name
    $suffix = 2
    while (Test-Path -LiteralPath $targetDir) {
        $targetDir = Join-Path $previousRoot ("{0}-{1}" -f $name, $suffix)
        $suffix++
    }
    New-Item -ItemType Directory -Path $targetDir -Force | Out-Null
    return $targetDir
}

function Copy-PreviousApplication {
    param(
        [Parameter(Mandatory = $true)][string]$InstallDir,
        $ExistingState,
        [scriptblock]$OnLog = $null
    )
    $version = [string](Get-PropertyValue $ExistingState 'version' '')
    $jarName = Get-PreviousApplicationJarName -ExistingState $ExistingState
    if (-not $version -or -not $jarName) { return $null }
    $source = Join-Path (Join-Path $InstallDir 'app') $jarName
    if (-not (Test-Path -LiteralPath $source)) { return $null }
    $targetDir = New-PreviousApplicationDirectory -InstallDir $InstallDir -Version $version
    Copy-Item -LiteralPath $source -Destination (Join-Path $targetDir $jarName) -Force -ErrorAction Stop
    Write-DeployLog -Message "旧程序已备份到：$targetDir" -OnLog $OnLog
    return $targetDir
}

function Move-PreviousApplication {
    param(
        [Parameter(Mandatory = $true)][string]$InstallDir,
        $ExistingState,
        [scriptblock]$OnLog = $null
    )
    $version = [string](Get-PropertyValue $ExistingState 'version' '')
    $jarName = Get-PreviousApplicationJarName -ExistingState $ExistingState
    if (-not $version -or -not $jarName) { return $null }
    $source = Join-Path (Join-Path $InstallDir 'app') $jarName
    if (-not (Test-Path -LiteralPath $source)) { return $null }
    $targetDir = New-PreviousApplicationDirectory -InstallDir $InstallDir -Version $version
    Move-Item -LiteralPath $source -Destination (Join-Path $targetDir $jarName) -ErrorAction Stop
    Write-DeployLog -Message "旧程序已移到：$targetDir" -OnLog $OnLog
    return $targetDir
}

function Initialize-PreUpgradeBackup {
    param(
        [Parameter(Mandatory = $true)]$State,
        [Parameter(Mandatory = $true)][string]$DataDir
    )
    $pgDump = Join-Path ([string]$State.installDir) 'runtime\postgresql\bin\pg_dump.exe'
    if (-not (Test-Path -LiteralPath $pgDump)) {
        throw "升级前备份数据库失败：缺少 $pgDump"
    }
    $backupsDir = Join-Path $DataDir 'backups'
    try {
        if (-not (Test-Path -LiteralPath $backupsDir -PathType Container)) {
            if (Test-Path -LiteralPath $backupsDir) {
                throw '路径不是目录'
            }
            New-Item -ItemType Directory -Path $backupsDir -Force -ErrorAction Stop | Out-Null
        }
        $probe = Join-Path $backupsDir ('.write-test-' + [Guid]::NewGuid().ToString('N') + '.tmp')
        [System.IO.File]::WriteAllText($probe, '')
        Remove-Item -LiteralPath $probe -Force -ErrorAction Stop
    } catch {
        throw ("升级前备份数据库失败：备份目录不可写：{0}（{1}）" -f $backupsDir, $_.Exception.Message)
    }
    return [pscustomobject]@{
        PgDump = $pgDump
        BackupsDir = $backupsDir
    }
}

function Backup-DatabaseBeforeUpgrade {
    param(
        [Parameter(Mandatory = $true)]$State,
        [Parameter(Mandatory = $true)][string]$DataDir,
        [scriptblock]$OnLog = $null
    )
    $paths = Initialize-PreUpgradeBackup -State $State -DataDir $DataDir
    $pgDump = $paths.PgDump
    $backupsDir = $paths.BackupsDir
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $baseName = "dati-pre-{0}-{1}" -f ([string]$State.version), $stamp
    $target = Join-Path $backupsDir ($baseName + '.dump')
    $suffix = 2
    while ((Test-Path -LiteralPath $target) -or (Test-Path -LiteralPath ($target + '.partial'))) {
        $target = Join-Path $backupsDir ("{0}-{1}.dump" -f $baseName, $suffix)
        $suffix++
    }
    $partial = $target + '.partial'
    $oldPwd = $env:PGPASSWORD
    $env:PGPASSWORD = [string]$State.dbPassword
    try {
        Write-DeployLog -Message "升级前正在备份数据库到 $target ..." -OnLog $OnLog
        Invoke-NativeCommand -FilePath $pgDump -Arguments @('-h', '127.0.0.1', '-p', ([string]$State.dbPort), '-U', $script:DbUser, '-Fc', '-f', $partial, $script:DbName) -Description '升级前备份数据库' -OnLog $OnLog | Out-Null
        Move-Item -LiteralPath $partial -Destination $target -ErrorAction Stop
    } catch {
        if (Test-Path -LiteralPath $partial) {
            Remove-Item -LiteralPath $partial -Force -ErrorAction SilentlyContinue
        }
        throw
    } finally {
        if ($null -eq $oldPwd) {
            Remove-Item Env:\PGPASSWORD -ErrorAction SilentlyContinue
        } else {
            $env:PGPASSWORD = $oldPwd
        }
    }
    Write-DeployLog -Message "数据库备份完成：$target" -OnLog $OnLog
    return $target
}

function Write-AppConfig {
    param([Parameter(Mandatory = $true)]$State)
    $origin = Get-PublicOrigin -PublicHost ([string]$State.publicHost) -Port ([int]$State.httpPort)
    $dbUrl = "jdbc:postgresql://127.0.0.1:$($State.dbPort)/$($script:DbName)"
    $spoolDir = Join-Path (Join-Path ([string]$State.installDir) 'data') 'spool'
    $yaml = @"
# Generated by the XIAOAI Windows deployment package. Re-run the installer to update these values.
server:
  port: $($State.httpPort)

spring:
  datasource:
    url: $(ConvertTo-YamlQuoted $dbUrl)
    username: $(ConvertTo-YamlQuoted ([string]$State.dbUser))
    password: $(ConvertTo-YamlQuoted ([string]$State.dbPassword))
  jpa:
    database-platform: 'org.hibernate.dialect.PostgreSQLDialect'
  elasticsearch:
    uris: 'http://127.0.0.1:9200'
    username: 'elastic'
    password: 'unused'

auth:
  admin-users: $(ConvertTo-YamlQuoted ([string]$State.adminUser))
  admin-password: $(ConvertTo-YamlQuoted ([string]$State.adminPassword))
  jwt:
    secret: $(ConvertTo-YamlQuoted ([string]$State.jwtSecret))

xiaoai:
  search:
    engine: 'embedded'

dati:
  mcp:
    log-spool-dir: $(ConvertTo-YamlQuoted $spoolDir)
    endpoint-base-url: $(ConvertTo-YamlQuoted $origin)
    allowed-origins: $(ConvertTo-YamlQuoted $origin)
"@
    $configDir = Join-Path $State.installDir 'config'
    Write-TextFile -Path (Join-Path $configDir 'application-prod.yaml') -Content ($yaml + "`r`n")
}

function Initialize-Postgres {
    param(
        [Parameter(Mandatory = $true)]$State,
        [scriptblock]$OnLog = $null
    )
    $root = [string]$State.installDir
    $pgBin = Join-Path $root 'runtime\postgresql\bin'
    $pgData = Join-Path $root 'data\postgres'
    $pgVersionFile = Join-Path $pgData 'PG_VERSION'
    $initdb = Join-Path $pgBin 'initdb.exe'
    if (-not (Test-Path -LiteralPath $initdb)) {
        throw 'PostgreSQL 运行时不完整，缺少 initdb.exe'
    }
    if (-not (Test-Path -LiteralPath $pgVersionFile)) {
        if (Test-Path -LiteralPath $pgData) {
            Write-DeployLog -Message '检测到未完成的 PostgreSQL 数据目录，正在清理并重新初始化...' -OnLog $OnLog
            Remove-Item -LiteralPath $pgData -Recurse -Force
        }
        New-Item -ItemType Directory -Path $pgData -Force | Out-Null
        Grant-CurrentUserFullControl -Path $pgData
        $pwFile = Join-Path $State.installDir 'config\pg-init.pw'
        Write-TextFile -Path $pwFile -Content ([string]$State.dbPassword)
        try {
            Write-DeployLog -Message '正在初始化 PostgreSQL 数据目录...' -OnLog $OnLog
            Invoke-NativeCommand -FilePath $initdb -Arguments @('-D', $pgData, '-U', $script:DbUser, '-A', 'scram-sha-256', '-E', 'UTF8', '--locale=C', "--pwfile=$pwFile") -Description '初始化 PostgreSQL' -OnLog $OnLog | Out-Null
            Write-DeployLog -Message 'PostgreSQL 数据目录初始化完成。' -OnLog $OnLog
        } finally {
            if (Test-Path -LiteralPath $pwFile) {
                Remove-Item -LiteralPath $pwFile -Force -ErrorAction SilentlyContinue
            }
        }
    } else {
        Write-DeployLog -Message '检测到已有 PostgreSQL 数据，完整保留现有数据。' -OnLog $OnLog
    }
    $confFile = Join-Path $pgData 'postgresql.conf'
    $block = @"
listen_addresses = '127.0.0.1'
port = $($State.dbPort)
logging_collector = on
log_directory = 'log'
log_filename = 'postgresql-%Y-%m-%d.log'
log_rotation_age = 1d
log_rotation_size = 50MB
password_encryption = scram-sha-256
"@
    Write-ManagedBlock -FilePath $confFile -StartMarker '# >>> XIAOAI managed >>>' -EndMarker '# <<< XIAOAI managed <<<' -Content $block
    $logDir = Join-Path $pgData 'log'
    if (-not (Test-Path -LiteralPath $logDir)) {
        New-Item -ItemType Directory -Path $logDir -Force | Out-Null
    }
    $pgService = Get-ServiceSafe -Name $script:PgServiceName
    $pgRunning = ($null -ne $pgService -and $pgService.Status.ToString() -eq 'Running')
    if (-not $pgRunning) {
        Grant-ServiceModify -Path $pgData -FullControl -Recurse
        Grant-CurrentUserFullControl -Path $pgData -Recurse
    }

    if ($null -eq (Get-ServiceSafe -Name $script:PgServiceName)) {
        Write-DeployLog -Message '正在注册 PostgreSQL Windows 服务...' -OnLog $OnLog
        Invoke-NativeCommand -FilePath (Join-Path $pgBin 'pg_ctl.exe') -Arguments @('register', '-N', $script:PgServiceName, '-D', $pgData, '-S', 'auto', '-U', 'NT AUTHORITY\NetworkService') -Description '注册 PostgreSQL 服务' -OnLog $OnLog | Out-Null
    } else {
        Set-Service -Name $script:PgServiceName -StartupType Automatic -ErrorAction Stop
    }
}

function Start-PostgresService {
    param(
        [Parameter(Mandatory = $true)]$State,
        [scriptblock]$OnLog = $null,
        [scriptblock]$OnPulse = $null,
        [int]$TimeoutSeconds = 90
    )
    $pgBin = Join-Path ([string]$State.installDir) 'runtime\postgresql\bin'
    $pgIsReady = Join-Path $pgBin 'pg_isready.exe'
    $svc = Get-ServiceSafe -Name $script:PgServiceName
    if ($null -eq $svc) {
        throw "PostgreSQL 服务 $($script:PgServiceName) 尚未注册"
    }
    if ($svc.Status.ToString() -ne 'Running') {
        Write-DeployLog -Message '正在启动 PostgreSQL 服务...' -OnLog $OnLog
        Start-Service -Name $script:PgServiceName -ErrorAction Stop
    }
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ($true) {
        if ($null -ne $OnPulse) { & $OnPulse }
        $svc = Get-ServiceSafe -Name $script:PgServiceName
        if ($null -ne $svc -and $svc.Status.ToString() -eq 'Running') {
            $res = Invoke-NativeCommand -FilePath $pgIsReady -Arguments @('-h', '127.0.0.1', '-p', ([string]$State.dbPort), '-U', $script:DbUser) -Description '等待 PostgreSQL 就绪' -AllowFailure
            if ($res.ExitCode -eq 0) { return }
        }
        if ((Get-Date) -ge $deadline) {
            throw "PostgreSQL 在 $TimeoutSeconds 秒内未就绪，请查看 $($State.installDir)\data\postgres\log 下的日志"
        }
        Start-Sleep -Milliseconds 500
    }
}

function Initialize-Database {
    param(
        [Parameter(Mandatory = $true)]$State,
        [scriptblock]$OnLog = $null
    )
    $pgBin = Join-Path ([string]$State.installDir) 'runtime\postgresql\bin'
    $psql = Join-Path $pgBin 'psql.exe'
    $createdb = Join-Path $pgBin 'createdb.exe'
    $oldPwd = $env:PGPASSWORD
    $env:PGPASSWORD = [string]$State.dbPassword
    try {
        $query = "SELECT 1 FROM pg_database WHERE datname='$($script:DbName)'"
        $res = Invoke-NativeCommand -FilePath $psql -Arguments @('-h', '127.0.0.1', '-p', ([string]$State.dbPort), '-U', $script:DbUser, '-d', 'postgres', '-tA', '-c', $query) -Description '检查数据库' -OnLog $OnLog
        if ($res.Output.Trim() -ne '1') {
            Write-DeployLog -Message "正在创建数据库 $($script:DbName)..." -OnLog $OnLog
            Invoke-NativeCommand -FilePath $createdb -Arguments @('-h', '127.0.0.1', '-p', ([string]$State.dbPort), '-U', $script:DbUser, $script:DbName) -Description '创建数据库' -OnLog $OnLog | Out-Null
        }
    } finally {
        if ($null -eq $oldPwd) {
            Remove-Item Env:\PGPASSWORD -ErrorAction SilentlyContinue
        } else {
            $env:PGPASSWORD = $oldPwd
        }
    }
}

function Install-AppService {
    param(
        [Parameter(Mandatory = $true)]$State,
        [Parameter(Mandatory = $true)][string]$EncryptionKeyFile,
        [scriptblock]$OnLog = $null
    )
    $root = [string]$State.installDir
    $nssm = Join-Path $root 'tools\nssm.exe'
    $javaExe = Join-Path $root 'runtime\jre\bin\java.exe'
    $jarPath = Join-Path (Join-Path $root 'app') ([string]$State.jarName)
    if (-not (Test-Path -LiteralPath $nssm)) { throw "缺少服务管理程序：$nssm" }
    if (-not (Test-Path -LiteralPath $javaExe)) { throw 'Java 运行时不完整，缺少 java.exe' }
    if (-not (Test-Path -LiteralPath $jarPath)) { throw "缺少应用包：$jarPath" }

    if ($null -eq (Get-ServiceSafe -Name $script:AppServiceName)) {
        Write-DeployLog -Message '正在注册 XIAOAI 应用服务...' -OnLog $OnLog
        Invoke-NativeCommand -FilePath $nssm -Arguments @('install', $script:AppServiceName, $javaExe) -Description '注册应用服务' -OnLog $OnLog | Out-Null
    }

    $tmpDir = Join-Path $root 'data\tmp'
    $params = '-Xms256m -Xmx{0}m -Dfile.encoding=UTF-8 -Djava.io.tmpdir="{1}" -jar "{2}" --spring.profiles.active=prod --server.port={3}' -f ([int]$State.javaMemoryMb), $tmpDir, $jarPath, ([int]$State.httpPort)
    $settings = @(
        @('Application', $javaExe),
        @('AppDirectory', $root),
        @('AppParameters', $params),
        @('DisplayName', 'XIAOAI'),
        @('Description', 'XIAOAI Data Q&A Platform'),
        @('Start', 'SERVICE_AUTO_START'),
        @('ObjectName', 'NetworkService'),
        @('AppEnvironmentExtra', "DATI_ENCRYPTION_KEY_FILE=$EncryptionKeyFile"),
        @('DependOnService', $script:PgServiceName),
        @('AppStdout', (Join-Path $root 'logs\app.log')),
        @('AppStderr', (Join-Path $root 'logs\app-error.log')),
        @('AppRotateFiles', '1'),
        @('AppRotateOnline', '1'),
        @('AppRotateBytes', '10485760'),
        @('AppStdoutCreationDisposition', '4'),
        @('AppStderrCreationDisposition', '4'),
        @('AppExit', 'Default', 'Restart'),
        @('AppRestartDelay', '5000'),
        @('AppStopMethodConsole', '10000')
    )
    foreach ($setting in $settings) {
        $nssmArgs = @('set', $script:AppServiceName) + $setting
        Invoke-NativeCommand -FilePath $nssm -Arguments $nssmArgs -Description ("配置应用服务参数 " + $setting[0]) -OnLog $OnLog | Out-Null
    }
}

function Set-HttpFirewallRule {
    param(
        [Parameter(Mandatory = $true)][int]$Port,
        [string]$OldRuleName = '',
        [scriptblock]$OnLog = $null
    )
    $ruleName = "XIAOAI HTTP ($Port)"
    $hasNetFirewall = ($null -ne (Get-Command Get-NetFirewallRule -ErrorAction SilentlyContinue))
    if ($hasNetFirewall) {
        $existing = @(Get-NetFirewallRule -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -like 'XIAOAI HTTP (*' })
        foreach ($rule in $existing) {
            Remove-NetFirewallRule -Name $rule.Name -ErrorAction SilentlyContinue
        }
        Write-DeployLog -Message "正在配置 Windows 防火墙入站规则（TCP $Port）..." -OnLog $OnLog
        New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port -Action Allow -Profile Any -ErrorAction Stop | Out-Null
    } else {
        $oldPref = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            if ($OldRuleName) {
                & netsh.exe advfirewall firewall delete rule "name=$OldRuleName" | Out-Null
            }
            & netsh.exe advfirewall firewall delete rule "name=$ruleName" | Out-Null
            Write-DeployLog -Message "正在配置 Windows 防火墙入站规则（TCP $Port）..." -OnLog $OnLog
            & netsh.exe advfirewall firewall add rule "name=$ruleName" dir=in action=allow protocol=TCP "localport=$Port" | Out-Null
            if ($LASTEXITCODE -ne 0) { throw '添加 Windows 防火墙规则失败' }
        } finally {
            $ErrorActionPreference = $oldPref
        }
    }
    return $ruleName
}

function Invoke-XiaoaiDeploy {
    param(
        [Parameter(Mandatory = $true)]$Options,
        [scriptblock]$OnLog = $null,
        [scriptblock]$OnProgress = $null,
        [scriptblock]$OnPulse = $null
    )
    if ($null -eq $OnLog) {
        $OnLog = { param($line) Write-Host $line }
    }

    Send-Progress $OnProgress 3 '检查安装环境'
    if (-not (Test-IsAdministrator)) {
        throw '请以管理员身份运行部署程序'
    }
    if (-not [Environment]::Is64BitOperatingSystem) {
        throw 'XIAOAI Windows 部署包仅支持 64 位 Windows Server'
    }

    $packageRoot = [System.IO.Path]::GetFullPath([string]$Options.PackageRoot).TrimEnd('\')
    $installInput = ([string]$Options.InstallDir).Trim()
    if (-not (Test-ValidInstallPath $installInput)) {
        throw '安装目录需要使用英文路径且不含空格，例如 C:\XIAOAI'
    }
    $installDir = [System.IO.Path]::GetFullPath($installInput).TrimEnd('\')
    $windowsDir = [System.IO.Path]::GetFullPath($env:WINDIR).TrimEnd('\')
    if ($installDir -ieq $windowsDir -or $installDir.StartsWith($windowsDir + '\', [System.StringComparison]::OrdinalIgnoreCase)) {
        throw '安装目录需要选择独立的数据目录，例如 C:\XIAOAI'
    }
    $insidePackage = $installDir.StartsWith($packageRoot + '\', [System.StringComparison]::OrdinalIgnoreCase)
    $containsPackage = $packageRoot.StartsWith($installDir + '\', [System.StringComparison]::OrdinalIgnoreCase)
    if ($installDir -ieq $packageRoot -or $insidePackage -or $containsPackage) {
        throw '安装目录与部署包目录需要相互独立，请将部署包解压到其他目录，安装目录保持默认 C:\XIAOAI'
    }
    $publicHost = ([string]$Options.PublicHost).Trim().ToLowerInvariant()
    if (-not (Test-ValidPublicHost $publicHost)) {
        throw '公网 IP 或域名格式有误，请填写例如 1.2.3.4 或 example.com'
    }
    $httpPort = [int]$Options.HttpPort
    if (-not (Test-ValidPort $httpPort)) {
        throw '访问端口需要位于 1-65535 之间'
    }
    $memoryMb = [int]$Options.MemoryMb
    if ($memoryMb -lt 256 -or $memoryMb -gt 32768) {
        throw 'Java 内存上限需要位于 256-32768 MB 之间'
    }

    $statePath = Join-Path (Join-Path $installDir 'config') 'deployment.json'
    if (-not (Test-Path -LiteralPath $statePath)) {
        $freshDbPort = [int]$Options.DbPort
        if (-not (Test-ValidPort $freshDbPort)) {
            throw 'PostgreSQL 端口需要位于 1-65535 之间'
        }
        if ($freshDbPort -eq $httpPort) {
            throw 'PostgreSQL 端口与访问端口需要设置成不同端口'
        }
        if (-not (Test-TcpPortAvailable -Port $freshDbPort)) {
            throw "PostgreSQL 端口 $freshDbPort 已被其他程序占用，请在高级选项改用其他端口"
        }
        if (-not (Test-TcpPortAvailable -Port $httpPort)) {
            throw "访问端口 $httpPort 已被其他程序占用，请改用其他端口"
        }
    }

    New-Item -ItemType Directory -Path $installDir -Force | Out-Null
    $configDir = Join-Path $installDir 'config'
    $logsDir = Join-Path $installDir 'logs'
    $dataDir = Join-Path $installDir 'data'
    $tmpDir = Join-Path $dataDir 'tmp'
    $spoolDir = Join-Path $dataDir 'spool'
    $scriptsDir = Join-Path $installDir 'scripts'
    $appDir = Join-Path $installDir 'app'
    $runtimeDir = Join-Path $installDir 'runtime'
    $toolsDir = Join-Path $installDir 'tools'
    foreach ($dir in @($installDir, $configDir, $logsDir, $dataDir, $tmpDir, $spoolDir, $scriptsDir, $appDir, $runtimeDir, $toolsDir)) {
        if (-not (Test-Path -LiteralPath $dir)) {
            New-Item -ItemType Directory -Path $dir -Force | Out-Null
        }
    }

    Grant-ServiceReadExecute -Path $installDir
    Grant-CurrentUserReadExecute -Path $installDir
    Set-RestrictedConfigAcl -Path $configDir
    Grant-ServiceModify -Path $dataDir
    Grant-ServiceModify -Path $tmpDir
    Grant-ServiceModify -Path $spoolDir
    Grant-ServiceModify -Path $logsDir
    Grant-CurrentUserFullControl -Path $dataDir
    Grant-CurrentUserFullControl -Path $tmpDir
    Grant-CurrentUserFullControl -Path $spoolDir
    Grant-CurrentUserFullControl -Path $logsDir

    $existingState = $null
    if (Test-Path -LiteralPath $statePath) {
        $existingState = Read-JsonFile -Path $statePath
    }
    $manifest = Read-JsonFile -Path (Join-Path $packageRoot 'package-manifest.json')
    $version = [string]$manifest.version
    $appJarName = [string]$manifest.appJar
    $jarSource = Join-Path (Join-Path $packageRoot 'app') $appJarName
    if (-not (Test-Path -LiteralPath $jarSource)) {
        throw "部署包缺少应用包：$jarSource"
    }

    $now = (Get-Date).ToUniversalTime().ToString('o')
    $oldFirewallRule = ''
    $existingCompleted = $false
    if ($null -ne $existingState) {
        $oldFirewallRule = [string](Get-PropertyValue $existingState 'firewallRule' '')
        $adminUser = [string]$existingState.adminUser
        $adminPassword = [string]$existingState.adminPassword
        $jwtSecret = [string]$existingState.jwtSecret
        $dbPassword = [string]$existingState.dbPassword
        $dbPort = [int]$existingState.dbPort
        $createdAt = [string](Get-PropertyValue $existingState 'createdAt' $now)
        $existingCompleted = [bool](Get-PropertyValue $existingState 'completed' $true)
        Write-DeployLog -Message "检测到已有部署（版本 $(Get-PropertyValue $existingState 'version' '未知')），保留数据库与登录凭据。" -OnLog $OnLog
    } else {
        $adminUser = ([string]$Options.AdminUser).Trim().ToLowerInvariant()
        if (-not (Test-ValidAdminUser $adminUser)) {
            throw '管理员账号需要是 1-50 位字母、数字、点、下划线或连字符'
        }
        $adminPassword = [string]$Options.AdminPassword
        if (-not (Test-ValidAdminPassword $adminPassword)) {
            throw '管理员密码需要是 8-72 位不含空格的英文、数字和常见符号'
        }
        $dbPort = [int]$Options.DbPort
        if (-not (Test-ValidPort $dbPort)) {
            throw 'PostgreSQL 端口需要位于 1-65535 之间'
        }
        if ($dbPort -eq $httpPort) {
            throw 'PostgreSQL 端口与访问端口需要设置成不同端口'
        }
        $jwtSecret = New-RandomSecret -Length 64
        $dbPassword = New-RandomSecret -Length 32
        $createdAt = $now
    }

    $state = [pscustomobject][ordered]@{
        schema = 1
        product = 'XIAOAI'
        version = $version
        jarName = $appJarName
        installDir = $installDir
        publicHost = $publicHost
        httpPort = $httpPort
        adminUser = $adminUser
        adminPassword = $adminPassword
        dbHost = '127.0.0.1'
        dbPort = $dbPort
        dbName = $script:DbName
        dbUser = $script:DbUser
        dbPassword = $dbPassword
        jwtSecret = $jwtSecret
        javaMemoryMb = $memoryMb
        firewallRule = "XIAOAI HTTP ($httpPort)"
        jreVersion = [string]$manifest.jre.version
        postgresVersion = [string]$manifest.postgresql.version
        completed = $false
        createdAt = $createdAt
        updatedAt = $now
    }
    if ($null -eq $existingState) {
        Write-JsonFile -Path $statePath -Object $state
    }

    $needPreUpgradeBackup = Test-PreUpgradeBackupRequired -ExistingState $existingState -DataDir $dataDir
    if ($needPreUpgradeBackup) {
        Initialize-PreUpgradeBackup -State $state -DataDir $dataDir | Out-Null
    }
    Send-Progress $OnProgress 8 '停止已有服务'
    $appServiceBeforeStop = Get-ServiceSafe -Name $script:AppServiceName
    $appWasRunningBeforeStop = ($null -ne $appServiceBeforeStop -and $appServiceBeforeStop.Status.ToString() -eq 'Running')
    Stop-DeployService -Name $script:AppServiceName -Description 'XIAOAI 应用' -OnLog $OnLog -OnPulse $OnPulse
    if ($needPreUpgradeBackup) {
        try {
            Start-PostgresService -State $state -OnLog $OnLog -OnPulse $OnPulse
            Backup-DatabaseBeforeUpgrade -State $state -DataDir $dataDir -OnLog $OnLog | Out-Null
        } catch {
            if ($appWasRunningBeforeStop) {
                $restartSvc = Get-ServiceSafe -Name $script:AppServiceName
                if ($null -ne $restartSvc -and $restartSvc.Status.ToString() -ne 'Running') {
                    try {
                        Start-Service -Name $script:AppServiceName -ErrorAction Stop
                        Write-DeployLog -Message '升级前备份失败，已重新启动 XIAOAI 服务。' -OnLog $OnLog
                    } catch {
                        Write-DeployLog -Message ("升级前备份失败后重新启动 XIAOAI 服务未成功：{0}" -f $_.Exception.Message) -OnLog $OnLog
                    }
                }
            }
            throw
        }
    }
    $needJre = -not (Test-RuntimeMarker -Path (Join-Path $runtimeDir 'jre') -Version ([string]$manifest.jre.version))
    $needPg = -not (Test-RuntimeMarker -Path (Join-Path $runtimeDir 'postgresql') -Version ([string]$manifest.postgresql.version))
    if ($needPg) {
        Stop-DeployService -Name $script:PgServiceName -Description 'PostgreSQL' -TimeoutSeconds 90 -OnLog $OnLog -OnPulse $OnPulse
    }

    $pgVersionFile = Join-Path (Join-Path $dataDir 'postgres') 'PG_VERSION'
    if (-not (Test-Path -LiteralPath $pgVersionFile) -and -not (Test-TcpPortAvailable -Port $dbPort)) {
        throw "PostgreSQL 端口 $dbPort 已被其他程序占用，请在高级选项改用其他端口"
    }
    if (-not (Test-TcpPortAvailable -Port $httpPort)) {
        throw "访问端口 $httpPort 已被其他程序占用，请改用其他端口"
    }

    Send-Progress $OnProgress 18 '复制程序与脚本'
    $encryptionKeyFile = Resolve-EncryptionKeyFile -InstallDir $installDir -OnLog $OnLog
    Copy-Item -LiteralPath (Join-Path $packageRoot 'tools\nssm.exe') -Destination (Join-Path $toolsDir 'nssm.exe') -Force
    foreach ($file in @('Common.ps1', 'Manage-Core.ps1', 'Manage-GUI.ps1', 'Start-Silent.ps1')) {
        Copy-Item -LiteralPath (Join-Path (Join-Path $packageRoot 'scripts') $file) -Destination (Join-Path $scriptsDir $file) -Force
    }
    Copy-Item -LiteralPath (Join-Path (Join-Path $packageRoot 'scripts') 'manage.cmd') -Destination (Join-Path $installDir 'manage.cmd') -Force
    Copy-Item -LiteralPath (Join-Path (Join-Path $packageRoot 'scripts') 'start.cmd') -Destination (Join-Path $installDir 'start.cmd') -Force
    Copy-Item -LiteralPath (Join-Path $packageRoot 'README.txt') -Destination (Join-Path $installDir 'README.txt') -Force

    Send-Progress $OnProgress 30 '释放运行时环境'
    if ($needJre) {
        $jreArchive = Join-Path $packageRoot (([string]$manifest.jre.archive) -replace '/', '\')
        Expand-RuntimeArchive -Archive $jreArchive -TargetDir (Join-Path $runtimeDir 'jre') -MarkerRelative 'bin\java.exe' -Description 'Java 21 运行时' -OnLog $OnLog
        Write-TextFile -Path (Join-Path (Join-Path $runtimeDir 'jre') '.version') -Content ([string]$manifest.jre.version)
    }
    if ($needPg) {
        $pgArchive = Join-Path $packageRoot (([string]$manifest.postgresql.archive) -replace '/', '\')
        Expand-RuntimeArchive -Archive $pgArchive -TargetDir (Join-Path $runtimeDir 'postgresql') -MarkerRelative 'bin\pg_ctl.exe' -Description 'PostgreSQL 17 运行时' -IncludeRootDirs @('bin', 'lib', 'share') -OnLog $OnLog
        Write-TextFile -Path (Join-Path (Join-Path $runtimeDir 'postgresql') '.version') -Content ([string]$manifest.postgresql.version)
    }

    Send-Progress $OnProgress 52 '写入应用配置'
    Write-AppConfig -State $state

    Send-Progress $OnProgress 60 '初始化 PostgreSQL'
    Initialize-Postgres -State $state -OnLog $OnLog
    Start-PostgresService -State $state -OnLog $OnLog -OnPulse $OnPulse
    Initialize-Database -State $state -OnLog $OnLog

    Send-Progress $OnProgress 76 '安装应用服务'
    $jarDest = Join-Path $appDir $appJarName
    $previousJarName = Get-PreviousApplicationJarName -ExistingState $existingState
    $preservedPreviousDir = $null
    if ($previousJarName -and $previousJarName -eq $appJarName -and (Test-Path -LiteralPath $jarDest)) {
        $preservedPreviousDir = Copy-PreviousApplication -InstallDir $installDir -ExistingState $existingState -OnLog $OnLog
    }
    try {
        Copy-Item -LiteralPath $jarSource -Destination $jarDest -Force -ErrorAction Stop
        foreach ($oldJar in @(Get-ChildItem -LiteralPath $appDir -Filter 'dati-app-*.jar' -File)) {
            if ($oldJar.FullName -eq $jarDest) { continue }
            if ($previousJarName -and $oldJar.Name -eq $previousJarName) { continue }
            Remove-Item -LiteralPath $oldJar.FullName -Force -ErrorAction SilentlyContinue
        }
        Install-AppService -State $state -EncryptionKeyFile $encryptionKeyFile -OnLog $OnLog
    } catch {
        if ($null -ne $preservedPreviousDir) {
            $restoredOld = $false
            try {
                Copy-Item -LiteralPath (Join-Path $preservedPreviousDir $previousJarName) -Destination $jarDest -Force -ErrorAction Stop
                $restoredOld = $true
            } catch {
                Write-DeployLog -Message ("恢复旧程序失败：{0}" -f $_.Exception.Message) -OnLog $OnLog
            }
            if ($restoredOld) {
                Remove-Item -LiteralPath $preservedPreviousDir -Recurse -Force -ErrorAction SilentlyContinue
            }
        }
        throw
    }
    if (-not $previousJarName -or $previousJarName -ne $appJarName) {
        Move-PreviousApplication -InstallDir $installDir -ExistingState $existingState -OnLog $OnLog | Out-Null
    }

    Send-Progress $OnProgress 82 '配置 Windows 防火墙'
    $ruleName = Set-HttpFirewallRule -Port $httpPort -OldRuleName $oldFirewallRule -OnLog $OnLog
    $state.firewallRule = $ruleName

    Send-Progress $OnProgress 88 '启动应用服务'
    Start-PostgresService -State $state -OnLog $OnLog -OnPulse $OnPulse
    $appSvc = Get-ServiceSafe -Name $script:AppServiceName
    if ($null -eq $appSvc) {
        throw 'XIAOAI 应用服务尚未注册'
    }
    if ($appSvc.Status.ToString() -ne 'Running') {
        try {
            Start-Service -Name $script:AppServiceName -ErrorAction Stop
        } catch {
            $tailText = Get-AppLogTail -InstallDir $installDir
            throw ("启动 XIAOAI 服务失败：{0}{1}" -f $_.Exception.Message, $tailText)
        }
    }

    Send-Progress $OnProgress 93 '等待健康检查'
    $healthUrl = "http://127.0.0.1:$httpPort/actuator/health"
    if (-not (Wait-HealthEndpoint -Url $healthUrl -TimeoutSeconds 240 -OnLog $OnLog -OnPulse $OnPulse)) {
        $tailText = Get-AppLogTail -InstallDir $installDir
        throw ("XIAOAI 在 240 秒内未通过健康检查，请查看 $installDir\logs\app.log 与 app-error.log。$tailText")
    }

    Send-Progress $OnProgress 97 '验证应用状态'
    if ($existingCompleted) {
        Write-DeployLog -Message '检测到已完成部署：保留原数据库与账号，跳过初始管理员登录验证。' -OnLog $OnLog
    } else {
        $loginOk = $false
        for ($attempt = 0; $attempt -lt 10; $attempt++) {
            if (Test-AdminLogin -BaseUrl "http://127.0.0.1:$httpPort" -AdminUser $adminUser -AdminPassword $adminPassword) {
                $loginOk = $true
                break
            }
            Start-Sleep -Milliseconds 1000
        }
        if (-not $loginOk) {
            $tailText = Get-AppLogTail -InstallDir $installDir
            throw ("管理员登录验证未通过，请查看 $installDir\logs\app.log。$tailText")
        }
    }

    $state.completed = $true
    $state.updatedAt = (Get-Date).ToUniversalTime().ToString('o')
    Write-JsonFile -Path $statePath -Object $state
    Send-Progress $OnProgress 100 '部署完成'
    $origin = Get-PublicOrigin -PublicHost $publicHost -Port $httpPort
    Write-DeployLog -Message "部署完成：$origin" -OnLog $OnLog

    return [pscustomobject]@{
        Url = $origin
        InstallDir = $installDir
        AdminUser = $adminUser
        AdminPassword = $adminPassword
        Version = $version
        PreservedCredentials = $existingCompleted
    }
}
