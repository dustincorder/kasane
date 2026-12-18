[CmdletBinding()]
param(
    [switch]$Nightly,
    [switch]$StableOnly,
    [switch]$Uninstall,
    [string]$InstallDir = ""
)

$ErrorActionPreference = "Stop"
$Repo = if ($env:KASANE_REPO) { $env:KASANE_REPO } else { "dustincorder/kasane" }

if ($IsLinux -or $IsMacOS) {
    Write-Error "This script is for Windows. On Linux use: curl -fsSL https://raw.githubusercontent.com/$Repo/main/scripts/install.sh | sh"
    exit 1
}

$Channel = if ($Nightly) { "nightly" } else { "stable" }
if (-not $InstallDir) {
    $InstallDir = if ($Channel -eq "nightly") {
        Join-Path $env:LOCALAPPDATA "Kasane-Nightly"
    } else {
        Join-Path $env:LOCALAPPDATA "Kasane"
    }
}

$AppName = if ($Channel -eq "nightly") { "Kasane Nightly" } else { "Kasane" }
$StartMenuDir = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs"
$ShortcutPath = Join-Path $StartMenuDir "$AppName.lnk"

if ($Uninstall) {
    if (Test-Path $InstallDir) { Remove-Item -Recurse -Force $InstallDir }
    if (Test-Path $ShortcutPath) { Remove-Item -Force $ShortcutPath }
    Write-Host "Removed $AppName."
    exit 0
}

$Headers = @{
    "Accept"     = "application/vnd.github+json"
    "User-Agent" = "kasane-installer"
}

$Release = $null
if ($Channel -eq "stable") {
    try {
        $Release = Invoke-RestMethod -Uri "https://api.github.com/repos/$Repo/releases/latest" -Headers $Headers
    } catch {
        if ($StableOnly) {
            throw "No stable release found for $Repo."
        }
        Write-Host "No stable release published yet; falling back to latest Nightly pre-release..."
        $Channel = "nightly"
    }
}

if ($Channel -eq "nightly" -and -not $Release) {
    $Releases = Invoke-RestMethod -Uri "https://api.github.com/repos/$Repo/releases?per_page=30" -Headers $Headers
    $Release = $Releases | Where-Object {
        -not $_.draft -and ($_.assets | Where-Object { $_.name -match 'windows-x86_64.*\.zip$' })
    } | Select-Object -First 1
}

if (-not $Release) {
    throw "No matching release found for $Repo."
}

$Asset = $Release.assets | Where-Object { $_.name -match 'windows-x86_64.*\.zip$' } | Select-Object -First 1
if (-not $Asset) {
    throw "Could not find a Windows x86_64 zip asset in release $($Release.tag_name)."
}

$TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("kasane-install-" + [System.Guid]::NewGuid().ToString("N").Substring(0, 8))
New-Item -ItemType Directory -Path $TempDir -Force | Out-Null

try {
    $ZipPath = Join-Path $TempDir $Asset.name
    Write-Host "Downloading $($Asset.name)..."
    Invoke-WebRequest -Uri $Asset.browser_download_url -OutFile $ZipPath -UseBasicParsing

    $SumsAsset = $Release.assets | Where-Object { $_.name -eq "SHA256SUMS" } | Select-Object -First 1
    if ($SumsAsset) {
        $SumsPath = Join-Path $TempDir "SHA256SUMS"
        Invoke-WebRequest -Uri $SumsAsset.browser_download_url -OutFile $SumsPath -UseBasicParsing
        $Line = Get-Content $SumsPath | Where-Object { $_ -match ("\s+\*?" + [regex]::Escape($Asset.name) + "$") } | Select-Object -First 1
        if ($Line) {
            $Expected = ($Line -split '\s+')[0].ToLowerInvariant()
            $Actual = (Get-FileHash -Path $ZipPath -Algorithm SHA256).Hash.ToLowerInvariant()
            if ($Expected -ne $Actual) {
                throw "SHA-256 verification failed for $($Asset.name): expected $Expected, got $Actual"
            }
            Write-Host "SHA-256 verified."
        }
    }

    $ExtractDir = Join-Path $TempDir "extract"
    Expand-Archive -Path $ZipPath -DestinationPath $ExtractDir -Force

    $TopDirs = Get-ChildItem -Path $ExtractDir -Directory
    $SourceDir = if ($TopDirs.Count -eq 1) { $TopDirs[0].FullName } else { $ExtractDir }

    if (Test-Path $InstallDir) { Remove-Item -Recurse -Force $InstallDir }
    New-Item -ItemType Directory -Path (Split-Path -Parent $InstallDir) -Force | Out-Null
    Move-Item -Path $SourceDir -Destination $InstallDir

    $Exe = Get-ChildItem -Path $InstallDir -Recurse -Filter "*.exe" | Select-Object -First 1
    if ($Exe) {
        New-Item -ItemType Directory -Path $StartMenuDir -Force | Out-Null
        $Shell = New-Object -ComObject WScript.Shell
        $Shortcut = $Shell.CreateShortcut($ShortcutPath)
        $Shortcut.TargetPath = $Exe.FullName
        $Shortcut.WorkingDirectory = $Exe.DirectoryName
        $Shortcut.Save()
    }

    Write-Host "Installed $AppName to $InstallDir"
    if ($Exe) { Write-Host "Executable: $($Exe.FullName)" }
    Write-Host "Note: install mpv (e.g. 'winget install mpv.net' or mpv on PATH) if audio playback does not start."
} finally {
    if (Test-Path $TempDir) { Remove-Item -Recurse -Force $TempDir }
}
