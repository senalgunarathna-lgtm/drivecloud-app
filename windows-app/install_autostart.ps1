# Makes Drive Cloud start when you sign in to Windows (hidden, in the tray).
# Usage:
#   .\install_autostart.ps1            -> turn auto-start on
#   .\install_autostart.ps1 -Remove    -> turn auto-start off
param([switch]$Remove)

$startup = [Environment]::GetFolderPath("Startup")
$shortcutPath = Join-Path $startup "Drive Cloud.lnk"

if ($Remove) {
    if (Test-Path $shortcutPath) { Remove-Item $shortcutPath; Write-Host "Auto-start removed." }
    else { Write-Host "Auto-start was not set." }
    exit 0
}

$exe = Join-Path $PSScriptRoot "dist\DriveCloud.exe"
if (-not (Test-Path $exe)) {
    Write-Host "DriveCloud.exe not found. Run build.bat first." -ForegroundColor Red
    exit 1
}

$shell = New-Object -ComObject WScript.Shell
$shortcut = $shell.CreateShortcut($shortcutPath)
$shortcut.TargetPath = $exe
$shortcut.Arguments = "--tray"
$shortcut.WorkingDirectory = Split-Path $exe
$shortcut.Description = "Drive Cloud"
$shortcut.Save()
Write-Host "Auto-start on. Drive Cloud will start hidden at sign-in: $shortcutPath"
