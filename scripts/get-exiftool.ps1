# Downloads the official ExifTool for Windows into tools/exiftool, where Lens-Lock finds it on startup.
# The archive is checked against the SHA-256 published on exiftool.org before anything is unpacked.
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$root = Split-Path -Parent $PSScriptRoot
$target = Join-Path $root 'tools\exiftool'
$work = Join-Path ([IO.Path]::GetTempPath()) ('lenslock-exiftool-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $work | Out-Null
try {
    $client = New-Object Net.WebClient
    $version = $client.DownloadString('https://exiftool.org/ver.txt').Trim()
    $name = "exiftool-${version}_64"
    $sums = $client.DownloadString('https://exiftool.org/checksums.txt')
    $match = [regex]::Match($sums, "SHA2-256\($([regex]::Escape($name))\.zip\)=\s*([0-9a-f]{64})")
    if (-not $match.Success) { throw "No published checksum found for $name.zip" }

    Write-Output "Downloading ExifTool $version ..."
    $zip = Join-Path $work "$name.zip"
    Invoke-WebRequest -UseBasicParsing -UserAgent 'curl/8' -OutFile $zip `
        -Uri "https://sourceforge.net/projects/exiftool/files/$name.zip/download"
    $actual = (Get-FileHash $zip -Algorithm SHA256).Hash.ToLower()
    if ($actual -ne $match.Groups[1].Value) { throw "Checksum mismatch, refusing to install. Got $actual" }

    Expand-Archive $zip -DestinationPath $work
    if (Test-Path $target) { Remove-Item $target -Recurse -Force }
    New-Item -ItemType Directory -Path $target -Force | Out-Null
    Copy-Item (Join-Path $work "$name\*") $target -Recurse
    # The official build is named exiftool(-k).exe, which waits for a key press.
    Rename-Item -LiteralPath (Join-Path $target 'exiftool(-k).exe') 'exiftool.exe'
    Write-Output "Installed ExifTool $version in $target. Restart the backend to use it."
} finally {
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue
}
