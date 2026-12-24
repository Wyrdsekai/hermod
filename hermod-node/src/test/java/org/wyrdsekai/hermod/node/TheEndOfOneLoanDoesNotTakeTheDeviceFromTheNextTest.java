package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What carries a device knows the device, not the loan. So while the end of one loan is still at work, nothing of the
 * next loan of that device begins: else the end, when it comes to take the device back, takes it from the next one.
 * The same at the borrowing end.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheEndOfOneLoanDoesNotTakeTheDeviceFromTheNextTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final PretendCarrier carrier = new PretendCarrier();
    private final PretendWay way = new PretendWay();
    private Devices devices;
    private Borrowed borrowed;

    @AfterEach
    void stop() {
        if (carrier.holdsTakeBack != null) carrier.holdsTakeBack.countDown();
        if (carrier.holdsGiveUp != null) carrier.holdsGiveUp.countDown();
        if (devices != null) devices.close();
        if (borrowed != null) borrowed.close();
        way.close();
    }

    @Test
    void a_loan_that_begins_while_the_one_before_is_being_taken_back_waits_for_that_and_keeps_the_device() throws Exception {
        devices = new Devices(dir.resolve("lending"), List.of(new Home.SharedDevice("reader", "usb", "1d6b:0002", "10.0.0.5", 22900)), Map.of("usb", carrier), way::pipes, new Devices.Rights() {
            @Override public boolean may(String personId, String what) { return true; }
            @Override public boolean mine() { return false; }
        }, clock);
        devices.open("usb:reader", "ab".repeat(32), "cd".repeat(32), LoanKeys.make(dir.resolve("kims"), "").shown(), 30);
        clock.pass(Duration.ofMinutes(31));
        carrier.holdsTakeBack = new CountDownLatch(1);
        var looking = CompletableFuture.runAsync(devices::look);
        assertThat(carrier.takeBackReached.await(30, TimeUnit.SECONDS)).isTrue();

        var lees = LoanKeys.make(dir.resolve("lees"), "").shown();
        var asking = CompletableFuture.supplyAsync(() -> {
            try { return devices.open("usb:reader", "ef".repeat(32), "01".repeat(32), lees, 60).toString(); } catch (Exception e) { return e.getMessage(); }
        });
        Thread.sleep(1500);
        assertThat(carrier.times("lend")).as("nothing of Lee's loan begins while Kim's is being taken back").isEqualTo(1);

        carrier.holdsTakeBack.countDown();
        looking.get(30, TimeUnit.SECONDS);
        assertThat(asking.get(30, TimeUnit.SECONDS)).contains("\"lent\":true");
        assertThat(carrier.said).as("taken back, and then lent").containsSubsequence("take back reader", "taken back reader", "lend reader").endsWith("lend reader");
        assertThat(devices.lent().get("usb:reader").personId()).isEqualTo("ef".repeat(32));
        assertThat(way.last(true).process().isAlive()).isTrue();
    }

    @Test
    void at_the_borrowing_end_a_loan_is_not_begun_anew_while_the_one_before_is_being_given_up() throws Exception {
        borrowed = new Borrowed(dir.resolve("borrowing"), Map.of("usb", carrier), way::pipes, (personId, machineId, what) -> true, clock);
        var lender = LoanKeys.make(dir.resolve("lender"), "10.0.0.5");
        Borrowed.Door door = q -> q.containsKey("close") ? "{\"lent\":false}"
            : "{\"lent\":true,\"certificate\":" + LocalSocket.JSON.writeValueAsString(lender.shown()) + ",\"address\":\"10.0.0.5\",\"port\":22900,\"until\":" + clock.instant().plus(Duration.ofMinutes(30)).toEpochMilli() + "}";
        borrowed.use("ab".repeat(32), "cd".repeat(32), "usb:reader", 30, door);
        clock.pass(Duration.ofMinutes(31));
        carrier.holdsGiveUp = new CountDownLatch(1);
        var looking = CompletableFuture.runAsync(borrowed::look);
        assertThat(carrier.giveUpReached.await(30, TimeUnit.SECONDS)).isTrue();

        var again = CompletableFuture.supplyAsync(() -> {
            try { return borrowed.use("ab".repeat(32), "cd".repeat(32), "usb:reader", 30, door).toString(); } catch (Exception e) { return e.getMessage(); }
        });
        assertThat(again.get(30, TimeUnit.SECONDS)).isEqualTo("it is being worked on here; ask again in a moment");
        assertThat(carrier.times("borrow")).as("nothing of a new one began while the old one was given up").isEqualTo(1);
        carrier.holdsGiveUp.countDown();
        looking.get(30, TimeUnit.SECONDS);
        assertThat(borrowed.of(null)).isEmpty();
        assertThat(borrowed.use("ab".repeat(32), "cd".repeat(32), "usb:reader", 30, door).path("borrowed").asBoolean()).as("and after it, it is").isTrue();
    }
}
