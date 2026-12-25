# WinForms visual one-click installer for XIAOAI on Windows Server.
# Runs under Windows PowerShell 5.1 (STA).

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing

. (Join-Path $PSScriptRoot 'Common.ps1')
. (Join-Path $PSScriptRoot 'Deploy-Core.ps1')

if (-not (Test-IsAdministrator)) {
    try {
        $quoted = '"' + $PSCommandPath + '"'
        Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList @('-NoProfile', '-STA', '-ExecutionPolicy', 'Bypass', '-WindowStyle', 'Hidden', '-File', $quoted) -WindowStyle Hidden -ErrorAction Stop | Out-Null
    } catch {
        [System.Windows.Forms.MessageBox]::Show('需要管理员权限才能部署，请在系统提示中点击“是”。', 'XIAOAI 一键部署', 'OK', 'Warning') | Out-Null
    }
    exit
}

[System.Windows.Forms.Application]::EnableVisualStyles()
[System.Windows.Forms.Application]::SetCompatibleTextRenderingDefault($false)

$script:PackageRoot = Split-Path -Parent $PSScriptRoot
$script:Deploying = $false
$script:IsUpdateMode = $false
$script:LoadedState = $null

$colorPrimary = [System.Drawing.ColorTranslator]::FromHtml('#1D4ED8')
$colorPrimaryDark = [System.Drawing.ColorTranslator]::FromHtml('#1E40AF')
$colorText = [System.Drawing.ColorTranslator]::FromHtml('#0F172A')
$colorMuted = [System.Drawing.ColorTranslator]::FromHtml('#64748B')
$colorHint = [System.Drawing.ColorTranslator]::FromHtml('#94A3B8')
$colorPanel = [System.Drawing.ColorTranslator]::FromHtml('#F8FAFC')
$colorBorder = [System.Drawing.ColorTranslator]::FromHtml('#CBD5E1')
$colorSuccess = [System.Drawing.ColorTranslator]::FromHtml('#15803D')
$colorDanger = [System.Drawing.ColorTranslator]::FromHtml('#B91C1C')
$colorWarn = [System.Drawing.ColorTranslator]::FromHtml('#B45309')

$form = New-Object System.Windows.Forms.Form
$form.Text = 'XIAOAI Windows Server 一键部署'
$form.ClientSize = New-Object System.Drawing.Size(720, 660)
$form.StartPosition = 'CenterScreen'
$form.FormBorderStyle = 'FixedSingle'
$form.MaximizeBox = $false
$form.BackColor = [System.Drawing.Color]::White
$form.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 9.5)

$header = New-Object System.Windows.Forms.Panel
$header.Dock = 'Top'
$header.Height = 78
$header.BackColor = $colorPrimary
$form.Controls.Add($header)

$titleLabel = New-Object System.Windows.Forms.Label
$titleLabel.Text = 'XIAOAI 一键部署'
$titleLabel.ForeColor = [System.Drawing.Color]::White
$titleLabel.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 19, [System.Drawing.FontStyle]::Bold)
$titleLabel.AutoSize = $true
$titleLabel.Location = New-Object System.Drawing.Point(28, 10)
$header.Controls.Add($titleLabel)

$subtitleLabel = New-Object System.Windows.Forms.Label
$subtitleLabel.Text = '内置 Java 21、PostgreSQL 17 与应用服务，自动完成公网访问配置'
$subtitleLabel.ForeColor = [System.Drawing.ColorTranslator]::FromHtml('#DBEAFE')
$subtitleLabel.AutoSize = $true
$subtitleLabel.Location = New-Object System.Drawing.Point(31, 46)
$header.Controls.Add($subtitleLabel)

function New-FieldLabel {
    param([string]$Text, [int]$X, [int]$Y, [int]$Width = 140)
    $label = New-Object System.Windows.Forms.Label
    $label.Text = $Text
    $label.ForeColor = $colorText
    $label.AutoSize = $false
    $label.Location = New-Object System.Drawing.Point($X, $Y)
    $label.Size = New-Object System.Drawing.Size($Width, 22)
    $label.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
    $form.Controls.Add($label)
    return $label
}

function New-HintLabel {
    param([string]$Text, [int]$X, [int]$Y, [int]$Width = 260)
    $label = New-Object System.Windows.Forms.Label
    $label.Text = $Text
    $label.ForeColor = $colorHint
    $label.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 8.5)
    $label.AutoSize = $false
    $label.Location = New-Object System.Drawing.Point($X, $Y)
    $label.Size = New-Object System.Drawing.Size($Width, 22)
    $label.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
    $form.Controls.Add($label)
    return $label
}

function New-TextInput {
    param([int]$X, [int]$Y, [int]$Width, [string]$Text = '', [switch]$Password)
    $box = New-Object System.Windows.Forms.TextBox
    $box.Location = New-Object System.Drawing.Point($X, $Y)
    $box.Size = New-Object System.Drawing.Size($Width, 26)
    $box.Text = $Text
    $box.BorderStyle = [System.Windows.Forms.BorderStyle]::FixedSingle
    if ($Password) { $box.UseSystemPasswordChar = $true }
    $form.Controls.Add($box)
    return $box
}

$sectionLabel = New-Object System.Windows.Forms.Label
$sectionLabel.Text = '基础配置'
$sectionLabel.ForeColor = $colorText
$sectionLabel.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 11, [System.Drawing.FontStyle]::Bold)
$sectionLabel.AutoSize = $true
$sectionLabel.Location = New-Object System.Drawing.Point(30, 90)
$form.Controls.Add($sectionLabel)

[void](New-FieldLabel -Text '公网 IP / 域名 *' -X 30 -Y 122)
$PublicHostBox = New-TextInput -X 176 -Y 118 -Width 300
[void](New-HintLabel -Text '自动检测，也可填写域名' -X 490 -Y 120 -Width 200)

[void](New-FieldLabel -Text '访问端口 *' -X 30 -Y 160)
$PortBox = New-TextInput -X 176 -Y 156 -Width 100 -Text '80'
[void](New-HintLabel -Text '浏览器访问端口，默认 80' -X 292 -Y 158 -Width 380)

[void](New-FieldLabel -Text '管理员账号 *' -X 30 -Y 198)
$AdminUserBox = New-TextInput -X 176 -Y 194 -Width 220 -Text 'admin'
[void](New-HintLabel -Text 'XIAOAI 控制台管理员账号' -X 412 -Y 196 -Width 270)

[void](New-FieldLabel -Text '管理员密码 *' -X 30 -Y 236)
$PasswordBox = New-TextInput -X 176 -Y 232 -Width 270 -Password
$ShowPasswordCheck = New-Object System.Windows.Forms.CheckBox
$ShowPasswordCheck.Text = '显示'
$ShowPasswordCheck.AutoSize = $true
$ShowPasswordCheck.ForeColor = $colorMuted
$ShowPasswordCheck.Location = New-Object System.Drawing.Point(456, 236)
$form.Controls.Add($ShowPasswordCheck)

$RegenerateButton = New-Object System.Windows.Forms.Button
$RegenerateButton.Text = '重新生成'
$RegenerateButton.Location = New-Object System.Drawing.Point(520, 230)
$RegenerateButton.Size = New-Object System.Drawing.Size(110, 30)
$RegenerateButton.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
$RegenerateButton.FlatAppearance.BorderColor = $colorBorder
$RegenerateButton.BackColor = [System.Drawing.Color]::White
$RegenerateButton.ForeColor = $colorText
$RegenerateButton.Cursor = [System.Windows.Forms.Cursors]::Hand
$form.Controls.Add($RegenerateButton)

$UpdateNote = New-Object System.Windows.Forms.Label
$UpdateNote.Text = '检测到已有部署：保留数据库与登录凭据；更新前自动备份数据库并保留旧程序。'
$UpdateNote.ForeColor = $colorWarn
$UpdateNote.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 9)
$UpdateNote.AutoSize = $false
$UpdateNote.Location = New-Object System.Drawing.Point(30, 266)
$UpdateNote.Size = New-Object System.Drawing.Size(660, 22)
$UpdateNote.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
$UpdateNote.Visible = $false
$form.Controls.Add($UpdateNote)

$AdvancedCheck = New-Object System.Windows.Forms.CheckBox
$AdvancedCheck.Text = '高级选项（安装目录、PostgreSQL 端口、Java 内存）'
$AdvancedCheck.AutoSize = $true
$AdvancedCheck.ForeColor = $colorMuted
$AdvancedCheck.Location = New-Object System.Drawing.Point(30, 296)
$form.Controls.Add($AdvancedCheck)

$AdvancedPanel = New-Object System.Windows.Forms.Panel
$AdvancedPanel.Location = New-Object System.Drawing.Point(30, 324)
$AdvancedPanel.Size = New-Object System.Drawing.Size(660, 88)
$AdvancedPanel.BackColor = $colorPanel
$AdvancedPanel.BorderStyle = [System.Windows.Forms.BorderStyle]::FixedSingle
$AdvancedPanel.Visible = $false
$form.Controls.Add($AdvancedPanel)

function New-AdvancedLabel {
    param([string]$Text, [int]$X, [int]$Y, [int]$Width)
    $label = New-Object System.Windows.Forms.Label
    $label.Text = $Text
    $label.ForeColor = $colorText
    $label.AutoSize = $false
    $label.Location = New-Object System.Drawing.Point($X, $Y)
    $label.Size = New-Object System.Drawing.Size($Width, 22)
    $label.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
    $AdvancedPanel.Controls.Add($label)
    return $label
}

function New-AdvancedText {
    param([int]$X, [int]$Y, [int]$Width, [string]$Text = '')
    $box = New-Object System.Windows.Forms.TextBox
    $box.Location = New-Object System.Drawing.Point($X, $Y)
    $box.Size = New-Object System.Drawing.Size($Width, 26)
    $box.Text = $Text
    $box.BorderStyle = [System.Windows.Forms.BorderStyle]::FixedSingle
    $AdvancedPanel.Controls.Add($box)
    return $box
}

[void](New-AdvancedLabel -Text '安装目录' -X 14 -Y 10 -Width 84)
$InstallDirBox = New-AdvancedText -X 104 -Y 6 -Width 532 -Text 'C:\XIAOAI'
[void](New-AdvancedLabel -Text 'PostgreSQL 端口' -X 14 -Y 48 -Width 110)
$DbPortBox = New-AdvancedText -X 132 -Y 44 -Width 80 -Text '5432'
[void](New-AdvancedLabel -Text 'Java 内存上限 (MB)' -X 250 -Y 48 -Width 145)
$MemoryBox = New-AdvancedText -X 404 -Y 44 -Width 80 -Text '1024'
$memoryHint = New-Object System.Windows.Forms.Label
$memoryHint.Text = '范围 256-32768'
$memoryHint.ForeColor = $colorHint
$memoryHint.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 8.5)
$memoryHint.AutoSize = $false
$memoryHint.Location = New-Object System.Drawing.Point(496, 48)
$memoryHint.Size = New-Object System.Drawing.Size(150, 22)
$memoryHint.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
$AdvancedPanel.Controls.Add($memoryHint)

$DeployButton = New-Object System.Windows.Forms.Button
$DeployButton.Text = '一键部署'
$DeployButton.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 12, [System.Drawing.FontStyle]::Bold)
$DeployButton.ForeColor = [System.Drawing.Color]::White
$DeployButton.BackColor = $colorPrimary
$DeployButton.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
$DeployButton.FlatAppearance.BorderSize = 0
$DeployButton.FlatAppearance.MouseOverBackColor = $colorPrimaryDark
$DeployButton.Cursor = [System.Windows.Forms.Cursors]::Hand
$DeployButton.Location = New-Object System.Drawing.Point(30, 422)
$DeployButton.Size = New-Object System.Drawing.Size(660, 44)
$form.Controls.Add($DeployButton)

$StatusLabel = New-Object System.Windows.Forms.Label
$StatusLabel.Text = '确认公网地址后点击“一键部署”'
$StatusLabel.ForeColor = $colorMuted
$StatusLabel.AutoSize = $false
$StatusLabel.Location = New-Object System.Drawing.Point(30, 474)
$StatusLabel.Size = New-Object System.Drawing.Size(660, 22)
$StatusLabel.TextAlign = [System.Drawing.ContentAlignment]::MiddleLeft
$form.Controls.Add($StatusLabel)

$ProgressBar = New-Object System.Windows.Forms.ProgressBar
$ProgressBar.Location = New-Object System.Drawing.Point(30, 498)
$ProgressBar.Size = New-Object System.Drawing.Size(660, 18)
$ProgressBar.Style = [System.Windows.Forms.ProgressBarStyle]::Continuous
$ProgressBar.Minimum = 0
$ProgressBar.Maximum = 100
$ProgressBar.Value = 0
$form.Controls.Add($ProgressBar)

$LogBox = New-Object System.Windows.Forms.TextBox
$LogBox.Location = New-Object System.Drawing.Point(30, 524)
$LogBox.Size = New-Object System.Drawing.Size(660, 116)
$LogBox.Multiline = $true
$LogBox.ReadOnly = $true
$LogBox.ScrollBars = [System.Windows.Forms.ScrollBars]::Vertical
$LogBox.BackColor = $colorPanel
$LogBox.ForeColor = $colorMuted
$LogBox.BorderStyle = [System.Windows.Forms.BorderStyle]::FixedSingle
$LogBox.Font = New-Object System.Drawing.Font('Consolas', 8.5)
$LogBox.Anchor = [System.Windows.Forms.AnchorStyles]::Top -bor [System.Windows.Forms.AnchorStyles]::Left -bor [System.Windows.Forms.AnchorStyles]::Right -bor [System.Windows.Forms.AnchorStyles]::Bottom
$form.Controls.Add($LogBox)

$script:EditableControls = @(
    $PublicHostBox, $PortBox, $AdminUserBox, $PasswordBox, $ShowPasswordCheck,
    $RegenerateButton, $InstallDirBox, $DbPortBox, $MemoryBox, $AdvancedCheck
)

function Set-AdvancedLayout {
    $visible = $AdvancedCheck.Checked
    $AdvancedPanel.Visible = $visible
    if ($visible) {
        $DeployButton.Top = 422
    } else {
        $DeployButton.Top = 332
    }
    $StatusLabel.Top = $DeployButton.Top + 52
    $ProgressBar.Top = $StatusLabel.Top + 24
    $LogBox.Top = $ProgressBar.Top + 26
    $LogBox.Height = $form.ClientSize.Height - $LogBox.Top - 20
}

function Update-FormMode {
    $state = $null
    $dir = $InstallDirBox.Text.Trim()
    if (Test-ValidInstallPath $dir) {
        try {
            $full = [System.IO.Path]::GetFullPath($dir).TrimEnd('\')
            $state = Read-DeployState -InstallDir $full
        } catch {
            $state = $null
        }
    }
    $script:LoadedState = $state
    $script:IsUpdateMode = ($null -ne $state)

    if ($script:IsUpdateMode -and -not $script:Deploying) {
        $PublicHostBox.Text = [string]$state.publicHost
        $PortBox.Text = [string]$state.httpPort
        $AdminUserBox.Text = [string]$state.adminUser
        $PasswordBox.Text = [string]$state.adminPassword
        $DbPortBox.Text = [string]$state.dbPort
        $MemoryBox.Text = [string]$state.javaMemoryMb
    }

    if ($script:IsUpdateMode) {
        $completed = [bool](Get-PropertyValue $state 'completed' $true)
        if ($completed) {
            $UpdateNote.Text = '检测到已有部署：保留数据库与登录凭据；更新前自动备份数据库并保留旧程序。'
            $DeployButton.Text = '更新部署'
        } else {
            $UpdateNote.Text = '检测到未完成的部署：将沿用已生成的凭据继续完成。'
            $DeployButton.Text = '继续部署'
        }
        $UpdateNote.Visible = $true
    } else {
        $UpdateNote.Visible = $false
        $DeployButton.Text = '一键部署'
    }

    foreach ($ctrl in $script:EditableControls) { $ctrl.Enabled = $true }
    $DeployButton.Enabled = $true
    if ($script:IsUpdateMode) {
        $AdminUserBox.Enabled = $false
        $PasswordBox.Enabled = $false
        $ShowPasswordCheck.Enabled = $false
        $RegenerateButton.Enabled = $false
        $DbPortBox.Enabled = $false
    }
    if ($script:Deploying) {
        foreach ($ctrl in $script:EditableControls) { $ctrl.Enabled = $false }
        $DeployButton.Enabled = $false
    }
}

function Read-DeployOptionsFromForm {
    $installDir = $InstallDirBox.Text.Trim()
    if (-not (Test-ValidInstallPath $installDir)) {
        throw '安装目录需要是英文路径（例如 C:\XIAOAI），不含空格，长度在 90 个字符以内'
    }
    $publicHost = $PublicHostBox.Text.Trim().ToLowerInvariant()
    if (-not (Test-ValidPublicHost $publicHost)) {
        throw '公网 IP 或域名格式有误，请填写例如 1.2.3.4 或 example.com'
    }
    $portText = $PortBox.Text.Trim()
    if ($portText -notmatch '^\d{1,5}$') { throw '访问端口需要是 1-65535 之间的整数' }
    $httpPort = [int]$portText
    if (-not (Test-ValidPort $httpPort)) { throw '访问端口需要是 1-65535 之间的整数' }

    $dbPortText = $DbPortBox.Text.Trim()
    if ($dbPortText -notmatch '^\d{1,5}$') { throw 'PostgreSQL 端口需要是 1-65535 之间的整数' }
    $dbPort = [int]$dbPortText
    if (-not (Test-ValidPort $dbPort)) { throw 'PostgreSQL 端口需要是 1-65535 之间的整数' }

    $memoryText = $MemoryBox.Text.Trim()
    if ($memoryText -notmatch '^\d{1,5}$') { throw 'Java 内存上限需要是 256-32768 之间的整数' }
    $memoryMb = [int]$memoryText
    if ($memoryMb -lt 256 -or $memoryMb -gt 32768) { throw 'Java 内存上限需要是 256-32768 之间的整数' }

    $isUpdate = $false
    try {
        $fullDir = [System.IO.Path]::GetFullPath($installDir).TrimEnd('\')
        $statePath = Get-DeployStatePath -InstallDir $fullDir
        $isUpdate = Test-Path -LiteralPath $statePath
    } catch {
        $isUpdate = $false
    }

    $adminUser = $AdminUserBox.Text.Trim().ToLowerInvariant()
    $adminPassword = $PasswordBox.Text
    if (-not $isUpdate) {
        if (-not (Test-ValidAdminUser $adminUser)) {
            throw '管理员账号需要是 1-50 位字母、数字、点、下划线或连字符'
        }
        if (-not (Test-ValidAdminPassword $adminPassword)) {
            throw '管理员密码需要是 8-72 位不含空格的英文、数字和常见符号'
        }
        if ($dbPort -eq $httpPort) {
            throw 'PostgreSQL 端口与访问端口需要设置成不同端口'
        }
    }

    return @{
        PackageRoot = $script:PackageRoot
        InstallDir = $installDir
        PublicHost = $publicHost
        HttpPort = $httpPort
        AdminUser = $adminUser
        AdminPassword = $adminPassword
        DbPort = $dbPort
        MemoryMb = $memoryMb
    }
}

function Show-ResultDialog {
    param([Parameter(Mandatory = $true)]$Owner, [Parameter(Mandatory = $true)]$Result)
    $dlg = New-Object System.Windows.Forms.Form
    $dlg.Text = '部署完成'
    $dlg.ClientSize = New-Object System.Drawing.Size(620, 380)
    $dlg.StartPosition = 'CenterParent'
    $dlg.FormBorderStyle = 'FixedDialog'
    $dlg.MaximizeBox = $false
    $dlg.MinimizeBox = $false
    $dlg.BackColor = [System.Drawing.Color]::White
    $dlg.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 9.5)

    $okHeader = New-Object System.Windows.Forms.Panel
    $okHeader.Dock = 'Top'
    $okHeader.Height = 72
    $okHeader.BackColor = $colorSuccess
    $dlg.Controls.Add($okHeader)
    $okTitle = New-Object System.Windows.Forms.Label
    $okTitle.Text = 'XIAOAI 已部署成功'
    $okTitle.ForeColor = [System.Drawing.Color]::White
    $okTitle.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 16, [System.Drawing.FontStyle]::Bold)
    $okTitle.AutoSize = $true
    $okTitle.Location = New-Object System.Drawing.Point(24, 20)
    $okHeader.Controls.Add($okTitle)

    $urlLabel = New-Object System.Windows.Forms.Label
    $urlLabel.Text = '访问地址'
    $urlLabel.ForeColor = $colorMuted
    $urlLabel.Location = New-Object System.Drawing.Point(28, 94)
    $urlLabel.Size = New-Object System.Drawing.Size(100, 24)
    $dlg.Controls.Add($urlLabel)
    $urlLink = New-Object System.Windows.Forms.LinkLabel
    $urlLink.Text = [string]$Result.Url
    $urlLink.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 11, [System.Drawing.FontStyle]::Bold)
    $urlLink.ForeColor = $colorPrimary
    $urlLink.AutoSize = $true
    $urlLink.Location = New-Object System.Drawing.Point(140, 92)
    $dlg.Controls.Add($urlLink)

    $userLabel = New-Object System.Windows.Forms.Label
    $userLabel.Text = '管理员账号'
    $userLabel.ForeColor = $colorMuted
    $userLabel.Location = New-Object System.Drawing.Point(28, 136)
    $userLabel.Size = New-Object System.Drawing.Size(100, 24)
    $dlg.Controls.Add($userLabel)
    $userText = New-Object System.Windows.Forms.TextBox
    $userText.Text = [string]$Result.AdminUser
    $userText.ReadOnly = $true
    $userText.Location = New-Object System.Drawing.Point(140, 132)
    $userText.Size = New-Object System.Drawing.Size(320, 26)
    $dlg.Controls.Add($userText)

    $passLabel = New-Object System.Windows.Forms.Label
    $passLabel.Text = '管理员密码'
    $passLabel.ForeColor = $colorMuted
    $passLabel.Location = New-Object System.Drawing.Point(28, 176)
    $passLabel.Size = New-Object System.Drawing.Size(100, 24)
    $dlg.Controls.Add($passLabel)
    $preserved = [bool](Get-PropertyValue $Result 'PreservedCredentials' $false)
    $displayPassword = [string]$Result.AdminPassword
    if ($preserved) {
        $displayPassword = '沿用已有密码（若曾在控制台修改，请使用新密码）'
    }

    $passText = New-Object System.Windows.Forms.TextBox
    $passText.Text = $displayPassword
    $passText.ReadOnly = $true
    $passText.Location = New-Object System.Drawing.Point(140, 172)
    $passText.Size = New-Object System.Drawing.Size(320, 26)
    $dlg.Controls.Add($passText)

    $note = New-Object System.Windows.Forms.Label
    if ($preserved) {
        $note.Text = "更新保留了原有数据库和管理员账号；如已在控制台改过密码，请使用新密码。登录记录保存在 $($Result.InstallDir)\config\deployment.json（仅管理员可读）。"
    } else {
        $note.Text = "登录信息保存在 $($Result.InstallDir)\config\deployment.json（仅管理员可读）。再次运行部署包可更新版本或公网地址。"
    }
    $note.ForeColor = $colorWarn
    $note.Font = New-Object System.Drawing.Font('Microsoft YaHei UI', 8.5)
    $note.AutoSize = $false
    $note.Location = New-Object System.Drawing.Point(28, 214)
    $note.Size = New-Object System.Drawing.Size(564, 40)
    $dlg.Controls.Add($note)

    $openButton = New-Object System.Windows.Forms.Button
    $openButton.Text = '打开管理页面'
    $openButton.Location = New-Object System.Drawing.Point(28, 314)
    $openButton.Size = New-Object System.Drawing.Size(170, 38)
    $openButton.BackColor = $colorPrimary
    $openButton.ForeColor = [System.Drawing.Color]::White
    $openButton.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
    $openButton.FlatAppearance.BorderSize = 0
    $openButton.Cursor = [System.Windows.Forms.Cursors]::Hand
    $dlg.Controls.Add($openButton)

    $copyButton = New-Object System.Windows.Forms.Button
    $copyButton.Text = '复制登录信息'
    $copyButton.Location = New-Object System.Drawing.Point(212, 314)
    $copyButton.Size = New-Object System.Drawing.Size(150, 38)
    $copyButton.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
    $copyButton.FlatAppearance.BorderColor = $colorBorder
    $copyButton.BackColor = [System.Drawing.Color]::White
    $copyButton.ForeColor = $colorText
    $copyButton.Cursor = [System.Windows.Forms.Cursors]::Hand
    $dlg.Controls.Add($copyButton)

    $closeButton = New-Object System.Windows.Forms.Button
    $closeButton.Text = '关闭'
    $closeButton.Location = New-Object System.Drawing.Point(460, 314)
    $closeButton.Size = New-Object System.Drawing.Size(132, 38)
    $closeButton.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
    $closeButton.FlatAppearance.BorderColor = $colorBorder
    $closeButton.BackColor = [System.Drawing.Color]::White
    $closeButton.ForeColor = $colorText
    $closeButton.Cursor = [System.Windows.Forms.Cursors]::Hand
    $dlg.Controls.Add($closeButton)

    $script:ResultDialogUrl = [string]$Result.Url
    $script:ResultDialogLoginText = "XIAOAI 访问地址：$($Result.Url)`r`n管理员账号：$($Result.AdminUser)`r`n管理员密码：$displayPassword"

    $openHandler = {
        try { Start-Process $script:ResultDialogUrl } catch {
            [System.Windows.Forms.MessageBox]::Show('打开浏览器失败，请手动复制访问地址。', '提示', 'OK', 'Warning') | Out-Null
        }
    }
    $urlLink.Add_LinkClicked([System.Windows.Forms.LinkLabelLinkClickedEventHandler]$openHandler)
    $openButton.Add_Click([System.EventHandler]$openHandler)
    $copyButton.Add_Click({
        try {
            [System.Windows.Forms.Clipboard]::SetText($script:ResultDialogLoginText)
            $this.Text = '已复制'
        } catch {
            [System.Windows.Forms.MessageBox]::Show('复制失败，请选中文本框手动复制。', '提示', 'OK', 'Warning') | Out-Null
        }
    })
    $closeButton.Add_Click({ $this.FindForm().Close() })
    [void]$dlg.ShowDialog($Owner)
}

$AdvancedCheck.Add_CheckedChanged({ Set-AdvancedLayout })
$ShowPasswordCheck.Add_CheckedChanged({ $PasswordBox.UseSystemPasswordChar = -not $ShowPasswordCheck.Checked })
$RegenerateButton.Add_Click({ $PasswordBox.Text = New-RandomSecret -Length 20 })
$InstallDirBox.Add_Leave({ Update-FormMode })
$form.Add_Shown({
    $detected = Get-LocalIPv4
    Update-FormMode
    if (-not $script:IsUpdateMode) {
        if ($detected -and -not $PublicHostBox.Text.Trim()) { $PublicHostBox.Text = $detected }
        if (-not $PasswordBox.Text) { $PasswordBox.Text = New-RandomSecret -Length 20 }
    }
    Set-AdvancedLayout
    $PublicHostBox.Focus()
})

$DeployButton.Add_Click({
    if ($script:Deploying) { return }
    $options = $null
    try {
        $options = Read-DeployOptionsFromForm
    } catch {
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, '请检查输入', 'OK', 'Warning') | Out-Null
        return
    }
    $script:Deploying = $true
    $script:DeployResult = $null
    $script:DeployError = $null
    $deployLogDir = Join-Path ([System.IO.Path]::GetFullPath([string]$options.InstallDir).TrimEnd('\')) 'logs'
    $script:DeployLogDir = $deployLogDir
    $script:DeployLogPath = Join-Path $deployLogDir 'deploy.log'
    $DeployButton.Text = '正在部署，请稍候...'
    foreach ($ctrl in $script:EditableControls) { $ctrl.Enabled = $false }
    $DeployButton.Enabled = $false
    $LogBox.Clear()
    $ProgressBar.Value = 0
    $StatusLabel.Text = '开始部署...'
    [System.Windows.Forms.Application]::DoEvents()

    $logCallback = {
        param($line)
        $LogBox.AppendText($line + "`r`n")
        $LogBox.SelectionStart = $LogBox.TextLength
        $LogBox.ScrollToCaret()
        if (Test-Path -LiteralPath $script:DeployLogDir) {
            try {
                Add-Content -LiteralPath $script:DeployLogPath -Value ("[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $line) -Encoding UTF8
            } catch {
                # Log persistence is best effort; the UI log remains available for this run.
            }
        }
        [System.Windows.Forms.Application]::DoEvents()
    }
    $progressCallback = {
        param($pct, $label)
        if ($pct -lt 0) { $pct = 0 }
        if ($pct -gt 100) { $pct = 100 }
        $ProgressBar.Value = [int]$pct
        $StatusLabel.Text = $label
        [System.Windows.Forms.Application]::DoEvents()
    }
    $pulseCallback = { [System.Windows.Forms.Application]::DoEvents() }

    try {
        $script:DeployResult = Invoke-XiaoaiDeploy -Options $options -OnLog $logCallback -OnProgress $progressCallback -OnPulse $pulseCallback
        $ProgressBar.Value = 100
        $StatusLabel.Text = '部署完成'
    } catch {
        $script:DeployError = $_.Exception.Message
        $LogBox.AppendText("[错误] " + $script:DeployError + "`r`n")
        if (Test-Path -LiteralPath $script:DeployLogDir) {
            try {
                Add-Content -LiteralPath $script:DeployLogPath -Value ("[{0}] [错误] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $script:DeployError) -Encoding UTF8
            } catch {
                # Log persistence is best effort; the error dialog remains available for this run.
            }
        }
        $StatusLabel.Text = '部署失败，请查看错误提示'
        $ProgressBar.Value = 0
    } finally {
        $script:Deploying = $false
        Update-FormMode
        [System.Windows.Forms.Application]::DoEvents()
    }

    if ($null -ne $script:DeployResult) {
        Show-ResultDialog -Owner $form -Result $script:DeployResult
    } elseif ($script:DeployError) {
        [System.Windows.Forms.MessageBox]::Show("部署未完成：`r`n`r`n" + $script:DeployError, 'XIAOAI 一键部署', 'OK', 'Error') | Out-Null
    }
})

$form.Add_FormClosing({
    param($sender, $e)
    if ($script:Deploying) {
        $e.Cancel = $true
        [System.Windows.Forms.MessageBox]::Show('部署正在进行，请等待其完成。', 'XIAOAI 一键部署', 'OK', 'Information') | Out-Null
    }
})

[void]$form.ShowDialog()
