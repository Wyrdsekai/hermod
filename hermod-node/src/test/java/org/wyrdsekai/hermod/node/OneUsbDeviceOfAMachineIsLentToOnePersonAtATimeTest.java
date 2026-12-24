package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What hands over a USB device at the lending machine hands any device that is bound to whoever reaches it, by its bus.
 * So while one USB device of a machine is lent to somebody at one machine, no other USB device of it is lent to anybody,
 * nor to the same person: two loans could reach each other's device, and the helper there binds one at a time whoever
 * asks. Devices of another sort are not held to this.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class OneUsbDeviceOfAMachineIsLentToOnePersonAtATimeTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void deskLendsTwoUsbDevicesAndAPrinter() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.share("stick", "usb", "22901");
        d.share("paper", "printer", "22902");
        d.desk.program.carriers.put("printer", d.carrier);
        for (var who : new String[]{"Kim", "Lee"}) for (var what : new String[]{"desk/reader", "desk/stick", "desk/paper"}) d.allow(who, what);
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private com.fasterxml.jackson.databind.JsonNode use(String user, String pin, String name) throws Exception { return d.desk.says(user, "use", "name", name, "pin", pin); }

    @Test
    void while_one_is_lent_to_somebody_no_other_is_lent_to_anybody_the_same_person_included() throws Exception {
        use("kid", "1111", "reader");
        var his = LoanKeys.make(dir.resolve("his"), "");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:stick", d.lee, d.machineId(), his.shown(), 60)).hasMessage("another USB device of this machine is lent now");
        assertThatThrownBy(() -> use("lee", "3333", "stick")).as("it reads busy, and why is not said").hasMessage("stick of desk: it is not lent now; ask again later");
        assertThat(d.desk.program.devices().lent()).containsOnlyKeys("usb:reader");
        assertThat(d.carrier.times("lend")).isEqualTo(1);
        assertThat(d.desk.program.devices().asked("usb:stick", d.lee, d.machineId(), java.util.Map.of()).path("free").asBoolean()).as("and it is not free for him").isFalse();

        assertThat(use("lee", "3333", "paper").path("borrowed").asBoolean()).as("a device of another sort is lent all the same").isTrue();
        var hers = LoanKeys.make(dir.resolve("hers"), "");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:stick", d.kim, d.machineId(), hers.shown(), 60)).as("nor may she have both").hasMessage("another USB device of this machine is lent now");
        assertThat(d.desk.program.devices().lent()).containsOnlyKeys("usb:reader", "printer:paper");
        assertThat(use("kid", "1111", "reader").path("borrowed").asBoolean()).as("the one that she has, anew").isTrue();

        // Once she has given it back, he may.
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThat(use("lee", "3333", "stick").path("borrowed").asBoolean()).isTrue();
    }

    @Test
    void the_same_person_at_another_machine_is_somebody_else_for_this() throws Exception {
        use("kid", "1111", "reader");
        var theirs = LoanKeys.make(dir.resolve("theirs"), "");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:stick", d.kim, "ab".repeat(32), theirs.shown(), 60)).hasMessage("another USB device of this machine is lent now");
        assertThat(d.carrier.times("lend")).isEqualTo(1);
    }

    @Test
    void whether_it_is_free_is_said_by_the_rule_by_which_it_is_lent() throws Exception {
        use("kid", "1111", "reader");
        assertThat(d.desk.program.devices().asked("usb:stick", d.kim, "ab".repeat(32), java.util.Map.of()).path("free").asBoolean()).as("to her at another machine, where she would be refused").isFalse();
        assertThat(d.desk.program.devices().asked("usb:stick", d.kim, d.machineId(), java.util.Map.of()).path("free").asBoolean()).as("to her at the same machine").isFalse();
        assertThat(d.desk.program.devices().asked("usb:stick", d.lee, d.machineId(), java.util.Map.of()).path("free").asBoolean()).isFalse();
    }

    @Test
    void two_that_begin_at_once_do_not_both_find_the_machine_free() throws Exception {
        d.carrier.holdsLend = new CountDownLatch(1);
        var hers = CompletableFuture.supplyAsync(() -> { try { return use("kid", "1111", "reader").toString(); } catch (Exception e) { return e.getMessage(); } });
        assertThat(d.carrier.lendReached.await(30, TimeUnit.SECONDS)).isTrue();
        var his = LoanKeys.make(dir.resolve("his"), "");
        var him = CompletableFuture.supplyAsync(() -> { try { return d.desk.program.devices().open("usb:stick", d.lee, d.machineId(), his.shown(), 60).toString(); } catch (Exception e) { return e.getMessage(); } });
        Thread.sleep(500);
        assertThat(him).as("he waits while hers begins").isNotDone();
        d.carrier.holdsLend.countDown();
        assertThat(hers.get(30, TimeUnit.SECONDS)).contains("\"borrowed\":true");
        assertThat(him.get(30, TimeUnit.SECONDS)).isEqualTo("another USB device of this machine is lent now");
        assertThat(d.carrier.times("lend")).isEqualTo(1);
    }
}
