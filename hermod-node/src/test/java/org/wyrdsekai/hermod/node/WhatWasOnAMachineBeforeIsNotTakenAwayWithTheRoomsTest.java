package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found on a real machine: when the rooms were taken off it, thirteen packages went with them that had been there
 * for years. The script that sets rooms up writes down which packages came with Incus, to take exactly those away
 * again, and it found them by comparing two lists that were sorted by one order of letters and compared by another.
 * Names with a hyphen then looked new. Now a package counts as having come with it only if it was not there before
 * and apt itself said it would bring it new, and the lists are sorted where they are compared.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatWasOnAMachineBeforeIsNotTakenAwayWithTheRoomsTest {

    @TempDir Path dir;

    private List<String> cameWith(List<String> before, List<String> after, List<String> plan) throws Exception {
        var script = Path.of("src/main/dist/rooms.sh").toAbsolutePath();
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")) && Files.exists(script));
        Files.write(dir.resolve("before"), before);
        Files.write(dir.resolve("after"), after);
        Files.write(dir.resolve("plan"), plan);
        var p = new ProcessBuilder("/bin/sh", script.toString(), "came-with", dir.resolve("before").toString(), dir.resolve("after").toString(), dir.resolve("plan").toString()).redirectErrorStream(true).start();
        var said = Ends.said(p, 30);
        assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(said).isZero();
        return said.lines().toList();
    }

    @Test
    void only_what_was_not_there_and_what_apt_said_it_would_bring_counts_as_having_come_with_the_rooms() throws Exception {
        // As a machine with English set sorts them: the hyphen counts for nothing there, and so "libsubid5" stands between these.
        var before = List.of("bash", "libsub-identify-perl", "libsub-name-perl", "libsubunit0", "lintian", "zlib1g");
        var after = List.of("bash", "incus-base", "libsub-identify-perl", "libsubid5", "libsub-name-perl", "libsubunit0", "lintian", "somebody-elses", "zlib1g");
        assertThat(cameWith(before, after, List.of("incus-base", "libsubid5")))
            .as("what stood there before is not among them, however the lists were sorted, and neither is what somebody else installed meanwhile")
            .containsExactly("incus-base", "libsubid5");
        assertThat(cameWith(before, after, List.of("incus-base", "libsubid5", "lintian"))).as("nor what apt only brought up to date").containsExactly("incus-base", "libsubid5");
        assertThat(cameWith(before, after, List.of())).as("and where apt said nothing, nothing is written down, and nothing is taken away later").isEmpty();
    }

    @Test
    void incus_is_only_taken_off_a_machine_if_something_was_written_down_as_having_come_with_it() throws Exception {
        var script = Files.readString(Path.of("src/main/dist/rooms.sh"));
        // An empty list once meant: purge nothing, and then delete everything that Incus keeps. It must be a list with something in it.
        assertThat(script).contains("elif [ -n \"$packages\" ]; then").doesNotContain("[ -f \"$note/packages\" ]");
        assertThat(script.indexOf("export LC_ALL=C")).as("one order of letters for everything, before anything is sorted").isBetween(0, script.indexOf("sort"));
    }
}
