package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What hands a USB device over at the lending machine hands any device that is bound to it to whoever asks for it by
 * its bus. So a USB device whose loan ended is not free, nor is any other USB device of that machine for somebody else,
 * until it was taken back: while that is at work, and also where it failed. Then it counts as lent, and each look asks
 * again for what is left of that loan, until it is back.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AUsbDeviceThatWasNotTakenBackStillCountsAsLentTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void deskLendsAReaderAndAStick() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.share("stick", "usb", "22901");
        for (var who : new String[]{"Kim", "Lee"}) for (var what : new String[]{"desk/reader", "desk/stick"}) d.allow(who, what);
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private com.fasterxml.jackson.databind.JsonNode use(String user, String pin, String name) throws Exception { return d.desk.says(user, "use", "name", name, "pin", pin); }

    /** Asked of the machine that lends itself, as by whoever has not heard yet that it is busy. */
    private String opened(String what, String personId) throws Exception { return d.desk.program.devices().open(what, personId, d.machineId(), LoanKeys.make(dir.resolve("theirs"), "").shown(), 60).toString(); }

    private boolean free(String what, String personId) throws Exception { return d.desk.program.devices().asked(what, personId, d.machineId(), Map.of()).path("free").asBoolean(); }

    @Test
    void one_that_could_not_be_taken_back_keeps_every_other_from_somebody_else_until_a_look_has_taken_it_back() throws Exception {
        use("kid", "1111", "reader");
        d.desk.program.devices().look(); // what is left of loans before this service began is asked for once, here
        d.carrier.fails = "take back";   // it cannot be taken back now, nor as what is left of the loan
        d.carrier.leftOverFails = true;
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThat(d.desk.program.devices().lent()).isEmpty();

        assertThatThrownBy(() -> opened("usb:stick", d.lee)).hasMessage("another USB device of this machine is lent now");
        assertThatThrownBy(() -> use("lee", "3333", "stick")).as("it reads busy, and why is not said").hasMessage("stick of desk: it is not lent now; ask again later");
        assertThatThrownBy(() -> use("lee", "3333", "reader")).as("nor that one itself").hasMessageContaining("it is in use");
        assertThat(free("usb:stick", d.lee)).isFalse();
        assertThat(free("usb:reader", d.kim)).isFalse();
        assertThat(d.carrier.times("lend")).isEqualTo(1);

        d.desk.program.devices().look();
        assertThat(free("usb:stick", d.lee)).as("asked for again at a look, and it fails again: it stays as it was").isFalse();
        long before = d.carrier.leftOver.stream().filter("reader"::equals).count();
        d.carrier.leftOverFails = false;
        d.carrier.fails = "";
        d.desk.program.devices().look();
        assertThat(d.carrier.leftOver.stream().filter("reader"::equals).count()).isGreaterThan(before);
        assertThat(free("usb:stick", d.lee)).isTrue();
        assertThat(use("lee", "3333", "stick").path("borrowed").asBoolean()).isTrue();
    }

    @Test
    void one_that_is_still_being_taken_back_keeps_every_other_from_being_lent_until_it_is_back() throws Exception {
        use("kid", "1111", "reader");
        d.carrier.holdsTakeBack = new CountDownLatch(1);
        var givingBack = CompletableFuture.runAsync(() -> { try { d.desk.says("kid", "use", "name", "reader", "stop", "yes"); } catch (Exception e) { throw new IllegalStateException(e); } });
        assertThat(d.carrier.takeBackReached.await(30, TimeUnit.SECONDS)).isTrue();
        var his = CompletableFuture.supplyAsync(() -> { try { return opened("usb:stick", d.lee); } catch (Exception e) { return e.getMessage(); } });
        Thread.sleep(700);
        assertThat(his).as("he waits while the reader is still handed over").isNotDone();
        assertThat(d.carrier.times("lend")).isEqualTo(1);
        d.carrier.holdsTakeBack.countDown();
        givingBack.get(30, TimeUnit.SECONDS);
        assertThat(his.get(30, TimeUnit.SECONDS)).contains("\"lent\":true");
        assertThat(d.carrier.said).containsSubsequence("take back reader", "taken back reader", "lend stick");
    }
}
