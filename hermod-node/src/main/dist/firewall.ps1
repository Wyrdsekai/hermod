# The ports of a Windows machine that carries messages, serves the page for phones or lends space, in the firewall of
# Windows. Run as an administrator; 'hermod install', 'hermod page' and 'hermod space' do.
#   firewall.ps1 add <address> <port> [other carriers' addresses]   open what carrying needs, and nothing more
#   firewall.ps1 page <port> <address> [more of its addresses]       open the page
#   firewall.ps1 space <port> <address>                              and the space that it lends
#   firewall.ps1 folders <port> <address>                            and the folders of people's devices that it carries
#   firewall.ps1 no-page | no-space | no-folders                     close one of them
#   firewall.ps1 remove                                              close all of it
# Every rule is in a group named hermod, hermod-page, hermod-space or hermod-folders, and no other rule is looked at.
$ErrorActionPreference = "Stop"
function No($m) { [Console]::Error.WriteLine("hermod: $m"); exit 1 }
if (-not ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { No "this needs an administrator" }
function Gone($group) { Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue | Remove-NetFirewallRule }
function Open($group, $name, $address, $port, $from) {
    if ($address -notmatch '^[0-9.]+$' -or "$port" -notmatch '^[0-9]{1,5}$' -or ($from -and $from -notmatch '^[0-9.]+$')) { No "that is no address or no port: $address $port $from" }
    $rule = @{ DisplayName = $name; Group = $group; Direction = "Inbound"; Action = "Allow"; Protocol = "TCP"; LocalAddress = $address; LocalPort = $port; Profile = "Any" }
    if ($from) { $rule.RemoteAddress = $from }
    New-NetFirewallRule @rule | Out-Null
}
function Said($group) { $n = @(Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue).Count; "hermod: $n rule$(if ($n -ne 1) { "s" }) in the firewall of Windows, in the group $group" }
$what = "$($args[0])"
switch -Regex ($what) {
    '^add$' {
        if ($args.Count -lt 3) { No "firewall.ps1 add <address> <port> [others]" }
        $port = [int]$args[2]
        $addresses = $args[1] -split ','
        Gone "hermod"
        foreach ($a in $addresses) { Open "hermod" "hermod: messages of the house" $a $port $null }
        for ($i = 3; $i -lt $args.Count; $i++) { Open "hermod" "hermod: another carrier of the house" $addresses[0] ($port + 2000) $args[$i] }
        Said "hermod"
    }
    '^(page|space|folders)$' {
        if ($args.Count -lt 3) { No "firewall.ps1 $what <port> <address>" }
        Gone "hermod-$what"
        $name = @{ page = "hermod: the page for phones"; space = "hermod: space that is lent"; folders = "hermod: folders of people's devices" }[$what]
        for ($i = 2; $i -lt $args.Count; $i++) { Open "hermod-$what" $name $args[$i] $args[1] $null }
        Said "hermod-$what"
    }
    '^no-(page|space|folders)$' { Gone ("hermod-" + $what.Substring(3)) }
    '^remove$' { Gone "hermod"; Gone "hermod-page"; Gone "hermod-space"; Gone "hermod-folders" }
    default { [Console]::Error.WriteLine("firewall.ps1 add <address> <port> [others] | page|space|folders <port> <address> | no-page | no-space | no-folders | remove"); exit 2 }
}
