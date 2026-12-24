# Puts hermod on this Windows machine, or a newer one in the place of an older. 'hermod install' copies it here and runs
# it as an administrator: install.ps1 <the folder it was copied to>
#
# What it makes: "Program Files\hermod", "ProgramData\hermod", the scheduled task 'hermod', which runs as the local service
# account from the start of the machine, and one entry in the machine's Path. Nothing else is changed. uninstall.ps1
# takes all of it away, and the rules that firewall.ps1 made for a machine that carries, serves the page or lends space.
param([Parameter(Mandatory = $true)][string]$From)
$ErrorActionPreference = "Stop"
function Say($m) { Write-Output "hermod: $m" }
function No($m) { [Console]::Error.WriteLine("hermod: $m"); exit 1 }

if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { No "this needs an administrator" }
if (-not (Get-ChildItem "$From\lib\hermod-core-*.jar" -ErrorAction SilentlyContinue)) { No "there is no hermod in $From" }
$root = Join-Path $env:ProgramFiles "hermod"
$data = Join-Path $env:ProgramData "hermod"

# What is here already and is not ours is left alone, and then nothing is begun.
if (-not (Test-Path $root)) {
    if (Test-Path $data) { No "there is a $data that this did not make" }
    if (Get-ScheduledTask -TaskName hermod -ErrorAction SilentlyContinue) { No "there is a task 'hermod' that this did not make" }
}

# The Java that runs it: one that was brought along, or the one of this machine.
# What an earlier version of this set aside and did not put back, because it ended early.
foreach ($p in @("runtime", "nats-server.exe", "restic.exe", "syncthing.exe")) {
    if (-not (Test-Path "$root.$p")) { continue }
    if (-not (Test-Path $root)) { New-Item -ItemType Directory -Path $root | Out-Null }
    if (Test-Path "$root\$p") { Remove-Item -Recurse -Force "$root.$p" } else { Move-Item "$root.$p" "$root\$p" }
}
$java = ""
if (Test-Path "$From\runtime\bin\java.exe") { $java = "$root\runtime" }
elseif (Test-Path "$root\runtime\bin\java.exe") { $java = "$root\runtime" }
else {
    $found = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { "$env:JAVA_HOME\bin\java.exe" } else { (Get-Command java.exe -ErrorAction SilentlyContinue).Source }
    if (-not $found) { No "it needs Java 21 or later" }
    $java = Split-Path (Split-Path $found)
}

$task = Get-ScheduledTask -TaskName hermod -ErrorAction SilentlyContinue
if ($task) {
    Stop-ScheduledTask -TaskName hermod
    Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like "*$root\lib\*" } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Start-Sleep -Seconds 1
}
# What it started and a fault may have left running: a program that runs cannot be replaced.
# Each is waited for: a moment after it was ended, Windows still holds its file.
Get-Process nats-server, syncthing -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$root\*" } | ForEach-Object { Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue; [void]$_.WaitForExit(15000) }
# The Java that was brought once, and the programs of others that came along once, stay where none comes along this
# time. They are set aside while the folder is made anew, and put back whatever happens: without its Java nothing here
# would start again, and the next install would find none.
$aside = @()
try {
    foreach ($p in @("runtime", "nats-server.exe", "restic.exe", "syncthing.exe")) { if ((Test-Path "$root\$p") -and -not (Test-Path "$From\$p")) { Move-Item "$root\$p" "$root.$p" -Force; $aside += $p } }
    if (Test-Path $root) { Remove-Item -Recurse -Force $root }
    New-Item -ItemType Directory -Path $root | Out-Null
    Copy-Item -Recurse "$From\bin", "$From\lib" $root
    Copy-Item "$From\install.ps1", "$From\uninstall.ps1", "$From\firewall.ps1", "$From\space.ps1" $root
    foreach ($p in @("nats-server.exe", "restic.exe", "syncthing.exe")) { if (Test-Path "$From\$p") { Copy-Item "$From\$p" $root } }
    if (Test-Path "$From\runtime") { Copy-Item -Recurse "$From\runtime" $root }
} finally {
    foreach ($p in $aside) {
        if (-not (Test-Path "$root.$p")) { continue }
        if (-not (Test-Path $root)) { New-Item -ItemType Directory -Path $root | Out-Null }
        if (-not (Test-Path "$root\$p")) { Move-Item "$root.$p" "$root\$p" }
    }
}

# The command for people, and the one that the task runs. Both know where the Java is.
Set-Content -Path "$root\hermod.cmd" -Encoding ASCII -Value "@echo off`r`nset `"JAVA_HOME=$java`"`r`ncall `"%~dp0bin\hermod.bat`" %*"
# Windows does not end what a program started when the program itself ends by a fault. The message server and the
# Syncthing that it left behind would go on with what they were last told, and hold its log open, so that it could
# not begin again. So whatever of the two still runs from this folder is ended before it begins.
$leftOver = "powershell -NoProfile -NonInteractive -Command `"Get-Process nats-server, syncthing -ErrorAction SilentlyContinue | Where-Object { `$_.Path -like '$root\*' } | ForEach-Object { Stop-Process -Id `$_.Id -Force; [void]`$_.WaitForExit(15000) }`" >nul 2>&1"
# And it begins again by itself when it ended by a fault, five seconds later, as it does under systemd. The task's own
# setting for that is not enough: Windows left it ended when it was tried, with the task begun as this begins it.
$log = "$data\lib\hermod.log"
Set-Content -Path "$root\service.cmd" -Encoding ASCII -Value (@(
    "@echo off",
    "set `"JAVA_HOME=$java`"",
    ":again",
    $leftOver,
    "for %%F in (`"$log`") do if %%~zF gtr 5000000 move /y `"$log`" `"$log.1`" >nul",
    "call `"%~dp0bin\hermod.bat`" serve >> `"$log`" 2>&1",
    "if `"%ERRORLEVEL%`"==`"0`" exit /b 0",
    "ping -n 6 127.0.0.1 >nul",
    "goto again"
) -join "`r`n")

# Its own folders: only the service and the administrators open them. Everybody may come to the door, and make the folder
# there that shows who they are; nobody may take away what is another's.
foreach ($d in @($data, "$data\etc", "$data\lib", "$data\run", "$data\run\who")) { if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d | Out-Null } }
& icacls $data /inheritance:r /grant:r "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" "*S-1-5-19:(OI)(CI)F" | Out-Null
& icacls "$data\etc" "$data\lib" /inheritance:e | Out-Null
& icacls "$data\run" /grant:r "*S-1-5-32-545:(RX)" "*S-1-5-32-545:(OI)(IO)(RX,W)" | Out-Null
& icacls "$data\run\who" /grant:r "*S-1-5-32-545:(RX,AD)" | Out-Null
if ($LASTEXITCODE -ne 0) { No "the rights of $data could not be set" }

$action = New-ScheduledTaskAction -Execute "$root\service.cmd"
$trigger = New-ScheduledTaskTrigger -AtStartup
$principal = New-ScheduledTaskPrincipal -UserId "NT AUTHORITY\LOCAL SERVICE" -LogonType ServiceAccount
$settings = New-ScheduledTaskSettingsSet -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -Priority 7
Register-ScheduledTask -TaskName hermod -Description "Hermod: what this machine lends to the house" -Action $action -Trigger $trigger -Principal $principal -Settings $settings -Force | Out-Null

$path = [Environment]::GetEnvironmentVariable("Path", "Machine")
if (($path -split ";") -notcontains $root) { [Environment]::SetEnvironmentVariable("Path", ($path.TrimEnd(";") + ";" + $root), "Machine") }

if (Test-Path "$data\run\hermod.sock") { Remove-Item "$data\run\hermod.sock" -Force -ErrorAction SilentlyContinue }
Start-ScheduledTask -TaskName hermod
for ($i = 0; $i -lt 60; $i++) {
    if (Test-Path "$data\run\hermod.sock") { & "$root\hermod.cmd" status *> $null; if ($LASTEXITCODE -eq 0) { break } }
    Start-Sleep -Milliseconds 500
}
if ($i -ge 60) { Get-Content "$data\lib\hermod.log" -Tail 20 -ErrorAction SilentlyContinue | ForEach-Object { [Console]::Error.WriteLine($_) }; No "the service does not start" }
Say "runs on $($env:COMPUTERNAME.ToLower())"
