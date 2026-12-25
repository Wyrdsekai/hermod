package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * One of the older scripts that run as root ({@code rooms.sh}, {@code page-cert.sh}, {@code space.sh},
 * {@code uninstall.sh}, {@code uninstall-mac.sh}), run as a pretend root in a space of its own ({@code unshare -r}), on
 * a made-up tree of files that stands for the machine's {@code /}. Every program that could change something is a
 * stand-in that writes down what it was called with; the plain tools that only read and write files are the real ones,
 * and nothing else is found: the scripts find their programs by {@code PATH}, and the test's has only these two
 * folders. So nothing of this machine is touched, and a program that the rig forgot is not found rather than run.
 *
 * <p>In such a space every file is the pretend root's, the service's too: a test plays the service by what it puts in
 * the service's folder, a file or a link, and not by whose it is.</p>
 */
final class RootScriptRig {

    /** What the scripts may use as they are: they read and write files, and reach nothing else. */
    private static final List<String> PLAIN = List.of("sh", "cat", "sed", "grep", "awk", "sort", "comm", "tr", "cut", "head", "tail", "mktemp", "rm",
        "mkdir", "rmdir", "diff", "cp", "ln", "stat", "readlink", "date", "printf", "env", "dirname", "basename", "uname", "hostname", "sleep", "true",
        "false", "wc", "ls", "touch", "install", "tee", "od", "timeout", "flock", "xargs", "test", "[", "expr", "realpath", "perl", "setsid");

    private static final java.nio.file.attribute.FileAttribute<?> OPEN = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-xr-x"));

    final Path dir, tree, bin, plain, ran;
    private final Path script;
    /** The service's account, by name. Here it is the pretend root, who alone can own anything. */
    String account = "root";
    private final Map<String, String> more = new TreeMap<>();

    static void assumeItCanRun() throws Exception {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "a shell");
        assumeTrue(found("unshare") != null, "a pretend root in a space of its own, which only Linux has: what a Mac's scripts do is tried there");
        for (var t : List.of("sed", "awk", "stat", "mktemp", "readlink")) assumeTrue(found(t) != null, t);
        var can = new ProcessBuilder("unshare", "-r", "true").redirectErrorStream(true).start();
        assumeTrue(can.waitFor(10, TimeUnit.SECONDS) && can.exitValue() == 0, "a space of its own can be made here");
    }

    private static Path found(String tool) {
        for (var d : List.of("/usr/bin", "/bin", "/usr/sbin", "/sbin")) if (Files.isExecutable(Path.of(d, tool))) return Path.of(d, tool);
        return null;
    }

    RootScriptRig(Path dir, String script) throws IOException {
        this.dir = Files.createDirectories(dir).toRealPath();
        this.script = Path.of("src/main/dist", script).toAbsolutePath();
        // As root's are on a machine: nobody else may write them. The umask of whoever runs the test may say otherwise.
        tree = Files.createDirectories(this.dir.resolve("tree"), OPEN);
        mode(tree, "rwxr-xr-x");
        bin = Files.createDirectories(this.dir.resolve("bin"));
        plain = Files.createDirectories(this.dir.resolve("plain"));
        ran = this.dir.resolve("ran");
        for (var t : PLAIN) { var p = found(t); if (p != null) Files.createSymbolicLink(plain.resolve(t), p); }
        // What changes files is written down too, and then done: so that it can be seen who did it, root or somebody as whom it ran.
        for (var t : List.of("chmod", "chown", "mv")) stand(t, "echo \"${AS:+as $AS: }" + t + " $*\" >> \"$RAN\"\nexec " + found(t) + " \"$@\"\n");
        for (var d : List.of("etc/systemd/system", "run/systemd/system", "etc/hermod", "var/lib/hermod", "run/hermod", "opt/hermod")) Files.createDirectories(tree.resolve(d), OPEN);
        file("etc/passwd", "root:x:0:0:root:/root:/bin/bash\n");
        file("etc/group", "root:x:0:\n");
        // Who is who, from the made-up tree and not from this machine.
        stand("id", """
            echo "id $*" >> "$RAN"
            case "$1" in
              -u) [ -n "${2:-}" ] || { echo 0; exit 0; }; u=$2 ;;
              -nG) u=$2; grep -q "^$u:" "$HERMOD_TREE/etc/passwd" || exit 1
                   { echo "$u"; awk -F: -v u="$u" '{ n = split($4, m, ","); for (i = 1; i <= n; i++) if (m[i] == u) print $1 }' "$HERMOD_TREE/etc/group"; } | tr '\\n' ' '; echo; exit 0 ;;
              *) u=$1 ;;
            esac
            line=$(grep "^$u:" "$HERMOD_TREE/etc/passwd") || exit 1
            case "${1:-}" in -u) echo "$line" | cut -d: -f3 ;; *) echo "uid=$(echo "$line" | cut -d: -f3)($u)" ;; esac
            """);
        stand("getent", """
            echo "getent $*" >> "$RAN"
            f="$HERMOD_TREE/etc/$1"
            [ $# -ge 2 ] || { cat "$f"; exit 0; }
            grep "^$2:" "$f"
            """);
        // As somebody else: written down; and run only as the service's account, or when the test says that anybody may be
        // played by the one account that there is in here.
        stand("setpriv", """
            echo "setpriv $*" >> "$RAN"
            u=
            while [ $# -gt 0 ]; do case "$1" in --reuid=*) u=${1#--reuid=}; shift ;; --) shift; break ;; -*) shift ;; *) break ;; esac; done
            if [ "$u" = "$HERMOD_ACCOUNT" ] || [ -e "$DIR/as-anybody" ]; then AS=$u exec "$@"; fi
            """);
    }

    /** A stand-in: a program of that name, with this as its body. */
    void stand(String name, String body) throws IOException {
        var f = bin.resolve(name);
        Files.writeString(f, "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /** Stand-ins that only write down that they were called, and succeed. */
    void standIns(String... names) throws IOException { for (var n : names) stand(n, "echo \"" + n + " $*\" >> \"$RAN\"\n"); }

    /** Stand-ins that take the account and its group out of the made-up machine, as the real ones do. */
    void accountsGo() throws IOException {
        for (var e : Map.of("userdel", "passwd", "groupdel", "group").entrySet()) stand(e.getKey(), "echo \"" + e.getKey() + " $*\" >> \"$RAN\"\n[ ! -e \"$DIR/keeps-" + e.getValue() + "\" ] || exit 8\nsed -i \"/^$1:/d\" \"$HERMOD_TREE/etc/" + e.getValue() + "\"\n");
    }

    /** A word to the stand-ins, which they look for as a file. */
    void says(String what) throws IOException { Files.writeString(dir.resolve(what), ""); }

    /** Something else that the script is started with. */
    RootScriptRig with(String name, String value) { more.put(name, value); return this; }

    /** A path of the made-up machine. */
    Path at(String path) { return tree.resolve(path.replaceFirst("^/+", "")); }

    Path file(String path, String content) throws IOException {
        var f = at(path);
        Files.createDirectories(f.getParent(), OPEN);
        Files.writeString(f, content);
        mode(f, "rw-r--r--");
        return f;
    }

    /** A folder of the made-up machine, as root makes one. */
    Path folder(String path) throws IOException { return Files.createDirectories(at(path), OPEN); }

    /** A link put in place, as the service or a person would. */
    Path link(String path, Path to) throws IOException {
        var f = at(path);
        Files.createDirectories(f.getParent(), OPEN);
        Files.deleteIfExists(f);
        return Files.createSymbolicLink(f, to);
    }

    String mode(Path p) throws IOException { return PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS)); }

    void mode(Path p, String rwx) throws IOException { Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(rwx)); }

    Map<String, String> environment() {
        var env = new TreeMap<String, String>();
        env.put("PATH", bin + ":" + plain);
        env.put("HERMOD_TREE", tree.toString());
        env.put("HERMOD_ACCOUNT", account);
        env.put("RAN", ran.toString());
        env.put("DIR", dir.toString());
        env.put("TMPDIR", dir.toString());
        env.put("LC_ALL", "C");
        env.putAll(more);
        return env;
    }

    record Said(String out, int code) {
        String last() { return out.strip().lines().reduce((a, b) -> b).orElse(""); }
    }

    /** The script, run as root with these words: what it printed, both of its outputs, and how it ended. */
    Said root(String... words) throws Exception {
        var all = new ArrayList<>(List.of("unshare", "-r", "/bin/sh", script.toString()));
        all.addAll(List.of(words));
        return run(all);
    }

    /** The same, begun and not waited for: what it says goes into this file. A signal to the process reaches the script itself. */
    Process begin(Path says, String... words) throws IOException {
        var all = new ArrayList<>(List.of("unshare", "-r", "/bin/sh", script.toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).directory(dir.toFile()).redirectErrorStream(true).redirectOutput(says.toFile()).redirectInput(new java.io.File("/dev/null"));
        b.environment().clear();
        b.environment().putAll(environment());
        b.environment().put("HERMOD_TOOLS", tools().toString());
        return b.start();
    }

    /** The same with a line, as SSH begins one: whoever asked for it reads what it says from the process, or has gone. */
    Process begin(String line) throws IOException {
        var b = new ProcessBuilder("unshare", "-r", "/bin/sh", "-c", line).directory(dir.toFile()).redirectInput(new java.io.File("/dev/null"));
        b.environment().clear();
        b.environment().putAll(environment());
        b.environment().put("HERMOD_TOOLS", tools().toString());
        return b.start();
    }

    /** A line of the system, run as root as the system would: such as what a unit starts. */
    Said system(String line) throws Exception { return run(List.of("unshare", "-r", "/bin/sh", "-c", line)); }

    /**
     * The programs of a Mac's system, each where a script names it by its whole path: the stand-ins, and else the plain
     * ones. A script of a Mac is told of this folder by HERMOD_TOOLS, and finds nothing by its PATH that is not the system's.
     */
    private Path tools() throws IOException {
        var at = dir.resolve("tools");
        var leads = new TreeMap<String, Path>();
        for (var from : List.of(plain, bin)) try (var all = Files.list(from)) { all.forEach(p -> leads.put(p.getFileName().toString(), p)); }
        for (var d : List.of("bin", "sbin", "usr/bin", "usr/sbin", "usr/libexec")) {
            var in = Files.createDirectories(at.resolve(d));
            // Only what is another by now is changed, and in one step: something that an earlier script left at work may be using these.
            for (var e : leads.entrySet()) {
                var link = in.resolve(e.getKey());
                if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(e.getValue())) continue;
                Files.move(Files.createSymbolicLink(in.resolve(".new"), e.getValue()), link, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            }
        }
        return at;
    }

    private Said run(List<String> command) throws Exception {
        var b = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true);
        b.environment().clear();
        b.environment().putAll(environment());
        b.environment().put("HERMOD_TOOLS", tools().toString());
        var p = b.start();
        p.getOutputStream().close();
        var out = Ends.said(p, 45);
        assertThat(p.waitFor(120, TimeUnit.SECONDS)).as("it ends").isTrue();
        return new Said(out, p.exitValue());
    }

    /** What the stand-ins were called with since the last time this was asked. */
    List<String> ran() throws IOException {
        var all = Files.exists(ran) ? Files.readAllLines(ran) : List.<String>of();
        Files.deleteIfExists(ran);
        return all;
    }
}
