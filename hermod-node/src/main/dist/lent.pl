#!/usr/bin/perl
# What works with a stick or a scanner of this machine for whoever borrowed it, and all that does: it says what is on the
# stick, sends a file of it and takes one; or it scans a page and sends the picture. devices.sh starts it for one loan, in
# a unit of the system that has an account of its own for that loan, no network and no right, and that sees nothing of this
# machine but the programs of the system and that one stick or scanner. What is said on the way is written down in
# PROTOCOL.md, section 9.
#
#   lent.pl files <ro|rw> <file system> <number of the card, or ->   the files under /files. Whoever connects to the
#                                         socket that it was handed asks, one thing after the other. The number is the
#                                         kernel's for what is in the disk now: it is another with each card, and then
#                                         nothing more is written, read, or said to be on it
#   lent.pl scan                          the one scanner that is there, the same way
#   lent.pl knows                         whether SANE knows the one USB device that is there as a scanner, said by the
#                                         number with which this ends: 40 yes, 41 no, 42 it cannot be opened
#   lent.pl tried <file elsewhere> <network> <folders of others>   what this unit can do that it must not, for devices.sh,
#                                         said by the number with which this ends: 40 and nothing; 1 more where it could
#                                         open a device of the machine, 2 where it is in that network, 4 where it could
#                                         write what is not its own, 8 where it saw something of the machine or of
#                                         another program. Any other end is that it could not be tried
#
# Perl, and of it only what perl-base has: that is on every machine with apt, and a shell cannot hold a folder open while
# it goes into it. No name of a file is ever written anywhere but into the answer to whoever borrowed the stick: what this
# or a program that it starts would say of an error goes nowhere (their words name files).
use strict;
use Fcntl;
use Errno;
use IO::Handle;

# Where this runs in a space of its own (unshare -r), as a test does, the places can be others. On a machine as it is they
# cannot, whatever the environment says.
my %test;
if (open(my $f, '<', '/proc/self/uid_map')) {
  my $l = <$f> // '';
  %test = %ENV unless $l =~ /^\s*0\s+0\s+4294967295\s*$/;
}
my $root = $test{HERMOD_FILES} // '/files';
my $card = $test{HERMOD_CARD} // '/card';  # what the kernel says of what is in the disk: its number, and its size
my $seq = '-';       # its number when the loan began; and - where the kernel gives none, and then nothing is written
my $scanimage = $test{HERMOD_SCANIMAGE} // '/usr/bin/scanimage';
my $sync = $test{HERMOD_SYNC} // '/usr/bin/sync';
my $idle = $test{HERMOD_IDLE} // 600;   # so many seconds without a word, and whoever is there has gone
my $still = $test{HERMOD_STILL} // 10;  # so often it is said that a page is still being scanned
# So much is written before it is seen to that it is on the stick: more on a quick one and less on a slow one, so that one such
# wait takes about a second at most. Whoever ends the loan waits for no more than that, and for what is swept away.
my ($sums, $LEAST, $MOST) = (1 << 20, 1 << 18, 8 << 20);

my $PIECE = 65536;  # the most that one message holds
my $DEEP = 64;      # folders in one another, at most: a damaged stick can have one that is in itself
my $AT_ONCE = 4;    # connections

open(STDERR, '>', '/dev/null');
$ENV{PATH} = '/usr/bin:/bin';
$ENV{LC_ALL} = 'C';
delete @ENV{qw(IFS CDPATH ENV BASH_ENV PERL5LIB PERL5OPT)};
umask 022;

my ($in, $out);      # whoever borrowed it
my $buffer = '';
my $child;           # a program that runs for them now
my $part;            # a copy to the stick that has begun: what it is called meanwhile, and where
my $ended = 0;       # the system has told this to end
my $sweeping = 0;    # and is waited for while what is left of a copy goes

# ── one message, each way: a word, how many bytes follow, and those bytes ──

sub gone_away { sweep(); exit 0 }  # whoever borrowed it is there no more, or what they say is not understood

sub say_it {
  my ($word, $body) = @_;
  $body //= '';
  my $all = $word . ' ' . length($body) . "\n" . $body;
  my $at = 0;
  while ($at < length $all) {
    my $n = syswrite($out, $all, length($all) - $at, $at);
    if (!defined $n) { next if $!{EINTR} && !$ended; gone_away(); }
    $at += $n;
  }
}

sub refuse { say_it('no', $_[0]); return }  # why not, as a word of the protocol; and nothing, for whoever asked

sub more {  # reads some more of what they say
  my $r = '';
  vec($r, fileno($in), 1) = 1;
  my $n = select($r, undef, undef, $idle);
  gone_away() if $ended || $n == 0;
  return if $n < 0;
  $n = sysread($in, $buffer, $PIECE, length $buffer);
  return if !defined $n && $!{EINTR} && !$ended;
  gone_away() unless $n;
}

sub hear {  # the next message: its word and its bytes
  my $end;
  while (($end = index($buffer, "\n")) < 0) { gone_away() if length($buffer) > 40; more(); }
  my $line = substr($buffer, 0, $end + 1, '');
  gone_away() unless $line =~ /\A([a-z]{1,16}) (0|[1-9][0-9]{0,5})\n\z/;
  my ($word, $long) = ($1, $2);
  gone_away() if $long > $PIECE;
  more() while length($buffer) < $long;
  return ($word, substr($buffer, 0, $long, ''));
}

# ── a path that they say ──

# Its names, one by one; nothing where one of them is no name: an empty one, '.', '..', or one that holds what no name can.
# So a path has one spelling, and no spelling of it leads up or begins elsewhere.
sub names {
  my ($path) = @_;
  return [] if $path eq '';
  my @n = split m{/}, $path, -1;
  return undef if @n > $DEEP;
  for (@n) { return undef if $_ eq '' || $_ eq '.' || $_ eq '..' || length($_) > 1000 || /\0/; }
  return \@n;
}

# Goes to a folder, name by name from one that is held open, and never through a link: each is opened as the folder that it
# is, and gone into by what was opened, and not by its name again. Whoever changes the stick meanwhile leads nowhere else.
sub go {
  my ($from, @names) = @_;
  chdir($from) or return 0;
  for my $n (@names) {
    sysopen(my $d, $n, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_NONBLOCK) or return 0;
    chdir($d) or return 0;
  }
  return 1;
}

sub here {  # the folder in which this is, held open
  sysopen(my $d, '.', O_RDONLY | O_DIRECTORY) or return undef;
  return $d;
}

# Whether what is in the disk is what was in it when the loan began. Asked right before anything is written, and before anything is said
# to be on it: a hand can have exchanged the card, and the file system here would go on with the other one as if it were the first.
sub same {
  return 1 if $seq eq '-';
  local $!;
  my @is;
  for my $n ('diskseq', 'size') {
    open(my $f, '<', "$card/$n") or return 0;
    push @is, scalar(<$f>) // '';
  }
  chomp(@is);
  return $is[0] eq $seq && $is[1] =~ /\A[1-9][0-9]*\z/;
}

# Why something did not work, as a word of the protocol. What the system says of it is not passed on.
sub why {
  return 'gone' unless same();
  return 'full' if $!{ENOSPC} || $!{EDQUOT};
  return 'large' if $!{EFBIG};
  return 'name' if $!{EINVAL} || $!{ENAMETOOLONG} || $!{EILSEQ};
  return 'missing' if $!{ENOENT} || $!{ENOTDIR} || $!{ELOOP};
  return 'there' if $!{EEXIST};
  return 'closed' if $!{EACCES} || $!{EPERM};
  return 'gone' if $!{EIO} || $!{ENODEV} || $!{ENXIO} || $!{EROFS} || $!{ESHUTDOWN} || $!{ESTALE} || $!{ENOMEDIUM};
  return 'failed';
}

# ── what is on it ──

sub look {
  my ($held, $path) = @_;
  my $n = names($path) or return refuse('name');
  go($held, @$n) or return refuse(why());
  opendir(my $d, '.') or return refuse(why());
  while (1) {
    $! = 0;
    my $name = readdir($d);
    if (!defined $name) { return refuse(why()) if $!; last; }  # the end of it, or that it cannot be read on
    next if $name eq '.' || $name eq '..';
    my @s = lstat($name);
    if (!@s) { next if $!{ENOENT}; return refuse(why()); }
    return refuse('gone') unless same();
    my $word = -d _ ? 'folder' : -f _ ? 'file' : 'other';  # a link is not followed, and so it is neither
    say_it($word, ($word eq 'file' ? $s[7] : 0) . ' ' . int($s[9]) . ' ' . $name);
  }
  say_it('end');
}

# ── a file of it ──

sub get {
  my ($held, $path) = @_;
  my $n = names($path) or return refuse('name');
  my $last = pop @$n // return refuse('kind');
  go($held, @$n) or return refuse(why());
  my @s = lstat($last) or return refuse(why());
  return refuse('kind') unless -f _;
  sysopen(my $f, $last, O_RDONLY | O_NOFOLLOW | O_NONBLOCK) or return refuse(why());
  @s = stat($f) or return refuse(why());
  return refuse('kind') unless -f _;
  say_it('file', "$s[7] " . int($s[9]));
  my $sent = 0;
  while (1) {
    my $some = '';
    my $r = sysread($f, $some, $PIECE);
    if (!defined $r) { next if $!{EINTR} && !$ended; return refuse(why()); }
    return refuse('gone') unless same();
    last if !$r;
    $sent += $r;
    say_it('data', $some);
  }
  return refuse('changed') if $sent != $s[7];  # it became another while it was read: this is not the whole of either
  say_it('end');
}

# ── a copy to it ──

# All that was written is on the stick, and not only on its way there.
sub synced { return same() && system($sync, '-f', '.') == 0 && same() }

sub free {  # how many bytes are free where this is; nothing where that cannot be told
  open(my $f, '-|', '/usr/bin/df', '-Pk', '.') or return undef;
  my @l = <$f>;
  close($f) or return undef;
  return @l >= 2 && $l[-1] =~ /\s(\d+)\s+\d+%\s/ ? $1 * 1024 : undef;
}

# What a copy that did not come to its end left on the stick: its own part, and nothing else. It is in the folder that is
# held since it began, under a name that this made. Whoever borrowed it goes first, and a moment later the system tells this to
# end: that does not stop the sweeping in the middle, but is done when it is over. Only then is the part forgotten. Where another card is
# in the disk by then, nothing is deleted: it would be written to.
sub sweep {
  my $p = $part or return;
  $sweeping = 1;
  swept($p->{called}, 0) if chdir($p->{at});
  undef $part;
  $sweeping = 0;
  exit 0 if $ended;
}
sub told_to_end { $ended = 1; return if $sweeping; kill('TERM', $child) if $child; sweep(); exit 0 }

sub uptime { local $!; open(my $f, '<', '/proc/uptime') or return 0; my $l = <$f> // '0'; return (split ' ', $l)[0] }  # in hundredths of a second, by no clock that is set

sub flushed {  # one file, as far as it is written, or without one all of the stick, is on it; and how much is written before the next time
  my ($f) = @_;
  my $began = uptime();
  my $well = $f ? IO::Handle::sync($f) : synced();
  my $took = uptime() - $began;
  $sums /= 2 if $took > 1 && $sums > $LEAST;
  $sums *= 2 if $took < 0.2 && $sums < $MOST;
  return $well;
}

sub swept {
  my ($name, $deep) = @_;
  return if $deep > $DEEP + 2 || !same();
  my @s = lstat($name) or return;
  if (!-d _) { unlink $name; return; }
  my $back = here() or return;
  go($back, $name) or return;
  if (opendir(my $d, '.')) {
    my @all = grep { $_ ne '.' && $_ ne '..' } readdir($d);
    closedir($d);
    swept($_, $deep + 1) for @all;
  }
  chdir($back) or return;
  rmdir $name;
}

# Nothing that is there is ever written over: where something has that name, nothing is copied. Until all of it has come it
# has another name, that says that it is a part; and it has its own only once all of it is on the stick.
sub put {
  my ($held, $path, $system) = @_;
  my $n = names($path) or return refuse('name');
  my $last = pop @$n // return refuse('there');
  go($held, @$n) or return refuse(why());
  return refuse('there') if lstat($last);
  return refuse(why()) unless $!{ENOENT};
  my $at = here() or return refuse(why());
  open(my $r, '<', '/dev/urandom') or return refuse('failed');
  sysread($r, my $some, 8) == 8 or return refuse('failed');
  $part = { at => $at, called => '.hermod-' . unpack('H*', $some) . '.part' };
  say_it('ok');
  my $folders = 0;       # what they take on the stick, by a guess: each has a piece of it that is written full of nothing
  my ($whole, $inside);  # whether it is one file, and that has come; and of a folder, the folder itself, held open
  while (1) {
    my ($word, $body) = hear();
    return broken('gone') unless same();
    if ($word eq 'folder') {
      my $rest = names($body) or return broken('name');
      return broken('order') if $whole || !$inside != !@$rest;
      if (!@$rest) {
        chdir($at) && mkdir($part->{called}, 0755) && go($at, $part->{called}) or return broken(why());
        $inside = here() or return broken(why());
      } else {
        my $new = pop @$rest;
        go($inside, @$rest) && mkdir($new, 0755) or return broken(why());
        # Many thousand empty folders would else be in memory until the end, and a loan that ends meanwhile wait for all of them.
        if (($folders += 32768) >= $sums) { flushed() or return broken('gone'); $folders = 0; }
      }
      say_it('ok');
    } elsif ($word eq 'file') {
      $body =~ /\A(\d{1,15}) (-?\d{1,12}) ?(.*)\z/s or return broken('order');
      my ($size, $when, $rest) = ($1, $2, names($3));
      return broken('name') unless $rest;
      return broken('order') if $whole || !$inside != !@$rest;
      my $new = @$rest ? pop @$rest : $part->{called};
      go($inside // $at, @$rest) or return broken(why());
      return broken('large') if $system eq 'vfat' && $size > 4294967295;  # no file of that file system can be larger
      if ($size > 1000000) { my $room = free(); return broken('full') if defined $room && $size > $room; }
      sysopen(my $f, $new, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0644) or return broken(why());
      say_it('go');
      took($f, $size, $when, $new) or return;
      $whole = 1 unless $inside;
      say_it('ok');
    } elsif ($word eq 'done') {
      return broken('order') unless $whole || $inside;
      chdir($at) && synced() or return broken('gone');
      return broken('there') if lstat($last);
      return broken(why()) unless $!{ENOENT};
      return broken('gone') unless same();
      rename($part->{called}, $last) or return broken(why());
      undef $part;
      synced() or return refuse('gone');
      return say_it('ok');
    } else {
      return broken('order');
    }
  }
}

sub broken {  # why the copy goes no further, and what was written of it goes
  my ($why) = @_;
  sweep();
  return refuse($why);
}

# One file as it comes. What cannot be written is said at once, and what is still on its way is then let in and thrown
# away: whoever sends may hear why only once they have sent some of it.
sub took {
  my ($f, $size, $when, $name) = @_;
  my ($have, $since) = (0, 0);
  while (1) {
    my ($word, $some) = hear();
    if ($word eq 'end') { last; }
    if ($word ne 'data' || $have + length($some) > $size) { broken('order'); return drained($word); }
    my $at = 0;
    if (!same()) { broken('gone'); return drained($word); }
    while ($at < length $some) {
      my $n = syswrite($f, $some, length($some) - $at, $at);
      if (!defined $n) { next if $!{EINTR} && !$ended; broken(why()); return drained($word); }
      $at += $n;
    }
    $have += $at;
    $since += $at;
    # Bounded, so that a loan that ends does not wait for minutes until a slow stick has taken what is still in memory.
    if ($since >= $sums) { flushed($f) or do { broken(why()); return drained($word) }; $since = 0; }
  }
  if ($have != $size) { broken('short'); return 0; }
  utime($when, $when, $f);  # a stick may not keep it, and that is no fault
  unless (IO::Handle::sync($f) && close($f) && same()) { broken(why()); return 0; }
  return 1;
}

sub drained {
  my ($word) = @_;
  ($word) = hear() while $word ne 'end';
  return 0;
}

# ── a page ──

sub scanner {  # the one that is there, as SANE names it: every other device of the machine is out of reach here
  open(my $f, '-|', $scanimage, '-f', '%d%n') or return undef;
  my @all = <$f>;
  close($f);
  for (@all) { chomp; return $_ if /\A[A-Za-z0-9][\x21-\x7e]{0,200}\z/; }
  return undef;
}

sub scan {
  my ($asked) = @_;
  $asked =~ /\A(colour|grey) ([1-9][0-9]{1,3}) ([1-9][0-9]{1,3}) ([1-9][0-9]{1,3})\z/ or return refuse('order');
  my ($how, $dpi, @page) = ($1, $2, $3, $4);  # the page in tenths of a millimetre
  my $name;
  waited(sub { print scanner() // ''; 1 }, sub { $name .= $_[0] }) or return refuse('failed');
  return refuse('missing') unless length($name // '');
  my $can = '';
  waited(sub { exec($scanimage, '-d', $name, '-A') }, sub { $can .= $_[0] if length($can) < 200000 }) or return refuse('busy');
  # How this one calls the two ways, which resolutions it has, and how large a page it takes: each says it in its own words.
  my @words = ('-d', $name, '--format=png');
  if ($can =~ /^\s+--mode (\S.*?)(?: \[[^\]]*\])?\s*$/m) {
    my @modes = split /\|/, $1;
    my ($mode) = $how eq 'colour' ? grep(/colou?r/i, @modes) : grep(/gr[ae]y/i, @modes);
    return refuse('mode') unless defined $mode;
    push @words, '--mode', $mode;
  }
  if ($can =~ /^\s+--resolution (\S+?)dpi\b/m) {
    my $has = $1;
    if ($has =~ /\A\d+(?:\.\d+)?(?:\|\d+(?:\.\d+)?)*\z/) {
      my @has = map { int } split /\|/, $has;
      return refuse('resolution ' . join(' ', @has[0 .. ($#has < 20 ? $#has : 20)])) unless grep { $_ == $dpi } @has;
    } elsif ($has =~ /\A(\d+(?:\.\d+)?)\.\.(\d+(?:\.\d+)?)\z/) {
      return refuse('resolution ' . int($1) . ' to ' . int($2)) if $dpi < $1 || $dpi > $2;
    }
    push @words, '--resolution', $dpi;
  }
  my $i = 0;
  for my $side ('x', 'y') {
    if ($can =~ /^\s+-$side (\d+(?:\.\d+)?)\.\.(\d+(?:\.\d+)?)mm/m) {
      my $most = int($2 * 10);
      $page[$i] = $most if $page[$i] > $most;  # what lies beyond the glass cannot be scanned; how much it is, is said
      push @words, "-$side", $page[$i] / 10;
    }
    $i++;
  }
  say_it('picture', "png $page[0] $page[1]");
  my $any = 0;
  my $well = waited(sub { exec($scanimage, @words) }, sub { $any = 1; say_it('data', $_[0]) });
  return refuse('failed') unless $well && $any;  # what came of it until then is not a whole picture, and is not said to be one
  say_it('end');
}

# Runs one thing, hands on what it says as it comes, and says meanwhile that it is still at work. Whether it ended well.
sub waited {
  my ($does, $takes) = @_;
  $child = open(my $from, '-|');
  return 0 unless defined $child;
  if (!$child) { $SIG{TERM} = 'DEFAULT'; my $ok = $does->(); exit($ok ? 0 : 1); }
  while (1) {
    my $r = '';
    vec($r, fileno($from), 1) = 1;
    vec($r, fileno($in), 1) = 1 unless length $buffer;  # who scans says nothing meanwhile: what comes then is that they have gone
    my $n = select($r, undef, undef, $still);
    gone_away() if $ended;
    if ($n == 0) { say_it('wait'); next; }
    next if $n < 0;
    if (!vec($r, fileno($from), 1)) { my $m = sysread($in, $buffer, $PIECE, length $buffer); gone_away() unless $m; next; }
    my $m = sysread($from, my $some, $PIECE);
    next if !defined $m && $!{EINTR};
    last unless $m;
    $takes->($some);
  }
  my $well = close($from);
  undef $child;
  return $well;
}

# ── whoever connects ──

sub attend {
  my ($held, $kind, $writes, $system) = @_;
  while (1) {
    my ($word, $body) = hear();
    if ($kind eq 'files' && !same()) { refuse('gone'); next; }
    if ($kind eq 'files' && $word eq 'look') { look($held, $body); }
    elsif ($kind eq 'files' && $word eq 'get') { get($held, $body); }
    elsif ($kind eq 'files' && $word eq 'put') { if ($writes) { put($held, $body, $system); } else { refuse('reading'); } }
    elsif ($kind eq 'scan' && $word eq 'scan') { scan($body); }
    else { refuse('unknown'); }
  }
}

# The system made the socket and holds it: root and the service reach it, and nobody else. One process for each connection.
sub listens {
  my ($kind, $writes, $system) = @_;
  my $held;
  if ($kind eq 'files') { sysopen($held, $root, O_RDONLY | O_DIRECTORY) or exit 1; }
  open(my $socket, '+<&=', 3) or exit 1;
  my $most = $writes || $kind eq 'scan' ? 1 : $AT_ONCE;  # who writes, or scans, does one thing at a time
  my %there;
  # The system tells each process of the unit by itself, and the unit is over when this one is: so it waits for the others.
  $SIG{TERM} = sub { $SIG{TERM} = 'IGNORE'; 1 while wait() > 0; exit 0 };
  while (1) {
    if (keys %there >= $most) { my $p = wait(); delete $there{$p}; next; }
    while ((my $p = waitpid(-1, 1)) > 0) { delete $there{$p}; }
    accept(my $c, $socket) or next;
    my $p = fork();
    if (!defined $p) { close($c); sleep 1; next; }
    if ($p) { $there{$p} = 1; close($c); next; }
    close($socket);
    ($in, $out) = ($c, $c);
    $SIG{PIPE} = 'IGNORE';
    $SIG{TERM} = $SIG{HUP} = $SIG{INT} = \&told_to_end;  # the loan ended: what was being copied is not left behind as a part
    attend($held, $kind, $writes, $system);
    exit 0;
  }
}

# ── what this unit can do that it must not ──

sub tried {
  my ($other, $network, $theirs) = @_;
  open(my $own, '>', '/tmp/x') or exit 1;  # where it cannot write into its own, that it cannot elsewhere says nothing
  close($own);
  my $could = 40;
  $could += 1 if grep { sysopen(my $d, $other, $_ | O_NONBLOCK) } O_RDWR, O_RDONLY;
  my $net = readlink('/proc/self/ns/net');
  $could += 2 if !defined $net || $net eq $network;
  my $writes = 0;
  for my $d ('/', '/usr', '/usr/bin', '/bin', '/lib', '/etc', '/var', '/run', '/files', '/sys', '/dev/shm', '/run/lock', '/root', '/home') {
    if (open(my $f, '>', "$d/hermod-try-$$")) { $writes = 1; close($f); unlink("$d/hermod-try-$$"); }
  }
  for (split /,/, $theirs) {  # /tmp and the like can be written, and are its own: not those that everybody else has
    my ($d, $is) = split /=/, $_, 2;
    my @s = stat($d) or next;
    $writes = 1 if "$s[0]:$s[1]" eq $is;
  }
  $could += 4 if $writes;
  my $sees = 0;
  my %may = map { $_ => 1 } qw(bin dev etc files home lent.pl lib lib64 proc root run sys tmp usr var);
  for ([ '/', \%may ], [ '/etc', { 'sane.d' => 1, hp => 1 } ], [ '/home', {} ], [ '/root', {} ], [ '/var', { tmp => 1 } ], [ '/run', { host => 1, systemd => 1 } ], [ '/run/systemd', { incoming => 1, journal => 1 } ], [ '/run/systemd/journal', {} ], [ '/run/host', { incoming => 1, 'os-release' => 1, '.os-release-stage' => 1 } ], [ '/files', {} ]) {
    my ($d, $may) = @$_;
    opendir(my $f, $d) or next;  # what is not there, or cannot be looked into, shows nothing
    $sees = 1 if grep { $_ ne '.' && $_ ne '..' && !$may->{$_} } readdir($f);
  }
  # Nor any program of another account.
  if (opendir(my $f, '/proc')) {
    for (grep { /\A[0-9]+\z/ } readdir($f)) { my @s = stat("/proc/$_"); $sees = 1 if @s && $s[4] != $>; }
  } else { exit 1; }
  $could += 8 if $sees;
  exit $could;
}

my $what = shift @ARGV // '';
if ($what eq 'files' && @ARGV == 3 && $ARGV[2] =~ /\A(?:-|[0-9]{1,20})\z/ && $ARGV[0] =~ /\Ar[ow]\z/ && $ARGV[1] =~ /\A[a-z0-9_]{2,16}\z/) { $seq = $ARGV[2]; listens('files', $ARGV[0] eq 'rw', $ARGV[1]); }
elsif ($what eq 'scan' && !@ARGV) { listens('scan', 0, ''); }
elsif ($what eq 'knows' && @ARGV <= 1) {
  if (@ARGV) { sysopen(my $d, $ARGV[0], O_RDWR) or exit 42; }
  exit(defined scanner() ? 40 : 41);
}
elsif ($what eq 'tried' && @ARGV == 3) { tried(@ARGV); }
exit 2;
