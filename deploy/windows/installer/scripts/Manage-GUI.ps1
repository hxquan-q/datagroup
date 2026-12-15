# WinForms service manager for an installed XIAOAI Windows Server deployment.
# Runs under Windows PowerShell 5.1 (STA).

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing

. (Join-Path $PSScriptRoot 'Common.ps1')
. (Join-Path $PSScriptRoot 'Manage-Core.ps1')

if (-not (Test-IsAdministrator)) {
    try {
        $quoted = '"' + $PSCommandPath + '"'
        Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList @('-NoProfile', '-STA', '-ExecutionPolicy', 'Bypass', '-WindowStyle', 'Hidden', '-File', $quoted) -WindowStyle Hidden -ErrorAction Stop | Out-Null
    } catch {
        [System.Windows.Forms.MessageBox]::Show('需要管理员权限才能管理服务，请在系统提示中点击“是”。', 'XIAOAI 服务管理', 'OK', 'Warning') | Out-Null
    }
    exit
}

$script:InstallDir = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path -LiteralPath (Get-DeployStatePath -InstallDir $script:InstallDir))) {
    [System.Windows.Forms.MessageBox]::Show('未找到部署记录，请先运行部署程序。', 'XIAOAI 服务管理', 'OK', 'Warning') | Out-Null
    exit 1
}

[System.Windows.Forms.Application]::EnableVisualStyles()
[System.Windows.Forms.Application]::SetCompatibleTextRenderingDefault($false)

$colorHeader = [System.Drawing.ColorTranslator]::FromHtml('#0F172A')
$colorPrimary = [System.Drawing.ColorTranslator]::FromHtml('#1D4ED8')
$colorText = [System.Drawing.ColorTranslator]::FromHtml('#0F172A')
$colorMuted = [System.Drawing.ColorTranslator]::FromHtml('#64748B')
$colorPanel = [System.Drawing.ColorTranslator]::FromHtml('#F8FAFC')
$colorBorder = [System.Drawing.ColorTranslator]::FromHtml('#CBD5E1')
$colorGreen = [System.Drawing.ColorTranslator]::FromHtml('#15803D')
$colorRed = [System.Drawing.ColorTranslator]::FromHtml('#B91C1C')
$colorWarn = [System.Drawing.ColorTranslator]::FromHtml('#B45309')

$form = New-Object System.Windows.Forms.Form
$form.Text = 'XIAOAI 服务管理'
$form.ClientSize = New-Object System.Drawing.Size(620, 436)
$form.StartPosition = 'CenterScreen'
$form.FormBorderStyle = 'FixedSingle'
$form.MaximizeBox = $false
$form.BackColor = [System.Drawing.Color]::White
$form.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 9.5)

$header = New-Object System.Windows.Forms.Panel
$header.Dock = 'Top'
$header.Height = 72
$header.BackColor = $colorHeader
$form.Controls.Add($header)

$titleLabel = New-Object System.Windows.Forms.Label
$titleLabel.Text = 'XIAOAI 服务管理'
$titleLabel.ForeColor = [System.Drawing.Color]::White
$titleLabel.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 16, [System.Drawing.FontStyle]::Bold)
$titleLabel.AutoSize = $true
$titleLabel.Location = New-Object System.Drawing.Point(26, 12)
$header.Controls.Add($titleLabel)

$subtitleLabel = New-Object System.Windows.Forms.Label
$subtitleLabel.Text = "安装目录：$script:InstallDir"
$subtitleLabel.ForeColor = [System.Drawing.ColorTranslator]::FromHtml('#CBD5E1')
$subtitleLabel.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 8.5)
$subtitleLabel.AutoSize = $false
$subtitleLabel.AutoEllipsis = $true
$subtitleLabel.Location = New-Object System.Drawing.Point(28, 44)
$subtitleLabel.Size = New-Object System.Drawing.Size(560, 20)
$header.Controls.Add($subtitleLabel)

function New-InfoLabel {
    param([string]$Text, [int]$X, [int]$Y, [int]$Width = 90)
    $label = New-Object System.Windows.Forms.Label
    $label.Text = $Text
    $label.ForeColor = $colorMuted
    $label.AutoSize = $false
    $label.Location = New-Object System.Drawing.Point($X, $Y)
    $label.Size = New-Object System.Drawing.Size($Width, 22)
    $label.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
    $form.Controls.Add($label)
    return $label
}

[void](New-InfoLabel -Text '访问地址' -X 28 -Y 92)
$UrlLink = New-Object System.Windows.Forms.LinkLabel
$UrlLink.AutoSize = $false
$UrlLink.Location = New-Object System.Drawing.Point(120, 92)
$UrlLink.Size = New-Object System.Drawing.Size(470, 22)
$UrlLink.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 10, [System.Drawing.FontStyle]::Bold)
$UrlLink.ForeColor = $colorPrimary
$UrlLink.Text = '读取中...'
$form.Controls.Add($UrlLink)

[void](New-InfoLabel -Text '管理员账号' -X 28 -Y 124)
$UserValue = New-Object System.Windows.Forms.Label
$UserValue.AutoSize = $false
$UserValue.Location = New-Object System.Drawing.Point(120, 124)
$UserValue.Size = New-Object System.Drawing.Size(250, 22)
$UserValue.ForeColor = $colorText
$UserValue.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
$form.Controls.Add($UserValue)

[void](New-InfoLabel -Text '当前版本' -X 28 -Y 156)
$VersionValue = New-Object System.Windows.Forms.Label
$VersionValue.AutoSize = $false
$VersionValue.Location = New-Object System.Drawing.Point(120, 156)
$VersionValue.Size = New-Object System.Drawing.Size(250, 22)
$VersionValue.ForeColor = $colorText
$VersionValue.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
$form.Controls.Add($VersionValue)

$statusPanel = New-Object System.Windows.Forms.Panel
$statusPanel.Location = New-Object System.Drawing.Point(28, 192)
$statusPanel.Size = New-Object System.Drawing.Size(564, 110)
$statusPanel.BackColor = $colorPanel
$statusPanel.BorderStyle = [System.Windows.Forms.BorderStyle]::FixedSingle
$form.Controls.Add($statusPanel)

function New-StatusRow {
    param([string]$Caption, [int]$Y)
    $captionLabel = New-Object System.Windows.Forms.Label
    $captionLabel.Text = $Caption
    $captionLabel.ForeColor = $colorText
    $captionLabel.AutoSize = $false
    $captionLabel.Location = New-Object System.Drawing.Point(18, $Y)
    $captionLabel.Size = New-Object System.Drawing.Size(170, 24)
    $captionLabel.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
    $statusPanel.Controls.Add($captionLabel)

    $valueLabel = New-Object System.Windows.Forms.Label
    $valueLabel.Text = '读取中...'
    $valueLabel.ForeColor = $colorMuted
    $valueLabel.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 9.5, [System.Drawing.FontStyle]::Bold)
    $valueLabel.AutoSize = $false
    $valueLabel.Location = New-Object System.Drawing.Point(200, $Y)
    $valueLabel.Size = New-Object System.Drawing.Size(340, 24)
    $valueLabel.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
    $statusPanel.Controls.Add($valueLabel)
    return $valueLabel
}

$AppStatusValue = New-StatusRow -Caption 'XIAOAI 应用服务' -Y 12
$PgStatusValue = New-StatusRow -Caption 'PostgreSQL 服务' -Y 42
$HealthStatusValue = New-StatusRow -Caption 'Web 健康检查' -Y 72

function New-ManageButton {
    param([string]$Text, [int]$X, [int]$Y, [int]$Width, [int]$Height = 36, [switch]$Primary, [switch]$Danger)
    $button = New-Object System.Windows.Forms.Button
    $button.Text = $Text
    $button.Location = New-Object System.Drawing.Point($X, $Y)
    $button.Size = New-Object System.Drawing.Size($Width, $Height)
    $button.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
    $button.Cursor = [System.Windows.Forms.Cursors]::Hand
    if ($Primary) {
        $button.BackColor = $colorPrimary
        $button.ForeColor = [System.Drawing.Color]::White
        $button.FlatAppearance.BorderSize = 0
    } else {
        $button.BackColor = [System.Drawing.Color]::White
        $button.ForeColor = $colorText
        $button.FlatAppearance.BorderColor = $colorBorder
        if ($Danger) { $button.ForeColor = $colorRed }
    }
    $form.Controls.Add($button)
    return $button
}

$StartButton = New-ManageButton -Text '启动服务' -X 28 -Y 322 -Width 110 -Primary
$StopButton = New-ManageButton -Text '停止服务' -X 146 -Y 322 -Width 110
$RestartButton = New-ManageButton -Text '重启服务' -X 264 -Y 322 -Width 110
$OpenButton = New-ManageButton -Text '打开网页' -X 382 -Y 322 -Width 110
$RefreshButton = New-ManageButton -Text '刷新状态' -X 500 -Y 322 -Width 92
$LogsButton = New-ManageButton -Text '打开日志目录' -X 28 -Y 372 -Width 150
$UninstallButton = New-ManageButton -Text '卸载服务...' -X 398 -Y 372 -Width 116 -Danger
$CloseButton = New-ManageButton -Text '关闭' -X 526 -Y 372 -Width 66

$script:Status = $null
$script:Busy = $false

function Set-ManageBusy {
    param([bool]$Busy)
    $script:Busy = $Busy
    foreach ($ctrl in @($StartButton, $StopButton, $RestartButton, $RefreshButton, $UninstallButton, $CloseButton)) {
        $ctrl.Enabled = -not $Busy
    }
}

function Set-StatusText {
    param($Label, [string]$Text, [string]$ColorHex)
    $Label.Text = $Text
    $Label.ForeColor = [System.Drawing.ColorTranslator]::FromHtml($ColorHex)
}

function Convert-ServiceStateText {
    param([string]$State)
    if ($State -eq 'Running') { return '正在运行' }
    if ($State -eq 'Stopped') { return '已停止' }
    if ($State -eq 'NotInstalled') { return '未安装' }
    return $State
}

function Refresh-XiaoaiStatusView {
    try {
        $st = Get-XiaoaiStatus -InstallDir $script:InstallDir
        $script:Status = $st
        $UrlLink.Text = $st.Url
        $UserValue.Text = $st.AdminUser
        $VersionValue.Text = "v$($st.Version)"
        if ($st.AppStatus -eq 'Running') {
            Set-StatusText -Label $AppStatusValue -Text (Convert-ServiceStateText $st.AppStatus) -ColorHex '#15803D'
        } elseif ($st.AppStatus -eq 'NotInstalled') {
            Set-StatusText -Label $AppStatusValue -Text (Convert-ServiceStateText $st.AppStatus) -ColorHex '#B45309'
        } else {
            Set-StatusText -Label $AppStatusValue -Text (Convert-ServiceStateText $st.AppStatus) -ColorHex '#B91C1C'
        }
        if ($st.PgStatus -eq 'Running') {
            Set-StatusText -Label $PgStatusValue -Text (Convert-ServiceStateText $st.PgStatus) -ColorHex '#15803D'
        } elseif ($st.PgStatus -eq 'NotInstalled') {
            Set-StatusText -Label $PgStatusValue -Text (Convert-ServiceStateText $st.PgStatus) -ColorHex '#B45309'
        } else {
            Set-StatusText -Label $PgStatusValue -Text (Convert-ServiceStateText $st.PgStatus) -ColorHex '#B91C1C'
        }
        if ($st.Healthy) {
            Set-StatusText -Label $HealthStatusValue -Text '正常' -ColorHex '#15803D'
        } else {
            Set-StatusText -Label $HealthStatusValue -Text '异常' -ColorHex '#B91C1C'
        }
    } catch {
        $script:Status = $null
        Set-StatusText -Label $AppStatusValue -Text '读取失败' -ColorHex '#B91C1C'
        Set-StatusText -Label $PgStatusValue -Text '读取失败' -ColorHex '#B91C1C'
        Set-StatusText -Label $HealthStatusValue -Text '读取失败' -ColorHex '#B91C1C'
    }
}

function Invoke-ManageAction {
    param([scriptblock]$Action, [string]$SuccessMessage = '')
    if ($script:Busy) { return }
    Set-ManageBusy -Busy $true
    $failed = $false
    try {
        [System.Windows.Forms.Cursor]::Current = [System.Windows.Forms.Cursors]::WaitCursor
        & $Action
    } catch {
        $failed = $true
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, '操作未完成', 'OK', 'Error') | Out-Null
    } finally {
        [System.Windows.Forms.Cursor]::Current = [System.Windows.Forms.Cursors]::Default
        Set-ManageBusy -Busy $false
        Refresh-XiaoaiStatusView
    }
    if (-not $failed -and $SuccessMessage) {
        [System.Windows.Forms.MessageBox]::Show($SuccessMessage, 'XIAOAI 服务管理', 'OK', 'Information') | Out-Null
    }
}

$UrlLink.Add_LinkClicked({
    if ($null -ne $script:Status) {
        try { Start-Process $script:Status.Url } catch {
            [System.Windows.Forms.MessageBox]::Show('打开浏览器失败，请手动访问该地址。', '提示', 'OK', 'Warning') | Out-Null
        }
    }
})
$script:UiPulse = { [System.Windows.Forms.Application]::DoEvents() }
$StartButton.Add_Click({
    Invoke-ManageAction -Action { Start-XiaoaiServices -InstallDir $script:InstallDir -OnPulse $script:UiPulse | Out-Null } -SuccessMessage '服务已启动。'
})
$StopButton.Add_Click({
    Invoke-ManageAction -Action { Stop-XiaoaiServices -InstallDir $script:InstallDir -OnPulse $script:UiPulse } -SuccessMessage '服务已停止。'
})
$RestartButton.Add_Click({
    Invoke-ManageAction -Action { Restart-XiaoaiServices -InstallDir $script:InstallDir -OnPulse $script:UiPulse | Out-Null } -SuccessMessage '服务已重启。'
})
$OpenButton.Add_Click({
    if ($null -ne $script:Status) {
        try { Start-Process $script:Status.Url } catch {
            [System.Windows.Forms.MessageBox]::Show('打开浏览器失败，请手动访问该地址。', '提示', 'OK', 'Warning') | Out-Null
        }
    }
})
$RefreshButton.Add_Click({ if (-not $script:Busy) { Refresh-XiaoaiStatusView } })
$LogsButton.Add_Click({
    try {
        if ($null -ne $script:Status -and (Test-Path -LiteralPath $script:Status.LogsDir)) {
            Start-Process -FilePath $script:Status.LogsDir
        }
    } catch {
        [System.Windows.Forms.MessageBox]::Show('打开日志目录失败，请手动打开安装目录下的 logs 文件夹。', '提示', 'OK', 'Warning') | Out-Null
    }
})
$UninstallButton.Add_Click({
    if ($script:Busy) { return }
    Set-ManageBusy -Busy $true
    $closed = $false
    try {
        $answer = [System.Windows.Forms.MessageBox]::Show(
            "移除 XIAOAI 服务并选择数据处理方式：`r`n`r`n是：移除服务并删除整个安装目录（含数据库数据）`r`n否：移除服务，保留安装目录与数据库数据`r`n取消：返回",
            '卸载 XIAOAI', 'YesNoCancel', 'Warning')
        if ($answer -eq 'Cancel') { return }
        $deleteData = ($answer -eq 'Yes')
        try {
            $result = Remove-XiaoaiDeployment -InstallDir $script:InstallDir -DeleteData:$deleteData
            if ($deleteData) {
                [System.Windows.Forms.MessageBox]::Show('服务与安装目录已移除。', '卸载完成', 'OK', 'Information') | Out-Null
                $closed = $true
                Set-ManageBusy -Busy $false
                $form.Close()
            } else {
                [System.Windows.Forms.MessageBox]::Show("服务已移除，安装目录与数据保留在：$($result.InstallDir)`r`n再次运行部署包可继续使用现有数据。", '卸载完成', 'OK', 'Information') | Out-Null
                Refresh-XiaoaiStatusView
            }
        } catch {
            [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, '卸载未完成', 'OK', 'Error') | Out-Null
            Refresh-XiaoaiStatusView
        }
    } finally {
        if (-not $closed) { Set-ManageBusy -Busy $false }
    }
})
$CloseButton.Add_Click({ if (-not $script:Busy) { $form.Close() } })
$form.Add_FormClosing({
    param($sender, $e)
    if ($script:Busy) { $e.Cancel = $true }
})

$form.Add_Shown({ Refresh-XiaoaiStatusView })
[void]$form.ShowDialog()
