package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The programs of others are fetched at one version and refused at another line of versions. The two are written in
 * different places, a script and a class, and this holds them together: whoever takes a newer one changes both, or
 * the build says so.
 */
class EachProgramOfAnotherIsHeldToTheLineItWasTriedWithTest {

    @TempDir Path dir;

    private static String fetched(String script) throws IOException {
        var file = Path.of("../scripts").resolve(script);
        Assumptions.assumeTrue(Files.exists(file));
        return Files.readAllLines(file).stream().filter(l -> l.startsWith("VERSION=")).map(l -> l.substring(8)).findFirst().orElseThrow();
    }

    @Test
    void what_is_fetched_is_of_the_line_that_the_program_takes() throws Exception {
        assertThat(fetched("fetch-syncthing.sh")).startsWith(Syncthing.VERSION);
        assertThat(fetched("fetch-restic.sh")).startsWith(Keeping.RESTIC);
        assertThat(fetched("fetch-nats-server.sh")).startsWith(MessageServer.VERSION);
        var rooms = Path.of("src/main/dist/rooms.sh");
        Assumptions.assumeTrue(Files.exists(rooms));
        assertThat(Files.readAllLines(rooms)).as("root's script and the program refuse the same Incus").contains("tried=\"" + String.join(" ", Incus.TRIED) + "\"");
    }

    @Test
    void the_message_server_is_looked_for_where_each_system_has_it() {
        assertThat(Home.Settings.natsServer(null, false, "C:\\Program Files")).isEqualTo("/opt/hermod/nats-server");
        assertThat(Home.Settings.natsServer("", true, "C:\\Program Files")).isEqualTo("C:\\Program Files\\hermod\\nats-server.exe");
        // Found on a real machine: an older version had written the Linux place into the settings of a Windows machine, and no server started.
        assertThat(Home.Settings.natsServer("/opt/hermod/nats-server", true, "C:\\Program Files")).isEqualTo("C:\\Program Files\\hermod\\nats-server.exe");
        assertThat(Home.Settings.natsServer("D:\\tools\\nats-server.exe", true, "C:\\Program Files")).as("what somebody said stays").isEqualTo("D:\\tools\\nats-server.exe");
        assertThat(Home.Settings.natsServer("/usr/local/bin/nats-server", false, "")).isEqualTo("/usr/local/bin/nats-server");
    }

    @Test
    void a_program_of_another_line_is_refused_in_words_that_say_what_brings_the_right_one() throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        var pretend = dir.resolve("restic");
        Files.writeString(pretend, "#!/bin/sh\necho \"restic 0.21.3 compiled with go1.25 on linux/amd64\"\n");
        Files.setPosixFilePermissions(pretend, PosixFilePermissions.fromString("rwx------"));
        assertThatThrownBy(() -> Parts.heldTo(pretend, "restic " + Keeping.RESTIC, "./scripts/fetch-restic.sh, and then hermod install once more", "version"))
            .isInstanceOf(IOException.class)
            .hasMessage("this was made for restic 0.20.x and tried with it, and " + pretend + " says of itself: restic 0.21.3 compiled with go1.25 on linux/amd64. ./scripts/fetch-restic.sh, and then hermod install once more");
        Files.writeString(pretend, "#!/bin/sh\necho \"restic 0.20.7 compiled with go1.25 on linux/amd64\"\n");
        assertThat(Parts.heldTo(pretend, "restic " + Keeping.RESTIC, "", "version")).startsWith("restic 0.20.7");
        Files.writeString(pretend, "#!/bin/sh\nexit 3\n");
        assertThatThrownBy(() -> Parts.heldTo(pretend, "restic " + Keeping.RESTIC, "", "version")).hasMessageContaining("says of itself: nothing");
    }
}
