param(
    [switch]$IncludeDatabase,
    [string]$DatabasePath
)

$ErrorActionPreference = 'Stop'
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
        'First launch creates a database with the existing default admin and demo transactions.'
    }
    @"
Accounting System - portable Windows app

1. Extract the entire ZIP to a writable folder, such as Documents or a USB drive.
2. Double-click AccountingSystem.exe. No installer or separate Java installation is needed.
3. Keep the app, runtime, and accounting.db together when moving this folder.

$dataNote
Changes are saved in accounting.db beside AccountingSystem.exe.
Close the app before zipping the whole folder for backup or moving it.
An older ZIP is a snapshot; it does not receive later changes.
To update the app, keep a backup and copy your current database into the new app folder
while both copies are closed. Keep any accounting.db-wal file with its database.
This build targets the same Windows CPU architecture as the build JDK.

Forgot password emails: copy mail.properties.example to mail.properties in this folder.
Set gmail.address and gmail.appPassword using a Google App Password (not your Gmail password).
Enable Google 2-Step Verification first: https://myaccount.google.com/apppasswords
Use Forgot password? on the sign-in screen; enter the email registered to your account.
The demo address admin@company.com is not your Gmail address.
Keep mail.properties private and exclude it when sharing this folder or making a shared ZIP.
The build script includes only the blank example, never your sender credentials.
"@ | Set-Content -LiteralPath (Join-Path $appDir 'START-HERE.txt') -Encoding UTF8

    $zipPath = Join-Path $outputDir 'AccountingSystem-portable.zip'
    Compress-Archive -LiteralPath $appDir -DestinationPath $zipPath
    Write-Host "Portable app: $appDir\AccountingSystem.exe"
    Write-Host "Portable ZIP: $zipPath"
} finally {
    Pop-Location
}
