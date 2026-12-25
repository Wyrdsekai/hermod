#!/usr/bin/perl
# Runs the trial build of Hermod's helper (Trial.app, with a made-up source: Trial.m) through its rules, on a Mac, in the session of
# whoever is at its screen, and says of each whether it held: perl trial.pl, in the folder that Trial.app is in.
#
# On the screen there is nothing but the helper's own notices, for about two minutes. macOS is asked for nothing, nothing sounds, and
# what was made is gone at the end. Leave the mouse off the notices meanwhile, and the Mac unlocked.
use strict;
use warnings;
use Cwd ();
use Errno;
use Fcntl qw(:DEFAULT :mode);
use IO::Select;
use POSIX ();
use Socket;
use Time::HiRes qw(time sleep);

$ENV{PATH} = '/usr/bin:/bin:/usr/sbin:/sbin';
$| = 1;
umask 077;
my $here = Cwd::abs_path($0) =~ s{/[^/]*\z}{}r;
my $app = "$here/Trial.app/Contents/MacOS/Trial";
my $seats = "$here/seats";
my $gui = "gui/$<";
my (@all, $bad, $many);
die "perl trial.pl is for the person at the Mac, and not for root\n" unless $<;
die "there is no Trial.app here: sh build.sh trial\n" unless -x $app;
die "nobody is at the screen of this Mac with this account\n" if system "launchctl print $gui >/dev/null 2>&1" or (stat '/dev/console')[4] != $<;
mkdir $seats, 0700 or die "there is a folder $seats already: is another trial running?\n";
$SIG{PIPE} = 'IGNORE';
$SIG{$_} = sub { exit 130 } for qw(INT TERM HUP);
END { my $code = $?; ends($_) for @all; rmdir $seats if defined $seats; $? = $code }

sub held { my ($what, $ok, $more) = @_; $many++; $bad++ unless $ok; printf "%-12s %s%s\n", $ok ? 'held' : 'DID NOT HOLD', $what, defined $more ? "  ($more)" : '' }

# A helper of its own, as launchd starts it for a loan.
sub start {
    my ($does, $what, %o) = @_;
    my $name = join '', map { ('a' .. 'z')[rand 26] } 1 .. 20;
    my $h = {at => "$seats/$name", label => "org.wyrdsekai.hermod.trial.$name", does => $does};
    mkdir $h->{at}, 0700 or die;
    push @all, $h;
    spew("$h->{at}/what", "$what\n");
    $o{first}->($h) if $o{first};
    my $by = $o{deaf} ? q{<string>/usr/bin/perl</string><string>-e</string><string>$SIG{ALRM} = 'IGNORE'; exec @ARGV</string>} : '';
    spew("$h->{at}/job.plist", qq{<?xml version="1.0" encoding="UTF-8"?>\n<plist version="1.0"><dict><key>Label</key><string>$h->{label}</string>}
        . qq{<key>ProgramArguments</key><array>$by<string>$app</string><string>$does</string><string>$h->{at}</string></array><key>RunAtLoad</key><true/>}
        . qq{<key>LimitLoadToSessionType</key><string>Aqua</string><key>ProcessType</key><string>Interactive</string></dict></plist>\n});
    system "launchctl bootstrap $gui '$h->{at}/job.plist' >/dev/null 2>&1";
    until_(3, sub { $h->{pid} = pid($h) });
    return $h;
}
sub pid { my ($p) = `launchctl print $gui/$_[0]{label} 2>/dev/null` =~ /^\s*pid = (\d+)$/m; return $p }
sub spew { open my $o, '>', $_[0] or die "$_[0]: $!"; print $o $_[1]; close $o }
sub slurp { open my $i, '<', $_[0] or return ''; local $/; return scalar(<$i>) // '' }
sub until_ { my ($seconds, $is) = @_; my $end = time + $seconds; while (time < $end) { my $x = $is->(); return $x if $x; sleep 0.05 } return $is->() }
sub runs { my $h = shift; return $h->{pid} && (kill(0, $h->{pid}) || $!{EPERM}) } # in its first moment it is still launchd's, and not ours to signal
sub gone { my ($h, $seconds) = @_; return until_($seconds, sub { !runs($h) }) }
sub ready { my $h = shift; return until_(8, sub { -S "$h->{at}/in" && (stat _)[2] & 0020 }) }
sub why { my $h = shift; my $w = slurp("$h->{at}/ended") || slurp("$h->{at}/said"); chomp $w; return $w }
sub notes { my ($h, $what) = @_; return map { [split ' '] } grep { !defined $what || / $what / } split /\n/, slurp("$h->{at}/log") }
sub comes { my $h = shift; socket my $s, PF_UNIX, SOCK_STREAM, 0; connect $s, sockaddr_un("$h->{at}/in") or return undef; return $s }
sub takes { # what comes in so many seconds
    my ($s, $seconds) = @_;
    my ($all, $end, $sel) = ('', time + $seconds, IO::Select->new($s));
    while ((my $left = $end - time) > 0) { next unless $sel->can_read($left); sysread($s, my $some, 65536) or last; $all .= $some }
    return $all;
}
sub free { # whether the lock on 'there' is anybody's: read as the service reads it
    my $h = shift;
    sysopen my $f, "$h->{at}/there", O_RDWR or return undef;
    my $l = pack 'q q i s s', 0, 0, 0, F_WRLCK, 0;
    fcntl $f, F_GETLK, $l or return undef;
    return (unpack 'q q i s s', $l)[3] == F_UNLCK;
}
sub ends {
    my $h = shift;
    system "launchctl bootout $gui/$h->{label} >/dev/null 2>&1";
    kill 'KILL', $h->{pid} if runs($h) && !gone($h, 3);
    unlink glob "$h->{at}/*";
    rmdir $h->{at};
    @all = grep { $_ != $h } @all;
}
# As somebody would who is there first: from the moment on that it is started, again and again. What it had written down by then.
sub at_the_door { my $h = shift; my $s; until_(8, sub { $s = comes($h) }); return ($s, slurp("$h->{at}/log")) }
sub lent { my ($sort, $seconds) = @_; return start('lend', "$sort made-up " . (int(time) + ($seconds // 60))) }

# ── a loan from its beginning to its end ──
my $h = lent('camera');
my ($s, $by_then) = at_the_door($h);
held('somebody who tries from the very start gets in only once the notice was seen to be there', $s && $by_then =~ / seen /);
takes($s, 1);
my ($seen) = notes($h, 'seen');
my ($frame) = notes($h, 'frame');
held('the notice was there before the first picture', $seen && $frame && $seen->[0] <= $frame->[0] && slurp("$h->{at}/log") =~ / seen .*? frame /s);
close $s;
ends($h);
$h = lent('camera');
my $came = ready($h);
($seen) = notes($h, 'seen');
held('of Apple\'s programs only those that are named may lie over a notice', $came && notes($h, 'named') && !notes($h, 'misnamed'));
my ($displays) = `/usr/sbin/system_profiler SPDisplaysDataType 2>/dev/null` =~ /Resolution/ ? scalar(() = `/usr/sbin/system_profiler SPDisplaysDataType 2>/dev/null` =~ /Resolution:/g) : 0;
held('the notice is on every display', $seen && $seen->[2] == $displays, "displays $displays, notices " . ($seen ? $seen->[2] : 0));
held('while nobody has come the device is off', !notes($h, 'on'));
held('it holds the file by which the service knows that it runs, for its group to read', defined free($h) && !free($h) && ((stat "$h->{at}/there")[2] & 0777) == 0640);
my $words = `/bin/ps -p $h->{pid} -o command=`;
held('the list of processes says nothing of what is lent', $words !~ /camera|microphone|made-up/i && $words =~ / lend /);
$s = comes($h);
my $got = takes($s, 2);
held('a picture comes, in whole packets', length $got > 20_000 && substr($got, 0, 1) eq "\x47" && substr($got, 188, 1) eq "\x47", length($got) . ' bytes');
my $second = comes($h);
held('one at a time: a second one gets nothing while the first is there', $second && takes($second, 1.5) eq '');
close $s;
held('and then it is their turn', length takes($second, 6) > 0);
my $before = scalar notes($h, 'off');
close $second;
held('when they go, the device is off', until_(3, sub { notes($h, 'off') > $before }) && runs($h));

# ── the notice ──
$s = comes($h);
takes($s, 4);
kill 'USR2', $h->{pid}; # it is gone from one display
until_(2, sub { scalar notes($h, 'gone') });
takes($s, 4);
my ($gone) = notes($h, 'gone');
my @after = grep { $_->[0] > $gone->[0] + 0.6 } notes($h, 'frame');
my ($again) = grep { $_->[0] > $gone->[0] + 0.6 } notes($h, 'seen');
held('no picture goes out while a display lacks the notice', $again && @after && $after[0][0] >= $again->[0]);
held('which is put there again, and the loan goes on', runs($h) && @after > 10);
my $m = lent('microphone');
held('a second notice, of a microphone, has a place of its own', ready($m) && !until_(3, sub { !runs($h) || !runs($m) }));
ends($m);
my $over = lent('camera'); # its notice comes to lie exactly over the first
ready($over);
held('a notice with a window over it counts as none, and the loan ends', gone($h, 6) && why($h) eq 'no-notice', why($h));
held('of the two the one that is seen goes on', runs($over));
held('and what held the file has let go of it', free($h));
ends($h);
kill 'USR1', $over->{pid};
held('a click on the notice ends a loan', gone($over, 2) && why($over) eq 'clicked');
held('and the service can read that it was a click', slurp("$over->{at}/there") eq "clicked\n");
ends($over);

# ── how it ends ──
sub one { my ($what, $how, $within, $why, @more) = @_; my $x = lent(@more ? @more : 'camera'); ready($x); my $c = comes($x); takes($c, 1); $how->($x); my $t = time; my $ok = gone($x, $within); held($what, $ok && (!defined $why || why($x) eq $why), $ok ? sprintf 'after %.1f s', time - $t : 'it runs still'); ends($x) }
one('told to end by the system, it ends at once', sub { kill 'TERM', $_[0]{pid} }, 1);
one('another account at the screen ends it', sub { spew("$_[0]{at}/elsewhere", '') }, 1.5, 'elsewhere');
one('once it is told that another program uses the device, it ends (macOS does not tell that of a camera that is on)', sub { spew("$_[0]{at}/used", '') }, 1.5, 'in-use');
one('a window that nobody sees, over the notice, ends it', sub { spew("$_[0]{at}/faint", '') }, 5, 'no-notice');
one('that macOS does not say whether another program uses it ends it', sub { spew("$_[0]{at}/unknown", '') }, 3, 'not-known');
one('where its own look at the notice stands still, it ends', sub { kill 'INFO', $_[0]{pid} }, 6, 'failed');
one('it ends when the time of the loan is over, whoever should have ended it', sub { }, 9, undef, 'camera', 7);
my $x = lent('camera');
ready($x);
$s = comes($x);
held('somebody who takes nothing any more does not keep the device on', until_(25, sub { scalar notes($x, 'off') }) && runs($x));
ends($x);
$x = lent('microphone');
ready($x);
$s = comes($x);
$got = takes($s, 2);
held('sound comes at the right speed', length $got > 1.5 * 192_000 && length $got < 2.7 * 192_000, sprintf '%.1f s in 2 s', length($got) / 192_000);
close $s;
ends($x);

# ── what is tried by hand, and what is no loan ──
$x = start('once', 'camera - 3');
ready($x);
held('by hand it does not wait for ever for somebody to come', gone($x, 8));
ends($x);
$x = start('once', 'camera - 3');
ready($x);
$s = comes($x);
held('and ends by itself, whatever the script does that began it', do { takes($s, 1); gone($x, 5) });
ends($x);
$x = start('once', 'camera - 3', deaf => 1);
ready($x);
$s = comes($x);
held('also where whoever began it has the alarm ignored', do { takes($s, 1); gone($x, 5) });
ends($x);
$x = start('once', 'camera - 20');
ready($x);
kill 'USR1', $x->{pid};
held('a click on the notice ends that too', gone($x, 2) && why($x) eq 'clicked');
ends($x);
$x = start('once', 'camera - 301');
held('nor can it be begun for longer than five minutes', gone($x, 3) && !-e "$x->{at}/in");
ends($x);
for my $not (['a link', sub { my $w = "$_[0]{at}/what"; rename $w, "$w.2"; symlink "$w.2", $w }], ['a second name of another file', sub { my $w = "$_[0]{at}/what"; rename $w, "$w.2"; link "$w.2", $w }]) {
    $x = start('lend', 'camera made-up ' . (int(time) + 60), first => $not->[1]);
    held("what is meant is not read from $not->[0]", gone($x, 3) && !-e "$x->{at}/log");
    ends($x);
}
my $elsewhere = "$here/" . 'x' x 20;
mkdir $elsewhere, 0700;
spew("$elsewhere/what", 'camera made-up ' . (int(time) + 60) . "\n");
held('a loan is only what lies where root makes the places of loans', (system("'$app' lend '$elsewhere' >/dev/null 2>&1") >> 8) == 2 && !-e "$elsewhere/log");
unlink "$elsewhere/what";
rmdir $elsewhere;

ends($_) for @all;
printf "\n%d of %d held\n", $many - ($bad // 0), $many;
exit($bad ? 1 : 0);
