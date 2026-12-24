package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * To lend one more device, the settings are kept and the service begins anew with them. If it does not come up with
 * them, the settings that were there before are put back, and what was lent before is lent as before.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADeviceThatCannotBeOfferedLeavesTheSettingsAsTheyWereTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void aMachineThatLendsAReader() throws Exception { d = new LendingDesk(dir.resolve("desk")); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void when_the_offer_cannot_be_made_the_old_settings_are_put_back() throws Exception {
        var blocker = d.desk.home.state().resolve("offers.json.new"); // where the ids of the offers are written first: nothing can be, now
        Files.createDirectories(blocker);
        assertThatThrownBy(() -> d.share("tv", "screen", "22901")).hasMessageStartingWith("it cannot be lent: ");
        Files.delete(blocker);
        assertThat(d.desk.program.home.settings().devices()).extracting(Home.SharedDevice::name).containsExactly("reader");
        assertThat(d.desk.program.deviceThing("screen:tv")).isEmpty();
        assertThat(d.desk.program.deviceThing("usb:reader")).as("and what it lent, it lends").isPresent();
        assertThat(d.desk.program.hasHouse()).isTrue();

        assertThat(d.share("tv", "screen", "22901")).isEqualTo("tv is lent from now on, to whoever is given it by name: hermod allow <who> desk/tv");
        assertThat(d.desk.program.devices().settings()).extracting(Home.SharedDevice::name).containsExactly("reader", "tv");
    }
}
