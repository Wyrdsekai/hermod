package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * No machine needs a Java of its own: hermod brings one along, cut down to what it uses, and runs on that one whatever
 * else the machine has. Most of this is tried with a stand-in for a Java, a script that says what it was called with.
 * With {@code HERMOD_TEST_JAVA} naming a file that {@code scripts/fetch-java.sh} made for this machine, the real one
 * is tried too.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class HermodRunsOnTheJavaThatItBringsAndNotOnTheMachinesTest {

    @TempDir Path dir;

    private static final Path PARTS = Path.of("src/main/dist").toAbsolutePath();
    private static final String WITHOUT_JAVA = "system=Linux\nprocessor=x86_64\nname=box\nuser=sam\nservice=systemd\nroot=yes\naddresses=eth0:10.0.0.7/24\nfree=9000\n";

    private final List<String> ran = new ArrayList<>();
    private final Map<String, Path> sent = new TreeMap<>();
    private final List<String> said = new ArrayList<>();

    private Path cache() throws IOException { return Files.createDirectories(dir.resolve("cache")); }

    /** A Java for that kind of machine, as the fetch script leaves one: here a packed file of five million bytes. */
    private Path fetched(String kind) throws IOException {
        var file = cache().resolve("java-" + kind + ".tar.gz");
        try (var out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))) { out.write(new byte[5_000_000]); }
        return file;
    }

    private void install(String found, String... options) throws IOException {
        var o = new HashMap<String, String>();
        for (int i = 0; i < options.length; i += 2) o.put(options[i], options[i + 1]);
        var dist = Files.createDirectories(dir.resolve("dist"));
        for (var name : Install.PARTS) Files.writeString(dist.resolve(name), "");
        for (var name : List.of("bin", "lib")) Files.createDirectories(dist.resolve(name));
        new Install(new Install.Shell() {
            @Override public String run(String command, byte[] in) {
                ran.add(command);
                return command.equals("sh -s") ? found : command.equals("mktemp -d") ? "/tmp/came" : "";
            }
            @Override public String run(String command, Path in) { ran.add(command); sent.put(command, in); return ""; }
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> "yes", said::add, Map.of(), cache()).install(dist, o, "box", true);
    }

    // ── what goes along ──

    @Test
    void the_java_that_was_fetched_for_that_kind_of_machine_goes_along_and_is_named_with_its_size() throws Exception {
        var file = fetched(Install.kind("Linux", "x86_64"));
        install(WITHOUT_JAVA);
        assertThat(sent).containsExactly(Map.entry("mkdir /tmp/came/runtime && tar -xzf - --strip-components 1 -C /tmp/came/runtime", file));
        assertThat(ran.indexOf(sent.keySet().iterator().next())).as("before the install there begins").isLessThan(ran.indexOf("sudo -n sh /tmp/came/install.sh /tmp/came  2>&1; r=$?; rm -rf /tmp/came; echo ended=$r"));
        assertThat(said).anyMatch(l -> l.matches(" {2}with a Java of its own in /opt/hermod/runtime, for hermod alone, about (5|20) MB\\. A Java that the machine has is not used and not changed"))
            .noneMatch(l -> l.contains("Java none"));
    }

    @Test
    void it_goes_along_too_where_the_machine_has_a_java_that_would_do() throws Exception {
        fetched("linux-amd64");
        install(WITHOUT_JAVA + "java=25\n");
        assertThat(sent).hasSize(1);
        assertThat(said).noneMatch(l -> l.contains("It will run on the Java"));
    }

    @Test
    void a_machine_without_java_for_which_none_was_fetched_is_refused_with_the_command_that_helps() {
        assertThatThrownBy(() -> install(WITHOUT_JAVA)).hasMessage("not on box: it needs Java 21 or later, and hermod can bring its own: ./scripts/fetch-java.sh linux-amd64, then this once more");
        assertThatThrownBy(() -> install(WITHOUT_JAVA.replace("Linux", "Darwin").replace("x86_64", "arm64"))).hasMessageContaining("./scripts/fetch-java.sh darwin-arm64, then this once more");
        assertThat(ran).allMatch("sh -s"::equals);
    }

    @Test
    void the_machines_java_is_used_and_named_where_that_is_all_there_is() throws Exception {
        install(WITHOUT_JAVA + "java=21\n");
        assertThat(sent).isEmpty();
        assertThat(ran).contains("sudo -n sh /tmp/came/install.sh /tmp/came  2>&1; r=$?; rm -rf /tmp/came; echo ended=$r");
        assertThat(said).contains("  It will run on the Java 21 that box has. To bring hermod a Java of its own: ./scripts/fetch-java.sh linux-amd64, then this once more");
    }

    @Test
    void the_java_that_hermod_has_there_already_is_enough() throws Exception {
        install(WITHOUT_JAVA + "hermod=yes\nruntime=yes\n");
        assertThat(sent).isEmpty();
        assertThat(said).contains("  the Java of its own that hermod has there already stays").noneMatch(l -> l.contains("Java none"));
    }

    @Test
    void a_java_for_another_processor_or_system_is_not_put_there() throws Exception {
        for (var other : List.of("linux-amd64", "darwin-arm64", "windows-amd64")) fetched(other);
        var arm = WITHOUT_JAVA.replace("x86_64", "aarch64");
        assertThatThrownBy(() -> install(arm)).hasMessageContaining("./scripts/fetch-java.sh linux-arm64, then this once more");
        install(arm + "java=21\n");
        assertThat(sent).isEmpty();
        assertThat(said).anyMatch(l -> l.startsWith("  It will run on the Java 21 that box has"));
        var file = fetched("linux-arm64");
        install(arm);
        assertThat(sent.values()).containsExactly(file);
    }

    @Test
    void a_java_that_is_named_goes_along_and_one_that_is_none_is_refused_before_anything_is_done() throws Exception {
        assertThatThrownBy(() -> install(WITHOUT_JAVA, "runtime", "/no/such.tar.gz")).hasMessageContaining("or say none, for the Java that the machine has. /no/such.tar.gz is neither");
        var zip = Files.writeString(dir.resolve("a.zip"), "");
        assertThatThrownBy(() -> install(WITHOUT_JAVA, "runtime", zip.toString())).as("a zip is for Windows").hasMessageContaining("is neither");
        assertThat(ran).allMatch("sh -s"::equals);
        var named = Files.move(fetched("linux-arm64"), dir.resolve("mine.tar.gz"));
        install(WITHOUT_JAVA, "runtime", named.toString());
        assertThat(sent.values()).containsExactly(named);
    }

    @Test
    void with_none_the_machine_goes_back_to_its_own_java_whatever_was_fetched_and_whatever_is_there() throws Exception {
        fetched("linux-amd64");
        install(WITHOUT_JAVA + "java=21\nhermod=yes\nruntime=yes\n", "runtime", "none");
        assertThat(sent).as("nothing goes along").isEmpty();
        assertThat(ran).containsSubsequence("touch /tmp/came/" + Install.THE_MACHINES, "sudo -n sh /tmp/came/install.sh /tmp/came  2>&1; r=$?; rm -rf /tmp/came; echo ended=$r");
        assertThat(said).contains("  It will run on the Java 21 that box has. One of its own that hermod may have there goes").anyMatch(l -> l.startsWith("box: Linux on x86_64, Java 21,"));
        ran.clear();
        assertThatThrownBy(() -> install(WITHOUT_JAVA + "java=17\nhermod=yes\nruntime=yes\n", "runtime", "none")).hasMessage("not on box: it needs Java 21 or later of its own for that, and it has Java 17");
        assertThatThrownBy(() -> install(WITHOUT_JAVA + "hermod=yes\nruntime=yes\n", "runtime", "none")).hasMessage("not on box: it needs Java 21 or later of its own for that, and it has none");
        assertThat(ran).allMatch("sh -s"::equals);
        install(WITHOUT_JAVA + "java=21\n");
        assertThat(ran).as("and only when it is said").noneMatch(c -> c.startsWith("touch"));
    }

    @Test
    void where_none_is_wanted_the_older_one_is_not_carried_over() throws Exception {
        var came = came();
        java(dir.resolve("now/runtime"), "25", "none");
        Files.writeString(came.resolve(Install.THE_MACHINES), "");
        assertThat(put(came)).isEqualTo(new Ended(0, ""));
        assertThat(dir.resolve("new/runtime")).doesNotExist();
        // The two that cannot be run here are held to the same word. On a Mac the service is then told of the machine's Java again.
        assertThat(Files.readString(PARTS.resolve("install-mac.sh"))).contains("if [ -e \"$from/" + Install.THE_MACHINES + "\" ] || ");
        assertThat(Files.readString(PARTS.resolve("install.ps1"))).contains("Test-Path \"$From\\" + Install.THE_MACHINES + "\"", "-not ($machines -and $p -eq \"runtime\")");
    }

    @Test
    void windows_tries_it_with_words_that_hold_where_the_path_has_a_space() throws Exception {
        came();
        var script = Files.readString(PARTS.resolve("install.ps1"));
        // Of its own, Windows PowerShell puts quotes round what it hands to cmd, and cmd takes them off. A pair that is written there already comes out as "C:\\Program" on its own.
        assertThat(script).doesNotContain("cmd /c \"`\"`\"");
        assertThat(script.split("Within (?:[$]patience|[(][$]patience [*] 3[)]) \"`\"\\$(?:came|new).{1,20}java[.]exe", -1)).as("that it runs, that it has every part, and its start-up file").hasSize(4);
        assertThat(script.indexOf("if ($version -lt 21) { No ")).as("a Java that is too old is refused before anything is stopped").isPositive().isLessThan(script.indexOf("\nApart \"exchange\"")); // what stops the older one is done there, and nowhere before
    }

    @Test
    void every_kind_that_is_named_to_somebody_is_one_that_the_script_makes() throws Exception {
        var script = Path.of("../scripts/fetch-java.sh");
        Assumptions.assumeTrue(Files.exists(script));
        var makes = Files.readAllLines(script).stream().filter(l -> l.contains(") PARTS=")).map(l -> l.strip().replaceFirst("\\).*", "")).toList();
        assertThat(makes).containsExactlyInAnyOrderElementsOf(Install.JAVA_FOR);
        assertThat(Install.kind("Windows", "arm64")).isEqualTo("windows-arm64").isNotIn(Install.JAVA_FOR);
        assertThat(Install.kind("Linux", "riscv64")).isEmpty();
    }

    // ── what the machine does with it ──

    private static void executable(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /** A stand-in for a Java of that version, which has every module but the one that is named. */
    private static void java(Path runtime, String version, String without) throws IOException {
        executable(runtime.resolve("bin/java"), """
            #!/bin/sh
            here=$(cd "$(dirname "$0")/.." && pwd)
            case "$*" in
              *-Xshare:dump*) mkdir -p "$here/lib/server"; echo made > "$here/lib/server/classes.jsa" ;;
              *,WITHOUT,*--version*) exit 1 ;;
              *--version*) echo "openjdk VERSION 2026-11-17" ;;
              *) echo "$here with JAVA_HOME=${JAVA_HOME:-none}" ;;
            esac
            """.replace("VERSION", version).replace("WITHOUT", without));
    }

    private record Ended(int code, String said) {}

    private static Ended run(Map<String, String> env, String... command) throws Exception {
        var b = new ProcessBuilder(command).redirectErrorStream(true);
        b.environment().clear();
        b.environment().put("PATH", "/usr/bin:/bin");
        b.environment().putAll(env);
        var p = b.start();
        p.getOutputStream().close();
        var said = Ends.said(p, 45);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return new Ended(p.exitValue(), said.strip());
    }

    private Path came() throws IOException {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")) && Files.isDirectory(PARTS));
        var came = Files.createDirectories(dir.resolve("came"));
        Files.copy(PARTS.resolve("java-modules.txt"), came.resolve("java-modules.txt"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return came;
    }

    private Ended put(Path came) throws Exception {
        Files.createDirectories(dir.resolve("new"));
        return run(Map.of(), "/bin/sh", PARTS.resolve("runtime.sh").toString(), came.toString(), dir.resolve("now").toString(), dir.resolve("new").toString());
    }

    @Test
    void a_newer_java_replaces_the_older_and_where_none_came_the_older_stays() throws Exception {
        var came = came();
        assertThat(put(came)).as("neither: the machine's own is used, and nothing is done").isEqualTo(new Ended(0, ""));
        assertThat(dir.resolve("new/runtime")).doesNotExist();

        java(dir.resolve("now/runtime"), "21.0.1", "none");
        Files.writeString(dir.resolve("now/runtime/only-in-the-older"), "");
        assertThat(put(came).code()).isZero();
        assertThat(dir.resolve("new/runtime/only-in-the-older")).exists();

        java(came.resolve("runtime"), "25.0.5.1", "none");
        assertThat(put(came).code()).isZero();
        assertThat(dir.resolve("new/runtime/only-in-the-older")).as("nothing of the older is left in the newer").doesNotExist();
        assertThat(dir.resolve("new/runtime/lib/server/classes.jsa")).as("its start-up file is made where it runs").exists();
    }

    @Test
    void a_java_that_does_not_run_there_or_lacks_something_is_refused_with_the_command_that_helps() throws Exception {
        var came = came();
        var helps = "\\. Where you install from: \\./scripts/fetch-java\\.sh [a-z]+-[a-z0-9_]+, then hermod install once more";
        java(came.resolve("runtime"), "25", "jdk.httpserver");
        assertThat(put(came)).satisfies(e -> assertThat(e.code()).isEqualTo(1)).satisfies(e -> assertThat(e.said()).matches("hermod: the Java that came along lacks a part that this hermod uses" + helps));
        java(came.resolve("runtime"), "17.0.9", "none");
        assertThat(put(came).said()).matches("hermod: the Java that came along is Java 17, and it needs 21 or later" + helps);
        executable(came.resolve("runtime/bin/java"), "\u007fELF of another processor");
        assertThat(put(came)).satisfies(e -> assertThat(e.code()).isEqualTo(1)).satisfies(e -> assertThat(e.said()).matches("hermod: the Java that came along does not run on this machine \\([a-z0-9_-]+\\)" + helps + "\\. If it was fetched for this kind already, this system cannot run it: give the machine a Java 21 or later of its own, and install with --runtime none"));
        Files.delete(came.resolve("runtime/bin/java"));
        assertThat(put(came).said()).matches("hermod: what came along as a Java has no bin/java in it" + helps);
    }

    @Test
    void both_installs_ask_that_before_they_touch_the_hermod_that_is_there() throws Exception {
        came();
        for (var each : Map.of("install.sh", "\napart exchange ", "install-mac.sh", "\napart exchange ").entrySet()) {
            var script = Files.readString(PARTS.resolve(each.getKey()));
            var asks = script.replace("/bin/", "").indexOf("sh \"$from/runtime.sh\" \"$from\" \"$now\" \"$new\" || has_none $?");
            assertThat(asks).as(each.getKey()).isPositive().isLessThan(script.indexOf(each.getValue()));
        }
    }

    /** The program as it is built, in a folder of its own. */
    private Path built() throws Exception {
        var from = Path.of(System.getProperty("hermod.dist", "/no/such"));
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")) && Files.isDirectory(from));
        var to = dir.resolve("anywhere at all/hermod");
        Files.createDirectories(to.getParent());
        assertThat(run(Map.of(), "cp", "-R", from.toString(), to.toString()).code()).isZero();
        return to;
    }

    @Test
    void a_folder_with_a_java_in_it_runs_on_that_whatever_the_machine_has() throws Exception {
        var folder = built();
        var machines = dir.resolve("machines");
        java(machines, "25", "none");
        for (var command : List.of("hermod", "hermod-node")) {
            var start = folder.resolve("bin").resolve(command).toString();
            assertThat(run(Map.of("JAVA_HOME", machines.toString()), start).said()).as("without one, the machine's").isEqualTo(machines.toRealPath() + " with JAVA_HOME=" + machines);
        }
        java(folder.resolve("runtime"), "25", "none");
        var own = folder.resolve("runtime").toRealPath().toString();
        var link = Files.createSymbolicLink(dir.resolve("hermod-by-a-link"), folder.resolve("bin/hermod")).toString();
        for (var start : List.of(folder.resolve("bin/hermod").toString(), folder.resolve("bin/hermod-node").toString(), link)) {
            assertThat(run(Map.of("JAVA_HOME", machines.toString()), start).said()).as("and what is started from it is told of the machine's as before").isEqualTo(own + " with JAVA_HOME=" + machines);
            assertThat(run(Map.of("JAVA_HOME", "/no/such/java"), start).said()).isEqualTo(own + " with JAVA_HOME=/no/such/java");
            assertThat(run(Map.of("PATH", machines.resolve("bin") + ":/usr/bin:/bin"), start).said()).isEqualTo(own + " with JAVA_HOME=none");
        }
        assertThat(Files.readString(folder.resolve("bin/hermod.bat"))).as("and on Windows, before it looks for another")
            .containsSubsequence("set JAVA_EXE=%APP_HOME%\\runtime\\bin\\java.exe\r\nif exist \"%JAVA_EXE%\" goto execute\r\n", "if defined JAVA_HOME");
    }

    @Test
    void nothing_of_it_is_left_when_hermod_is_taken_off() throws Exception {
        RootScriptRig.assumeItCanRun();
        for (var script : List.of("uninstall.sh", "uninstall-mac.sh")) {
            var rig = new RootScriptRig(dir.resolve(script), script);
            rig.standIns("systemctl", "launchctl");
            rig.accountsGo();
            rig.stand("dscl", "[ \"$2\" != -read ]\n"); // no such account
            rig.file("opt/hermod/runtime/bin/java", "");
            rig.file("opt/hermod/runtime/lib/server/classes.jsa", "");
            var ended = rig.root();
            assertThat(ended.code()).as(ended.out()).isZero();
            assertThat(rig.at("opt/hermod")).as(script).doesNotExist();
        }
    }

    // ── which parts of Java ──

    private static List<String> modules() throws IOException {
        return Files.readAllLines(PARTS.resolve("java-modules.txt")).stream().map(l -> l.replaceFirst("#.*", "").strip()).filter(l -> !l.isEmpty()).toList();
    }

    /** Makes a house for a trial with it: keys, certificates' tools, and files of JSON, which is what a missing part would show in. */
    private void makesAHouse(Map<String, String> env, Path folder) throws Exception {
        var ended = run(env, folder.resolve("bin/hermod-node").toString(), "trial-house", dir.resolve("house").toString(), "desk");
        assertThat(ended.code()).as(ended.said()).isZero();
        assertThat(dir.resolve("house/desk")).isNotEmptyDirectory();
    }

    @Test
    void it_works_with_no_more_of_java_than_is_brought_along() throws Exception {
        came();
        // Until Java 22 the curves that the keys are made with were a module of their own.
        var all = modules().stream().collect(Collectors.joining(",")) + (Runtime.version().feature() < 22 ? ",jdk.crypto.ec" : "");
        makesAHouse(Map.of("JAVA_HOME", System.getProperty("java.home"), "JAVA_OPTS", "--limit-modules " + all), built());
    }

    @Test
    void the_real_one_has_those_parts_and_runs_hermod_on_a_machine_that_has_none() throws Exception {
        var real = System.getenv("HERMOD_TEST_JAVA");
        Assumptions.assumeTrue(real != null && !real.isBlank(), "HERMOD_TEST_JAVA names none");
        var folder = built();
        assertThat(run(Map.of(), "tar", "-xzf", real, "-C", folder.toString()).code()).isZero();
        var has = run(Map.of(), folder.resolve("runtime/bin/java").toString(), "--list-modules").said().lines().map(l -> l.replaceFirst("@.*", "")).toList();
        assertThat(has).containsExactlyInAnyOrderElementsOf(modules());
        assertThat(folder.resolve("runtime/bin/keytool")).isExecutable();
        // A path on which there is no Java, whatever this machine has.
        var tools = Files.createDirectories(dir.resolve("tools"));
        for (var t : List.of("sh", "uname", "sed", "xargs", "ls", "printf")) Files.createSymbolicLink(tools.resolve(t), Path.of("/usr/bin", t));
        var env = Map.of("PATH", tools.toString(), "JAVA_HOME", "/no/such/java");
        assertThat(run(env, folder.resolve("bin/hermod").toString(), "help").said()).contains("hermod install --here");
        makesAHouse(env, folder);

        var came = came();
        assertThat(run(Map.of(), "cp", "-R", folder.resolve("runtime").toString(), came.resolve("runtime").toString()).code()).isZero();
        Files.deleteIfExists(came.resolve("runtime/lib/server/classes.jsa"));
        assertThat(put(came)).isEqualTo(new Ended(0, ""));
        assertThat(run(Map.of(), dir.resolve("new/runtime/bin/java").toString(), "-Xshare:on", "-version").said()).contains("sharing");
    }
}
