# Sets a folder aside on a disk of this Windows machine, for the space that it lends, and lets the service write there.
# 'hermod space' runs it as an administrator: space.ps1 <a folder that is there>. It prints the new folder.
param([Parameter(Mandatory = $true)][string]$In)
$ErrorActionPreference = "Stop"
function No($m) { [Console]::Error.WriteLine("hermod: $m"); exit 1 }
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { No "this needs an administrator" }
if (-not (Test-Path -LiteralPath $In -PathType Container)) { No "there is no folder $In on $($env:COMPUTERNAME.ToLower()): make it there first" }
$whole = (Resolve-Path -LiteralPath $In).ProviderPath.TrimEnd('\')
foreach ($theirs in @("$env:SystemDrive\Users", $env:SystemRoot, $env:ProgramFiles, ${env:ProgramFiles(x86)})) {
    if ($theirs -and ($whole -eq $theirs -or $whole.StartsWith("$theirs\", [StringComparison]::OrdinalIgnoreCase))) { No "that is somebody's home, or Windows' own: take a folder on a disk" }
}
$dir = Join-Path $whole "hermod-space"
if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
# Only the service, the system and the administrators open it; what is above it gives nobody else a way in.
& icacls $dir /inheritance:r /grant:r "*S-1-5-19:(OI)(CI)F" "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" | Out-Null
if ($LASTEXITCODE -ne 0) { No "the rights of $dir could not be set" }
Write-Output $dir
