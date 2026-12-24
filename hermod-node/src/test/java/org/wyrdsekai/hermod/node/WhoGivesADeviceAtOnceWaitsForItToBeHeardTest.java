package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A machine that was told to lend a device starts again, is not heard for some seconds, and says only then what it
 * lends. Whoever types {@code hermod allow} at once was told that the machine "is not heard now", or that it "is not
 * heard to lend" the device, and had to type the same again. That is what happened on real machines, with a camera, a
 * microphone, speakers and a screen alike. Now the command waits for those two refusals to pass, says once why, and
 * no longer than its time.
 */
@Timeout(30)
class WhoGivesADeviceAtOnceWaitsForItToBeHeardTest {

    private long before;

    @BeforeEach
    void aShortTime() { before = Sending.hearsWithin; Sending.hearsWithin = 600; }

    @AfterEach
    void asItWas() { Sending.hearsWithin = before; }

    private static IllegalArgumentException notHeard() { return new IllegalArgumentException("tank" + Words.NOT_HEARD + "'bigscreen'"); }

    @Test
    void the_refusals_that_are_waited_for_are_the_ones_that_the_house_says() {
        // The words are the house's own, and other tests hold them in what it really answers.
        assertThat(Words.NOT_HEARD).isEqualTo(" is not heard to lend a device called ");
        assertThat(Words.NOT_HEARD_NOW).isEqualTo(" is not heard now, so it cannot be asked what is called ");
    }

    @Test
    void a_machine_that_starts_again_after_it_was_told_to_lend_is_waited_for_too() throws Exception {
        // What a real machine answered at once after 'hermod lend': first that it is not heard, then nothing for a while, then yes.
        var asked = new AtomicInteger();
        var said = new ArrayList<String>();
        JsonNode plan = LocalSocket.JSON.createObjectNode().put("plan", "p2");
        var got = Sending.whenHeard(said::add, (what, args) -> {
            int n = asked.incrementAndGet();
            if (n == 1) throw new IllegalArgumentException("tank" + Words.NOT_HEARD_NOW + "'eye' there; try again when it is on");
            if (n == 2) throw notHeard();
            return plan;
        }, "plan", Map.of("change", "allow"));
        assertThat(got).isSameAs(plan);
        assertThat(asked.get()).isEqualTo(3);
        assertThat(said).containsExactly(Sending.WAITS_TO_HEAR);
    }

    @Test
    void a_machine_that_stays_unheard_is_refused_in_the_house_own_words_when_the_time_is_over() {
        var said = new ArrayList<String>();
        long began = System.nanoTime();
        assertThatThrownBy(() -> Sending.whenHeard(said::add, (what, args) -> { throw new IllegalArgumentException("tank" + Words.NOT_HEARD_NOW + "'eye' there; try again when it is on"); }, "plan", Map.of()))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("tank is not heard now, so it cannot be asked what is called 'eye' there; try again when it is on");
        assertThat(said).containsExactly(Sending.WAITS_TO_HEAR);
        assertThat((System.nanoTime() - began) / 1_000_000).isBetween(550L, 5_000L); // the whole time, and not much more
    }

    @Test
    void a_device_that_is_heard_a_moment_later_is_given_and_why_it_took_is_said_once() throws Exception {
        var asked = new AtomicInteger();
        var said = new ArrayList<String>();
        JsonNode plan = LocalSocket.JSON.createObjectNode().put("plan", "p1");
        var got = Sending.whenHeard(said::add, (what, args) -> {
            if (asked.incrementAndGet() < 3) throw notHeard();
            return plan;
        }, "plan", Map.of("change", "allow"));
        assertThat(got).isSameAs(plan);
        assertThat(asked.get()).isEqualTo(3);
        assertThat(said).containsExactly(Sending.WAITS_TO_HEAR);
    }

    @Test
    void one_that_is_heard_at_once_waits_for_nothing_and_says_nothing() throws Exception {
        var said = new ArrayList<String>();
        JsonNode plan = LocalSocket.JSON.createObjectNode();
        long began = System.nanoTime();
        assertThat(Sending.whenHeard(said::add, (what, args) -> plan, "plan", Map.of())).isSameAs(plan);
        assertThat(said).isEmpty();
        assertThat(System.nanoTime() - began).isLessThan(500_000_000L);
    }

    @Test
    void one_that_is_never_heard_is_refused_in_the_house_own_words_when_the_time_is_over() {
        var asked = new AtomicInteger();
        var said = new ArrayList<String>();
        long began = System.nanoTime();
        assertThatThrownBy(() -> Sending.whenHeard(said::add, (what, args) -> { asked.incrementAndGet(); throw notHeard(); }, "plan", Map.of()))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("tank is not heard to lend a device called 'bigscreen'");
        assertThat(asked.get()).isGreaterThan(1);
        assertThat(said).containsExactly(Sending.WAITS_TO_HEAR);
        long took = (System.nanoTime() - began) / 1_000_000;
        assertThat(took).isBetween(100L, 450L); // a quarter of the time: a name typed wrongly is not waited for as long as a machine
    }

    @Test
    void any_other_refusal_stands_at_once_and_is_asked_once() {
        var asked = new AtomicInteger();
        var said = new ArrayList<String>();
        for (var other : List.of("Kim is not somebody of this house", "tank is not heard at all", "")) {
            asked.set(0);
            assertThatThrownBy(() -> Sending.whenHeard(said::add, (what, args) -> { asked.incrementAndGet(); throw new IllegalArgumentException(other); }, "plan", Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(other);
            assertThat(asked.get()).isEqualTo(1);
        }
        assertThat(said).isEmpty();
    }

    @Test
    void a_refusal_without_words_is_not_waited_for() {
        assertThatThrownBy(() -> Sending.whenHeard(s -> { }, (what, args) -> { throw new IllegalArgumentException((String) null); }, "plan", Map.of()))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
