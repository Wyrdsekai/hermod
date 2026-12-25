# Puts hermod on this Windows machine, or a newer one in the place of an older. 'hermod install' copies it here and runs
# it as an administrator: install.ps1 <the folder it was copied to>
#
# What it makes: "Program Files\hermod", "ProgramData\hermod", the scheduled task 'hermod', which runs as the local service
# account from the start of the machine, and one entry in the machine's Path. Nothing else is changed. uninstall.ps1
# takes all of it away, and the rules that firewall.ps1 made for a machine that carries, serves the page or lends space.
#
# The two rules at the top of install.sh hold here too, by the same names: hermod.old is the one that is known to have
# answered, for as long as it is there; and once the older hermod is stopped, the exchange and the way back run to their end
# on this machine, whatever becomes of the connection. Windows may end what a connection began when that ends. So a task of
# the system's does it, 'hermod-install', which runs once, and this only waits for it. Its script and what it says are in
# "Program Files\hermod.install", which only the system and the administrators may write: not where the service may.
#
# It is written for the PowerShell that every Windows has, 5.1, and uses nothing that only a later one has.
param([string]$From = "", [string]$Phase = "")
$ErrorActionPreference = "Stop"
function Say($m) { Write-Output "hermod: $m" }
function No($m) { [Console]::Error.WriteLine("hermod: $m"); exit 1 }

if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { No "this needs an administrator" }
$root = Join-Path $env:ProgramFiles "hermod"
$data = Join-Path $env:ProgramData "hermod"
$new = "$root.new"
$old = "$root.old"
$gone = "$root.gone"
$run = "$root.install"
$patience = if ($env:HERMOD_PATIENCE) { [int]$env:HERMOD_PATIENCE } else { 60 }

# A folder in another's place, in one step or not at all. Windows refuses while anything in it is held open, so it is
# tried for a while. It says whether it is done, and never puts one inside the other.
function Move-Whole($what, $to) {
    for ($i = 0; $i -lt 40; $i++) {
        try { [IO.Directory]::Move($what, $to); return $true } catch { Start-Sleep -Milliseconds 500 }
    }
    return $false
}
# What is not wanted any more is deleted, as far as Windows lets it: what is held open now goes with the next install.
function Remove-Whole($what) {
    for ($i = 0; (Test-Path $what) -and $i -lt 6; $i++) {
        if ($i -gt 0) { Start-Sleep -Milliseconds 500 }
        Remove-Item -Recurse -Force $what -ErrorAction SilentlyContinue
    }
}
# A place for something that goes: that of the last one, or another where that is still held.
function Aside {
    Remove-Whole $gone
    for ($i = 1; Test-Path $gone; $i++) { $script:gone = "$root.gone$i"; if ($i -lt 9) { Remove-Whole $script:gone } }
    return $script:gone
}
# A line for cmd, and an end to it and to all that it started after so many seconds. It gives the code with which it ended.
function Within($seconds, $line) {
    $p = Start-Process -FilePath "cmd.exe" -ArgumentList "/s /c `"$line`"" -NoNewWindow -PassThru
    $null = $p.Handle # without this, PowerShell 5.1 does not know afterwards how it ended
    if (-not $p.WaitForExit($seconds * 1000)) { cmd /c "taskkill /T /F /PID $($p.Id) >nul 2>&1" | Out-Null; return 124 }
    return $p.ExitCode
}
# A file that one process has at a time, whoever it runs as, and that is free again when that process ends, however it does.
function Hold($name) {
    try { return [IO.File]::Open("$run\$name", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None) } catch { return $null }
}

# -- what the system runs, and nothing else ends --

function Tell($m) { Add-Content -Path "$run\said" -Encoding UTF8 -Value $m }
# Ends the service, and what it started and a fault may have left running: a program that runs cannot be replaced. The loop
# that starts it again goes first. Each is waited for: a moment after it was ended, Windows still holds its file.
function Halt {
    if (Get-ScheduledTask -TaskName hermod -ErrorAction SilentlyContinue) { Stop-ScheduledTask -TaskName hermod -ErrorAction SilentlyContinue }
    foreach ($its in @(@("cmd.exe", "*$root\service.cmd*"), @("java.exe", "*$root\lib\*"))) {
        Get-CimInstance Win32_Process -Filter "Name='$($its[0])'" | Where-Object { $_.CommandLine -like $its[1] } | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue } | ForEach-Object { Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue; [void]$_.WaitForExit(15000) }
    }
    Get-Process nats-server, syncthing -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$root\*" } | ForEach-Object { Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue; [void]$_.WaitForExit(15000) }
}
# Whether the service is there and answers, within a minute by the clock.
function Answers {
    $until = (Get-Date).AddSeconds($patience)
    while ($true) {
        $left = [int][Math]::Floor(($until - (Get-Date)).TotalSeconds)
        if ($left -le 0) { return $false }
        if ((Test-Path "$data\run\hermod.sock") -and (Within $left "`"$root\hermod.cmd`" status --end-after $left >nul 2>&1") -eq 0) { return $true }
        Start-Sleep -Milliseconds 500
    }
}
function Begin-Hermod {
    Remove-Item "$data\run\hermod.sock" -Force -ErrorAction SilentlyContinue
    Start-ScheduledTask -TaskName hermod | Out-Null # what a function lets out counts as its answer
    return (Answers)
}
# The older one in its place again, and started. The other is out of the way before, and deleted last. The task and the Path
# say the same for both: the task runs service.cmd in that folder, whichever is there.
function Back($why) {
    $moved = $false
    try {
        Halt
        $moved = -not (Test-Path $root) -or (Move-Whole $root (Aside))
        if ($moved) { $moved = Move-Whole $old $root }
    } catch { Tell "hermod: $($_.Exception.Message)" }
    if (-not $moved -or (Test-Path $old) -or -not (Test-Path $root)) {
        Tell "hermod: $why, and the one that was here before could not be put back in its place, because something on this machine holds a file there. It is whole, in $old, and the same install once more puts it back"
        return
    }
    $again = $false
    try { $again = Begin-Hermod } catch { Tell "hermod: $($_.Exception.Message)" }
    if ($again) { Tell "hermod: $why. The one that was here before is back in its place, and runs again" }
    else { Tell "hermod: $why. The one that was here before is back in its place, and does not answer either: $data\lib\hermod.log" }
    Remove-Whole $script:gone
}
# What an install left that was cut off by the power, or by something as strong.
function Settle {
    if (-not (Test-Path $old)) { return 0 }
    $task = Get-ScheduledTask -TaskName hermod -ErrorAction SilentlyContinue
    if ((Test-Path $root) -and $task -and "$($task.State)" -eq "Running" -and (Answers)) {
        Tell "hermod: an install before this one was cut off. The hermod that it put here answers, and stays"
        if (Move-Whole $old (Aside)) { Remove-Whole $script:gone; return 0 }
        Tell "hermod: what was here before that could not be taken away, because something on this machine holds a file in $old"
        return 1
    }
    Back "an install before this one was cut off before its hermod had answered"
    if (Test-Path $old) { return 1 }
    return 0
}
# "Program Files\hermod" is there first, so that whatever comes after it is known to be ours.
function Forward {
    if (-not (Move-Whole $new $root)) { throw "it could not be put in its place, because something on this machine holds a file there" }
    # Its own folders: only the service and the administrators open them. Everybody may come to the door, and make the folder
    # there that shows who they are; nobody may take away what is another's.
    foreach ($d in @($data, "$data\etc", "$data\lib", "$data\run", "$data\run\who")) { if (-not (Test-Path $d)) { New-Item -ItemType Directory -Path $d | Out-Null } }
    & icacls $data /inheritance:r /grant:r "*S-1-5-18:(OI)(CI)F" "*S-1-5-32-544:(OI)(CI)F" "*S-1-5-19:(OI)(CI)F" | Out-Null
    & icacls "$data\etc" "$data\lib" /inheritance:e | Out-Null
    & icacls "$data\run" /grant:r "*S-1-5-32-545:(RX)" "*S-1-5-32-545:(OI)(IO)(RX,W)" | Out-Null
    & icacls "$data\run\who" /grant:r "*S-1-5-32-545:(RX,AD)" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "the rights of $data could not be set" }

    $action = New-ScheduledTaskAction -Execute "$root\service.cmd"
    $trigger = New-ScheduledTaskTrigger -AtStartup
    $principal = New-ScheduledTaskPrincipal -UserId "NT AUTHORITY\LOCAL SERVICE" -LogonType ServiceAccount
    $settings = New-ScheduledTaskSettingsSet -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1) -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -Priority 7
    Register-ScheduledTask -TaskName hermod -Description "Hermod: what this machine lends to the house" -Action $action -Trigger $trigger -Principal $principal -Settings $settings -Force | Out-Null

    $path = [Environment]::GetEnvironmentVariable("Path", "Machine")
    if (($path -split ";") -notcontains $root) { [Environment]::SetEnvironmentVariable("Path", ($path.TrimEnd(";") + ";" + $root), "Machine") }
    return (Begin-Hermod)
}
function Exchange {
    if ((Test-Path $old) -or -not (Test-Path $new)) { Tell "hermod: something else was at work here, and nothing was changed"; return 1 }
    if (Test-Path $root) {
        Halt
        if (-not (Move-Whole $root $old)) {
            Start-ScheduledTask -TaskName hermod | Out-Null
            Tell "hermod: something on this machine holds a file in $root, perhaps a window that stands in that folder. So the hermod there could not be moved aside, and was started again. Close it, and then this once more"
            return 1
        }
    }
    $runs = $false
    try { $runs = Forward } catch { Tell "hermod: $($_.Exception.Message)" }
    if ($runs) {
        if ((Test-Path $old) -and (Move-Whole $old (Aside))) { Remove-Whole $script:gone }
        if ((Within ([int]($patience / 4 + 5)) "`"$root\hermod.cmd`" ready --end-after 15 >`"$run\why`" 2>nul") -eq 0) {
            $not = "$(Get-Content "$run\why" -ErrorAction SilentlyContinue | Select-Object -Last 1)"
            if ($not) { Tell "hermod: it answers, and this does not work yet: $not. Why: $data\lib\hermod.log" }
        }
        Tell "hermod: runs on $($env:COMPUTERNAME.ToLower())"
        return 0
    }
    Get-Content "$data\lib\hermod.log" -Tail 20 -ErrorAction SilentlyContinue | ForEach-Object { "$_" -replace '\^C|\x03', '' } | Where-Object { $_.Trim() } | ForEach-Object { Tell $_ } # Windows writes ^C there when it ends the service
    if (-not (Test-Path $old)) { Tell "hermod: the service does not start"; return 1 }
    Back "the new hermod does not start on this machine"
    return 1
}
if ($Phase) {
    $code = 1
    $mine = Hold "at-work"
    if ($mine) {
        try { if ($Phase -eq "settle") { $code = Settle } else { $code = Exchange } } catch { Tell "hermod: $($_.Exception.Message)" }
    } else { Tell "hermod: another install of this machine is going on" }
    Set-Content -Path "$run\ended.part" -Encoding ASCII -Value "$(@($code)[-1])"
    if ($mine) { $mine.Close() }
    Move-Item "$run\ended.part" "$run\ended" -Force
    exit 0
}

# -- what was started --

if (-not (Get-ChildItem "$From\lib\hermod-core-*.jar" -ErrorAction SilentlyContinue)) { No "there is no hermod in $From" }

# One install at a time. What the system still runs of an earlier one counts, also when nobody waits for it any more.
if (-not (Test-Path $run)) { New-Item -ItemType Directory -Path $run | Out-Null }
$lock = Hold "lock"
if (-not $lock) { No "another install of this machine is going on. This one has touched nothing" }
$free = Hold "at-work"
if (-not $free) { No "an install of this machine is still being finished, though nobody waits for it any more. This one has touched nothing: try again in two minutes" }
$free.Close()
if (Test-Path "$run\ended") {
    # Kept until whoever began that install has said that they heard it, as in install.sh.
    Say "the install before this one lost its connection, and this machine finished it by itself. It ended so: $("$(Get-Content "$run\said" -Encoding UTF8 -ErrorAction SilentlyContinue | Select-Object -Last 1)" -replace '^hermod: ', '')"
    Set-Content -Path "$run\of" -Encoding UTF8 -Value $From # and now it is this one's to say so
}

# Has the system do something, waits until it is done, and says what it said.
function Apart($what) {
    Remove-Item "$run\said", "$run\ended" -Force -ErrorAction SilentlyContinue
    Set-Content -Path "$run\of" -Encoding UTF8 -Value $From
    Copy-Item $PSCommandPath "$run\install.ps1" -Force
    $shell = (Get-Command powershell.exe, pwsh -ErrorAction SilentlyContinue | Select-Object -First 1).Source
    $action = New-ScheduledTaskAction -Execute $shell -Argument "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File `"$run\install.ps1`" -Phase $what"
    $principal = New-ScheduledTaskPrincipal -UserId "NT AUTHORITY\SYSTEM" -LogonType ServiceAccount
    $settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit (New-TimeSpan -Hours 1) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -Priority 4
    Register-ScheduledTask -TaskName hermod-install -Description "Hermod: puts a newer one in its place, once" -Action $action -Principal $principal -Settings $settings -Force | Out-Null
    Start-ScheduledTask -TaskName hermod-install | Out-Null
    $idle = 0
    while (-not (Test-Path "$run\ended")) {
        $task = Get-ScheduledTask -TaskName hermod-install -ErrorAction SilentlyContinue
        if ($task -and "$($task.State)" -in @("Running", "Queued")) { $idle = 0 } else { $idle++ }
        if ($idle -gt 30) { No "it was ended in the middle, or could not begin. The same install once more sets it right" }
        Start-Sleep -Milliseconds 500
    }
    $code = "$(Get-Content "$run\ended")".Trim()
    $said = @(Get-Content "$run\said" -Encoding UTF8 -ErrorAction SilentlyContinue)
    Unregister-ScheduledTask -TaskName hermod-install -Confirm:$false -ErrorAction SilentlyContinue
    if ($code -ne "0") { $said | ForEach-Object { [Console]::Error.WriteLine($_) }; exit 1 }
    $said | ForEach-Object { Write-Output $_ }
}

if (Test-Path $old) { Apart "settle" }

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
$brings = Test-Path "$From\runtime\bin\java.exe"
if ((Test-Path "$From\runtime") -and -not $brings) { No "what came along as a Java has no bin\java.exe in it" }
$machines = Test-Path "$From\the-machines-java" # asked for with --runtime none: also where hermod has one of its own here
$java = ""
if (-not $machines -and ($brings -or (Test-Path "$root\runtime\bin\java.exe"))) { $java = "$root\runtime" }
else {
    $found = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) { "$env:JAVA_HOME\bin\java.exe" } else { (Get-Command java.exe -ErrorAction SilentlyContinue).Source }
    if (-not $found) { No "it needs Java 21 or later" }
    $java = Split-Path (Split-Path $found)
}
# One that comes along, or that hermod has here already, has to run here, to be new enough and to have every part that
# hermod uses, before anything is changed. The words for cmd are written without quotes round the whole: Within puts
# those there, and cmd takes them off again. With a second pair, cmd would take "C:\Program" for the program.
if ($java -eq "$root\runtime") {
    $came = if ($brings) { "$From\runtime" } else { "$root\runtime" }
    $helps = "Where you install from: ./scripts/fetch-java.sh windows-amd64, then hermod install once more"
    $runs = Within $patience "`"$came\bin\java.exe`" --version >`"$run\why`" 2>nul"
    if ($runs -eq 124) { No "what hermod is to run on did not answer in time, and nothing was changed" }
    $version = if ($runs -eq 0 -and "$(Get-Content "$run\why" -ErrorAction SilentlyContinue | Select-Object -First 1)" -match "^\S+ (\d+)") { [int]$Matches[1] } else { 0 }
    if ($version -eq 0) { No "the Java that came along does not run on this machine. $helps. If it was fetched for this kind already, this system cannot run it: give the machine a Java 21 or later of its own, and install with --runtime none" }
    if ($version -lt 21) { No "the Java that came along is Java $version, and it needs 21 or later. $helps" }
    $needs = (Get-Content "$From\java-modules.txt" | ForEach-Object { ($_ -replace "#.*", "").Trim() } | Where-Object { $_ }) -join ","
    if ((Within $patience "`"$came\bin\java.exe`" --add-modules $needs --version >nul 2>&1") -ne 0) { No "the Java that came along lacks a part that this hermod uses. $helps" }
}

# The newer one, whole, beside the older. The Java that was brought once, and the programs of others that came along once,
# stay where none comes along this time: they are taken over from the older one, which keeps its own.
Get-ChildItem "$root.gone*" -Directory -ErrorAction SilentlyContinue | ForEach-Object { Remove-Whole $_.FullName } # what was held open when it was to go
Remove-Whole $new
if (Test-Path $new) { No "something on this machine holds a file in $new, and nothing was changed" }
New-Item -ItemType Directory -Path $new | Out-Null
try {
    Copy-Item -Recurse "$From\bin", "$From\lib" $new
    Copy-Item "$From\install.ps1", "$From\uninstall.ps1", "$From\firewall.ps1", "$From\space.ps1" $new
    foreach ($p in @("runtime", "nats-server.exe", "restic.exe", "syncthing.exe")) {
        if (Test-Path "$From\$p") { Copy-Item -Recurse "$From\$p" $new }
        elseif ((Test-Path "$root\$p") -and -not ($machines -and $p -eq "runtime")) { Copy-Item -Recurse "$root\$p" $new }
    }
} catch {
    Remove-Whole $new
    No "it could not be copied, and nothing was changed: $($_.Exception.Message)"
}

# The start-up file of the Java that came along, with which a command starts in half the time. It is made by that Java
# itself, on the kind of machine that it is for. Without it everything works, only more slowly.
$archive = "$new\runtime\bin\server\classes.jsa"
if ((Test-Path "$new\runtime\bin\java.exe") -and -not (Test-Path $archive)) {
    $null = Within ($patience * 3) "`"$new\runtime\bin\java.exe`" -Xshare:dump >nul 2>&1"
    if (-not (Test-Path $archive)) { Say "the start-up file of its Java could not be made; everything works, and commands start more slowly" }
}

# The command for people, and the one that the task runs. Both know where the Java is.
Set-Content -Path "$new\hermod.cmd" -Encoding ASCII -Value "@echo off`r`nset `"JAVA_HOME=$java`"`r`ncall `"%~dp0bin\hermod.bat`" %*"
# Windows does not end what a program started when the program itself ends by a fault. The message server and the
# Syncthing that it left behind would go on with what they were last told, and hold its log open, so that it could
# not begin again. So whatever of the two still runs from this folder is ended before it begins.
$leftOver = "powershell -NoProfile -NonInteractive -Command `"Get-Process nats-server, syncthing -ErrorAction SilentlyContinue | Where-Object { `$_.Path -like '$root\*' } | ForEach-Object { Stop-Process -Id `$_.Id -Force; [void]`$_.WaitForExit(15000) }`" >nul 2>&1"
# And it begins again by itself when it ended by a fault, five seconds later, as it does under systemd. The task's own
# setting for that is not enough: Windows left it ended when it was tried, with the task begun as this begins it.
$log = "$data\lib\hermod.log"
Set-Content -Path "$new\service.cmd" -Encoding ASCII -Value (@(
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

# Whether it can read what is kept here: the settings, the keys, the house. The older one runs meanwhile. It only reads.
if ((Test-Path $root) -and (Test-Path "$data\lib")) {
    $its = if ($java -eq "$root\runtime") { "$new\runtime" } else { $java }
    if ((Within ($patience + 5) "set `"JAVA_HOME=$its`"&& `"$new\bin\hermod.bat`" can-read --end-after $patience >`"$run\why`" 2>&1") -ne 0) {
        $why = "$(Get-Content "$run\why" -ErrorAction SilentlyContinue | Select-Object -Last 1)" -replace '^hermod: ', ''
        Remove-Whole $new
        No "the new hermod cannot read what this machine keeps, so nothing was changed, and the one that is here goes on: $why"
    }
}

Apart "exchange"
