# Takes hermod off this Windows machine: everything that install.ps1 made, and what hermod kept, its keys included.
# Run as an administrator, from a copy: it removes the folder that it lies in.
param([switch]$WithTheHouseKey)
$ErrorActionPreference = "Stop"
function No($m) { [Console]::Error.WriteLine("hermod: $m"); exit 1 }
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { No "this needs an administrator" }
$root = Join-Path $env:ProgramFiles "hermod"
$data = Join-Path $env:ProgramData "hermod"
if ((Test-Path "$data\lib\owner-secret.json") -and -not $WithTheHouseKey) {
    No "the key of the house is kept on this machine. With the 24 words on paper it can be made again; without them the house is lost. If you have the paper: uninstall.ps1 -WithTheHouseKey"
}
if (Get-ScheduledTask -TaskName hermod -ErrorAction SilentlyContinue) {
    Stop-ScheduledTask -TaskName hermod
    Unregister-ScheduledTask -TaskName hermod -Confirm:$false
}
Unregister-ScheduledTask -TaskName hermod-install -Confirm:$false -ErrorAction SilentlyContinue # of an install that nobody waited for to the end
# What people had copied once a day are tasks of theirs in this machine's list. Without the program each would start nothing, day after day.
Get-ScheduledTask -ErrorAction SilentlyContinue | Where-Object { $_.TaskPath -eq "\" -and $_.TaskName -like "hermod-keep-*" } | Unregister-ScheduledTask -Confirm:$false
Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like "*$root\lib\*" } | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue } | ForEach-Object { Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue; [void]$_.WaitForExit(15000) }
# What it started and a fault may have left running: a program that runs cannot be removed.
# Each is waited for: a moment after it was ended, Windows still holds its file.
Get-Process nats-server, syncthing -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$root\*" } | ForEach-Object { Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue; [void]$_.WaitForExit(15000) }
Start-Sleep -Seconds 1
foreach ($group in @("hermod", "hermod-page", "hermod-space", "hermod-folders")) { Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue | Remove-NetFirewallRule }
$path = [Environment]::GetEnvironmentVariable("Path", "Machine")
if (($path -split ";") -contains $root) { [Environment]::SetEnvironmentVariable("Path", (($path -split ";" | Where-Object { $_ -ne $root }) -join ";"), "Machine") }
# One folder that does not go is not in the way of the other. Each is tried again for a moment: Windows may still hold a file.
$left = @()
foreach ($d in @($root, "$root.new", "$root.old") + @(Get-ChildItem "$root.gone*" -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }) + @("$root.install", $data)) {
    for ($i = 0; (Test-Path $d) -and $i -lt 6; $i++) {
        if ($i -gt 0) { Start-Sleep -Milliseconds 500 }
        Remove-Item -Recurse -Force $d -ErrorAction SilentlyContinue
    }
    if (Test-Path $d) { $left += $d }
}
if ($left) { No "taken off $($env:COMPUTERNAME.ToLower()), but this could not be removed: $($left -join ', ')" }
Write-Output "hermod: gone from $($env:COMPUTERNAME.ToLower())"
