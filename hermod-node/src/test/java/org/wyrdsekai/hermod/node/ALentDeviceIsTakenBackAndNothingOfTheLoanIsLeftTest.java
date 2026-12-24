package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A device that is lent comes back: when its time is over, when the grant ends, when somebody at the machine says
 * "mine", when the borrower gives it back, when the machine lends it no more or otherwise, and when the protected way
 * has died. Each time what carries it is told once to take it back, the way is stopped, and the keys of the loan are
 * gone from the disk.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ALentDeviceIsTakenBackAndNothingOfTheLoanIsLeftTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimHasTheReaderOfDesk() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    /** The lending end is ended: told once, its way stopped, its keys gone. */
    private void takenBackThere() throws Exception {
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
        assertThat(d.way.ends(true)).allSatisfy(e -> assertThat(e.process().isAlive()).isFalse());
        assertThat(LendingDesk.empty(d.lending())).as("no key of the loan is left there").isTrue();
    }

    /** And the borrowing end. */
    private void givenUpHere() throws Exception {
        assertThat(d.desk.program.borrowed().of(null)).isEmpty();
        assertThat(d.carrier.times("give up")).isEqualTo(1);
        assertThat(d.way.ends(false)).allSatisfy(e -> assertThat(e.process().isAlive()).isFalse());
        assertThat(LendingDesk.empty(d.borrowing())).as("no key of the loan is left here").isTrue();
    }

    @Test
    void when_its_time_is_over() throws Exception {
        var got = d.use("kid", "1111", "for", "30");
        assertThat(got.path("until").asLong()).isBetween(d.clock.instant().plus(Duration.ofMinutes(29)).toEpochMilli(), d.clock.instant().plus(Duration.ofMinutes(30)).toEpochMilli());
        d.pass(Duration.ofMinutes(29));
        d.look();
        assertThat(d.desk.program.devices().lent()).as("not before").isNotEmpty();
        assertThat(d.desk.program.borrowed().of(d.kim)).isNotEmpty();
        d.pass(Duration.ofMinutes(2));
        d.look();
        takenBackThere();
        givenUpHere();
    }

    @Test
    void when_the_grant_ends() throws Exception {
        d.desk.change("sam", "2468", "stop", "id", d.grant("usb:reader"));
        d.allow("Kim", "desk/reader", "for", "1h");
        d.use("kid", "1111"); // for two hours, longer than the grant
        d.pass(Duration.ofMinutes(59));
        d.look();
        assertThat(d.desk.program.devices().lent()).as("not before").isNotEmpty();
        d.pass(Duration.ofMinutes(4)); // a record lives two minutes longer than it says, for clocks that are not quite right
        d.look();
        takenBackThere();
        givenUpHere();
    }

    @Test
    void when_somebody_at_the_machine_says_mine() throws Exception {
        d.use("kid", "1111");
        d.desk.says("sam", "mine");
        d.look();
        takenBackThere();
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("it is not lent now");
        assertThat(d.carrier.times("lend")).as("and nothing is begun for her").isEqualTo(1);
        assertThat(d.desk.says("kid", "devices").path("lends").get(0).path("state").asText()).isEqualTo("not lent now");

        d.desk.says("sam", "mine", "release", "yes");
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).as("given back to the house, it is lent again").isTrue();
    }

    @Test
    void when_mine_was_said_for_a_while_that_is_over_it_is_lent_again() throws Exception {
        d.desk.says("sam", "mine", "minutes", "30");
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessageContaining("it is not lent now");
        d.pass(Duration.ofMinutes(31));
        // Until then it was announced as busy, and that it is over is seen within a second or two, as for a card.
        assertThat(DevicesRig.soon(() -> d.desk.says("kid", "status").toString().contains("\"what\":\"usb:reader\",\"state\":\"free\""))).isTrue();
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).isTrue();
    }

    @Test
    void when_the_borrower_gives_it_back() throws Exception {
        d.use("kid", "1111");
        assertThat(d.desk.says("kid", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).isTrue();
        takenBackThere();
        givenUpHere();
        // Said again, it is said to the machine that lends again, and nothing more happens.
        assertThat(d.desk.says("kid", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).isTrue();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
    }

    @Test
    void when_the_machine_lends_it_no_more() throws Exception {
        d.use("kid", "1111");
        assertThat(d.desk.says("sam", "share-device", "name", "reader", "not", "yes", "pin", "2468").path("text").asText()).isEqualTo("reader is not lent any more");
        takenBackThere();
        assertThat(d.desk.program.deviceThing("usb:reader")).isEmpty();
    }

    @Test
    void when_the_machine_lends_it_otherwise() throws Exception {
        d.use("kid", "1111");
        d.share("reader", "usb", "22901"); // another port: what waits at the first is the old loan's
        takenBackThere();
    }

    @Test
    void when_the_way_has_died_at_the_machine_that_lends() throws Exception {
        d.use("kid", "1111");
        d.way.last(true).process().destroyForcibly().waitFor();
        d.desk.program.devices().look();
        takenBackThere();
    }

    @Test
    void when_the_way_has_died_at_the_machine_that_borrows_that_end_is_ended_and_the_machine_that_lends_is_told() throws Exception {
        d.use("kid", "1111");
        d.way.last(false).process().destroyForcibly().waitFor();
        d.desk.program.borrowed().look();
        givenUpHere();
        takenBackThere(); // and not only when its time is over
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).isTrue();
    }

    @Test
    void when_its_time_is_over_at_the_borrowing_end_the_machine_that_lends_is_not_asked_anything() throws Exception {
        var asked = new java.util.ArrayList<java.util.Map<String, String>>();
        d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 30, q -> { asked.add(q); return d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString(); });
        d.pass(Duration.ofMinutes(31));
        d.desk.program.borrowed().look();
        givenUpHere();
        assertThat(asked).as("it ends there by itself").hasSize(1);
    }

    @Test
    void when_what_carries_it_here_cannot_give_it_up_the_way_and_the_keys_go_all_the_same() throws Exception {
        d.use("kid", "1111");
        d.carrier.fails = "give up";
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        givenUpHere();
        takenBackThere();
    }

    @Test
    void when_one_of_the_things_that_end_a_loan_fails_the_others_are_done_all_the_same() throws Exception {
        d.use("kid", "1111");
        d.carrier.fails = "take back";
        d.desk.says("sam", "share-device", "name", "reader", "not", "yes", "pin", "2468");
        takenBackThere();
        d.desk.program.devices().look();
        assertThat(d.carrier.times("take back")).as("and nothing is done twice").isEqualTo(1);
    }
}
