package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Homebrew's folder, and on an Intel Mac {@code /usr/local/bin} with it, belongs to one person's account; and sudo on a Mac
 * keeps the PATH of whoever typed it. So whatever runs there as root is started by its whole path in a folder that is root's:
 * a program that ran in that account could otherwise put its own in the place of a bare name, and have root run it.
 */
class WhatRunsAsRootOnAMacIsTheSystemsOwnTest {

    private static final Path DIST = Path.of("src/main/dist");
    private static final Pattern THE_SYSTEMS = Pattern.compile("/(?:usr/bin|bin|usr/sbin|sbin|usr/libexec|opt/hermod)/.*");
    private static final Set<String> OF_THE_SHELL = Set.of("if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case", "esac", "in", "!", "[", ":", "true", "false", "echo", "exit", "return", "read", "set", "unset", "export", "shift", "trap", "wait", "kill", "cd", "exec", "eval", "break", "continue", "command", "umask", "printf", "test");

    private static List<String> lines(String script) throws IOException {
        var out = new ArrayList<String>();
        String until = null;
        // What stands in single quotes over several lines is another program's to read.
        for (var l : Pattern.compile("(?m)(-e|awk) '\\n[^']*'").matcher(Files.readString(DIST.resolve(script))).replaceAll("$1 ''").split("\n")) {
            if (until != null) { if (l.equals(until)) until = null; continue; }
            if (l.strip().startsWith("#")) continue;
            var here = Pattern.compile("<<'?([A-Z]+)'?").matcher(l);
            if (here.find()) until = here.group(1);
            if (!l.isBlank()) out.add(l.replaceFirst("\\s#\\s.*", ""));
        }
        return out;
    }

    /** What stands where a command begins: at the beginning of a line, after what ends a command, and after the words of the shell. */
    private static List<String> commands(List<String> lines) {
        var own = lines.stream().map(l -> Pattern.compile("^([a-z_]+)\\(\\)").matcher(l)).filter(java.util.regex.Matcher::find).map(x -> x.group(1)).toList();
        var out = new ArrayList<String>();
        for (var l : lines) {
            var plain = l.replaceAll("\\$\\(\\([^)]*\\)\\)", "0").replaceAll("'[^']*'", "''").replaceAll("\"\\$x\"/", "/").replaceAll("^[a-z_]+\\(\\) *\\{", "{");
            for (var part : plain.split("\\$\\(|\\|\\||&&|[;|&(){}`]")) {
                var words = part.strip().split("\\s+");
                int i = 0;
                while (i < words.length && (Set.of("if", "then", "else", "elif", "while", "until", "do", "!", "exec").contains(words[i]) || words[i].matches("[a-zA-Z_]+=.*"))) i++;
                if (i >= words.length || words[i].isEmpty()) continue;
                var w = words[i];
                if (!w.matches("[a-zA-Z_./][A-Za-z0-9_./-]*") || OF_THE_SHELL.contains(w) || own.contains(w)) continue;
                out.add(w);
            }
        }
        return out;
    }

    @Test
    void the_scripts_of_a_mac_name_every_program_by_its_whole_path_in_a_folder_of_the_systems() throws Exception {
        for (var script : List.of("install-mac.sh", "uninstall-mac.sh", "java-mac.sh")) {
            var lines = lines(script);
            assertThat(lines.subList(0, 2)).as(script + " sets its PATH before anything else").containsExactly("PATH=/usr/bin:/bin:/usr/sbin:/sbin", "export PATH");
            assertThat(commands(lines).stream().filter(c -> !THE_SYSTEMS.matcher(c).matches()).toList()).as(script).isEmpty();
            assertThat(commands(lines)).as(script + " was read").contains(script.equals("java-mac.sh") ? new String[]{"/usr/bin/perl"} : new String[]{"/bin/launchctl", "/usr/bin/dscl"});
        }
        assertThat(commands(List.of("if [ -e x ]; then rm -f x; fi", "n=$(awk 1 f | sort -u) || launchctl x", "a() { \"$x\"/bin/ls; }", "a b", "until mv a b; do /opt/homebrew/bin/x; done"))).as("and one that is bare would be seen").containsExactly("rm", "awk", "sort", "launchctl", "/bin/ls", "mv", "/opt/homebrew/bin/x");
    }

    @Test
    void the_scripts_that_linux_and_a_mac_share_look_only_in_the_systems_folders_there() throws Exception {
        for (var script : List.of("install.sh", "uninstall.sh", "runtime.sh", "firewall.sh", "space.sh", "page-cert.sh", "rooms.sh")) {
            assertThat(lines(script).get(0)).as(script).isEqualTo("[ \"$(/usr/bin/uname -s 2>/dev/null)\" != Darwin ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }");
        }
        for (var script : List.of("upkeep.sh", "devices.sh")) assertThat(lines(script).subList(0, 2)).as(script).contains("PATH=/usr/sbin:/usr/bin:/sbin:/bin");
        for (var script : List.of("install.sh", "uninstall.sh")) assertThat(Files.readString(DIST.resolve(script))).contains("exec /bin/sh ");
        // The command itself, which root types too.
        var command = Files.readString(Path.of(System.getProperty("hermod.dist")).resolve("bin/hermod"));
        assertThat(command.indexOf("= Darwin0 ] ; then\n    JAVACMD=$( /bin/sh \"$APP_HOME/java-mac.sh\" )/bin/java || exit 1\nelif")).as("and which Java root then runs is looked at each time, whatever JAVA_HOME says").isGreaterThan(command.indexOf("$APP_HOME/runtime/bin/java")).isPositive()
            .isLessThan(command.indexOf("elif [ -n \"$JAVA_HOME\" ]"));
        assertThat(command.indexOf("!= Darwin0 ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }")).isPositive().isLessThan(command.indexOf("app_path=$0"));
    }

    @Test
    void the_helper_starts_nothing_of_homebrews_but_as_whoever_it_belongs_to() throws Exception {
        var helper = String.join("\n", lines("devices-mac.pl"));
        assertThat(helper).contains("$ENV{PATH} = '/usr/bin:/bin:/usr/sbin:/sbin';").doesNotContain("`").doesNotContain("system(").doesNotContain("qx");
        var programs = Pattern.compile("\\$ENV\\{HERMOD_(?:LAUNCHCTL|CHOWN|CHMOD|PS|SUDO|FIREWALL|ID)\\} // '([^']+)'").matcher(helper).results().map(r -> r.group(1)).toList();
        assertThat(programs).hasSize(7).allMatch(p -> THE_SYSTEMS.matcher(p).matches());
        assertThat(Pattern.compile("\\bran\\([^,]+, *([^,)]+)").matcher(helper.replaceAll("left\\(\\d+\\)", "5")).results().map(r -> r.group(1).strip()).filter(w -> !w.equals("@command") && !w.startsWith("$ENV{HERMOD_ID}")).distinct())
            .as("whatever it runs is one of these").containsExactlyInAnyOrder("$sudo", "$firewall", "$launchctl", "$ps", "$chown", "$chmod");
        assertThat(helper).contains("return ran($seconds, $sudo, '-n', '-H', '-u', \"#$uid\", '/usr/bin/env',");
        // Hermod's own helper opens cameras and loads what macOS loads for them: launchd starts it as the person at the screen, and root never does.
        assertThat(helper.lines().filter(l -> l.contains("$helper") && !l.contains("my $helper = ") && !l.contains("-x $helper") && !l.contains("my $f = $helper"))).hasSize(2).allMatch(l -> l.contains("sub { return ($helper, "));
        assertThat(helper).contains("$launchctl, 'bootstrap', \"gui/$uid\", \"$place.plist\"");
        assertThat(helper.lines().filter(l -> l.contains("$at/bin/brew\"") && !l.contains("-x "))).as("Homebrew itself is run in that one place").hasSize(1);
    }

    private interface Doing { void now() throws IOException; }

    @Test
    void whatever_is_asked_of_a_mac_over_ssh_as_root_is_named_by_its_whole_path() throws Exception {
        var ran = new ArrayList<String>();
        var there = new Install.Shell() {
            @Override public String run(String command, byte[] in) throws IOException {
                ran.add(command);
                if (command.equals("uname -s")) return "Darwin\n";
                if (command.equals("sh -s")) {
                    var typed = new String(in, StandardCharsets.UTF_8);
                    ran.add(typed);
                    return typed.contains("homebrew=") ? "helper=yes\nhomebrew=kid\nfirewall=0\n" : "system=Darwin\nprocessor=arm64\nname=tv\njava=25\nroot=yes\nfree=9000\nhermod=yes\naddresses=en0:10.0.0.7/24\n";
                }
                if (command.startsWith("mktemp")) return "/tmp/x\n";
                if (command.contains("devices-mac.pl")) return "ok\n";
                if (command.contains(" keys ")) return "{\"house\":\"h\",\"key\":\"k\"}";
                if (command.contains("uninstall.sh")) return "ended=0\n";
                return "";
            }
        };
        var i = new Install(there, (what, args) -> LocalSocket.JSON.readTree("{\"house\":\"h\",\"counts\":true,\"carriers\":[],\"says\":[],\"plan\":\"p\"}"), q -> q.contains("Go on?") ? "yes" : "x", s -> { }, Map.of());
        var dist = Path.of(System.getProperty("hermod.dist"));
        List<Doing> all = List.of(() -> i.install(dist, new HashMap<>(Map.of("runtime", "none")), "tv", false), () -> i.borrows("tv", new HashMap<>()), () -> i.lend("tv", "screen", "", new HashMap<>(Map.of("as", "it", "at", "10.0.0.7"))), () -> i.lendNoMore("tv", "it", new HashMap<>()),
            () -> i.lendNoMore("tv", "", new HashMap<>()), () -> i.space("tv", new HashMap<>(Map.of("not", ""))), () -> i.space("tv", new HashMap<>(Map.of("in", "/Volumes/x", "up-to", "1T", "at", "10.0.0.7"))), () -> i.rooms("tv", new HashMap<>(Map.of("not", "", "remove", ""))),
            () -> i.upkeep("tv", new HashMap<>(Map.of("not", ""))), () -> i.page("tv", new HashMap<>(Map.of("not", ""))), () -> i.uninstall("tv", false, ""));
        for (var one : all) try { one.now(); } catch (IOException | RuntimeException no) { /* what it had run until then counts */ }
        for (var seen : List.of("/install.sh", "/uninstall.sh", "space.sh", "page-cert.sh", "upkeep.sh", "rooms.sh", "firewall.sh", "devices-mac.pl setup lend", "share-device")) assertThat(ran).as(seen + " was asked for").anyMatch(c -> c.contains(seen));
        var asRoot = ran.stream().flatMap(c -> Pattern.compile("\\bsudo(?: -n)? +(\\S+)").matcher(c.replace("[ \"$(uname -s)\" = Darwin ] || sudo -n ufw", "")).results().map(r -> r.group(1))).distinct().toList();
        assertThat(asRoot).contains("/bin/sh", "/usr/bin/perl", "/opt/hermod/bin/hermod").allMatch(w -> THE_SYSTEMS.matcher(w).matches());
    }

    @Test
    void what_the_program_itself_starts_as_root_is_named_so_too() throws Exception {
        var java = Path.of("src/main/java/org/wyrdsekai/hermod/node");
        for (var f : List.of("Hermod.java", "MacDevices.java", "OnAMac.java")) {
            var text = Files.readString(java.resolve(f));
            assertThat(Pattern.compile("\"sudo -n (\\S+)|ProcessBuilder\\(\"sudo\", \"-n\", \"([^\"]+)\"|List\\.of\\(\"sudo\", \"([^\"]+)\"").matcher(text).results().map(r -> r.group(1) != null ? r.group(1) : r.group(2) != null ? r.group(2) : r.group(3)).toList()).as(f).isNotEmpty().allMatch(w -> THE_SYSTEMS.matcher(w).matches());
        }
        assertThat(Files.readString(java.resolve("Keeping.java"))).doesNotContain("does.it(\"launchctl\"").contains("<array><string>/opt/hermod/bin/hermod</string><string>keep</string>");
    }

    @org.junit.jupiter.api.io.TempDir Path dir;

    /** A Mac whose Java is registered as Homebrew registers its own: by a link into its folder. */
    @Test
    void the_java_that_root_runs_is_followed_to_where_it_lies_and_is_roots_alone() throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve("mac"), "java-mac.sh");
        var home = "Library/Java/JavaVirtualMachines/some.jdk/Contents/Home";
        rig.stand("java_home", "echo \"java_home $* $HOME ${JAVA_HOME:-none}\" >> \"$RAN\"\necho \"$HERMOD_TREE/" + home + "\"\n");
        rig.with("JAVA_HOME", "/Users/kid/java").with("HOME", "/Users/kid");
        for (var f : List.of("bin/java", "lib/modules")) rig.file(home + "/" + f, "");
        assertThat(rig.root()).isEqualTo(new RootScriptRig.Said(rig.at(home) + "\n", 0));
        assertThat(rig.ran()).as("not one that is in the home of whoever typed sudo, or that they named").containsExactly("java_home -v 21+ /var/root none");
        // Somebody else than root can change it, or a folder that it lies in.
        for (var one : List.of("bin/java", "bin", "lib", "", "../../..")) {
            var p = rig.at(home).resolve(one).normalize();
            var was = Files.getPosixFilePermissions(p);
            rig.mode(p, "rwxrwxr-x");
            assertThat(rig.root().last()).as(p.toString()).startsWith("hermod: the Java of this Mac, in ").contains("can be changed by somebody else than root", "./scripts/fetch-java.sh", "without --runtime none");
            Files.setPosixFilePermissions(p, was);
        }
        // And as Homebrew has it: what is registered is root's, and what it leads to is not.
        for (var f : List.of("bin/java", "lib/modules")) rig.file("opt/homebrew/Cellar/openjdk/25/libexec/openjdk.jdk/Contents/Home/" + f, "");
        rig.mode(rig.at("opt/homebrew/Cellar"), "rwxrwxr-x");
        Files.move(rig.at("Library/Java/JavaVirtualMachines/some.jdk"), rig.at("old"));
        rig.link("Library/Java/JavaVirtualMachines/some.jdk", rig.at("opt/homebrew/Cellar/openjdk/25/libexec/openjdk.jdk"));
        assertThat(rig.root().code()).isEqualTo(1);
        rig.mode(rig.at("opt/homebrew/Cellar"), "rwxr-xr-x");
        assertThat(rig.root().code()).as("it is where the link leads that counts").isZero();
        rig.stand("java_home", "exit 1\n");
        assertThat(rig.root().last()).isEqualTo("hermod: it needs Java 21 or later");
        var install = Files.readString(DIST.resolve("install-mac.sh"));
        assertThat(install.indexOf("java=$(/bin/sh \"$from/java-mac.sh\") || exit 1")).as("the install asks before it changes anything").isPositive().isLessThan(install.indexOf("/bin/mkdir -m 755 \"$new\""));
        assertThat(Install.PARTS).contains("java-mac.sh");
    }

    @Test
    void a_daily_copy_that_an_older_hermod_set_up_runs_roots_own_command_after_the_next_install() throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve("mac"), "install-mac.sh");
        var plist = rig.file("Library/LaunchDaemons/keep.plist", "<key>ProgramArguments</key><array><string>/usr/local/bin/hermod</string><string>keep</string><string>--now</string></array>\n<integer>86400</integer>\n");
        java.util.function.Function<Path, Integer> again = p -> { try { return rig.root("again", p.toString()).code(); } catch (Exception e) { throw new AssertionError(e); } };
        assertThat(again.apply(plist)).as("launchd is to read it again").isEqualTo(3);
        assertThat(Files.readString(plist)).isEqualTo("<key>ProgramArguments</key><array><string>/opt/hermod/bin/hermod</string><string>keep</string><string>--now</string></array>\n<integer>86400</integer>\n");
        assertThat(again.apply(plist)).as("and one that is right already is left alone").isZero();
        assertThat(again.apply(rig.at("Library/LaunchDaemons/none"))).isZero();
        try (var all = Files.list(plist.getParent())) { assertThat(all).containsExactly(plist); }
        var install = Files.readString(DIST.resolve("install-mac.sh"));
        assertThat(install).containsSubsequence("if forward; then", "again \"$keep\"\n", "/bin/launchctl bootout \"system/$name.keep\"", "taken \"$keep\"").contains("/bin/launchctl bootstrap system \"$1\"");
    }

    @Test
    void nobody_at_a_mac_is_told_to_type_a_bare_name_after_sudo() throws Exception {
        var system = System.getProperty("os.name");
        try {
            System.setProperty("os.name", "Mac OS X");
            assertThat(OnAMac.sudoHermod()).isEqualTo("sudo /opt/hermod/bin/hermod");
            System.setProperty("os.name", "Linux");
            assertThat(OnAMac.sudoHermod()).isEqualTo("sudo hermod");
        } finally { System.setProperty("os.name", system); }
        try (var all = Files.list(Path.of("src/main/java/org/wyrdsekai/hermod/node"))) {
            for (var f : all.toList()) for (var l : Files.readAllLines(f)) {
                if (l.contains("sudo hermod")) assertThat(f.getFileName().toString() + ": " + l.strip()).as("only what the help says, which has a Mac's beside it, and the one place that knows the difference").matches("Hermod\\.java: with sudo, of the machine itself: sudo hermod keep /etc|OnAMac\\.java: static String sudoHermod.*");
            }
        }
        assertThat(Hermod.HELP).contains("(on a Mac: sudo /opt/hermod/bin/hermod keep /etc)");
    }
}
