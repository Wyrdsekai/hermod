package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a machine lends is in its settings, and is lent again when the service starts anew. A loan is not: what carried
 * it were children of the service, and when the service stops, it stops them, and what is left of loans from before is
 * thrown away when it starts.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheDevicesThatAMachineLendsAreReadAgainAfterARestartAndItsLoansAreNotTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimHasTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        d.use("kid", "1111");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void after_a_restart_it_is_lent_again_and_nobody_has_it() throws Exception {
        // Something left of a loan by a service that did not stop as it should.
        Files.writeString(d.lending().resolve("left"), "a key");
        Files.createDirectories(d.borrowing().resolve("loan1"));
        Files.writeString(d.borrowing().resolve("loan1").resolve("own.key"), "a key");

        d.desk.restart();
        assertThat(d.way.anyRuns()).as("when the service stopped, it stopped what carried the loan").isFalse();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
        assertThat(d.carrier.times("give up")).isEqualTo(1);
        assertThat(LendingDesk.empty(d.lending())).as("and what was left is gone").isTrue();
        assertThat(LendingDesk.empty(d.borrowing())).isTrue();

        assertThat(d.desk.program.home.settings().devices()).containsExactly(new Home.SharedDevice("reader", "usb", "1d6b:0002", "10.0.0.5", 22900));
        assertThat(d.desk.program.deviceThing("usb:reader")).as("it is offered again, under the same offer").isPresent();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.desk.says("kid", "devices").path("borrowed")).isEmpty();
        assertThat(d.desk.says("kid", "devices").path("lends").get(0).path("state").asText()).isEqualTo("free");

        d.standIns();
        d.clock.pass(Duration.ofSeconds(40));
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).as("and the grant that names it still does").isTrue();
    }

    @Test
    void settings_that_were_kept_before_there_were_devices_lend_none() throws Exception {
        var file = d.desk.home.config().resolve("settings.json");
        var older = (com.fasterxml.jackson.databind.node.ObjectNode) LocalSocket.JSON.readTree(Files.readString(file));
        older.remove("devices");
        Files.writeString(file, older.toString());
        assertThat(d.desk.home.settings().devices()).isEmpty();
    }
}
