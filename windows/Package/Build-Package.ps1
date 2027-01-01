# Optional developer build. Requires Windows SDK tools in PATH and an existing signing certificate.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)]
    [ValidatePattern('^[0-9A-Fa-f]{40}$')]
    [string]$Thumbprint,
    [string]$Destination = (Join-Path $PWD 'UltimateRemote-0.5.0.0-x64.msix')
)
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $Destination) { throw 'Choose a new output file.' }
$certificate = Get-Item -LiteralPath "Cert:\CurrentUser\My\$Thumbprint"
if (-not $certificate.HasPrivateKey) { throw 'The signing certificate must have a private key.' }
$pack = (Get-Command MakeAppx.exe -CommandType Application).Source
$sign = (Get-Command SignTool.exe -CommandType Application).Source
$root = Join-Path ([System.IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
$stage = Join-Path $root 'stage'
$bundle = Join-Path $root 'remote.msix'
try {
    New-Item -ItemType Directory -Path $stage | Out-Null
    dotnet publish (Join-Path $PSScriptRoot '..\Desktop\UltimateRemote.csproj') -c Release -r win-x64 --self-contained true -o (Join-Path $stage 'Desktop')
    if ($LASTEXITCODE -ne 0) { throw 'Desktop publish failed.' }
    Copy-Item -Recurse -LiteralPath (Join-Path $PSScriptRoot 'Assets') -Destination $stage
    [xml]$manifest = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'AppxManifest.xml') -Raw
    $manifest.Package.Identity.SetAttribute('Publisher', $certificate.Subject)
    $manifest.Save((Join-Path $stage 'AppxManifest.xml'))
    & $pack pack /d $stage /p $bundle /h SHA256
    if ($LASTEXITCODE -ne 0) { throw 'Package validation or packing failed.' }
    & $sign sign /sha1 $Thumbprint /fd SHA256 $bundle
    if ($LASTEXITCODE -ne 0) { throw 'Signing failed.' }
    & $sign verify /pa $bundle
    if ($LASTEXITCODE -ne 0) { throw 'The signature is not trusted.' }
    Move-Item -LiteralPath $bundle -Destination $Destination
} finally {
    if (Test-Path -LiteralPath $root) { Remove-Item -Recurse -Force -LiteralPath $root }
}
