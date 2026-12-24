package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A program of the house does not sit at its machine, and nothing comes to it from being there. Asked what the machine
 * lends, it is told of the devices that it may use, and of no other; and never whose a loan is, also where it may give
 * others the use of the device.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AProgramOfTheHouseIsToldOnlyOfTheDevicesThatItMayUseTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void aProgramOfTheHouseLivesOnTheMachineThatLends() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.share("tv", "screen", "22901");
        d.desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void it_is_told_of_what_it_may_use_and_never_of_whom() throws Exception {
        assertThat(d.desk.says("library", "devices").path("lends")).as("given nothing, it is told of nothing").isEmpty();
        assertThat(d.desk.says("sam", "devices").path("lends")).as("whoever is at the keyboard sees what the machine lends").hasSize(2);

        d.allow("library", "everything");
        assertThat(d.desk.says("library", "devices").path("lends")).as("nor by a grant that does not name one").isEmpty();

        d.allow("library", "desk/reader");
        d.allow("Kim", "desk/reader");
        d.use("kid", "1111");
        var told = d.desk.says("library", "devices").path("lends");
        assertThat(told).hasSize(1);
        assertThat(told.get(0).path("name").asText()).isEqualTo("reader");
        assertThat(told.get(0).path("state").asText()).isEqualTo("in use");

        d.desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "library"); // it may give others the use of everything of the house
        var library = d.desk.says("library", "me").path("person").asText();
        assertThat(d.desk.program.house().list().may(library, d.desk.program.deviceThing("usb:reader").orElseThrow(), org.wyrdsekai.hermod.RecordBody.Grant.MANAGE, d.clock.instant())).isTrue();
        assertThat(d.desk.says("library", "devices").path("lends").get(0).has("person")).as("whose it is, a program is not told").isFalse();
        assertThat(d.desk.says("library", "devices").toString()).doesNotContain("Kim");
        assertThat(d.desk.says("sam", "devices").path("lends").get(0).path("person").asText()).as("a person who manages it is").isEqualTo("Kim");
    }
}
