#!/usr/bin/perl
# What lending and borrowing needs as root on a Mac: the counterpart of devices.sh, which is for Linux. In perl, because a Mac
# has none of the tools that devices.sh stands on (timeout, flock, systemd-run, loginctl), and perl has them in itself.
#
# Whoever runs the Mac, as root ('hermod lend' and 'hermod borrows' run these over SSH):
#   devices-mac.pl setup borrow             that people here use what other machines lend. Brings socat, ffmpeg and mpv
#                                           where they are missing. Nothing is started as root for that, now or later
#   devices-mac.pl setup lend speakers|screen    that this Mac lends one of these. Brings socat and mpv, and makes the way in
#                                           by which the service asks for a loan to begin and end
#   devices-mac.pl setup lend camera|microphone  the same for one of these, with socat alone; and only where Hermod's helper for
#                                           a Mac is there (Hermod.app, beside this)
#   devices-mac.pl add <name> speakers|screen    that it is lent under that name
#   devices-mac.pl add <name> camera|microphone <what it is> <account>   and somebody's camera or microphone: what it is, as the
#                                           helper said it, and which account of this Mac is that person's -> ok, and what it is
#   devices-mac.pl undo <name>              as it was before the last add of a camera or a microphone under that name
#   devices-mac.pl allow <name>             has macOS ask whoever is at the screen, if that is their account, whether the helper may
#                                           use it, and waits for the click -> ok yes, ok no, or ok later where they are not there
#   devices-mac.pl drop <name>              and no more
#   devices-mac.pl remove                   everything that this made, and exactly what Homebrew brought for it
#
# What the service asks, through /var/run/hermod-devices.sock (devices-mac.pl serve, started by launchd for one request):
#   seat-lend <name>    what plays or shows is started in the session of whoever is logged in at this Mac's screen, and waits
#                       at a socket -> that socket, which root and the service reach
#   seat-back <name>    and is ended again -> ok
#   sense-lend <name> <what it is> <minutes>   the camera or the microphone of that name: Hermod's helper is started in the session
#                       of the person whose it is, if they are the one at the screen, and waits in the same way -> that socket. It
#                       ends by itself after so many minutes, should nobody be there who ends it
#   sense-back <name>   and is ended again -> ok
# A refusal is one line: "hermod: " and why. Names only: nothing of a request is run, or reaches a command, but a name
# that root wrote down.
#
# How it comes into that person's session: as root it hands launchd a job for that person's own part of launchd (gui/<number
# of the account>). launchd starts it as that person, with their rights and no others, where their windows and their sound
# are. Whose session it is, the system says (/dev/console belongs to whoever is at the screen), and nobody who asks.
#
# Homebrew's programs belong to the person who installed Homebrew, and not to root. So none of them is ever run as root
# here, and Homebrew itself runs as that person. What they are run as, the service's account and whoever is at the screen,
# trusts that person: this refuses where they are no admin of this Mac, or where others could change what is run. Everything
# that this starts as root it names by its whole path in the system's folders, where that person cannot write.
#
# A camera and a microphone macOS gives only to a program that their person allowed. That is the helper, which is Hermod's and root's
# to change, and launchd starts it with nothing between them. What asks here cannot know whether somebody was given a camera: whoever
# has the service's account has those that were set up, as on Linux, and only while their person is at the screen and sees the notice.
#
# A place that is given to a person's account is theirs to fill from that moment: any name in it can be a link by the time that root
# uses it, or a second name of another file. So root never changes the owner or the rights of a name inside such a place, renames none
# and writes to none, also once it has closed the place. What has to lie there it writes while the place is still its own, and leaves it
# its own. It changes the place itself, whose name lies in a folder of root's; it takes names out of it, which follows no link; and what
# it reads there it compares with fixed words, through a file that it opened without following one.
#
# Every place and program can be put elsewhere for a test, by the words HERMOD_...; as the machine's own root it knows none
# of them.
use strict;
use warnings;
use Cwd ();
use Fcntl qw(:DEFAULT :flock :mode);
use POSIX ();
use Time::HiRes ();

$ENV{PATH} = '/usr/bin:/bin:/usr/sbin:/sbin';
$ENV{LC_ALL} = 'C';
delete @ENV{qw(IFS CDPATH ENV BASH_ENV PERL5LIB PERL5OPT)};
umask 022;
chdir '/';

my $serving = 0;
sub no_ { # why not, in words, on one line; to whoever asked
    my $why = join '', @_;
    if ($serving) { print "hermod: $why\n"; exit 0 }
    print STDERR "hermod: $why\n";
    exit 1;
}
sub note { print STDERR "hermod: @_\n" unless $serving }

# Whether this is the machine's own root. A pretend root in a space of its own on Linux (unshare -r) is none, and neither is
# anybody else: only for those the words of a test count, and without them they are refused.
sub own_root {
    return 0 if $> != 0;
    open(my $map, '<', '/proc/self/uid_map') or return 1;
    my $line = <$map> // '';
    return $line =~ /^\s*0\s+0\s+4294967295\s*$/ ? 1 : 0;
}
if (own_root()) { delete @ENV{grep { /^HERMOD_/ } keys %ENV} }
elsif (!defined $ENV{HERMOD_TREE}) { no_('this needs root') }

my $tree = $ENV{HERMOD_TREE} // '';
my $label = 'org.wyrdsekai.hermod.devices';
my $list = "$tree/etc/hermod-devices";            # what this Mac lends, and what came with this: root alone writes it. Everybody may
                                                  # read it: there is nothing in it but what the house is told
my $seats = "$tree/var/lib/hermod-seats";         # where what plays and shows waits, a folder for each loan
my $own = "$seats/.root";                         # what root keeps of the loans that there are; nobody else enters
my $plist = "$tree/Library/LaunchDaemons/$label.plist";
my $socket = "$tree/var/run/hermod-devices.sock";
my $persons = "$list/.persons";                   # the cameras and microphones, which nobody else reads of
my $helper = "$tree/opt/hermod/Hermod.app/Contents/MacOS/Hermod";
my $console = $ENV{HERMOD_CONSOLE} // '/dev/console';
my $launchctl = $ENV{HERMOD_LAUNCHCTL} // '/bin/launchctl';
my $chown = $ENV{HERMOD_CHOWN} // '/usr/sbin/chown';
my $chmod = $ENV{HERMOD_CHMOD} // '/bin/chmod';
my $ps = $ENV{HERMOD_PS} // '/bin/ps';
my $admins = $ENV{HERMOD_ADMINS} // getgrnam('admin'); # the number of the group of those who may administer this Mac
my $sudo = $ENV{HERMOD_SUDO} // '/usr/bin/sudo';
my $firewall = $ENV{HERMOD_FIREWALL} // '/usr/libexec/ApplicationFirewall/socketfilterfw';
my $service = $ENV{HERMOD_ACCOUNT} // '_hermod';
my $root = own_root() ? 0 : $>;                   # whose files are root's here
my $least = own_root() ? 501 : 1;                 # the number of the first account that is a person's
my @brews = map { "$tree$_" } ('/opt/homebrew', '/usr/local'); # on Apple's own chip, and on an Intel processor
my $patience = $ENV{HERMOD_PATIENCE} // 20;
my $ends = time + $patience;                      # the service waits a little longer than this
my $nobody = 'nobody is logged in at this machine, and its screen and its sound are theirs';
my $not_roots = "what this machine lends is not written where root alone writes: set it up again, with hermod lend";

# ── words, each looked at before anything is done with it ──

sub is_name { # as devices.sh has it
    my $n = shift;
    return defined $n && $n =~ /\A[a-z][a-z0-9-]{1,30}\z/ && $n !~ /\A(?:models|cards|storage|rooms|hand|upkeep|services)\z/;
}

sub root_alone { # whether a file or a folder is root's: no link, and nobody else may write it
    my @s = lstat $_[0] or return 0;
    return 0 if S_ISLNK($s[2]);
    return $s[4] == $root && !($s[2] & 022);
}

sub content { # of a file that root alone writes: its first line; undef where there is none
    my $f = shift;
    return undef unless root_alone($list) && root_alone($f);
    open(my $in, '<', $f) or return undef;
    my $l = <$in> // '';
    chomp $l;
    return $l;
}

sub a_persons { # what root wrote down of a camera or a microphone: its sort, what it is, and the number of its person's account
    my $name = shift;
    return () unless root_alone($persons) && -e "$persons/$name";
    my ($sort, $which, $uid, @more) = split ' ', content("$persons/$name") // '';
    no_('what is written here of that device is not understood') if @more || !is_sense($sort) || !is_known($which) || ($uid // '') !~ /\A\d{1,10}\z/ || $uid < $least;
    return ($sort, $which, $uid);
}
sub is_sense { return defined $_[0] && $_[0] =~ /\A(?:camera|microphone)\z/ }
sub is_known { return defined $_[0] && $_[0] =~ m{\A[a-z-]{1,20}/(?:[0-9a-f]{4}:[0-9a-f]{4}|-)/[0-9a-f]{32}/0\z} }

# Whether the helper is there, and root's alone, up to the folder that it is in: what is allowed to use the camera is what lies there.
sub helped {
    return 0 unless -x $helper;
    for (my $f = $helper; length $f >= length "$tree/opt/hermod"; $f =~ s{/[^/]*\z}{}) { return 0 unless root_alone($f) }
    return 1;
}
my $no_helper = "Hermod's helper for a Mac is not on this one, and without it macOS gives nobody a camera or a microphone. INSTALL.md, 'The camera, the microphone and the screen of a Mac', says how it is built; then install Hermod here once more";

sub written { # a small file, whole or not at all: <file> <content> <mode>
    my ($f, $what, $mode) = @_;
    my $new = $f . '.new';
    unlink $new;
    open(my $out, '>', $new) or no_("$new cannot be written");
    print $out $what;
    close $out or no_("$new cannot be written");
    chmod $mode // 0644, $new;
    rename $new, $f or no_("$f cannot be written");
}

sub left { my ($most) = @_; my $t = $ends - time; return $t < $most ? ($t < 1 ? 1 : $t) : $most }

# A program, with these words and no shell, for so many seconds at most: how it ended (124 where the time ran out) and what it
# printed. It reads nothing. What it is run with is never a word of a request.
sub ran {
    my ($seconds, @command) = @_;
    pipe(my $from, my $to) or return (125, '');
    my $child = fork;
    return (125, '') unless defined $child;
    if (!$child) {
        POSIX::setsid();
        open STDIN, '<', '/dev/null';
        open STDOUT, '>&', $to;
        open STDERR, '>&', $to;
        close $from;
        { no warnings; exec { $command[0] } @command; }
        POSIX::_exit(127);
    }
    close $to;
    my ($said, $late) = ('', 0);
    my $until = Time::HiRes::time() + $seconds;
    my $bits = '';
    vec($bits, fileno($from), 1) = 1;
    while (1) {
        my $rest = $until - Time::HiRes::time();
        if ($rest <= 0) { $late = 1; last }
        my $ready = select(my $r = $bits, undef, undef, $rest);
        next if $ready <= 0;
        my $n = sysread $from, my $some, 65536;
        last unless $n;
        $said .= $some if length $said < 1_000_000;
    }
    if ($late) { kill 'TERM', -$child; Time::HiRes::sleep(0.3); kill 'KILL', -$child }
    waitpid $child, 0;
    return ($late ? 124 : $? & 127 ? 128 + ($? & 127) : $? >> 8, $said);
}

# ── Homebrew ──

# Where Homebrew is, and whose. Its folder of programs belongs to whoever installed it. Refuses where there is none, and where
# that is root, or nobody who is an admin here: what is run from it is trusted like something that an admin installed.
sub homebrew {
    for my $at (@brews) {
        next unless -x "$at/bin/brew" && -d "$at/Cellar";
        my $uid = (stat "$at/Cellar")[4];
        my $name = getpwuid($uid) // '';
        no_("Homebrew on this Mac belongs to nobody who could be asked to install with it") if $uid < $least || $name !~ /\A[A-Za-z_][A-Za-z0-9_.-]*\z/;
        no_("Homebrew on this Mac belongs to $name, who is no admin of it: what it installs would be run for others here, and $name could change it") unless is_admin($uid);
        return ($at, $uid, $name);
    }
    no_('this Mac has no Homebrew, with which what this needs comes to a Mac. Hermod does not install it: https://brew.sh says how. Then say this once more');
}

sub is_admin {
    my $name = getpwuid($_[0]) // return 0;
    my ($code, $said) = ran(5, $ENV{HERMOD_ID} // '/usr/bin/id', '-Gn', $name);
    return $code == 0 && scalar grep { $_ eq 'admin' } split ' ', $said;
}

# Refuses where somebody else than root, that person or the admins of this Mac could change this folder or file of Homebrew's, or
# one that it lies in, up to Homebrew's own folder.
sub theirs_alone {
    my ($under, $uid, $first) = @_;
    for (my $f = $first; length $f >= length $under; $f =~ s{/[^/]*\z}{}) {
        my @s = lstat $f or no_("$f cannot be looked at");
        my $by_group = $s[2] & 020 && $s[5] != 0 && (!defined $admins || $s[5] != $admins);
        no_("others than the admins of this Mac could change $f, so nothing of it is run") if $s[4] != $uid && $s[4] != 0 || $s[2] & 002 || $by_group;
    }
}

# Where a program of Homebrew's really is, if nobody else could have put something in its place: undef where it is not there,
# and refuses where others could. Its libraries are not followed one by one; they lie in folders that are looked at.
sub program {
    my ($at, $uid, $name) = @_;
    my $link = $name eq 'openssl' ? openssl($at) // return undef : "$at/bin/$name";
    return undef unless -e $link;
    my $real = Cwd::abs_path($link);
    my $under = Cwd::abs_path($at);
    return undef unless defined $real && -f $real && -x $real;
    no_("$link leads out of Homebrew's own folder") unless index($real, "$under/") == 0;
    theirs_alone($under, $uid, $_) for "$under/bin", "$under/opt", "$under/Cellar", "$under/lib", $real;
    return $real;
}

sub openssl { # the newest that came with socat, as the service takes it (OnAMac.openssl)
    my $at = shift;
    my ($newest) = sort { $b <=> $a } map { m{/openssl\@(\d{1,2})\z} && -x "$_/bin/openssl" ? $1 : () } glob "$at/opt/openssl\@*";
    return defined $newest ? "$at/opt/openssl\@$newest/bin/openssl" : undef;
}

sub formulae { # what Homebrew has, by name, with the versions: as its owner. Undef where it does not say
    my ($at, $uid) = @_;
    my ($code, $said) = brew(120, $at, $uid, 'list', '--formula', '--versions');
    return undef if $code;
    my %have;
    for (split /\n/, $said) { $have{$1} = $2 if /\A([a-z0-9][a-z0-9@._+-]*)((?: \S+)+)\z/ }
    return \%have;
}

# Homebrew, as whoever it belongs to and never as root. It is told to leave alone what is there and not needed for this: it would
# otherwise tidy up all that is old, and bring up to date what depends on something that it brought.
sub brew {
    my ($seconds, $at, $uid, @words) = @_;
    return ran($seconds, $sudo, '-n', '-H', '-u', "#$uid", '/usr/bin/env', 'HOMEBREW_NO_ASK=1', 'HOMEBREW_NO_ENV_HINTS=1', 'HOMEBREW_NO_AUTO_UPDATE=1', 'HOMEBREW_NO_INSTALL_CLEANUP=1',
        'HOMEBREW_NO_INSTALLED_DEPENDENTS_CHECK=1', 'HOMEBREW_NO_INSTALL_UPGRADE=1', 'HOMEBREW_NO_AUTOREMOVE=1', "$at/bin/brew", @words);
}

# By Homebrew's own word: these, and what they need in turn. Nothing else is ever counted as brought by Hermod.
sub wanted {
    my ($at, $uid, @names) = @_;
    my ($code, $said) = brew(120, $at, $uid, 'deps', '--union', '--formula', @names);
    no_('Homebrew does not say what ' . join(' and ', @names) . ' need') if $code;
    return { map { $_ => 1 } @names, grep { /\A[a-z0-9][a-z0-9@._+-]*\z/ } split /\n/, $said };
}

# Which package each name that Homebrew has set up leads to: python3 to python@3.13.
sub leads {
    my $at = shift;
    my %to;
    for my $f (glob "$at/bin/* $at/sbin/* $at/opt/*") {
        my $t = readlink $f // next;
        $to{substr $f, 1 + length $at} = $1 if $t =~ m{(?:\A|/)Cellar/([^/]+)/};
    }
    return \%to;
}

sub brought { # brings what is missing of these, and writes down exactly what came with it -> in words, what came and what changed
    my @needs = @_;
    my ($at, $uid, $name) = homebrew();
    my @missing = grep { !program($at, $uid, $_) } @needs;
    # Of what came before, only what is still here: one that somebody took away since is theirs, also if it comes again.
    my $before = formulae($at, $uid) // no_('Homebrew does not say what it has installed');
    my @came = grep { exists $before->{$_} } packages();
    my $words = '';
    if (@missing) {
        my $wanted = wanted($at, $uid, @missing);
        my $led = leads($at);
        # What is asked for and is not there is written down before it comes, so that this much is known where it is ended in the
        # middle; and what came with it, once it is there. Somebody may install something else meanwhile: that is theirs.
        my $write = sub { written("$list/.packages", join('', map { "$_\n" } sort { $a cmp $b } keys %{{ map { $_ => 1 } @came, @_ }})) };
        $write->(grep { !exists $before->{$_} } @missing);
        my ($code, $said) = brew(3600, $at, $uid, 'install', '--formula', @missing);
        my $after = formulae($at, $uid) // formulae($at, $uid);
        if (!$after) {
            note('Homebrew did not say afterwards what it has. So what came along with ' . join(' and ', @missing) . ' could not be written down, and will stay when this is taken away again');
            $after = $before;
        }
        my @new = grep { $wanted->{$_} && !exists $before->{$_} } sort keys %$after;
        my @newer = grep { exists $before->{$_} && $before->{$_} ne $after->{$_} && $wanted->{$_} } sort keys %$after;
        $write->(@new) if $after != $before; # else what was asked for stays written down, which is all that is known
        for my $m (@missing) {
            next if program($at, $uid, $m);
            my ($why) = reverse grep { /^Error: / } split /\n/, $said;
            $why = ($why // '') =~ s/^Error: //r;
            $why =~ s/[^\x20-\x7e]//g;
            no_("Homebrew could not install $m" . ($why eq '' ? '' : ': ' . substr($why, 0, 200)) . ". At that Mac, as $name: brew install @missing");
        }
        $words = '; brought by Homebrew, as ' . $name . ': ' . join(' ', @new ? @new : @missing);
        $words .= '; and made newer by it, because these need it: ' . join(' ', @newer) if @newer;
        my $lead = leads($at);
        my @other = map { "$_ ($led->{$_}, now $lead->{$_})" } grep { defined $lead->{$_} && $lead->{$_} ne $led->{$_} } sort keys %$led;
        $words .= '; and these names lead to another package now: ' . join(', ', @other) if @other;
    } else {
        written("$list/.packages", join('', map { "$_\n" } @came));
    }
    program($at, $uid, 'openssl') // no_('the openssl that comes with socat is not in Homebrew\'s folder. At that Mac, as ' . $name . ': brew reinstall socat');
    # By this the service runs Homebrew's programs, and by the number it knows whose they may be. So it comes last.
    written("$list/.homebrew", substr($at, length $tree) . " $uid\n");
    return $words;
}

sub packages {
    my $f = "$list/.packages";
    return () unless root_alone($list) && root_alone($f);
    open(my $in, '<', $f) or return ();
    my @all = grep { /\A[a-z0-9][a-z0-9@._+-]*\z/ } map { chomp; $_ } <$in>;
    return @all;
}

# ── the Mac's own firewall ──

# It lets in or keeps out by the program, and not by the port. Sets nothing: whether what comes to that program is let in. 'off',
# 'in', 'out'; 'all' where it keeps out everything; 'blocked' where somebody said that socat is to be kept out, of whichever
# version; and 'unknown' where it did not answer as it does, which is never taken for one of the others.
# What it prints is made for people, and has other words in other versions of macOS. Two forms were at hand when this was
# written: that of 26 ("Firewall has block all state set to disabled.", "Total number of apps = 10") and that of 10.13 and after
# ("Block all DISABLED!", "ALF: total number of apps = 3"). So only what both have in common is gone by.
my $unread = ''; # what was not understood, in kind, where the answer is 'unknown'
sub asked {
    my ($question, $about) = @_;
    my ($code, $said) = ran(5, $firewall, $question);
    my $how = $code == 124 ? 'it did not answer in time' : $said !~ /\S/ ? 'it answered nothing' : 'its answer is in words that this version of Hermod does not know';
    $unread = "asked $about, $how";
    return $said;
}

sub let_in {
    my $real = shift;
    my $said = asked('--listapps', 'which programs it knows');
    my ($many) = $said =~ /total number of apps\s*=\s*(\d+)/i or return 'unknown';
    my (%entry, $n);
    while ($said =~ /^\s*\d+\s*:\s*(\/[^\n]*?|[^\s\/][^\n]*?)\s*\n\s*\(\s*(allow|block)\b[^\n)]*\)/mgi) { $entry{$1} = lc $2; $n++ }
    return 'unknown' if ($n // 0) != $many; # one that was not understood may be the one that blocks
    return 'blocked' if grep { m{/socat\z} && $entry{$_} eq 'block' } keys %entry;
    $said = asked('--getglobalstate', 'whether it is on');
    my $state = $said =~ /State\s*=\s*(\d)/i ? $1 : $said =~ /\bdisabled\b/i ? 0 : $said =~ /\benabled\b/i ? 1 : 9;
    return 'off' if $state == 0;
    return 'all' if $state == 2;
    return 'unknown' if $state != 1;
    $said = asked('--getblockall', 'whether it keeps out everything');
    return 'unknown' if $said =~ /unknown|undefined/i;
    if ($said !~ /\bdisabled\b/i) { return $said =~ /\benabled\b|\bblocking all\b/i ? 'all' : 'unknown' }
    return ($entry{$real} // '') eq 'allow' ? 'in' : 'out';
}
my $settings = 'in the settings under Network, Firewall';
my %kept_out = (
    all => "the firewall of this Mac keeps out everything that comes in ('Block all incoming connections'), and so nobody could reach what it lends. That is for its admin to change, $settings",
    blocked => "somebody has told the firewall of this Mac to keep out what comes to socat, and Hermod leaves that as it is. So nobody could reach what this Mac lends. An admin of it can let socat in, or take it off the list, $settings, Options; then say this once more",
);
# Why nothing is lent for what let_in says; undef where that is no reason.
sub kept_out {
    return "whether the firewall of this Mac lets in what comes to socat is not known, so nothing is lent: $unread" if $_[0] eq 'unknown';
    return $kept_out{$_[0]};
}

sub open_firewall {
    my $real = shift;
    my $now = let_in($real);
    no_(kept_out($now)) if kept_out($now);
    if ($now eq 'off') { note('the firewall of this Mac is off. If it is switched on later, say this once more, or nobody reaches what it lends'); return }
    my $before = content("$list/.firewall") // '';
    forget_firewall($before) if $before ne '' && $before ne $real; # socat has become a newer one since
    return if $now eq 'in';
    written("$list/.firewall", "$real\n");
    ran(10, $firewall, '--add', $real);
    ran(10, $firewall, '--unblockapp', $real);
    no_("the firewall of this Mac does not let in what comes to socat, and could not be told to. An admin of it can add $real there and let it in, $settings, Options. Then say this once more") if let_in($real) ne 'in';
    note("the firewall of this Mac lets in what comes to $real from now on");
}

# Only an entry that this made, and that still lets in: one that somebody has turned round since is theirs.
sub forget_firewall {
    my $real = shift;
    if ($real =~ m{\A/[A-Za-z0-9/._@+-]+\z}) {
        if (let_in($real) =~ /\A(?:blocked|unknown)\z/) { note("the entry for $real in the firewall of this Mac stays") }
        else { ran(10, $firewall, '--remove', $real) }
    }
    unlink "$list/.firewall";
}

# ── who is at the screen, and what runs for them ──

sub at_the_machine { # -> the number and the name of whoever is logged in at the screen, the one in front where there are more
    my $uid = (stat $console)[4];
    no_($nobody) if !defined $uid || $uid < $least; # at the screen that asks for a password it is root's
    my $name = getpwuid($uid) // '';
    no_('the name of the account that is logged in at this machine is one that this cannot use') unless $name =~ /\A[A-Za-z_][A-Za-z0-9_.-]{0,31}\z/ && $name !~ /\.\z/;
    my ($code, $said) = ran(left(3), $launchctl, 'print', "gui/$uid");
    no_($nobody) if $code == 112 || $said =~ /Could not find domain/;
    no_('who is logged in at this machine cannot be told now') if $code;
    return ($uid, $name);
}

# What launchd says of a job: 1 and its process, or 0 where it says that there is none, or no session any more; undef where it says
# neither. Its words count beside its numbers, which were seen for a job that is gone (113) and for an account that has not been
# logged in (112), and not after somebody logged out.
sub is_there {
    my ($code, $said) = ran(left(3), $launchctl, 'print', $_[0]);
    return (1, $said =~ /^\s*pid = (\d+)\s*$/m ? $1 : undef) if $code == 0;
    return 0 if $code == 112 || $code == 113 || $said =~ /Could not find (?:service|domain)/;
    return undef;
}

# The processes of that account, by number: their group, their parent, and what they were started with. Undef where it cannot be told.
sub processes {
    my $uid = shift;
    my ($code, $said) = ran(left(5), $ps, '-axww', '-o', 'pid=,ppid=,pgid=,uid=,stat=,command=');
    return undef if $code;
    my %all;
    for (split /\n/, $said) { $all{$1} = {parent => $2, group => $3, command => $5} if /\A\s*(\d+)\s+(\d+)\s+(\d+)\s+\Q$uid\E\s+([^\sZ]\S*)\s+(.*)\z/ }
    return \%all;
}

# What the job of a loan is known by: what listens for speakers and a screen, and the helper for a camera and a microphone.
sub first_of { return qr{UNIX-LISTEN:\Q$_[0]\E/in,|/Hermod\.app/Contents/MacOS/Hermod (?:lend|ask) \Q$_[0]\E\z} }

# Of those, what belongs to a loan: whatever is in the group of its job, and whatever that started. A group is known by what it was
# started with, and not by its number alone, which another may have by the time that somebody looks.
sub of_the_loan {
    my ($all, $place, $group) = @_;
    my $first = first_of($place);
    my $ours = qr{$first|/opt/hermod/carry-mac\.sh |--input-conf=/opt/hermod/show-keys\.conf};
    # A number is given to another group once its own is gone. One in which something of another loan listens is that loan's, whatever
    # is written down here.
    my %others = map { $all->{$_}{group} => 1 } grep { $all->{$_}{command} =~ m{UNIX-LISTEN:(\S+?)/in,|/Hermod\.app/Contents/MacOS/Hermod (?:lend|ask) (\S+)} && ($1 // $2) ne $place } keys %$all;
    my %groups = map { $all->{$_}{group} => 1 } grep { !$others{$all->{$_}{group}} } grep { $all->{$_}{command} =~ $ours && ($all->{$_}{group} == ($group // 0) || $all->{$_}{command} =~ $first) } keys %$all;
    my %found = map { $_ => 1 } grep { $groups{$all->{$_}{group}} } keys %$all;
    for (my $more = 1; $more; ) {
        $more = 0;
        for (keys %$all) { if (!$found{$_} && $found{$all->{$_}{parent}}) { $found{$_} = 1; $more = 1 } }
    }
    return keys %found;
}

# What plays or shows for that name is ended, and its place goes: whether that is certain. That launchd knows the job no more is
# not enough: the player is started by what the job started, launchd tells it once to end, and one that hangs would stay over the
# whole screen. So its processes are known before, are looked at after, and are ended by force where three seconds were not enough.
sub ended {
    my $name = shift;
    my $f = "$own/$name";
    return 1 unless -e $f;
    return 0 unless root_alone($own) && root_alone($f);
    open(my $in, '<', $f) or return 0;
    my ($uid, $does, $place, $group) = split ' ', <$in> // '';
    close $in;
    $group = undef unless defined $group && $group =~ /\A\d+\z/;
    $place = undef unless defined $place && $place =~ m{\A\Q$seats/\E(?:\Q$name\E\.[A-Za-z0-9]{10}|[A-Za-z0-9]{20})\z};
    if (defined $place && defined $uid && $uid =~ /\A\d{1,10}\z/ && defined $does && $does =~ /\A(?:play|show|see|hear|ask)\z/) {
        my $job = "gui/$uid/" . label_of($does, $name, $place);
        my ($there, $first) = is_there($job);
        my $all = processes($uid) // return 0;
        if (defined $first && $all->{$first} && $all->{$first}{group} == $first && !defined $group) { $group = $first }
        my %its = map { $_ => $all->{$_}{command} } of_the_loan($all, $place, $group);
        ($group) = map { $all->{$_}{group} } grep { $its{$_} =~ first_of($place) } keys %its if !defined $group;
        written($f, join(' ', $uid, $does, $place, defined $group ? $group : ()) . "\n", 0600); # should this be ended before it is done
        ran(left(6), $launchctl, 'bootout', $job) if !defined $there || $there; # it comes back before the job has ended
        my $began = time;
        while (1) {
            $all = processes($uid) // return 0;
            $its{$_} = $all->{$_}{command} for of_the_loan($all, $place, $group);
            my @left = grep { $all->{$_} && $all->{$_}{command} eq $its{$_} } keys %its;
            if (!@left) {
                ($there) = is_there($job);
                last if defined $there && !$there || !defined $there && %its; # its processes were seen, and are gone
            }
            return 0 if time >= $ends || time - $began > 6;
            kill 'KILL', @left if @left && time - $began >= 3;
            Time::HiRes::sleep(0.1);
        }
    }
    if (defined $place) {
        unlink map({ "$place/$_" } qw(in what said said.new ended ended.new there)), "$place.plist";
        rmdir $place; # something else was put in it: it stays, and is in nobody's way
    }
    unlink $f;
    return 1;
}

sub refused { # what was begun for a name is undone, and why it did not begin
    my ($name, $why) = @_;
    $ends = time + 8;
    note('and what was begun of it could not be ended') unless ended($name);
    no_($why);
}

# What launchd calls the job. It says no name, because other accounts can see it. What an older Hermod began had the name in both.
sub label_of { my ($does, $name, $place) = @_; my $last = substr $place, 1 + length $seats; return 'org.wyrdsekai.hermod.' . ($last =~ /\A[A-Za-z0-9]{20}\z/ ? "loan.$last" : "$does.$name") }

sub letters { # that nobody guesses
    my @of = ('A' .. 'Z', 'a' .. 'z', '0' .. '9');
    open(my $in, '<', '/dev/urandom') or no_('this machine gives no chance');
    my $out = '';
    while (length $out < 20) { sysread($in, my $b, 1) or next; $out .= $of[ord $b] if ord $b < @of }
    return $out;
}

sub seat_lend {
    my ($name, @more) = @_;
    no_('that is not the name of a device') if @more || !is_name($name);
    no_($not_roots) unless root_alone($list);
    no_('it is not lent from this machine') unless -e "$list/$name";
    my $sort = content("$list/$name") // no_($not_roots);
    my $does = $sort eq 'speakers' ? 'play' : $sort eq 'screen' ? 'show' : no_('what is written here of that device is not understood');
    no_('this machine was not set up to lend devices') unless (content("$list/.lend") // '') eq 'yes';
    my ($at, $brewer) = homebrew();
    my $socat = program($at, $brewer, 'socat');
    no_('what lending needs is not here any more: socat and mpv. At a computer of the house, say hermod lend once more') unless $socat && program($at, $brewer, 'mpv') && program($at, $brewer, 'openssl');
    my $let = let_in($socat);
    no_(kept_out($let)) if kept_out($let);
    no_('the firewall of this Mac does not let in what comes to socat: it was switched on, or socat has become a newer one, since this was set up. At a computer of the house, say hermod lend once more') if $let eq 'out';
    no_('what played or showed here before could not be ended') unless ended($name);
    my ($uid) = at_the_machine();
    # It ends by itself a little after the longest loan (an alarm goes on through exec), should nobody be there who ends it. It
    # waits for minutes after one side has said all that it has: what was sent is still being played then.
    return begun($name, $uid, $does, 'what plays or shows', sub {
        return ('/usr/bin/perl', '-e', 'alarm 43800; exec @ARGV or exit 1', "$at/bin/socat", '-t', '600', "UNIX-LISTEN:$_[0]/in,mode=660,unlink-early,unlink-close=0,fork,max-children=1",
            "EXEC:/bin/sh /opt/hermod/carry-mac.sh $does $at/bin/mpv");
    });
}

# What the helper says when it does not begin, in one of its fixed words. What is in that file its person could have written, so it
# is compared with these and with nothing else, and no link is followed to it.
my %not = (
    'elsewhere' => 'whoever it belongs to is not at the screen of this machine now',
    'not-allowed' => "macOS does not allow Hermod to use it. You allow it at that Mac, in System Settings, Privacy & Security, Camera or Microphone: switch Hermod on there. If it is not in that list, type there: sh /opt/hermod/from-mac.sh allow camera, or allow microphone",
    'in-use' => 'a program of this machine is using it now', # as on Linux
    'not-known' => 'macOS does not say now whether another program uses it',
    'absent' => 'it is not plugged in now, or not where it was when it was set up', # as on Linux
    'two' => 'two devices here are that one by what they say of themselves, and this does not guess which of them is meant',
    'no-notice' => 'whoever is logged in at this machine cannot be told that it is used',
);
sub helper_said {
    my $place = shift;
    sysopen(my $in, "$place/said", O_RDONLY | O_NOFOLLOW | O_NONBLOCK) or return undef;
    return undef unless -f $in;
    sysread($in, my $line, 64);
    return ($line // '') =~ /\A([a-z-]{1,20})\n/ ? $1 : '';
}

sub sense_lend {
    my ($name, $which, $minutes, @more) = @_;
    no_('that is not the name of a device, what it is, and for how many minutes') if @more || !is_name($name) || !is_known($which) || ($minutes // '') !~ /\A[1-9]\d{0,2}\z/ || $minutes > 720;
    no_($not_roots) unless root_alone($list);
    my ($sort, $written, $whose) = a_persons($name) or no_('it is not lent from this machine');
    # While one is set up anew the two can differ, and what was given of the one would open the other.
    no_('what the service takes that name for is not what root wrote down: set it up again') if $which ne $written;
    no_('this machine was not set up to lend devices') unless (content("$list/.lend") // '') eq 'yes';
    no_($no_helper) unless helped();
    my ($at, $brewer) = homebrew();
    my $socat = program($at, $brewer, 'socat');
    no_('what lending needs is not here any more: socat. At a computer of the house, say hermod lend once more') unless $socat && program($at, $brewer, 'openssl');
    my $let = let_in($socat);
    no_(kept_out($let)) if kept_out($let);
    no_('the firewall of this Mac does not let in what comes to socat: it was switched on, or socat has become a newer one, since this was set up. At a computer of the house, say hermod lend once more') if $let eq 'out';
    no_('what was sent from it before could not be ended') unless ended($name);
    my ($uid) = at_the_machine();
    no_($not{elsewhere}) if $uid != $whose;
    return begun($name, $uid, $sort eq 'camera' ? 'see' : 'hear', 'what sends from it', sub { return ($helper, 'lend', $_[0]) },
        "$sort $which " . (time + 60 * $minutes + 20)); # the service ends it before that
}

sub sense_back {
    my ($name, @more) = @_;
    no_('that is not the name of a device') if @more || !is_name($name);
    no_('this machine was not set up to lend devices') unless (content("$list/.lend") // '') eq 'yes';
    no_('what is sent from it could not be ended') unless ended($name);
    return 'ok';
}

# A folder that is this person's, for what is started as them; and what is to be started is written down for launchd, which starts it.
sub starts {
    my ($name, $uid, $gid, $does, $called, $words, $what) = @_;
    places();
    # Every account sees with what a program was started, so the place has no name in it. Which camera or microphone is meant lies in
    # the place, for its person to read and for root alone to change.
    my $place = "$seats/" . letters();
    # Theirs until its socket is there, because what runs as them makes it; and of the service's group, which on a Mac the socket
    # gets from the folder. The service comes in only once root has closed it and looked.
    written("$own/$name", "$uid $does $place\n", 0600); # first, so that what is made is known also where this ends here
    mkdir $place, 0700 or refused($name, 'the place for it could not be made');
    written("$place/what", "$what\n", 0644) if defined $what;
    my ($code) = ran(left(5), $chown, "$uid:$gid", $place); # and from here on nothing in it is changed by root
    refused($name, 'the place for it could not be made') if $code;
    written("$place.plist", job(label_of($does, $name, $place), [$words->($place)], <<'K'), 0600);
  <key>RunAtLoad</key><true/>
  <key>LimitLoadToSessionType</key><string>Aqua</string>
  <key>ProcessType</key><string>Interactive</string>
  <key>ExitTimeOut</key><integer>3</integer>
  <key>Umask</key><integer>63</integer>
  <key>StandardOutPath</key><string>/dev/null</string>
  <key>StandardErrorPath</key><string>/dev/null</string>
K
    ($code) = ran(left(8), $launchctl, 'bootstrap', "gui/$uid", "$place.plist");
    refused($name, "$called could not be started in the session of whoever is logged in") if $code;
    return $place;
}

# What waits for a loan in the session of that account -> its socket, which the service reaches and nobody else
sub begun {
    my ($name, $uid, $does, $called, $words, $what) = @_;
    my $gid = getgrnam($service) // no_('hermod is not installed here');
    my $place = starts($name, $uid, $gid, $does, $called, $words, $what);
    my $code;
    my $i = 0;
    while (1) { # the mode is the last that socat does to it
        my @s = lstat "$place/in";
        last if @s && S_ISSOCK($s[2]) && ($s[2] & 0777) == 0660;
        my $why = helper_said($place);
        refused($name, $not{$why} // "$called did not start as it should") if defined $why;
        refused($name, "$called did not start in the session of whoever is logged in") if ++$i > ($does =~ /\A(?:see|hear)\z/ ? 120 : 50) || time >= $ends; # a notice is on the screen first
        Time::HiRes::sleep(0.1);
    }
    # In which group its processes are is known from now on, also should the one that listens go before the others.
    my $all = processes($uid) // {};
    my ($group) = map { $all->{$_}{group} } grep { $all->{$_}{command} =~ first_of($place) } keys %$all;
    refused($name, "$called did not start as it should") unless defined $group;
    written("$own/$name", "$uid $does $place $group\n", 0600);
    # From here on the folder is root's: they could otherwise put a link in the place of the socket, and the service would carry
    # what arrives to wherever that leads. What is there is looked at only after that.
    ($code) = ran(left(5), $chown, "$root:$gid", $place);
    refused($name, 'the place for it could not be closed') if $code;
    # What they did to it before that is taken off, now that they can do no more: a rule of their own on the folder, which counts
    # before its rights and outlives a change of both on a Mac; and whatever rights they gave to others.
    for my $how ('-N', '0700') {
        ($code) = ran(left(5), $chmod, $how, $place);
        refused($name, 'the place for it could not be closed') if $code;
    }
    my @s = lstat "$place/in";
    refused($name, "$called did not start as it should") unless @s && S_ISSOCK($s[2]) && $s[4] == $uid;
    if (defined $what) { # and what it holds for as long as it runs, which the service will open: a file, and nothing that would keep it waiting
        @s = lstat "$place/there";
        refused($name, "$called did not start as it should") unless @s && S_ISREG($s[2]) && $s[4] == $uid && $s[3] == 1 && ($s[2] & 0777) == 0640;
    }
    ($code) = ran(left(5), $chmod, '0750', $place);
    refused($name, 'the place for it could not be opened') if $code;
    return "$place/in";
}

sub seat_back {
    my ($name, @more) = @_;
    no_('that is not the name of a device') if @more || !is_name($name);
    no_('this machine was not set up to lend devices') unless (content("$list/.lend") // '') eq 'yes';
    no_('what plays or shows here could not be ended') unless ended($name);
    return 'ok';
}

sub job { # a file for launchd. Nothing in it came from a request but a name, and that has no letter that means something in XML
    my ($label, $words, $more) = @_;
    my $all = join '', map { my $w = $_; $w =~ s/&/&amp;/g; $w =~ s/</&lt;/g; "<string>$w</string>" } @$words;
    return <<P;
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$label</string>
  <key>ProgramArguments</key><array>$all</array>
$more</dict></plist>
P
}

# ── for whoever runs the Mac ──

sub places {
    for ([$seats, 0711], [$own, 0700]) {
        my ($d, $mode) = @$_;
        mkdir $d, $mode or -d $d or no_("$d cannot be made");
        no_("$d is not root's alone") unless root_alone($d);
        chmod $mode, $d;
    }
}

my $lock;
sub locked { # one thing at a time, whoever asks. What is started from here does not hold this: perl closes it at exec
    my $seconds = shift;
    places();
    open($lock, '>', "$own/.lock") or no_("$own cannot be written");
    my $until = time + $seconds;
    until (flock $lock, LOCK_EX | LOCK_NB) {
        no_('it is busy with what it was asked before') if time >= $until;
        Time::HiRes::sleep(0.1);
    }
    $ends = time + $patience if !$serving;
}

my $other_name = 'another device of this machine is lent under that name: call this one otherwise, or stop that first';

sub setup {
    my ($what, $sort, @more) = @_;
    my $usage = 'devices-mac.pl setup borrow, or setup lend speakers|screen|camera|microphone';
    no_($usage) if @more || !defined $what || !($what eq 'borrow' && !defined $sort || $what eq 'lend' && defined $sort && $sort =~ /\A(?:speakers|screen|camera|microphone)\z/);
    my $gid = getgrnam($service) // no_('hermod is not installed here');
    no_($no_helper) if is_sense($sort) && !helped();
    homebrew(); # that there is one is said before anything is made
    if (-e $list || -l $list) { no_("there is a $list that this did not make") unless root_alone($list) && -d $list }
    else { mkdir $list, 0755 or no_("$list cannot be made") }
    chmod 0755, $list;
    # What somebody told the firewall is known before anything is brought.
    if ($what eq 'lend') { my $let = let_in('/'); no_(kept_out($let)) if kept_out($let) }
    my $words = brought($what eq 'borrow' ? qw(socat ffmpeg mpv) : is_sense($sort) ? qw(socat) : qw(socat mpv));
    $ends = time + $patience; # Homebrew takes minutes, and what comes now has its own time
    if ($what eq 'borrow') { # the service may run Homebrew's programs from now on, and that is all
        written("$list/.borrow", "known\n");
        return "ok: what borrowing needs is there$words";
    }
    my ($at, $uid) = homebrew();
    open_firewall(program($at, $uid, 'socat'));
    locked(30);
    written("$list/.lend", "yes\n");
    # Started by launchd as root for one request, and handed what the asker sends and hears.
    written($plist, job($label, ['/usr/bin/perl', '/opt/hermod/devices-mac.pl', 'serve'], <<K));
  <key>inetdCompatibility</key><dict><key>Wait</key><false/></dict>
  <key>Sockets</key><dict><key>Listeners</key><dict>
    <key>SockPathName</key><string>/var/run/hermod-devices.sock</string>
    <key>SockPathOwner</key><integer>0</integer>
    <key>SockPathGroup</key><integer>$gid</integer>
    <key>SockPathMode</key><integer>432</integer>
  </dict></dict>
  <key>StandardErrorPath</key><string>/dev/null</string>
K
    if (((is_there("system/$label"))[0] // 1) != 0) { ran(10, $launchctl, 'bootout', "system/$label") }
    my $code = 1;
    for my $i (1 .. 20) { # one that was just stopped is not gone at once
        ($code) = ran(5, $launchctl, 'bootstrap', 'system', $plist);
        last if !$code;
        Time::HiRes::sleep(0.5);
    }
    no_("launchd does not take the helper: launchctl bootstrap system $plist") if $code;
    return "ok: the way in is there$words";
}

sub add {
    my ($name, $sort, @more) = @_;
    return add_sense(@_) if is_sense($sort);
    no_('a Mac lends its speakers, its screen, a camera and a microphone, and nothing else: devices-mac.pl add <name> speakers, or screen') if @more || !defined $sort || $sort !~ /\A(?:speakers|screen)\z/;
    no_("a device's name is a small word of letters, digits and dashes, from 2 to 31 of them, such as tv") unless is_name($name);
    no_('there is no list here that root alone writes: devices-mac.pl setup first') unless root_alone($list);
    locked(30);
    for my $f (glob "$list/*") { # a machine has one of each. Under two names two people could have it at once
        my ($other) = $f =~ m{([^/]*)\z};
        next if $other eq $name || (content($f) // '') ne $sort;
        no_('this machine lends its ' . $sort . " already, under the name $other; stop that first");
    }
    no_($other_name) if -e "$persons/$name";
    no_('what played or showed here before could not be ended') unless ended($name);
    written("$list/$name", "$sort\n");
    return 'ok';
}

# Somebody's camera or microphone. What it is, the helper said to whoever sets this up, and it looks for exactly that at each loan.
sub add_sense {
    my ($name, $sort, $which, $account, @more) = @_;
    no_("devices-mac.pl add <name> $sort <what it is> <account>") if @more || !is_known($which) || ($account // '') !~ /\A[A-Za-z_][A-Za-z0-9_.-]{0,31}\z/;
    no_("a device's name is a small word of letters, digits and dashes, from 2 to 31 of them, such as eye") unless is_name($name);
    no_('there is no list here that root alone writes: devices-mac.pl setup first') unless root_alone($list);
    my $uid = getpwnam($account);
    no_("there is no account $account of a person on this Mac") if !defined $uid || $uid < $least;
    locked(30);
    no_($other_name) if -e "$list/$name";
    mkdir $persons, 0700 or -d $persons or no_("$persons cannot be made");
    no_($not_roots) unless root_alone($persons);
    chmod 0700, $persons;
    for my $f (glob "$persons/*") { # under two names two people could have it at once, and it could be said to be two people's
        my ($other) = $f =~ m{([^/]*)\z};
        next if $other eq $name;
        my ($s, $w) = a_persons($other);
        no_("this machine lends that $sort already, under the name $other; stop that first") if $s eq $sort && $w eq $which;
    }
    no_('what was sent from it before could not be ended') unless ended($name);
    # What was there is kept beside it, for 'undo': whoever asked for this may have it refused elsewhere.
    my $before = content("$persons/$name");
    if (defined $before) { written("$persons/.$name.before", "$before\n", 0600) } else { unlink "$persons/.$name.before" }
    written("$persons/$name", "$sort $which $uid\n", 0600);
    return "ok $which";
}

sub undo {
    my ($name, @more) = @_;
    no_('that is not the name of a device') if @more || !is_name($name);
    locked(30);
    no_('what is sent from it could not be ended') unless ended($name);
    return 'ok' unless root_alone($persons);
    if (-e "$persons/.$name.before") { rename "$persons/.$name.before", "$persons/$name" or no_("$persons/$name cannot be written") } else { unlink "$persons/$name" }
    return 'ok';
}

# macOS asks, and only the person can answer: this has it ask, and waits. It changes nothing of what is allowed.
sub allow {
    my ($name, @more) = @_;
    no_('that is not the name of a device') if @more || !is_name($name);
    my ($sort, undef, $whose) = a_persons($name) or no_('it is not lent from this machine');
    no_($no_helper) unless helped();
    locked(30);
    my $at = (stat $console)[4];
    return 'ok later' unless defined $at && $at == $whose;
    no_('what is sent from it could not be ended') unless ended($name);
    my $place = starts($name, $whose, getgrnam($service) // no_('hermod is not installed here'), 'ask', 'the helper', sub { return ($helper, 'ask', $_[0]) }, $sort);
    my $until = time + ($ENV{HERMOD_CLICK} // 180);
    my $said;
    flock $lock, LOCK_UN; # that takes minutes, and 'hermod mine' waits for nobody's click
    until (defined($said = helper_said($place)) || !-d $place || time >= $until) { Time::HiRes::sleep(0.2) }
    locked(30);
    return 'ok later' unless -d $place; # something was begun or ended for that name meanwhile, and this with it
    no_('the helper that asks could not be ended') unless ended($name);
    return 'ok ' . (($said // '') =~ /\A(yes|no)\z/ ? $1 : 'later');
}

sub drop {
    my ($name, @more) = @_;
    no_('that is not the name of a device') if @more || !is_name($name);
    locked(30);
    unlink "$persons/$name", "$persons/.$name.before" if root_alone($persons);
    unlink "$list/$name" if root_alone($list); # first: whatever then cannot be ended, nothing new is lent of it
    no_('what plays or shows here could not be ended') unless ended($name);
    return 'ok';
}

sub remove {
    # No request comes in from now on, and one that is at work is waited for.
    ran(10, $launchctl, 'bootout', "system/$label") if ((is_there("system/$label"))[0] // 1) != 0;
    unlink $plist, $socket;
    locked(60);
    my $whole = 1;
    for my $f (glob "$own/*") {
        my ($name) = $f =~ m{([^/]*)\z};
        next unless is_name($name);
        $ends = time + 20;
        next if ended($name);
        note("what plays or shows here could not be ended: $name");
        $whole = 0;
    }
    my $opened = content("$list/.firewall");
    forget_firewall($opened) if defined $opened;
    # Exactly what came with this, and of that only what nothing else has come to need since.
    my @stay = bring_away(packages());
    note('of what Homebrew brought for this, these stay, because something else needs them now or Homebrew does not let them go: ' . join(' ', @stay)) if @stay;
    my $keep = @stay;
    written("$list/.packages", join('', map { "$_\n" } @stay)) if @stay;
    if (root_alone($persons)) { unlink glob("$persons/* $persons/.[a-z]*"); rmdir $persons }
    for my $f (glob("$list/* $list/.[a-z]*")) { unlink $f unless $keep && $f =~ m{/\.packages\z} } # .homebrew never stays: by it the service runs what is there
    rmdir $list;
    if ($whole) {
        unlink "$own/.lock";
        rmdir $own;
        rmdir $seats or !-d $seats or note("something was put in $seats that this did not make, and stays");
    }
    exit 1 if !$whole;
    return 'ok: nothing of it is left here';
}

# Homebrew itself says what goes: it refuses to take away what something needs that is still there, and is never made to. All at
# once first; where that is refused, one by one, and again for as long as that lets go of any. -> those that stay
sub bring_away {
    my @came = @_ or return;
    my ($at) = grep { -x "$_/bin/brew" && -d "$_/Cellar" } @brews or return; # Homebrew is gone, and they with it
    my $uid = (stat "$at/Cellar")[4];
    return @came if $uid < $least;
    my $still = sub { my $have = formulae($at, $uid) // no_('Homebrew does not say what it has installed, so what it brought for this stays. Say this once more'); return grep { exists $have->{$_} } @_ };
    my @left = $still->(@came) or return;
    my ($code) = brew(900, $at, $uid, 'uninstall', '--formula', @left);
    return if !$code && !(@left = $still->(@left));
    # What needs others goes before those: the later in this order, the more is built on it.
    my ($known, $said) = brew(120, $at, $uid, 'deps', '--union', '--topological', '--formula', @left);
    my $n = 0;
    my %order = $known ? () : map { $_ => ++$n } split /\n/, $said;
    while (@left) {
        for my $one (sort { ($order{$b} // 1e6) <=> ($order{$a} // 1e6) || $a cmp $b } @left) { brew(300, $at, $uid, 'uninstall', '--formula', $one) }
        my @now = $still->(@left);
        last if @now == @left;
        @left = @now;
    }
    return @left;
}

sub serve {
    $serving = 1;
    # One line, no longer than a request can be, and for no longer than a moment.
    my $line = '';
    my $until = Time::HiRes::time() + 5;
    my $bits = '';
    vec($bits, 0, 1) = 1;
    while (length $line <= 1000 && $line !~ /\n/) {
        my $rest = $until - Time::HiRes::time();
        last if $rest <= 0 || select(my $r = $bits, undef, undef, $rest) <= 0;
        sysread(STDIN, my $some, 1) or last;
        $line .= $some;
    }
    open STDIN, '<', '/dev/null';
    $ends = time + $patience;
    no_('that is too long') if length $line > 1000;
    my ($what, @words) = split ' ', $line;
    $what //= '';
    my $does = {'seat-lend' => \&seat_lend, 'seat-back' => \&seat_back, 'sense-lend' => \&sense_lend, 'sense-back' => \&sense_back}->{$what} // no_('this does four things, and that is none of them');
    locked(5);
    return $does->(@words);
}

$| = 1;
my ($what, @words) = @ARGV;
$what //= '';
my $said = $what eq 'setup' ? setup(@words) : $what eq 'add' ? add(@words) : $what eq 'drop' ? drop(@words) : $what eq 'remove' && !@words ? remove()
    : $what eq 'undo' ? undo(@words) : $what eq 'allow' ? allow(@words)
    : $what eq 'serve' && !@words ? serve() : no_('setup borrow, setup lend speakers|screen|camera|microphone, add <name> speakers|screen, add <name> camera|microphone <what it is> <account>, undo <name>, allow <name>, drop <name>, remove; or serve, as launchd starts it');
print "$said\n";
