package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Nothing tells the borrowing end when the machine that lends took the device back: somebody there said "mine", or its
 * time there was over first. A way that waits for many connections does not end by itself then. So every thirty
 * seconds the borrowing end asks that machine how the device is; where it says that it does not lend it to this loan
 * any more, this end is ended too, and that machine is not told again. A machine that lends and is not heard changes
 * nothing.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheBorrowingEndLearnsThatTheMachineThatLendsTookItBackTest {

    @TempDir Path dir;
    private LendingDesk d;
    /** What the borrowing end asked the machine that lends, besides the first time. */
    private final List<Map<String, String>> asked = new ArrayList<>();

    @BeforeEach
    void kimMayHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    /** Kim borrows the reader through a door that answers as the machine that lends would, or as this says. */
    private void borrow(java.util.function.Function<Map<String, String>, String> otherwise) throws Exception {
        d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> {
            if (q.containsKey("open") || q.containsKey("close")) return d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString();
            asked.add(q);
            var said = otherwise.apply(q);
            if (said == null) throw new IOException("nobody answered");
            return said;
        });
    }

    private String asTheLenderSays(Map<String, String> q) {
        try { return d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString(); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    @Test
    void when_somebody_at_the_machine_that_lends_said_mine_this_end_ends_within_half_a_minute_and_that_machine_is_not_told_again() throws Exception {
        borrow(this::asTheLenderSays);
        d.desk.says("sam", "mine");
        d.desk.program.devices().look();
        assertThat(d.desk.program.devices().lent()).as("taken back there").isEmpty();
        var way = d.way.last(false).process();
        assertThat(way.isAlive()).as("and nothing here has noticed").isTrue();

        d.clock.pass(Duration.ofSeconds(20));
        d.desk.program.borrowed().look();
        assertThat(asked).as("not asked before half a minute").isEmpty();
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);

        d.clock.pass(Duration.ofSeconds(11));
        d.desk.program.borrowed().look();
        // The service looks by itself too, every few seconds: whichever look asked, it was asked once, and this end ends.
        assertThat(DevicesRig.soon(() -> d.desk.program.borrowed().of(d.kim).isEmpty())).as("ended here").isTrue();
        assertThat(asked).containsExactly(Map.of());
        assertThat(way.isAlive()).isFalse();
        assertThat(d.carrier.times("give up")).isEqualTo(1);
        assertThat(LendingDesk.empty(d.borrowing())).isTrue();
        assertThat(d.carrier.times("take back")).as("and that machine was not asked to take back what it took back already").isEqualTo(1);
    }

    @Test
    void while_it_is_lent_to_this_loan_nothing_changes_and_it_is_asked_once_in_half_a_minute() throws Exception {
        borrow(this::asTheLenderSays);
        for (int i = 0; i < 12; i++) {
            d.clock.pass(Duration.ofSeconds(5));
            d.desk.program.borrowed().look();
        }
        assertThat(asked).hasSize(2);
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);
        assertThat(d.carrier.times("give up")).isZero();
    }

    @Test
    void a_machine_that_lends_and_is_not_heard_or_not_understood_changes_nothing() throws Exception {
        for (var said : new String[]{null, "not even JSON", "{}", "{\"lent\":\"no\"}", "[false]", "{\"lent\":true}", "{\"lent\":true,\"certificate\":\"-----BEGIN CERTIFICATE-----\\nAAAA\\n-----END CERTIFICATE-----\"}"}) {
            asked.clear();
            borrow(q -> said);
            d.clock.pass(Duration.ofSeconds(31));
            d.desk.program.borrowed().look();
            assertThat(asked).as(String.valueOf(said)).hasSize(1);
            assertThat(d.desk.program.borrowed().of(d.kim)).as(String.valueOf(said)).hasSize(1);
            d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        }
    }

    @Test
    void where_it_is_lent_to_the_same_person_at_another_loan_this_one_ends_all_the_same() throws Exception {
        var another = LoanKeys.make(dir.resolve("another"), "10.0.0.5");
        borrow(q -> "{\"lent\":true,\"certificate\":" + com.fasterxml.jackson.databind.node.TextNode.valueOf(shown(another)) + "}");
        d.clock.pass(Duration.ofSeconds(31));
        d.desk.program.borrowed().look();
        assertThat(DevicesRig.soon(() -> d.desk.program.borrowed().of(d.kim).isEmpty())).isTrue();
        assertThat(d.carrier.times("give up")).isEqualTo(1);
    }

    @Test
    void where_it_answers_with_the_certificate_of_this_loan_it_goes_on() throws Exception {
        borrow(this::asTheLenderSays);
        d.clock.pass(Duration.ofSeconds(31));
        d.desk.program.borrowed().look();
        assertThat(asked).hasSize(1);
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);
    }

    @Test
    void a_machine_that_lends_and_does_not_answer_is_not_asked_again_until_it_has() throws Exception {
        var answers = new java.util.concurrent.CountDownLatch(1);
        borrow(q -> {
            try { answers.await(30, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return null;
        });
        d.clock.pass(Duration.ofSeconds(31));
        var first = java.util.concurrent.CompletableFuture.runAsync(() -> d.desk.program.borrowed().look()); // it waits a while for the answer, and then no more
        assertThat(DevicesRig.soon(() -> asked.size() == 1)).isTrue();
        for (int i = 0; i < 4; i++) {
            d.clock.pass(Duration.ofSeconds(31));
            d.desk.program.borrowed().look();
        }
        assertThat(asked).as("one asking at a time, however long it waits: no more of them pile up").hasSize(1);
        answers.countDown();
        first.get(30, java.util.concurrent.TimeUnit.SECONDS);
        d.clock.pass(Duration.ofSeconds(31));
        d.desk.program.borrowed().look();
        assertThat(DevicesRig.soon(() -> asked.size() >= 2)).as("once it has answered, it is asked again").isTrue();
        assertThat(d.desk.program.borrowed().of(d.kim)).as("and what is not heard changes nothing").hasSize(1);
    }

    private static String shown(LoanKeys k) { try { return k.shown(); } catch (IOException e) { throw new IllegalStateException(e); } }
}
