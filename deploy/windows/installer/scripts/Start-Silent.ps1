# Silent background starter for an installed XIAOAI Windows Server deployment.
# Invoked by start.cmd; writes logs\start.log and exits with 0 on success.

. (Join-Path $PSScriptRoot 'Common.ps1')
. (Join-Path $PSScriptRoot 'Manage-Core.ps1')

$script:InstallRoot = Split-Path -Parent $PSScriptRoot
$script:StartLogPath = Join-Path (Join-Path $script:InstallRoot 'logs') 'start.log'
$logDir = Split-Path -Parent $script:StartLogPath
if (-not (Test-Path -LiteralPath $logDir)) {
    New-Item -ItemType Directory -Path $logDir -Force | Out-Null
}

function Write-StartLog {
    param([Parameter(Mandatory = $true)][string]$Message)
    $line = "[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Message
    try {
        Add-Content -LiteralPath $script:StartLogPath -Value $line -Encoding UTF8
    } catch {
        # Logging is best effort so a locked or full log file never blocks service startup.
    }
}

if (-not (Test-IsAdministrator)) {
    Write-StartLog '需要管理员权限，正在请求提权...'
    try {
        $quoted = '"' + $PSCommandPath + '"'
        Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList @('-NoProfile', '-STA', '-ExecutionPolicy', 'Bypass', '-WindowStyle', 'Hidden', '-File', $quoted) -WindowStyle Hidden -ErrorAction Stop | Out-Null
        exit 0
    } catch {
        Write-StartLog ("请求管理员权限失败：" + $_.Exception.Message)
        exit 1
    }
}

Write-StartLog '开始启动 XIAOAI 服务...'
try {
    $status = Start-XiaoaiServices -InstallDir $script:InstallRoot
    if (-not $status.Healthy) {
        Write-StartLog ("服务已启动，健康检查异常：" + [string]$status.Url)
        exit 1
    }
    Write-StartLog ("启动完成，访问地址：" + [string]$status.Url + "，健康检查正常")
    exit 0
} catch {
    Write-StartLog ("启动失败：" + $_.Exception.Message)
    exit 1
}
