#!/bin/sh
# Which Java root may run on a Mac where Hermod brought none of its own: says its folder, or why there is none.
#
# /usr/bin/java is Apple's, and hands over to a Java that is registered on the Mac. That can be a link into Homebrew's folder, or
# lie in somebody's home, where one person's account can exchange it. So it is followed to where it really lies, and it will do
# only if root alone can change it and every folder above it. Asked by the install, and by the command each time that root
# types it, because another one may have been registered since.
PATH=/usr/bin:/bin:/usr/sbin:/sbin
export PATH
set -eu
# For a test, as in uninstall-mac.sh.
{ read -r a b c < /proc/self/uid_map; } 2>/dev/null && [ "$a $b $c" != "0 0 4294967295" ] || unset HERMOD_TREE HERMOD_TOOLS
x=${HERMOD_TOOLS:-}
no() { echo "hermod: $*" >&2; exit 1; }
# With root's own home: in that of whoever typed sudo there can be a Java that is theirs. And whatever JAVA_HOME says is not asked.
unset JAVA_HOME
java=$(HOME=/var/root "$x"/usr/libexec/java_home -v 21+ 2>/dev/null) || no "it needs Java 21 or later"
# shellcheck disable=SC2016
"$x"/usr/bin/perl -MCwd=abs_path -e '
  my ($java, $top) = @ARGV;
  for my $f ("$java/bin/java", "$java/lib") {
    my $p = abs_path($f) // exit 1;
    while (1) {
      my @s = lstat $p or exit 1;
      exit 1 if $s[4] != 0 || $s[2] & 022;
      last if $p eq $top || $p eq "/";
      $p =~ s{/[^/]*\z}{}; $p = "/" if $p eq "";
    }
  }' "$java" "${HERMOD_TREE:-/}" || no "the Java of this Mac, in $java, or what that leads to, can be changed by somebody else than root, as Homebrew's can. Root would run it, so Hermod does not. Where you install from: ./scripts/fetch-java.sh $("$x"/usr/bin/uname -m | "$x"/usr/bin/sed 's/x86_64/darwin-amd64/; s/arm64/darwin-arm64/'), and install without --runtime none"
echo "$java"
