# Service management and uninstall helpers for XIAOAI on Windows Server.

. (Join-Path $PSScriptRoot 'Common.ps1')

$script:ManageAppService = 'XIAOAI'
$script:ManagePgService = 'XIAOAIPostgresql'

function Get-ManagedInstallRoot {
    param([Parameter(Mandatory = $true)][string]$InstallDir)
    if (-not (Test-Path -LiteralPath $InstallDir)) {
        throw "未找到安装目录：$InstallDir"
    }
    $root = [System.IO.Path]::GetFullPath($InstallDir).TrimEnd('\')
    if (-not (Test-Path -LiteralPath (Get-DeployStatePath -InstallDir $root))) {
        throw '未找到部署记录，请先运行部署程序'
    }
    return $root
}

function Get-XiaoaiStatus {
    param([Parameter(Mandatory = $true)][string]$InstallDir)
    $root = Get-ManagedInstallRoot -InstallDir $InstallDir
    $state = Read-DeployState -InstallDir $root
    $appSvc = Get-ServiceSafe -Name $script:ManageAppService
    $pgSvc = Get-ServiceSafe -Name $script:ManagePgService
    $appStatus = 'NotInstalled'
    if ($null -ne $appSvc) { $appStatus = $appSvc.Status.ToString() }
    $pgStatus = 'NotInstalled'
    if ($null -ne $pgSvc) { $pgStatus = $pgSvc.Status.ToString() }

    $healthy = $false
    if ($appStatus -eq 'Running') {
        try {
            $resp = Invoke-LocalHttpRequest -Url ("http://127.0.0.1:{0}/actuator/health" -f $state.httpPort) -TimeoutMs 4000
            $healthy = ($resp.StatusCode -eq 200 -and $resp.Content -match '"status"\s*:\s*"UP"')
        } catch {
            $healthy = $false
        }
    }
    return [pscustomobject]@{
        InstallDir = $root
        Url = Get-PublicOrigin -PublicHost ([string]$state.publicHost) -Port ([int]$state.httpPort)
        Version = [string]$state.version
        AdminUser = [string]$state.adminUser
        AppService = $script:ManageAppService
        PgService = $script:ManagePgService
        AppStatus = $appStatus
        PgStatus = $pgStatus
        Healthy = $healthy
        LogsDir = Join-Path $root 'logs'
    }
}

function Start-XiaoaiServices {
    param([Parameter(Mandatory = $true)][string]$InstallDir, [scriptblock]$OnPulse = $null)
    if (-not (Test-IsAdministrator)) { throw '请以管理员身份运行服务管理' }
    $root = Get-ManagedInstallRoot -InstallDir $InstallDir
    $state = Read-DeployState -InstallDir $root
    $pgSvc = Get-ServiceSafe -Name $script:ManagePgService
    $appSvc = Get-ServiceSafe -Name $script:ManageAppService
    if ($null -eq $pgSvc -or $null -eq $appSvc) {
        throw '系统服务尚未注册，请重新运行部署程序'
    }
    if ($pgSvc.Status.ToString() -ne 'Running') {
        Start-Service -Name $script:ManagePgService -ErrorAction Stop
        if (-not (Wait-ServiceStatus -Name $script:ManagePgService -Target 'Running' -TimeoutSeconds 90 -OnPulse $OnPulse)) {
            throw 'PostgreSQL 服务启动超时'
        }
    }
    if ($appSvc.Status.ToString() -ne 'Running') {
        Start-Service -Name $script:ManageAppService -ErrorAction Stop
    }
    if (-not (Wait-ServiceStatus -Name $script:ManageAppService -Target 'Running' -TimeoutSeconds 30 -OnPulse $OnPulse)) {
        throw 'XIAOAI 服务启动超时'
    }
    $healthUrl = "http://127.0.0.1:$($state.httpPort)/actuator/health"
    if (-not (Wait-HealthEndpoint -Url $healthUrl -TimeoutSeconds 120 -OnPulse $OnPulse)) {
        throw ("XIAOAI 健康检查超时，请查看日志：" + (Get-AppLogTail -InstallDir $root))
    }
    return (Get-XiaoaiStatus -InstallDir $root)
}

function Stop-XiaoaiServices {
    param([Parameter(Mandatory = $true)][string]$InstallDir, [scriptblock]$OnPulse = $null)
    if (-not (Test-IsAdministrator)) { throw '请以管理员身份运行服务管理' }
    $root = Get-ManagedInstallRoot -InstallDir $InstallDir
    foreach ($item in @(
            @($script:ManageAppService, 'XIAOAI 应用'),
            @($script:ManagePgService, 'PostgreSQL')
        )) {
        $svc = Get-ServiceSafe -Name $item[0]
        if ($null -eq $svc) { continue }
        if ($svc.Status.ToString() -eq 'Stopped') { continue }
        $oldPref = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            Stop-Service -Name $item[0] -Force -ErrorAction Stop
        } finally {
            $ErrorActionPreference = $oldPref
        }
        if (-not (Wait-ServiceStatus -Name $item[0] -Target 'Stopped' -TimeoutSeconds 90 -OnPulse $OnPulse)) {
            throw ("{0}服务停止超时" -f $item[1])
        }
    }
}

function Restart-XiaoaiServices {
    param([Parameter(Mandatory = $true)][string]$InstallDir, [scriptblock]$OnPulse = $null)
    Stop-XiaoaiServices -InstallDir $InstallDir -OnPulse $OnPulse
    return (Start-XiaoaiServices -InstallDir $InstallDir -OnPulse $OnPulse)
}

function Remove-XiaoaiFirewallRules {
    param([string]$InstallDir)
    $statePath = Get-DeployStatePath -InstallDir $InstallDir
    $ruleName = ''
    if (Test-Path -LiteralPath $statePath) {
        try {
            $state = Read-JsonFile -Path $statePath
            $ruleName = [string](Get-PropertyValue $state 'firewallRule' '')
        } catch { }
    }
    $hasNetFirewall = ($null -ne (Get-Command Get-NetFirewallRule -ErrorAction SilentlyContinue))
    if ($hasNetFirewall) {
        $rules = @(Get-NetFirewallRule -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -like 'XIAOAI HTTP (*' })
        foreach ($rule in $rules) {
            Remove-NetFirewallRule -Name $rule.Name -ErrorAction SilentlyContinue
        }
    } else {
        $oldPref = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            if ($ruleName) { & netsh.exe advfirewall firewall delete rule "name=$ruleName" | Out-Null }
        } finally {
            $ErrorActionPreference = $oldPref
        }
    }
}

function Remove-XiaoaiDeployment {
    param(
        [Parameter(Mandatory = $true)][string]$InstallDir,
        [switch]$DeleteData
    )
    if (-not (Test-IsAdministrator)) { throw '请以管理员身份运行服务管理' }
    $root = Get-ManagedInstallRoot -InstallDir $InstallDir
    if ($root.Length -lt 4 -or $root -match '^[A-Za-z]:$') {
        throw '安装目录无效，已停止卸载'
    }

    foreach ($pair in @(
            @($script:ManageAppService, 'XIAOAI 应用'),
            @($script:ManagePgService, 'PostgreSQL')
        )) {
        $svc = Get-ServiceSafe -Name $pair[0]
        if ($null -ne $svc -and $svc.Status.ToString() -ne 'Stopped') {
            $oldPref = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                Stop-Service -Name $pair[0] -Force -ErrorAction Stop
            } finally {
                $ErrorActionPreference = $oldPref
            }
            if (-not (Wait-ServiceStatus -Name $pair[0] -Target 'Stopped' -TimeoutSeconds 90)) {
                throw ("{0}服务停止超时" -f $pair[1])
            }
        }
    }

    $nssm = Join-Path $root 'tools\nssm.exe'
    if ($null -ne (Get-ServiceSafe -Name $script:ManageAppService)) {
        if (Test-Path -LiteralPath $nssm) {
            $oldPref = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                & $nssm remove $script:ManageAppService confirm | Out-Null
            } finally {
                $ErrorActionPreference = $oldPref
            }
        }
        if ($null -ne (Get-ServiceSafe -Name $script:ManageAppService)) {
            & sc.exe delete $script:ManageAppService | Out-Null
        }
        if (-not (Wait-ServiceStatus -Name $script:ManageAppService -Target 'Missing' -TimeoutSeconds 30)) {
            throw 'XIAOAI 服务移除超时，请关闭服务管理器窗口后重试'
        }
    }

    if ($null -ne (Get-ServiceSafe -Name $script:ManagePgService)) {
        $pgCtl = Join-Path $root 'runtime\postgresql\bin\pg_ctl.exe'
        if (Test-Path -LiteralPath $pgCtl) {
            $oldPref = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                & $pgCtl unregister -N $script:ManagePgService | Out-Null
            } finally {
                $ErrorActionPreference = $oldPref
            }
        }
        if ($null -ne (Get-ServiceSafe -Name $script:ManagePgService)) {
            & sc.exe delete $script:ManagePgService | Out-Null
        }
        if (-not (Wait-ServiceStatus -Name $script:ManagePgService -Target 'Missing' -TimeoutSeconds 30)) {
            throw 'PostgreSQL 服务移除超时，请在服务管理器中结束后重试'
        }
    }

    Remove-XiaoaiFirewallRules -InstallDir $root

    if ($DeleteData) {
        Set-Location -LiteralPath $env:SystemDrive\
        Start-Sleep -Seconds 1
        try {
            Remove-Item -LiteralPath $root -Recurse -Force -ErrorAction Stop
        } catch {
            throw ("服务已移除，安装目录清理未完成：{0}。请关闭服务管理窗口后手动删除 {1}" -f $_.Exception.Message, $root)
        }
    }

    return [pscustomobject]@{
        InstallDir = $root
        DataDeleted = [bool]$DeleteData
    }
}
