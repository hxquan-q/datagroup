# Shared helpers for the XIAOAI Windows Server deployment package.
# Targets Windows PowerShell 5.1 on Windows Server 2016 and later.

function Write-DeployLog {
    param(
        [Parameter(Mandatory = $true)][string]$Message,
        [scriptblock]$OnLog = $null
    )
    $line = "[{0}] {1}" -f (Get-Date -Format 'HH:mm:ss'), $Message
    if ($null -ne $OnLog) {
        & $OnLog $line
    } else {
        Write-Host $line
    }
}

function Send-Progress {
    param(
        [scriptblock]$Callback,
        [int]$Percent,
        [string]$Label
    )
    if ($null -ne $Callback) {
        & $Callback $Percent $Label
    }
}

function Read-JsonFile {
    param([Parameter(Mandatory = $true)][string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "未找到文件：$Path"
    }
    $raw = [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
    return ($raw | ConvertFrom-Json)
}

function Write-TextFile {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Content
    )
    $dir = Split-Path -Parent $Path
    if ($dir -and -not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    $encoding = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Content, $encoding)
}

function Write-JsonFile {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)]$Object
    )
    $json = $Object | ConvertTo-Json -Depth 10
    Write-TextFile -Path $Path -Content ($json + "`r`n")
}

function Get-PropertyValue {
    param(
        $Object,
        [string]$Name,
        $Default = $null
    )
    if ($null -eq $Object) { return $Default }
    $prop = $Object.PSObject.Properties[$Name]
    if ($null -eq $prop -or $null -eq $prop.Value) { return $Default }
    return $prop.Value
}

function New-RandomSecret {
    param(
        [int]$Length = 24,
        [string]$Alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
    )
    if ($Length -lt 1) { throw '密钥长度需要大于 0' }
    $chars = $Alphabet.ToCharArray()
    $count = $chars.Length
    $limit = [int]([math]::Floor(256 / $count)) * $count
    $result = New-Object System.Text.StringBuilder
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $buffer = New-Object byte[] 64
        while ($result.Length -lt $Length) {
            $rng.GetBytes($buffer)
            foreach ($b in $buffer) {
                if ([int]$b -lt $limit) {
                    [void]$result.Append($chars[[int]$b % $count])
                    if ($result.Length -ge $Length) { break }
                }
            }
        }
    } finally {
        $rng.Dispose()
    }
    return $result.ToString()
}

function Test-ValidPublicHost {
    param([string]$Value)
    if ([string]::IsNullOrWhiteSpace($Value)) { return $false }
    $v = $Value.Trim()
    if ($v.Length -gt 253) { return $false }
    foreach ($label in $v.Split('.')) {
        if ($label.Length -lt 1 -or $label.Length -gt 63) { return $false }
        if ($label -notmatch '^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?$') { return $false }
    }
    if ($v -match '^[0-9.]+$') {
        if ($v -notmatch '^\d{1,3}(\.\d{1,3}){3}$') { return $false }
        foreach ($part in $v.Split('.')) {
            if ([int]$part -gt 255) { return $false }
        }
    }
    return $true
}

function Test-ValidPort {
    param([int]$Port)
    return ($Port -ge 1 -and $Port -le 65535)
}

function Test-ValidAdminUser {
    param([string]$Value)
    if ([string]::IsNullOrWhiteSpace($Value)) { return $false }
    return ($Value.Trim() -match '^[A-Za-z0-9][A-Za-z0-9._-]{0,49}$')
}

function Test-ValidAdminPassword {
    param([string]$Value)
    if ([string]::IsNullOrEmpty($Value)) { return $false }
    return ($Value -match '^[\x21-\x7E]{8,128}$')
}

function Test-ValidInstallPath {
    param([string]$Value)
    if ([string]::IsNullOrWhiteSpace($Value)) { return $false }
    $v = $Value.Trim()
    if ($v -notmatch '^[A-Za-z]:\\') { return $false }
    if ($v -match '^[A-Za-z]:\\?$') { return $false }
    if ($v -match '(^|\\)\.\.(\\|$)') { return $false }
    if ($v -notmatch '^[A-Za-z]:\\[A-Za-z0-9_.\-\\ ]+$') { return $false }
    try {
        $full = [System.IO.Path]::GetFullPath($v).TrimEnd('\')
    } catch {
        return $false
    }
    if ($full.Length -gt 90) { return $false }
    return $true
}

function Get-PublicOrigin {
    param(
        [Parameter(Mandatory = $true)][string]$PublicHost,
        [Parameter(Mandatory = $true)][int]$Port
    )
    $origin = "http://$PublicHost"
    if ($Port -ne 80) { $origin = "${origin}:$Port" }
    return $origin
}

function ConvertTo-YamlQuoted {
    param([string]$Value)
    if ($null -eq $Value) { $Value = '' }
    return "'" + $Value.Replace("'", "''") + "'"
}

function Get-DeployStatePath {
    param([Parameter(Mandatory = $true)][string]$InstallDir)
    return (Join-Path (Join-Path $InstallDir 'config') 'deployment.json')
}

function Read-DeployState {
    param([Parameter(Mandatory = $true)][string]$InstallDir)
    $path = Get-DeployStatePath -InstallDir $InstallDir
    if (-not (Test-Path -LiteralPath $path)) { return $null }
    return (Read-JsonFile -Path $path)
}

function Test-IsAdministrator {
    $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object System.Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([System.Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Get-ServiceSafe {
    param([Parameter(Mandatory = $true)][string]$Name)
    return (Get-Service -Name $Name -ErrorAction SilentlyContinue)
}

function Wait-ServiceStatus {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$Target,
        [int]$TimeoutSeconds = 60,
        [scriptblock]$OnPulse = $null
    )
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ($true) {
        if ($null -ne $OnPulse) { & $OnPulse }
        $svc = Get-ServiceSafe -Name $Name
        if ($null -eq $svc) {
            return ($Target -eq 'Missing')
        }
        if ($svc.Status.ToString() -eq $Target) { return $true }
        if ((Get-Date) -ge $deadline) { return $false }
        Start-Sleep -Milliseconds 400
    }
}

function Test-TcpPortAvailable {
    param([Parameter(Mandatory = $true)][int]$Port)
    $listener = $null
    try {
        $listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $Port)
        $listener.Start()
        return $true
    } catch {
        return $false
    } finally {
        if ($null -ne $listener) {
            try { $listener.Stop() } catch { }
        }
    }
}

function Invoke-Icacls {
    param([string[]]$Arguments)
    $callArgs = @($Arguments) + @('/Q')
    $oldPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & icacls.exe @callArgs 2>&1
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $oldPref
    }
    if ($exitCode -ne 0) {
        $text = (($output | ForEach-Object { "$_" }) -join "`r`n").Trim()
        throw ("设置文件夹权限失败（退出码 {0}）：{1}" -f $exitCode, $text)
    }
}

function Get-CurrentUserSid {
    try {
        return [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    } catch {
        return ''
    }
}

function Grant-CurrentUserReadExecute {
    param([Parameter(Mandatory = $true)][string]$Path)
    $sid = Get-CurrentUserSid
    if (-not $sid) { return }
    Invoke-Icacls -Arguments @($Path, '/grant:r', ("*{0}:(OI)(CI)RX" -f $sid))
}

function Grant-CurrentUserFullControl {
    param([Parameter(Mandatory = $true)][string]$Path, [switch]$Recurse)
    $sid = Get-CurrentUserSid
    if (-not $sid) { return }
    $perm = "*{0}:(OI)(CI)F" -f $sid
    if ($Recurse) {
        Invoke-Icacls -Arguments @($Path, '/grant:r', $perm, '/T')
    } else {
        Invoke-Icacls -Arguments @($Path, '/grant:r', $perm)
    }
}

function Grant-ServiceReadExecute {
    param([Parameter(Mandatory = $true)][string]$Path)
    Invoke-Icacls -Arguments @($Path, '/grant:r', '*S-1-5-20:(OI)(CI)RX')
}

function Set-RestrictedConfigAcl {
    param([Parameter(Mandatory = $true)][string]$Path)
    $sid = Get-CurrentUserSid
    Invoke-Icacls -Arguments @($Path, '/inheritance:r')
    Invoke-Icacls -Arguments @($Path, '/grant:r', '*S-1-5-18:(OI)(CI)F')
    Invoke-Icacls -Arguments @($Path, '/grant:r', '*S-1-5-32-544:(OI)(CI)F')
    Invoke-Icacls -Arguments @($Path, '/grant:r', '*S-1-5-20:(OI)(CI)RX')
    if ($sid) {
        Invoke-Icacls -Arguments @($Path, '/grant:r', ("*{0}:(OI)(CI)F" -f $sid))
    }
}

function Grant-ServiceModify {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [switch]$FullControl,
        [switch]$Recurse
    )
    $perm = '*S-1-5-20:(OI)(CI)M'
    if ($FullControl) { $perm = '*S-1-5-20:(OI)(CI)F' }
    if ($Recurse) {
        Invoke-Icacls -Arguments @($Path, '/grant:r', $perm, '/T')
    } else {
        Invoke-Icacls -Arguments @($Path, '/grant:r', $perm)
    }
}

function Invoke-NativeCommand {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [string[]]$Arguments = @(),
        [Parameter(Mandatory = $true)][string]$Description,
        [scriptblock]$OnLog = $null,
        [switch]$AllowFailure,
        [switch]$LogOutput
    )
    $oldPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $FilePath @Arguments 2>&1
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $oldPref
    }
    $text = (($output | ForEach-Object { "$_" }) -join "`r`n").Trim()
    if ($LogOutput -and $text) {
        Write-DeployLog -Message $text -OnLog $OnLog
    }
    if ($exitCode -ne 0 -and -not $AllowFailure) {
        $detail = ''
        if ($text) { $detail = "`r`n$text" }
        throw ("{0}失败（退出码 {1}）{2}" -f $Description, $exitCode, $detail)
    }
    return [pscustomobject]@{ ExitCode = $exitCode; Output = $text }
}

function Invoke-LocalHttpRequest {
    param(
        [Parameter(Mandatory = $true)][string]$Url,
        [string]$Method = 'GET',
        [string]$Body = '',
        [string]$ContentType = '',
        [int]$TimeoutMs = 5000
    )
    $oldPref = $ErrorActionPreference
    $ErrorActionPreference = 'Stop'
    try {
        $request = [System.Net.HttpWebRequest][System.Net.WebRequest]::Create($Url)
        $request.Method = $Method
        $request.Proxy = $null
        $request.Timeout = $TimeoutMs
        $request.ReadWriteTimeout = $TimeoutMs
        $request.KeepAlive = $false
        if (-not [string]::IsNullOrEmpty($ContentType)) { $request.ContentType = $ContentType }
        if (-not [string]::IsNullOrEmpty($Body)) {
            $bytes = [System.Text.Encoding]::UTF8.GetBytes($Body)
            $request.ContentLength = $bytes.Length
            $requestStream = $request.GetRequestStream()
            try {
                $requestStream.Write($bytes, 0, $bytes.Length)
            } finally {
                $requestStream.Dispose()
            }
        }
        $response = $request.GetResponse()
        try {
            $statusCode = [int]$response.StatusCode
            $reader = New-Object System.IO.StreamReader($response.GetResponseStream(), [System.Text.Encoding]::UTF8)
            try {
                $content = $reader.ReadToEnd()
            } finally {
                $reader.Dispose()
            }
            return [pscustomobject]@{ StatusCode = $statusCode; Content = $content }
        } finally {
            $response.Dispose()
        }
    } finally {
        $ErrorActionPreference = $oldPref
    }
}

function Wait-HealthEndpoint {
    param(
        [Parameter(Mandatory = $true)][string]$Url,
        [int]$TimeoutSeconds = 240,
        [scriptblock]$OnLog = $null,
        [scriptblock]$OnPulse = $null
    )
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $lastResult = ''
    while ((Get-Date) -lt $deadline) {
        if ($null -ne $OnPulse) { & $OnPulse }
        try {
            $resp = Invoke-LocalHttpRequest -Url $Url -TimeoutMs 5000
            if ($resp.StatusCode -eq 200 -and $resp.Content -match '"status"\s*:\s*"UP"') {
                return $true
            }
            $lastResult = "HTTP $($resp.StatusCode)"
        } catch {
            $lastResult = $_.Exception.Message
        }
        Start-Sleep -Milliseconds 800
    }
    if ($null -ne $OnLog) {
        Write-DeployLog -Message "健康检查最后一次结果：$lastResult" -OnLog $OnLog
    }
    return $false
}

function Test-AdminLogin {
    param(
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][string]$AdminUser,
        [Parameter(Mandatory = $true)][string]$AdminPassword
    )
    $payload = @{ type = 'local'; name = $AdminUser; password = $AdminPassword } | ConvertTo-Json -Compress
    try {
        $resp = Invoke-LocalHttpRequest -Url "$BaseUrl/v1/auth/login" -Method 'POST' -ContentType 'application/json; charset=utf-8' -Body $payload -TimeoutMs 15000
        return ($resp.StatusCode -eq 200)
    } catch {
        return $false
    }
}

function Get-AppLogTail {
    param(
        [Parameter(Mandatory = $true)][string]$InstallDir,
        [int]$Lines = 20
    )
    $parts = @()
    foreach ($name in @('app-error.log', 'app.log')) {
        $path = Join-Path (Join-Path $InstallDir 'logs') $name
        if (Test-Path -LiteralPath $path) {
            try {
                $tail = @(Get-Content -LiteralPath $path -Tail $Lines -Encoding UTF8 -ErrorAction Stop)
                if ($tail.Count -gt 0) {
                    $parts += ("[{0}]`r`n{1}" -f $name, ($tail -join "`r`n"))
                }
            } catch { }
        }
    }
    if ($parts.Count -eq 0) { return '' }
    return "`r`n最近日志：`r`n" + ($parts -join "`r`n")
}

function Get-LocalIPv4 {
    try {
        $candidates = @()
        foreach ($nic in [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()) {
            if ($nic.OperationalStatus.ToString() -ne 'Up') { continue }
            if ($nic.NetworkInterfaceType.ToString() -eq 'Loopback') { continue }
            foreach ($ua in $nic.GetIPProperties().UnicastAddresses) {
                if ($ua.Address.AddressFamily.ToString() -ne 'InterNetwork') { continue }
                $ip = $ua.Address.ToString()
                if ($ip -eq '127.0.0.1' -or $ip.StartsWith('169.254.')) { continue }
                $candidates += $ip
            }
        }
        if ($candidates.Count -eq 0) { return '' }
        foreach ($ip in $candidates) {
            if ($ip -notmatch '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)') { return $ip }
        }
        return $candidates[0]
    } catch {
        return ''
    }
}
