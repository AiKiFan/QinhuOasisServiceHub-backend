<#
.SYNOPSIS
    一次性把 sys_user.password 迁移为 Argon2id，并把 token_version 归零（所有旧 JWT 失效）。

.DESCRIPTION
    数据库连接信息默认从 src\main\resources\application-local.yml 读取（该文件已 gitignore）。
    只需交互式输入两个新密码，密码不写进命令行参数，因此不进 PowerShell 历史、不出现在进程列表。

    执行前会自动用 mysqldump 备份 sys_user 表到 target\backup\。

.PARAMETER Database
    目标库名。默认使用本地配置里的库，可用此参数覆盖（例如 qinhu_oasis_test）。

.PARAMETER AdminUsername
    密码保持独立的管理员账号名，默认 admin。

.PARAMETER Yes
    跳过二次确认（用于自动化）。

.EXAMPLE
    .\scripts\migrate-argon2.ps1

.EXAMPLE
    .\scripts\migrate-argon2.ps1 -Database qinhu_oasis_test
#>
[CmdletBinding()]
param(
    [string]$Database,
    [string]$AdminUsername = "admin",
    [string]$LocalConfig,
    [switch]$Yes
)

$ErrorActionPreference = "Stop"

$backendRoot = Split-Path -Parent $PSScriptRoot
$cpFile = Join-Path $backendRoot "target\cp.txt"
$classesDir = Join-Path $backendRoot "target\migrate-classes"
$backupDir = Join-Path $backendRoot "target\backup"
if (-not $LocalConfig) {
    $LocalConfig = Join-Path $backendRoot "src\main\resources\application-local.yml"
}

function ConvertFrom-Secure([System.Security.SecureString]$s) {
    if ($null -eq $s -or $s.Length -eq 0) { return "" }
    return [System.Net.NetworkCredential]::new("", $s).Password
}

# ---- 前置检查 ----
if (-not (Test-Path $cpFile)) {
    throw "找不到 $cpFile。请先执行: mvn dependency:build-classpath -Dmdep.outputFile=target/cp.txt"
}
if (-not (Test-Path $classesDir)) {
    throw "找不到 $classesDir。请先编译迁移工具:`n  mvn -q compile dependency:build-classpath `"-Dmdep.outputFile=target/cp.txt`"`n  javac -encoding UTF-8 -d target/migrate-classes -cp `"target/classes;$((Get-Content $cpFile -Raw).Trim())`" scripts/MigratePasswordsToArgon2.java"
}
if (-not (Test-Path $LocalConfig)) {
    throw "找不到本地配置 $LocalConfig。请先创建它（可参考 application-local.yml.example）。"
}

# ---- 从本地配置读 datasource（只取 datasource 块，避开 redis/minio 的 url） ----
$lines = Get-Content -LiteralPath $LocalConfig
$dsStart = -1
$dsIndent = 0
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '^(\s*)datasource:\s*$') {
        $dsStart = $i
        $dsIndent = $Matches[1].Length
        break
    }
}
if ($dsStart -lt 0) { throw "$LocalConfig 中找不到 datasource 段" }

$dbUrl = $null; $dbUser = $null; $dbPasswordPlain = $null
for ($i = $dsStart + 1; $i -lt $lines.Count; $i++) {
    $line = $lines[$i]
    if ($line.Trim() -eq "") { continue }
    $indent = $line.Length - $line.TrimStart().Length
    if ($indent -le $dsIndent) { break }
    if ($line -match '^\s*url:\s*(.+?)\s*$')      { $dbUrl = $Matches[1].Trim('"').Trim("'") }
    elseif ($line -match '^\s*username:\s*(.+?)\s*$') { $dbUser = $Matches[1].Trim('"').Trim("'") }
    elseif ($line -match '^\s*password:\s*(.+?)\s*$') { $dbPasswordPlain = $Matches[1].Trim('"').Trim("'") }
}
if (-not $dbUrl -or -not $dbUser -or -not $dbPasswordPlain) {
    throw "$LocalConfig 的 datasource 段缺少 url / username / password"
}

# 允许用 -Database 覆盖库名
$parsedDb = $null
if ($dbUrl -match '//[^/]+/([^?]+)') { $parsedDb = $Matches[1] }
if (-not $Database) { $Database = $parsedDb }
elseif ($parsedDb -and $Database -ne $parsedDb) {
    $dbUrl = $dbUrl -replace "//([^/]+)/$([regex]::Escape($parsedDb))", "//`$1/$Database"
}

Write-Host ""
Write-Host "=== Argon2id 密码迁移 ===" -ForegroundColor Cyan
Write-Host "配置文件 : $LocalConfig"
Write-Host "目标库   : $Database"
Write-Host "数据库账号: $dbUser"
Write-Host "管理员账号: $AdminUsername（保持独立密码）"
Write-Host "其余所有用户: 统一设为同一个新密码"
Write-Host ""
Write-Host "注意：这会重写全部用户密码，不可逆；旧 JWT 全部失效，前端需重新登录。" -ForegroundColor Yellow
if (-not $Yes) {
    $confirm = Read-Host "输入 yes 继续"
    if ($confirm -ne "yes") { Write-Host "已取消。" -ForegroundColor Yellow; exit 0 }
}

# ---- 只交互式输入两个新密码 ----
$adminDefault = ConvertFrom-Secure (Read-Host "请输入【管理员 $AdminUsername 的新密码】" -AsSecureString)
$userDefault = ConvertFrom-Secure (Read-Host "请输入【其余所有用户的新密码】" -AsSecureString)
if ([string]::IsNullOrWhiteSpace($adminDefault)) { throw "管理员密码不能为空" }
if ([string]::IsNullOrWhiteSpace($userDefault)) { throw "普通用户密码不能为空" }

# ---- 备份 sys_user ----
New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$backupFile = Join-Path $backupDir "sys_user_$Database`_$stamp.sql"

Write-Host ""
Write-Host "正在备份 sys_user 到 $backupFile ..." -ForegroundColor Cyan
$env:MYSQL_PWD = $dbPasswordPlain
try {
    # 用 mysqldump 的 --result-file 直接写文件，避免 PowerShell 管道改写字节导致中文数据损坏
    & mysqldump --host=localhost --user=$dbUser --single-transaction --skip-lock-tables `
        "--result-file=$backupFile" $Database sys_user
    if ($LASTEXITCODE -ne 0) { throw "mysqldump 失败（退出码 $LASTEXITCODE）" }
} finally {
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
}
Write-Host "备份完成。" -ForegroundColor Green

# ---- 执行迁移 ----
$env:MIGRATE_DB_URL = $dbUrl
$env:MIGRATE_DB_USER = $dbUser
$env:MIGRATE_DB_PASSWORD = $dbPasswordPlain
$env:MIGRATE_DEFAULT_PASSWORD = $userDefault
$env:MIGRATE_ADMIN_USERNAME = $AdminUsername
$env:MIGRATE_ADMIN_PASSWORD = $adminDefault

$classPath = "$classesDir;$((Get-Content $cpFile -Raw).Trim())"

Write-Host ""
Write-Host "开始迁移 ..." -ForegroundColor Cyan
try {
    Push-Location $backendRoot
    try {
        & java -cp $classPath MigratePasswordsToArgon2
        if ($LASTEXITCODE -ne 0) { throw "迁移失败（退出码 $LASTEXITCODE）" }
    } finally {
        Pop-Location
    }
} finally {
    "MIGRATE_DB_URL", "MIGRATE_DB_USER", "MIGRATE_DB_PASSWORD",
    "MIGRATE_DEFAULT_PASSWORD", "MIGRATE_ADMIN_USERNAME", "MIGRATE_ADMIN_PASSWORD" |
        ForEach-Object { Remove-Item "Env:\$_" -ErrorAction SilentlyContinue }
}

Write-Host ""
Write-Host "=== 迁移完成 ===" -ForegroundColor Green
Write-Host "备份文件: $backupFile"
Write-Host "如需回滚: mysql --user=$dbUser -p $Database < `"$backupFile`""
