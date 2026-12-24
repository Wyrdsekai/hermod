package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A loan does not outlive the service, but what carried it may: a USB device stays bound to what lends it when the
 * service stops while it is lent, and is lost to its machine until it is given back. So what carries each device is
 * asked once, at the first look, to take back what is left of a loan before; and not for a device that is lent now,
 * whose own end takes it back. Where that fails, it is said once and not asked again at every look.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADeviceThatStayedBoundWhenTheServiceStoppedIsTakenBackAtTheFirstLookTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void deskLendsAReader() throws Exception { d = new LendingDesk(dir.resolve("desk")); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void each_device_is_asked_for_once_whatever_the_looks() throws Exception {
        d.desk.program.devices().look();
        d.desk.program.devices().look();
        assertThat(d.carrier.leftOver).containsExactly("reader");
        d.share("stick", "usb", "22901");
        d.desk.program.devices().look();
        assertThat(d.carrier.leftOver).containsExactly("reader", "stick");
        assertThat(d.carrier.said).as("that is not a loan, and nothing of a loan is begun or ended for it").isEmpty();
    }

    @Test
    void a_device_that_is_lent_is_not_asked_for_and_one_that_could_not_be_taken_back_counts_as_lent_and_is_asked_for_again() throws Exception {
        // A machine's devices alone, with nobody else to look at them: the first look comes when this test says.
        var carrier = new PretendCarrier();
        carrier.leftOverFails = true;
        var way = new PretendWay();
        var at = "10.0.0.5";
        var all = java.util.List.of(new Home.SharedDevice("reader", "usb", "1d6b:0002", at, 22900), new Home.SharedDevice("tv", "screen", "", at, 22901),
            new Home.SharedDevice("pad", "usb", "1d6b:0002", at, 22902));
        try (var devices = new Devices(dir.resolve("lending"), all, java.util.Map.of("usb", carrier, "screen", carrier), way::pipes, new Devices.Rights() {
                @Override public boolean may(String personId, String what) { return true; }
                @Override public boolean mine() { return false; }
            }, java.time.Clock.systemUTC()); way) {
            var hers = LoanKeys.make(dir.resolve("hers"), "");
            devices.open("screen:tv", "kim", "ab".repeat(32), hers.shown(), 60);
            for (int i = 0; i < 3; i++) devices.look();
            assertThat(carrier.leftOver).as("the screen is lent, and its loan takes it back").contains("reader", "pad").doesNotContain("tv");
            assertThat(java.util.Collections.frequency(carrier.leftOver, "reader")).as("asked for at each look").isGreaterThanOrEqualTo(3);
            var offer = org.wyrdsekai.hermod.Offer.of(org.wyrdsekai.hermod.Offer.SERVICE, "usb:reader");
            assertThat(devices.asLent(java.util.List.of(offer)).get(0).state()).as("and it does not read free meanwhile").isEqualTo(org.wyrdsekai.hermod.OfferState.LENT);
            carrier.leftOverFails = false;
            devices.look();
            assertThat(devices.asLent(java.util.List.of(offer)).get(0).state()).isEqualTo(org.wyrdsekai.hermod.OfferState.FREE);
            int asked = carrier.leftOver.size();
            devices.look();
            assertThat(carrier.leftOver).as("and once it is back it is asked for no more").hasSize(asked);
            assertThat(devices.lent()).containsOnlyKeys("screen:tv");
        }
    }

    @Test
    void where_the_helper_is_not_there_yet_it_is_asked_for_again_and_nothing_counts_as_lent() throws Exception {
        d.desk.program.carriers.put("usb", new UsbCarrier(DevicesHelper.bySocket(dir.resolve("no-socket"))));
        d.share("stick", "usb", "22901");
        d.desk.program.devices().look();
        assertThat(d.desk.program.devices().isFree("usb:stick")).as("nothing can have been begun").isTrue();
        d.desk.program.carriers.put("usb", d.carrier);
        d.desk.program.devices().look();
        assertThat(d.carrier.leftOver).contains("stick");
    }
}
