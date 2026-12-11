param(
    [switch]$IncludeDatabase,
    [string]$DatabasePath,
    [string]$SyncUrl = ''
)

$ErrorActionPreference = 'Stop'
if ($SyncUrl) {
    $endpoint = [Uri]$SyncUrl
    if (!$endpoint.IsAbsoluteUri -or $endpoint.UserInfo -or $endpoint.Query -or $endpoint.Fragment -or
        ($endpoint.Scheme -ne 'https' -and !($endpoint.Scheme -eq 'http' -and $endpoint.Host -in @('localhost', '127.0.0.1'))) -or
        $SyncUrl -notmatch '^[A-Za-z0-9._~:/-]+$') {
        throw 'SyncUrl must be an HTTPS API root URL without credentials, query parameters, or shell metacharacters.'
    }
    $SyncUrl = $SyncUrl.TrimEnd('/')
}
$projectRoot = $PSScriptRoot
$jdkBin = Split-Path (Get-Command jpackage.exe -ErrorAction Stop).Source
$javaExe = Join-Path $jdkBin 'java.exe'
$jpackageExe = Join-Path $jdkBin 'jpackage.exe'
$buildId = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$inputDir = Join-Path $projectRoot "target\portable-$buildId"
$outputDir = Join-Path $projectRoot "dist\portable-$buildId"
$appDir = Join-Path $outputDir 'AccountingSystem'
$iconPath = Join-Path $inputDir 'AccountingSystem.ico'
$sourceDatabase = if ($DatabasePath) {
    [System.IO.Path]::GetFullPath($DatabasePath)
} else {
    Join-Path $projectRoot 'accounting.db'
}

if ($IncludeDatabase -and !(Test-Path -LiteralPath $sourceDatabase -PathType Leaf)) {
    throw "Cannot include data: $sourceDatabase does not exist."
}
New-Item -ItemType Directory -Path $inputDir, $outputDir -Force | Out-Null
Push-Location $projectRoot
try {
    & mvn package -Pportable "-Dportable.input=$inputDir"
    if ($LASTEXITCODE -ne 0) { throw 'Maven build failed.' }
    Copy-Item -LiteralPath (Join-Path $projectRoot 'target\accounting-system-1.0.0.jar') -Destination $inputDir

    & $javaExe '-Djava.awt.headless=true' (Join-Path $projectRoot 'scripts\BuildAppIcon.java') `
        (Join-Path $projectRoot 'src\main\resources\branding\accounting-logo-blue.png') $iconPath
    if ($LASTEXITCODE -ne 0) { throw 'Windows app icon generation failed.' }

    & $jpackageExe --type app-image --name AccountingSystem --app-version 1.0.0 `
        --input $inputDir --main-jar accounting-system-1.0.0.jar --main-class AccountingSystem `
        --icon $iconPath `
        --dest $outputDir --add-modules java.desktop,java.sql,java.net.http,java.naming,java.security.sasl,jdk.crypto.ec,jdk.unsupported `
        --jlink-options '--strip-debug --no-man-pages --no-header-files' `
        --java-options '-Daccounting.dataDir=$APPDIR/..'
    if ($LASTEXITCODE -ne 0) { throw 'Portable app packaging failed.' }
    @'
# Copy this file to mail.properties beside AccountingSystem.exe.
# Enable Google 2-Step Verification and create an App Password:
# https://myaccount.google.com/apppasswords
# Use an App Password, not your normal Gmail password.
gmail.address=
gmail.appPassword=
# Keep mail.properties private; do not include it in shared ZIPs.
'@ | Set-Content -LiteralPath (Join-Path $appDir 'mail.properties.example') -Encoding ASCII

    if ($IncludeDatabase) {
        & $javaExe --class-path "$inputDir\*" (Join-Path $projectRoot 'scripts\DatabaseSnapshot.java') `
            $sourceDatabase (Join-Path $appDir 'accounting.db')
        if ($LASTEXITCODE -ne 0) { throw 'Database snapshot failed; no ZIP was created.' }
    }

    $dataNote = if ($IncludeDatabase) { 'This copy includes your users and transactions at build time.' } else {
        'First launch creates a local database with the default admin account and an empty ledger.'
    }
    @'
@echo off
setlocal
set "ACCOUNTING_API_URL="
set "ACCOUNTING_SYNC_URL="
start "" /D "%~dp0" "%~dp0AccountingSystem.exe"
endlocal
'@ | Set-Content -LiteralPath (Join-Path $appDir 'Start Local.cmd') -Encoding ASCII
    @"
@echo off
setlocal
set "ACCOUNTING_API_URL="
set "ACCOUNTING_SYNC_URL=$SyncUrl"
start "" /D "%~dp0" "%~dp0AccountingSystem.exe"
endlocal
"@ | Set-Content -LiteralPath (Join-Path $appDir 'Start Synced.cmd') -Encoding ASCII
    if ($SyncUrl) {
        @"
@echo off
setlocal
set "ACCOUNTING_API_URL=$SyncUrl"
start "" /D "%~dp0" "%~dp0AccountingSystem.exe"
endlocal
"@ | Set-Content -LiteralPath (Join-Path $appDir 'Start Online.cmd') -Encoding ASCII
    }
    @"
Accounting System - portable Windows app

1. Extract the entire ZIP to a writable folder, such as Documents or a USB drive.
2. Double-click Start Synced.cmd for offline work with optional cloud sync.
   Start Local.cmd opens SQLite without a prefilled cloud URL.
   If included, Start Online.cmd uses the original internet-required cloud mode.
   No installer or separate Java installation is needed.
3. Keep the app, runtime, and accounting.db together when moving this folder.

$dataNote
Changes are saved in accounting.db beside AccountingSystem.exe.
Deploy the updated backend before enabling sync. Sign into your local account, then
click Link / Sign In to Cloud and enter that same email's cloud password. To create
the matching cloud account, select Create this account in the cloud.
This combines the account's local and cloud entries; independent copies of the same
transaction are not automatically deduplicated. On new devices, start with an empty
local account and download cloud data. Other accounts' ledgers remain separate.
Sync runs every 30 seconds while the dashboard is visible and the cloud session is
signed in. Sync Now runs it immediately. Review Conflicts lets you keep local/cloud
versions or decide later. Pending changes survive outages and restart.
Cloud sign-in is required again after restart or session expiry; passwords and cloud
tokens are never saved on disk. Passwords and historical activity logs do not sync.
The original direct online mode requires internet and does not cache the ledger.
Close the app before zipping the whole folder for backup or moving it.
An older ZIP is a snapshot; it does not receive later changes.
To update the app, keep a backup and copy your current database into the new app folder
while both copies are closed. Keep any accounting.db-wal file with its database.
This build targets the same Windows CPU architecture as the build JDK.

Local forgot password emails: copy mail.properties.example to mail.properties in this folder.
Set gmail.address and gmail.appPassword using a Google App Password (not your Gmail password).
Enable Google 2-Step Verification first: https://myaccount.google.com/apppasswords
Use Forgot password? on the sign-in screen; enter the email registered to your account.
The demo address admin@company.com is not your Gmail address.
Keep mail.properties private and exclude it when sharing this folder or making a shared ZIP.
The build script includes only the blank example, never your sender credentials.
Cloud password reset uses the sender configured on the Railway backend.
"@ | Set-Content -LiteralPath (Join-Path $appDir 'START-HERE.txt') -Encoding UTF8

    $zipPath = Join-Path $outputDir 'AccountingSystem-portable.zip'
    Compress-Archive -LiteralPath $appDir -DestinationPath $zipPath
    Write-Host "Portable app: $appDir\AccountingSystem.exe"
    Write-Host "Portable ZIP: $zipPath"
} finally {
    Pop-Location
}
