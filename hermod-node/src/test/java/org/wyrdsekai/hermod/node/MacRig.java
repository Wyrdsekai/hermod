package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The real {@code devices-mac.pl} on a made-up Mac: a tree of files that stands for its {@code /}, and stand-ins for launchd,
 * Homebrew, sudo and the firewall that write down what they were called with. It runs as whoever runs the test and needs no
 * right that they do not have, so it runs on Linux and on a Mac alike. Whoever runs the test plays all three: root,
 * the person at the screen, and the owner of Homebrew. What launchd is told to start is really started: a stand-in for socat
 * that listens as it was told to.
 *
 * <p>Because one account plays root and the person, the rights of files do not tell the two apart here. What does is the order: from
 * the moment that a place is given away it counts as the person's, for good, and {@code Led.pm} sees every file that root's part
 * opens to write, renames, or changes the rights or the owner of. One that lies inside such a place could be a link to anything by
 * then, so it is written down, and whatever test is running fails.</p>
 */
final class MacRig implements AutoCloseable {

    static final Path SCRIPT = Path.of("src/main/dist/devices-mac.pl").toAbsolutePath();

    final Path dir, tree, bin, ran, brew, seats, list;
    final String uid, gid, account;
    final Map<String, String> env = new TreeMap<>();

    static void assumeItCanRun() {
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/perl")), "perl");
        assumeTrue(!System.getProperty("user.name").equals("root"), "nobody's root");
    }

    MacRig() throws Exception {
        // A short place: the path of a socket has a hundred letters at most.
        dir = Files.createTempDirectory(Path.of(System.getenv().getOrDefault("HERMOD_TEST_PLACE", "/tmp")).toRealPath(), "hm");
        ofItsOwnGroup(dir);
        tree = folder(dir.resolve("m"));
        bin = folder(dir.resolve("bin"));
        ran = dir.resolve("ran");
        brew = tree.resolve("opt/homebrew");
        seats = tree.resolve("var/lib/hermod-seats");
        list = tree.resolve("etc/hermod-devices");
        for (var d : List.of("etc", "var/lib", "var/run", "Library/LaunchDaemons", "opt/homebrew/bin", "opt/homebrew/Cellar", "opt/homebrew/lib", "opt/homebrew/opt/openssl@4/bin")) folder(tree.resolve(d));
        uid = Files.getAttribute(tree, "unix:uid").toString();
        gid = Files.getAttribute(tree, "unix:gid").toString();
        account = Files.getOwner(tree).getName();
        Files.writeString(dir.resolve("formulae"), "node 25.6.1\nxz 5.8.1 5.8.2\n");
        Files.writeString(dir.resolve("groups"), account + " admin staff\n");
        Files.writeString(dir.resolve("firewall"), "0\n");
        stand("id", "cat \"$DIR/groups\"\n");
        // With 'swaps', whoever is at the screen puts a link in the place of their socket at the last moment before root closes the folder.
        Files.writeString(dir.resolve("Led.pm"), """
            package Led; use strict; use Fcntl ();
            my ($seats, $dir) = ("$ENV{HERMOD_TREE}/var/lib/hermod-seats", $ENV{DIR});
            sub looks { my $how = shift; for my $f (@_) { next unless defined $f && $f =~ m{\\A\\Q$seats\\E/([^/]+)/.}; next unless -e "$dir/given-$1"; CORE::open(my $o, ">>", "$dir/led"); print $o "$how $f\\n"; CORE::close($o) } }
            BEGIN {
              no strict "refs";
              *CORE::GLOBAL::open = sub (*;$@) {
                looks("open", $_[2]) if @_ > 2 && $_[1] =~ /[>+]/ && $_[1] !~ /&/;
                return CORE::open($_[0], $_[1], $_[2]) if !defined $_[0] || ref $_[0];
                return CORE::open(*{"main::$_[0]"}, $_[1], $_[2]) };
              *CORE::GLOBAL::sysopen = sub (*$$;$) { looks("sysopen", $_[1]) if $_[2] & (Fcntl::O_WRONLY() | Fcntl::O_RDWR() | Fcntl::O_CREAT() | Fcntl::O_TRUNC()); return CORE::sysopen($_[0], $_[1], $_[2], $_[3] // 0666) };
              *CORE::GLOBAL::rename = sub ($$) { looks("rename", @_); return CORE::rename($_[0], $_[1]) };
              *CORE::GLOBAL::link = sub ($$) { looks("link", @_); return CORE::link($_[0], $_[1]) };
              *CORE::GLOBAL::chmod = sub (@) { my ($m, @f) = @_; looks("chmod", @f); return CORE::chmod($m, @f) };
              *CORE::GLOBAL::chown = sub (@) { my ($u, $g, @f) = @_; looks("chown", @f); return CORE::chown($u, $g, @f) };
              *CORE::GLOBAL::mkdir = sub (_;$) { looks("mkdir", $_[0]); return CORE::mkdir($_[0], $_[1] // 0777) };
            }
            1;
            """.replace("\\\\", "\\"));
        // The same for what is started to change an owner or rights: a place that is given away, and then each of the other words.
        var led = "at='" + seats + "'\nfor f; do case \"$f\" in \"$at\"/*/*) [ ! -e \"$DIR/given-$(basename \"$(dirname \"$f\")\")\" ] || echo \"${0##*/} $f\" >> \"$DIR/led\" ;; \"$at\"/*) [ \"${0##*/}\" != chown ] || : > \"$DIR/given-${f##*/}\" ;; esac; done\n";
        stand("chown", "echo \"chown $*\" >> \"$RAN\"\n" + led + "if [ -e \"$DIR/swaps\" ] && [ -S \"$2/in\" ]; then rm -f \"$2/in\"; ln -s /etc/passwd \"$2/in\"; fi\n[ ! -e \"$DIR/chown-fails\" ]\n");
        stand("sudo", "echo \"sudo $*\" >> \"$RAN\"\nwhile [ \"$1\" != /usr/bin/env ]; do shift; done\nexec \"$@\"\n");
        stand("launchctl", """
            echo "launchctl $*" >> "$RAN"
            j="$DIR/job-$(echo "${2:-}" | tr / _)"
            case "$1" in
              print) case "$2" in
                  gui/*/*|system/*) [ ! -e "$DIR/says-$(cat "$DIR/strange" 2>/dev/null)" ] || exit "$(cat "$DIR/strange")"
                    [ ! -e "$DIR/no-session" ] || exit 112
                    [ -e "$j" ] || exit 113
                    echo "        pid = $(cat "$j")" ;;
                  *) [ ! -e "$DIR/no-session" ] || exit 112; [ ! -e "$DIR/unclear" ] || exit 5 ;;
                esac ;;
              bootstrap)
                [ ! -e "$DIR/starts-nothing" ] || exit 5
                exec /usr/bin/perl -e '
                  my ($dir, $domain, $plist) = @ARGV;
                  open my $f, "<", $plist or exit 3; local $/; my $t = <$f>;
                  my ($label) = $t =~ m{<key>Label</key><string>([^<]*)</string>} or exit 4;
                  my ($words) = $t =~ m{<key>ProgramArguments</key><array>(.*?)</array>}s or exit 4;
                  my @w = map { s/&lt;/</gr =~ s/&amp;/&/gr } $words =~ m{<string>([^<]*)</string>}g;
                  system "cp", $plist, "$dir/plist-$label";
                  my $pid = 0;
                  if ($domain =~ /^gui/) { $pid = fork; if (!$pid) { setpgrp; open STDIN, "<", "/dev/null"; open STDOUT, ">", "/dev/null"; open STDERR, ">", "/dev/null"; exec @w; exit 9 } }
                  my $j = "$domain/$label" =~ tr{/}{_}r;
                  open my $o, ">", "$dir/job-$j"; print $o $pid;
                ' "$DIR" "$2" "$3" ;;
              bootout)
                [ ! -e "$DIR/does-not-end" ] || exit 36
                # As the real one: it ends what it started itself, and knows the job no more. What that had started is left for some seconds.
                p=$(cat "$j" 2>/dev/null); [ "${p:-0}" = 0 ] || kill "$p"
                rm -f "$j" ;;
            esac
            """);
        // The person's own rule on a folder is a Mac's alone; there it is the real chmod.
        stand("chmod", "echo \"chmod $*\" >> \"$RAN\"\n" + led + "[ ! -e \"$DIR/chmod-fails\" ] || exit 1\n[ \"$(uname -s)\" = Darwin ] || [ \"$1\" != -N ] || exit 0\n"
            // With 'swaps-late' they put the link there in the last moment in which their rights still let them; and what the rights are when the service is let in is written down.
            + "if [ -e \"$DIR/swaps-late\" ] && [ \"$1\" = 0700 ]; then rm -f \"$2/in\"; ln -s /etc/passwd \"$2/in\"; fi\n[ \"$1\" != 0750 ] || perl -e 'printf \"%o\\n\", (stat shift)[2] & 0777' \"$2\" > \"$DIR/before-it-opens\"\nexec /bin/chmod \"$@\"\n");
        stand("ps", "/bin/ps \"$@\"\ncat \"$DIR/ps-more\" 2>/dev/null || true\n");
        stand("firewall", """
            echo "firewall $*" >> "$RAN"
            [ ! -e "$DIR/says-nothing-of-$1" ] || exit 1
            case "$1" in
              --getglobalstate) s=$(cat "$DIR/firewall"); [ "$s" = 0 ] && echo "Firewall is disabled. (State = 0)" || echo "Firewall is enabled. (State = $s)" ;;
              --getblockall) echo "Firewall has block all state set to disabled." ;;
              --listapps) echo "Total number of apps = $((1 + $(grep -c "^2 :" "$DIR/let-in" 2>/dev/null || true) + 0)) "; echo "1 : /usr/libexec/remoted "; echo "             (Allow incoming connections)"; cat "$DIR/let-in" 2>/dev/null || true ;;
              --add) [ -e "$DIR/keeps-out" ] || printf '2 : %s \\n             (Allow incoming connections)\\n' "$2" > "$DIR/let-in" ;;
              --remove) rm -f "$DIR/let-in" ;;
            esac
            """);
        // Homebrew: what it has, and what it brings: a program for each thing that it installs, and one thing more that this needs.
        stand(brew.resolve("bin/brew"), """
            echo "brew $*" >> "$RAN"
            [ "$HOMEBREW_NO_INSTALL_CLEANUP$HOMEBREW_NO_INSTALLED_DEPENDENTS_CHECK$HOMEBREW_NO_AUTOREMOVE$HOMEBREW_NO_ASK$HOMEBREW_NO_AUTO_UPDATE" = 11111 ] || { echo "Error: it was not told to leave the rest alone"; exit 1; }
            w=$1; shift; shift
            case "$w" in
              list) [ ! -e "$DIR/silent-after" ] || [ ! -e "@BREW@/bin/socat" ] || exit 1
                echo "==> Downloading something"; cat "$DIR/formulae" ;;
              deps) echo "Warning: these are not all"; echo xz; echo libsocat ;;
              install)
                [ ! -e "$DIR/brews-nothing" ] || { echo "==> Fetching"; echo "Error: no bottle for $1"; exit 1; }
                [ ! -e "$DIR/cut-off" ] || { kill -9 $PPID; exit 1; }
                for f in "$@"; do echo "$f 1.0" >> "$DIR/formulae"; cp "$DIR/program" "@BREW@/bin/$f"; chmod 755 "@BREW@/bin/$f"; done
                echo "lib$1 2.0" >> "$DIR/formulae"
                [ ! -e "$DIR/beside" ] || echo "git 2.60" >> "$DIR/formulae" # somebody installs something else meanwhile
                if [ -L "@BREW@/bin/python3" ]; then ln -sfn ../Cellar/python@3.15/3.15.3/bin/python3 "@BREW@/bin/python3"; fi
                sed 's/^xz .*/xz 5.8.5/' "$DIR/formulae" > "$DIR/f2" && mv "$DIR/f2" "$DIR/formulae" ;;
              uninstall)
                if [ -e "$DIR/needed" ]; then for f in "$@"; do [ "$f" != libsocat ] || { echo "Error: Refusing to uninstall @BREW@/Cellar/libsocat/2.0"; echo "because it is required by git, which is currently installed."; exit 1; }; done; fi
                for f in "$@"; do grep -v "^$f " "$DIR/formulae" > "$DIR/f2"; mv "$DIR/f2" "$DIR/formulae"; rm -f "@BREW@/bin/$f"; done ;;
            esac
            """.replace("@BREW@", brew.toString()));
        // What stands for socat listens where it was told to, and sets the rights as the last thing that it does.
        stand(dir.resolve("program"), """
            [ "${1:-}" = -t ] || exit 0
            exec /usr/bin/perl -MSocket -e '
              my ($at, $dir) = @ARGV; $at =~ s/^UNIX-LISTEN:([^,]*),.*/$1/;
              exit 1 if -e "$dir/socat-fails";
              if (-e "$dir/socat-links") { symlink "/etc/passwd", $at; sleep 60; exit }
              open my $o, ">>", "$dir/seen"; printf $o "%o\\n", (stat($at =~ s{/in$}{}r))[2] & 0777; close $o;
              if (-e "$dir/opens") { chmod 0777, $at =~ s{/in$}{}r }
              if (-e "$dir/rules") { system "/bin/chmod", "+a", getpwuid($<) . " allow search,add_file,delete_child", $at =~ s{/in$}{}r }
              if (-e "$dir/plays" || -e "$dir/hangs") {
                if (!fork) { exec "/usr/bin/perl", "-e", (-e "$dir/hangs" ? q{$SIG{TERM} = "IGNORE"; } : "") . q{open my $o, ">", shift; print $o $$; close $o; sleep 60}, "$dir/player", "--input-conf=/opt/hermod/show-keys.conf" }
                select undef, undef, undef, 0.05 until -s "$dir/player";
              }
              socket(my $s, PF_UNIX, SOCK_STREAM, 0); bind($s, sockaddr_un($at)) or exit 2; listen $s, 5; chmod 0660, $at;
              sleep 60' "$3" "$DIR"
            """);
        stand(brew.resolve("opt/openssl@4/bin/openssl"), "true\n");
        env.put("PATH", "/usr/bin:/bin");
        env.put("HERMOD_ADMINS", gid);
        env.put("HERMOD_CHMOD", bin.resolve("chmod").toString());
        env.put("HERMOD_PS", bin.resolve("ps").toString());
        env.put("HERMOD_TREE", tree.toString());
        env.put("HERMOD_ACCOUNT", Files.readAttributes(tree, java.nio.file.attribute.PosixFileAttributes.class).group().getName());
        env.put("HERMOD_CONSOLE", Files.writeString(dir.resolve("console"), "").toString());
        env.put("HERMOD_LAUNCHCTL", bin.resolve("launchctl").toString());
        env.put("HERMOD_CHOWN", bin.resolve("chown").toString());
        env.put("HERMOD_SUDO", bin.resolve("sudo").toString());
        env.put("HERMOD_FIREWALL", bin.resolve("firewall").toString());
        env.put("HERMOD_ID", bin.resolve("id").toString());
        env.put("RAN", ran.toString());
        env.put("DIR", dir.toString());
    }

    /** What is made in a temporary folder of a Mac is of the group wheel, which is root's: of the account's own instead, as everywhere else. */
    static void ofItsOwnGroup(Path at) throws Exception { if (OnAMac.here()) assertThat(new ProcessBuilder("/bin/sh", "-c", "chgrp \"$(id -g)\" \"$0\"", at.toString()).start().waitFor()).isZero(); }

    static Path folder(Path p) throws IOException { // and those above it that had to be made, whatever the umask here says
        if (!Files.exists(p)) { folder(p.getParent()); Files.createDirectory(p); }
        else if (!Files.getOwner(p).getName().equals(System.getProperty("user.name"))) return p;
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
        return p;
    }

    private void stand(String name, String body) throws IOException { stand(bin.resolve(name), body); }

    static void stand(Path at, String body) throws IOException {
        Files.writeString(at, "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(at, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /** A word to the stand-ins, which they look for as a file. */
    void says(String what) throws IOException { Files.writeString(dir.resolve(what), ""); }

    void saysNoMore(String what) throws IOException { Files.delete(dir.resolve(what)); }

    record Said(String out, int code) {
        String last() { return out.strip().lines().reduce((a, b) -> b).orElse(""); }
    }

    private Said run(byte[] typed, List<String> words) throws Exception {
        var all = new ArrayList<>(List.of("/usr/bin/perl", "-I" + dir, "-MLed", script.toString()));
        all.addAll(words);
        var b = new ProcessBuilder(all).redirectErrorStream(true);
        b.environment().clear();
        b.environment().putAll(env);
        var p = b.start();
        try (var in = p.getOutputStream()) { in.write(typed); } catch (IOException ended) { /* it did not want it */ }
        var out = Ends.said(p, 45);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("it ends").isTrue();
        assertThat(led()).as("root changes nothing by a name inside a place that is the person's, or was").isEmpty();
        return new Said(out, p.exitValue());
    }

    /** What root's part changed by a name that the person could have led elsewhere. */
    List<String> led() throws IOException { return Files.exists(dir.resolve("led")) ? Files.readAllLines(dir.resolve("led")) : List.of(); }

    /** Another script than the one that is there: to see that what this looks at is seen. */
    Path script = SCRIPT;

    /** What whoever runs the Mac says, as root. */
    Said root(String... words) throws Exception { return run(new byte[0], List.of(words)); }

    /** What the service asks: one line, and one line back. */
    String asked(String line) throws Exception {
        var said = run((line + "\n").getBytes(StandardCharsets.UTF_8), List.of("serve"));
        if (Files.exists(seats.resolve(".root"))) for (var n : List.of("sound", "tv", "eye")) label(n);
        assertThat(said.out().lines().count()).as("one line: " + said.out()).isEqualTo(1);
        return said.out().strip();
    }

    /** What the stand-ins were called with since the last time this was asked. */
    List<String> ran() throws IOException {
        var all = Files.exists(ran) ? Files.readAllLines(ran) : List.<String>of();
        Files.deleteIfExists(ran);
        return all;
    }

    /** Set up to lend both, with nothing of that in what was run. */
    MacRig lends() throws Exception {
        assertThat(root("setup", "lend", "screen").last()).startsWith("ok");
        assertThat(root("add", "sound", "speakers").last()).isEqualTo("ok");
        assertThat(root("add", "tv", "screen").last()).isEqualTo("ok");
        ran();
        return this;
    }

    static final String EYE = "built-in/-/0123456789abcdef0123456789abcdef/0", WEBCAM = "usb/046d:0825/fedcba9876543210fedcba9876543210/0";

    /**
     * A stand-in for Hermod's helper where it is installed. It does what the real one does with its folder: it holds 'there' for as
     * long as it runs and then waits at 'in', or says why not ('helper-says'), or what was clicked ('click').
     */
    Path helper() throws Exception {
        var at = tree.resolve("opt/hermod/Hermod.app/Contents/MacOS/Hermod");
        folder(at.getParent());
        Files.writeString(at, """
            #!/usr/bin/perl
            use strict; use Socket; use Fcntl;
            my ($does, $place, @more) = @ARGV; my $dir = $ENV{DIR}; exit 9 if @more;
            open my $w, "<", "$place/what" or exit 8; my ($sort, $which, $until) = split " ", <$w>; close $w;
            sub says { open my $o, ">", "$place/said.new"; print $o "$_[0]\\n"; close $o; rename "$place/said.new", "$place/said" }
            open my $r, ">>", $ENV{RAN}; print $r "helper $does $sort " . ($which // "") . "\\n"; close $r;
            open my $u, ">", "$dir/until"; print $u $until // ""; close $u;
            if ($does eq "ask") { for (1 .. 300) { if (open my $c, "<", "$dir/click") { my $l = <$c>; chomp $l; says($l); exit } select undef, undef, undef, 0.1 } exit }
            if (open my $w, "<", "$dir/helper-says") { my $l = <$w>; chomp $l; says($l); exit 1 }
            if (-e "$dir/helper-links") { symlink "/etc/passwd", "$place/said"; sleep 60; exit }
            $SIG{TERM} = "IGNORE" if -e "$dir/helper-hangs";
            if (-e "$dir/there-pipe") { require POSIX; POSIX::mkfifo("$place/there", 0640); chmod 0640, "$place/there" }
            if (-e "$dir/there-link") { symlink "/etc/passwd", "$place/there" }
            if (-e "$dir/there-twice") { open my $o, ">", "$place/other"; close $o; chmod 0640, "$place/other"; link "$place/other", "$place/there" }
            if (glob "$dir/there-*") { socket my $s, PF_UNIX, SOCK_STREAM, 0; bind $s, sockaddr_un("$place/in"); listen $s, 1; chmod 0660, "$place/in"; sleep 60; exit }
            sysopen my $l, "$place/there", O_RDWR | O_CREAT | O_EXCL, 0640 or exit 3; chmod 0640, "$place/there";
            my $all = $^O eq "darwin" ? pack("q q i s s", 0, 0, 0, F_WRLCK, 0) : pack("s s x4 q q i x4", F_WRLCK, 0, 0, 0, 0); fcntl $l, F_SETLK, $all or exit 4;
            socket my $s, PF_UNIX, SOCK_STREAM, 0; bind $s, sockaddr_un("$place/in") or exit 2; listen $s, 1; chmod 0660, "$place/in";
            sleep 60;
            """);
        Files.setPosixFilePermissions(at, PosixFilePermissions.fromString("rwxr-xr-x"));
        return at;
    }

    /** Set up to lend a camera of whoever runs the test, who is at the screen too. */
    MacRig lendsACamera() throws Exception {
        helper();
        assertThat(root("setup", "lend", "camera").last()).startsWith("ok");
        assertThat(root("add", "eye", "camera", EYE, account).last()).isEqualTo("ok " + EYE);
        ran();
        return this;
    }

    /** What launchd calls the job of a loan, by the name that it is lent under: from what root keeps of it, the last time that it kept anything. */
    String label(String name) throws IOException {
        var kept = seats.resolve(".root").resolve(name);
        if (Files.exists(kept)) labels.put(name, "org.wyrdsekai.hermod.loan." + Path.of(Files.readString(kept).strip().split(" ")[2]).getFileName());
        return labels.getOrDefault(name, "none");
    }

    private final Map<String, String> labels = new TreeMap<>();

    Path job(String name) throws IOException { return dir.resolve("job-gui_" + uid + "_" + label(name)); }

    String plist(String name) throws IOException { return Files.readString(dir.resolve("plist-" + label(name))); }

    boolean runs(String name) throws IOException { return Files.exists(job(name)); }

    /** Whether launchd knows any job in the session of whoever is at the screen. */
    boolean anyRuns() throws IOException { try (var all = Files.list(dir)) { return all.anyMatch(p -> p.getFileName().toString().startsWith("job-gui")); } }

    /** What is left of loans. */
    List<String> places() throws IOException {
        if (!Files.exists(seats)) return List.of();
        try (var all = Files.walk(seats)) { return all.filter(p -> !p.equals(seats)).map(p -> seats.relativize(p).toString()).filter(p -> !p.equals(".root") && !p.equals(".root/.lock")).sorted().toList(); }
    }

    String mode(Path p) throws IOException { return PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS)); }

    @Override
    public void close() throws Exception {
        try (var all = Files.list(dir)) {
            for (var j : all.filter(p -> p.getFileName().toString().startsWith("job-gui")).toList()) {
                long pid = Long.parseLong(Files.readString(j).strip());
                if (pid > 0) ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
            }
        }
        if (Files.exists(dir.resolve("player"))) ProcessHandle.of(Long.parseLong(Files.readString(dir.resolve("player")).strip())).ifPresent(ProcessHandle::destroyForcibly);
        try (var all = Files.walk(dir)) { for (var p : all.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
    }
}
