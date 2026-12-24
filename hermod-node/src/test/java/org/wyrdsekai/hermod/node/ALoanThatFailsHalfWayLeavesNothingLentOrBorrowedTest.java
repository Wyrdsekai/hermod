package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * When something fails while a loan begins, at either end, all of it is undone: nothing stays lent or borrowed, no way
 * runs, and no key is left on the disk. Whatever was begun at the machine that lends is ended there too.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ALoanThatFailsHalfWayLeavesNothingLentOrBorrowedTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimMayHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private void nothingIsLeft() throws Exception {
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.desk.program.borrowed().of(null)).isEmpty();
        assertThat(d.way.anyRuns()).isFalse();
        assertThat(LendingDesk.empty(d.lending())).isTrue();
        assertThat(LendingDesk.empty(d.borrowing())).isTrue();
    }

    @Test
    void when_what_carries_it_cannot_lend_it() throws Exception {
        d.carrier.fails = "lend";
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("this device cannot be lent now");
        nothingIsLeft();
        assertThat(d.carrier.times("take back")).as("what it began of it before it threw is undone all the same").isEqualTo(1);
    }

    @Test
    void when_what_carries_it_refuses_in_words_of_the_machine_that_lends_those_go_to_its_log_and_never_to_whoever_asked() throws Exception {
        var why = "a disk in it is in use here: something on it is mounted or swapped to, or something is built on it. Unmount it first";
        var logged = new java.io.ByteArrayOutputStream();
        var before = System.err;
        System.setErr(new java.io.PrintStream(logged, true, java.nio.charset.StandardCharsets.UTF_8));
        try {
            for (var refusal : List.<RuntimeException>of(new IllegalArgumentException(why), new IllegalStateException(why), new UsbCarrier.OnlyWhenSaid(why))) {
                d.carrier.lendRefuses = refusal;
                assertThatThrownBy(() -> d.use("kid", "1111")).as(refusal.getClass().getSimpleName()).satisfies(e -> assertThat(e.getMessage()).doesNotContain("disk").doesNotContain("mounted"));
                nothingIsLeft();
            }
        } finally {
            System.setErr(before);
        }
        assertThat(logged.toString(java.nio.charset.StandardCharsets.UTF_8)).as("whoever runs that machine reads why").contains(why);
    }

    @Test
    void when_the_way_cannot_be_started_at_the_machine_that_lends() throws Exception {
        d.way.fails = "OPENSSL-LISTEN";
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("this device cannot be lent now");
        nothingIsLeft();
        assertThat(d.carrier.times("take back")).as("what was lent is taken back").isEqualTo(1);
    }

    @Test
    void when_the_way_cannot_be_started_at_the_machine_that_borrows() throws Exception {
        d.way.fails = "UNIX-LISTEN";
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("it could not be started");
        nothingIsLeft();
        assertThat(d.carrier.times("take back")).as("the machine that lends was told, and took it back").isEqualTo(1);
    }

    @Test
    void when_what_carries_it_here_cannot_take_it() throws Exception {
        d.carrier.fails = "borrow";
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("it does not do that now");
        nothingIsLeft();
        assertThat(d.carrier.times("give up")).as("what it began of it before it threw is undone all the same").isEqualTo(1);
        assertThat(d.carrier.times("take back")).isEqualTo(1);
    }

    @Test
    void when_the_machine_that_lends_refuses() throws Exception {
        d.desk.change("sam", "2468", "stop", "id", d.grant("usb:reader"));
        d.allow("Kim", "everything");
        // What the asker's machine would not send, the lending one refuses: here it is asked at the door all the same.
        var asked = new ArrayList<Map<String, String>>();
        assertThatThrownBy(() -> d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> { asked.add(q); return d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString(); }))
            .hasMessage("you may not use that device");
        nothingIsLeft();
        assertThat(asked).as("asked, and then told to take back whatever it may have begun").hasSize(2);
        assertThat(asked.get(1)).isEqualTo(Map.of("close", ""));
        assertThat(d.carrier.said).isEmpty();
    }

    @Test
    void when_the_answer_holds_no_certificate_or_something_else_than_was_asked_for_the_machine_that_lends_is_told_to_take_it_back() throws Exception {
        long later = d.clock.instant().plusSeconds(3600).toEpochMilli();
        long tooLate = d.clock.instant().plus(java.time.Duration.ofMinutes(60 + 3)).toEpochMilli(); // more than was asked for, and the two minutes that clocks may be apart
        var good = "{\"lent\":true,\"certificate\":CERT,\"address\":\"10.0.0.5\",\"port\":22900,\"until\":" + later + ",\"once\":false,\"told\":TOLD}";
        for (var answer : List.of("{\"lent\":true,\"address\":\"10.0.0.5\",\"port\":22900,\"until\":" + later + "}",
            "{\"lent\":true,\"certificate\":\"-----BEGIN CERTIFICATE-----\\nAAAA\\n-----END CERTIFICATE-----\",\"address\":\"10.0.0.5\",\"port\":22900,\"until\":" + later + "}",
            "{\"lent\":true,\"certificate\":CERT,\"address\":\"10.0.0.5,exec=sh\",\"port\":22900,\"until\":" + later + "}",
            "{\"lent\":true,\"certificate\":CERT,\"address\":\"10.0.0.5\",\"port\":0,\"until\":" + later + "}",
            "{\"lent\":true,\"certificate\":CERT,\"address\":\"10.0.0.5\",\"port\":22900,\"until\":1}",
            "{\"lent\":false}", "not even JSON",
            // An address that is another machine's, of version 4, and nothing else: not a name to be looked up, not this machine itself.
            good.replace("10.0.0.5", "tank.local").replace("TOLD", "{}"), good.replace("10.0.0.5", "127.0.0.1").replace("TOLD", "{}"), good.replace("10.0.0.5", "0.0.0.0").replace("TOLD", "{}"),
            good.replace("10.0.0.5", "localhost").replace("TOLD", "{}"),
            // No longer than was asked for: it would keep this end, and the place of whoever else asks here, for as long as it says.
            good.replace(Long.toString(later), Long.toString(tooLate)).replace("TOLD", "{}"), good.replace(Long.toString(later), Long.toString(Long.MAX_VALUE)).replace("TOLD", "{}"),
            // What its carrier tells this one's: a few short words, and nothing that a command could read as more.
            good.replace("TOLD", "{\"a\":\"1\",\"b\":\"1\",\"c\":\"1\",\"d\":\"1\",\"e\":\"1\",\"f\":\"1\",\"g\":\"1\",\"h\":\"1\",\"i\":\"1\"}"),
            good.replace("TOLD", "{\"Bus\":\"1-1\"}"), good.replace("TOLD", "{\"bus\":\"1-1; reboot\\\\\"}"), good.replace("TOLD", "{\"bus\":\"1-1'\"}"),
            good.replace("TOLD", "{\"bus\":\"" + "1".repeat(65) + "\"}"), good.replace("TOLD", "{\"bus\":1}"), good.replace("TOLD", "[\"bus\"]"), good.replace("TOLD", "{\"bus\":\"a\\u0000b\"}"))) {
            var real = LoanKeys.make(dir.resolve("lender"), "10.0.0.5");
            var said = answer.replace("CERT", LocalSocket.JSON.writeValueAsString(real.shown()));
            var asked = new ArrayList<Map<String, String>>();
            assertThatThrownBy(() -> d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> { asked.add(q); return said; })).as(answer).isInstanceOfAny(IllegalArgumentException.class, java.io.IOException.class);
            assertThat(asked).as(answer).hasSize(2);
            assertThat(asked.get(1)).as("told to take it back").isEqualTo(Map.of("close", ""));
            nothingIsLeft();
            real.remove();
        }
        assertThat(d.carrier.said).as("nothing was handed to what carries it").isEmpty();

        // And the same answer as it should be is taken, also with its time up to two minutes later than was asked for.
        var real = LoanKeys.make(dir.resolve("lender"), "10.0.0.5");
        var right = good.replace("CERT", LocalSocket.JSON.writeValueAsString(real.shown())).replace(Long.toString(later), Long.toString(d.clock.instant().plus(java.time.Duration.ofMinutes(61)).toEpochMilli())).replace("TOLD", "{\"bus\":\"1-1\"}");
        assertThat(d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> right).path("borrowed").asBoolean()).isTrue();
        assertThat(d.carrier.told).isEqualTo(Map.of("bus", "1-1"));
    }

    @Test
    void when_the_service_stops_while_a_loan_begins_it_is_ended_and_taken_back_once() throws Exception {
        d.carrier.holdsLend = new java.util.concurrent.CountDownLatch(1);
        var hers = LoanKeys.make(dir.resolve("hers"), "");
        var asked = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return d.desk.program.devices().open("usb:reader", d.kim, d.machineId(), hers.shown(), 60).toString(); } catch (Exception e) { return e.getMessage(); }
        });
        assertThat(d.carrier.lendReached.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        d.desk.program.devices().close();
        d.carrier.holdsLend.countDown();
        assertThat(asked.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("it is not lent now");
        nothingIsLeft();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
    }

    @Test
    void when_the_answer_is_lost_the_machine_that_lends_is_told_to_take_it_back_all_the_same() throws Exception {
        var asked = new ArrayList<Map<String, String>>();
        assertThatThrownBy(() -> d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> {
            asked.add(q);
            var there = d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString(); // it was let in there and lent
            if (q.containsKey("open")) throw new java.io.IOException("the answer did not come");
            return there;
        })).hasMessage("the answer did not come");
        assertThat(asked).hasSize(2);
        assertThat(asked.get(1)).isEqualTo(Map.of("close", ""));
        nothingIsLeft();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
    }

    @Test
    void when_the_service_stops_while_a_device_is_borrowed_it_is_ended_here_and_the_machine_that_lends_is_told() throws Exception {
        d.carrier.holdsBorrow = new java.util.concurrent.CountDownLatch(1);
        var asked = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return d.use("kid", "1111").toString(); } catch (Exception e) { return e.getMessage(); }
        });
        assertThat(d.carrier.borrowReached.await(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        d.desk.program.borrowed().close();
        d.carrier.holdsBorrow.countDown();
        assertThat(asked.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("this machine borrows nothing now");
        nothingIsLeft();
        assertThat(d.carrier.times("give up")).isEqualTo(1);
        assertThat(d.carrier.times("take back")).as("the machine that lends was told").isEqualTo(1);
    }

    @Test
    void when_what_carries_it_says_more_than_it_may_that_is_this_machines_fault_and_not_the_askers() throws Exception {
        d.carrier.lends = Devices.Carrier.Lent.atPort(PretendCarrier.AT, false, Map.of("bus", "1-1; reboot\\"));
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("this device cannot be lent now");
        nothingIsLeft();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
    }

    @Test
    void when_a_sort_has_nothing_that_carries_it() throws Exception {
        d.share("paper", "printer", "22901");
        d.desk.program.carriers.remove("printer");
        var sams = d.desk.says("sam", "me").path("person").asText();
        var keys = LoanKeys.make(dir.resolve("theirs"), "");
        assertThatThrownBy(() -> d.desk.program.devices().open("printer:paper", sams, d.machineId(), keys.shown(), 60)).hasMessage("this machine cannot lend that yet");
        assertThatThrownBy(() -> d.desk.says("sam", "use", "name", "paper", "pin", "2468")).hasMessage("this machine cannot borrow that yet");
        nothingIsLeft();
    }

    @Test
    void where_the_undoing_fails_too_the_device_counts_as_lent_until_a_look_has_it_back() throws Exception {
        d.desk.program.devices().look();
        d.way.fails = "OPENSSL-LISTEN";
        d.carrier.fails = "take back";
        d.carrier.leftOverFails = true;
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("this device cannot be lent now");
        d.way.fails = "";
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("it is in use");
        assertThat(d.desk.program.devices().isFree("usb:reader")).isFalse();
        d.carrier.fails = "";
        d.carrier.leftOverFails = false;
        d.desk.program.devices().look();
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).isTrue();
    }
}
