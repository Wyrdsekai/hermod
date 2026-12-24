package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The helper that the system starts as root when the house asks a machine to bring itself up to date ({@code upkeep.sh
 * serve}). It does three things, and whatever else it is asked it does nothing. It is handed names, looks at each,
 * and hands on nothing else: nothing of a request is run, only what is installed can be named, and nothing is ever
 * taken away. It does one thing at a time, and reads one line of what it is sent and no more.
 *
 * <p>Run here as a pretend root in a space of its own, where the system's {@code apt-get}, {@code dpkg-query} and
 * {@code systemctl} are stand-ins that write down what they were called with: nothing on this machine is touched.
 * Skipped where such a space cannot be made.</p>
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheHelperThatIsRootDoesThreeThingsAndIsHandedOnlyNamesTest {

    @TempDir Path dir;
    private Path script;

    @BeforeEach
    void standIns() throws Exception {
        script = Path.of("src/main/dist/upkeep.sh").toAbsolutePath();
        assumeTrue(Files.exists(script) && Files.exists(Path.of("/usr/bin/apt-get")) && Files.exists(Path.of("/usr/bin/dpkg-query")) && Files.exists(Path.of("/usr/bin/systemctl")), "a machine with apt-get, dpkg-query and systemctl");
        var can = new ProcessBuilder("unshare", "-r", "-m", "true").redirectErrorStream(true).start();
        assumeTrue(can.waitFor(10, TimeUnit.SECONDS) && can.exitValue() == 0, "a space of its own can be made here");
        var ran = dir.resolve("ran");
        // The stand-in for apt-get also writes down whatever it could read of what was sent, and takes its time while a test says so.
        stand("apt-get", "#!/bin/sh\necho \"apt-get $*\" >> " + ran + "\nheard=$(cat)\n[ -z \"$heard\" ] || echo \"apt-get could read: $heard\" >> " + ran
            + "\nn=0; while [ -e " + dir.resolve("slow") + " ] && [ $n -lt 300 ]; do sleep 0.1; n=$((n + 1)); done\n[ ! -e " + dir.resolve("fails") + " ]\n");
        stand("systemctl", "#!/bin/sh\necho \"systemctl $*\" >> " + ran + "\n");
        // Installed here: curl, tzdata and libc6, and one whose name ends in a minus. One more is held as it is. Nothing else.
        stand("dpkg-query", "#!/bin/sh\nfor last; do :; done\ncase \"$last\" in curl|tzdata|libc6|curl-) printf 'ii ';; kept) printf 'hi ';; *) exit 1;; esac\n");
        Files.writeString(dir.resolve("a-file-here"), "");
        Files.createDirectories(dir.resolve("run"));
    }

    private void stand(String name, String text) throws Exception {
        Files.writeString(dir.resolve(name), text);
        Files.setPosixFilePermissions(dir.resolve(name), PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /** One request, as the system would hand it over: what is sent, and what comes back. */
    private String asked(String line) throws Exception { return sent((line + "\n").getBytes(StandardCharsets.UTF_8)); }

    private String sent(byte[] bytes) throws Exception { return sent(bytes, true); }

    /** @param andNoMore whether whoever asks says that this was all; a careless one, or one that means harm, leaves that open */
    private String sent(byte[] bytes, boolean andNoMore) throws Exception {
        // In its own space the stand-ins are where the system's programs were, and what it keeps under /run is kept in the test's folder.
        var mounts = String.join(" && ", List.of("apt-get", "dpkg-query", "systemctl").stream().map(n -> "mount --bind " + dir.resolve(n) + " /usr/bin/" + n).toList()) + " && mount --bind " + dir.resolve("run") + " /run";
        var p = new ProcessBuilder("unshare", "-r", "-m", "sh", "-c", mounts + " && exec sh " + script + " serve").directory(dir.toFile()).redirectErrorStream(true).start();
        try {
            try { p.getOutputStream().write(bytes); p.getOutputStream().flush(); if (andNoMore) p.getOutputStream().close(); } catch (java.io.IOException e) { /* it had read all that it reads, and answered */ }
            assertThat(p.waitFor(40, TimeUnit.SECONDS)).as("it answers, and does not wait for ever").isTrue();
            return Ends.said(p, 30).strip();
        } finally {
            p.destroyForcibly();
        }
    }

    private List<String> ran() throws Exception {
        var f = dir.resolve("ran");
        var all = Files.exists(f) ? Files.readAllLines(f) : List.<String>of();
        Files.deleteIfExists(f);
        return all;
    }

    @Test
    void it_asks_for_news_brings_installed_packages_up_to_date_and_starts_the_machine_again() throws Exception {
        assertThat(asked("news")).isEqualTo("ok");
        assertThat(ran()).containsExactly("apt-get -q update");
        assertThat(asked("upgrade curl tzdata")).isEqualTo("ok");
        assertThat(ran()).as("only what is installed is brought up to date, nothing is taken away for it, and the machine's own files are left as they are").containsExactly(
            "apt-get -y -q --no-remove -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold install --only-upgrade curl tzdata");
        assertThat(asked("restart")).isEqualTo("ok");
        assertThat(ran()).containsExactly("systemctl --no-block reboot");
        // What the machine's own programs will not do is said, and not passed over.
        Files.writeString(dir.resolve("fails"), "");
        assertThat(asked("news")).isEqualTo("no: the archives could not be asked");
        assertThat(asked("upgrade curl")).startsWith("no: they could not be brought up to date");
    }

    @Test
    void whatever_else_it_is_asked_it_does_nothing() throws Exception {
        for (var line : List.of("", " ", "install curl", "remove curl", "NEWS", "update", "reboot", "rm -rf /", "sh -c reboot", "news; reboot", "serve", "setup", "upgrade-all", "restart now", "news please", "restart; reboot")) {
            assertThat(asked(line)).as("'%s'", line).startsWith("no: ");
            assertThat(ran()).as("after '%s'", line).isEmpty();
        }
    }

    @Test
    void it_is_handed_names_looks_at_each_and_puts_nothing_new_on_the_machine() throws Exception {
        // Not a name of a package: an option, something that a shell would run, a path, a version, another archive, a pattern for files.
        for (var name : List.of("-o", "--allow-downgrades", "-y", "curl;reboot", "$(reboot)", "`reboot`", "../../etc/passwd", "/usr/bin/curl", "curl=1.0", "curl/stable", "curl:amd64", "CURL", "c", "*", "a-file-*", "curl|sh", "curl&", "\"curl\"", "'curl'",
                "curl-", // apt-get would read that as: take curl away. Refused for what it is, though one of that very name is installed here
                "x".repeat(121))) {
            assertThat(asked("upgrade curl " + name)).as("'%s'", name).isEqualTo("no: that is not the name of a package");
            assertThat(asked("upgrade " + name + " curl")).as("'%s' first", name).isEqualTo("no: that is not the name of a package");
            assertThat(ran()).as("nothing was run for '%s', not even for the name that is one", name).isEmpty();
        }
        // A name, but of something that is not installed: nothing new comes onto a machine this way.
        assertThat(asked("upgrade curl nmap")).isEqualTo("no: nmap is not installed here, and only what is installed can be named");
        assertThat(asked("upgrade a-file-here")).as("the name of a file where it runs means nothing to it").isEqualTo("no: a-file-here is not installed here, and only what is installed can be named");
        assertThat(asked("upgrade curl kept")).as("what somebody said is to stay as it is, stays").isEqualTo("no: kept is not installed here, and only what is installed can be named");
        assertThat(asked("upgrade")).isEqualTo("no: say which packages, 500 at most");
        assertThat(asked("upgrade " + "curl ".repeat(501).strip())).isEqualTo("no: say which packages, 500 at most");
        assertThat(asked("upgrade " + "curl ".repeat(20_000))).isEqualTo("no: that is too long");
        assertThat(ran()).isEmpty();
        // Words apart by more than one space, or by a tab, are still words and nothing else.
        assertThat(asked("upgrade   curl\ttzdata  libc6")).isEqualTo("ok");
        assertThat(ran()).containsExactly("apt-get -y -q --no-remove -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold install --only-upgrade curl tzdata libc6");
    }

    @Test
    void it_reads_one_line_and_nothing_that_runs_here_reads_what_else_was_sent() throws Exception {
        // Answers for whatever a package's own scripts might ask, sent after the request: nobody is there to read them.
        assertThat(sent("upgrade curl\ny\nyes, and take the rest away\n".getBytes(StandardCharsets.UTF_8))).isEqualTo("ok");
        assertThat(ran()).containsExactly("apt-get -y -q --no-remove -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold install --only-upgrade curl");
        assertThat(sent("news\nupgrade curl\n".getBytes(StandardCharsets.UTF_8))).as("one request, not two").isEqualTo("ok");
        assertThat(ran()).containsExactly("apt-get -q update");
        // No longer than a request can be, whether or not the line ever ends; and a line that does not end is still one line.
        assertThat(sent("x".repeat(5_000_000).getBytes(StandardCharsets.UTF_8))).isEqualTo("no: that is too long");
        assertThat(sent("news".getBytes(StandardCharsets.UTF_8))).isEqualTo("ok");
        assertThat(ran()).containsExactly("apt-get -q update");
        assertThat(sent(new byte[0])).startsWith("no: ");
        assertThat(ran()).isEmpty();
        // Whoever connects and then says nothing, or never says that it has said all, does not keep it waiting for long.
        assertThat(sent(new byte[0], false)).startsWith("no: ");
        assertThat(sent("news\n".getBytes(StandardCharsets.UTF_8), false)).isEqualTo("ok");
        assertThat(ran()).containsExactly("apt-get -q update");
    }

    @Test
    void it_does_one_thing_at_a_time_and_does_not_start_the_machine_again_while_packages_are_being_changed() throws Exception {
        Files.writeString(dir.resolve("slow"), "");
        var upgrading = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return asked("upgrade curl"); } catch (Exception e) { throw new IllegalStateException(e); } });
        try {
            for (int i = 0; i < 200 && !Files.exists(dir.resolve("ran")); i++) Thread.sleep(50);
            assertThat(Files.readAllLines(dir.resolve("ran"))).as("the packages are being changed").singleElement().asString().endsWith("install --only-upgrade curl");
            assertThat(asked("restart")).isEqualTo("no: it is busy with what it was asked before");
            assertThat(asked("upgrade tzdata")).isEqualTo("no: it is busy with what it was asked before");
            assertThat(asked("news")).isEqualTo("no: it is busy with what it was asked before");
            assertThat(Files.readAllLines(dir.resolve("ran"))).as("and nothing else was begun, least of all a restart").hasSize(1);
        } finally {
            Files.delete(dir.resolve("slow"));
        }
        assertThat(upgrading.get(40, TimeUnit.SECONDS)).isEqualTo("ok");
        ran();
        assertThat(asked("restart")).as("when that is done, it is started again as asked").isEqualTo("ok");
        assertThat(ran()).containsExactly("systemctl --no-block reboot");
    }
}
