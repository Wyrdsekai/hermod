package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found on a real Windows machine on 2026-12-21, by doing what the install guide says: install this computer, make
 * the house, and then install the others with the {@code hermod} that is now on this one. For a Windows machine that
 * ended in "tar: install.ps1: Cannot stat". The program that was built has the parts for every kind of machine; the
 * one that was installed from it had lost those for Windows on the way, and a Mac had lost the service file of a
 * Linux machine as well. Now everything that there is goes to a Linux machine and to a Mac, and each keeps all of it.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMachineThatWasInstalledInstallsOneOfAnyKindTest {

    @TempDir Path dir;

    private static final Path PARTS = Path.of("src/main/dist").toAbsolutePath();

    private static Set<String> names(Path of) throws IOException {
        try (var all = Files.list(of)) {
            return all.map(f -> f.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
        }
    }

    /** The program as it is built: every part that there is, and something in the place of the program itself. */
    private Path built() throws IOException {
        var built = Files.createDirectories(dir.resolve("built"));
        for (var name : names(PARTS)) Files.copy(PARTS.resolve(name), built.resolve(name));
        Files.writeString(Files.createDirectories(built.resolve("bin")).resolve("hermod"), "#!/bin/sh\n");
        Files.writeString(Files.createDirectories(built.resolve("lib")).resolve("hermod-core-0.jar"), "");
        return built;
    }

    private static void run(byte[] in, String... command) throws Exception {
        var p = new ProcessBuilder(command).redirectErrorStream(true).start();
        try (var to = p.getOutputStream()) { to.write(in); }
        var said = Ends.said(p, 30);
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(said).isZero();
    }

    /** What a machine has after the program was sent to it and its own install script kept what came. */
    private Path sentAndKeptBy(String script) throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")) && Files.isDirectory(PARTS));
        var came = Files.createDirectories(dir.resolve("came"));
        run(Install.packed(built(), null, null, null), "tar", "-xzf", "-", "-C", came.toString());
        var kept = Files.createDirectories(dir.resolve("kept"));
        run(new byte[0], "/bin/sh", came.resolve(script).toString(), "kept", came.toString(), kept.toString());
        return kept;
    }

    @Test
    void every_part_that_is_built_is_sent_and_a_new_one_cannot_be_forgotten() throws Exception {
        Assumptions.assumeTrue(Files.isDirectory(PARTS));

        assertThat(names(PARTS)).as("a part in src/main/dist that Install.PARTS does not name is never sent").isEqualTo(new TreeSet<>(Install.PARTS));
        assertThat(Install.PARTS).containsAll(Install.FOR_WINDOWS);
    }

    @Test
    void a_linux_machine_keeps_all_that_came_and_so_has_what_a_windows_machine_is_sent() throws Exception {
        var kept = sentAndKeptBy("install.sh");

        assertThat(names(kept)).containsAll(Install.FOR_WINDOWS).containsAll(Install.PARTS).contains("bin", "lib");
        assertThat(kept.resolve("bin/hermod")).exists();
        assertThat(kept.resolve("lib/hermod-core-0.jar")).exists();
    }

    @Test
    void a_mac_keeps_all_that_came_too_the_service_file_of_a_linux_machine_with_it() throws Exception {
        var kept = sentAndKeptBy("install-mac.sh");

        assertThat(names(kept)).containsAll(Install.FOR_WINDOWS).containsAll(Install.PARTS).contains("bin", "lib", "hermod.service");
    }

    @Test
    void from_a_mac_or_from_windows_no_other_is_installed_and_that_is_said_in_a_sentence() {
        assertThat(Install.cannotInstallFrom("Linux")).isNull();
        assertThat(Install.cannotInstallFrom("Mac OS X")).contains("from a Linux computer").contains("Mac");
        assertThat(Install.cannotInstallFrom("Windows 11")).contains("from a Linux computer").contains("Windows");
    }
}
