package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate.Verdict;
import org.wyrdsekai.hermod.AdmissionGate.Why;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** In 0.2.0 a captured request could be sent again, to any door, for as long as its sender had dared to write. */
class ARequestIsGoodOnceAndAtOneDoorTest {

    private final TestHouse house = new TestHouse();
    private final SigningKey desk = house.machine("desk");
    private final SigningKey box = house.machine("box");
    private final SigningKey me = house.owner();
    private final Offer offer = Offer.of(Offer.MODEL, "m");
    private final TestHouse.Lender lender = house.lender(box, offer);

    private static Task living(Duration d) {
        return new Task(Keys.randomId(), "inference.chat", Offer.MODEL, "", "none", "none", Map.of(), 1, d, List.of());
    }

    @Test
    void sent_twice() {
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        assertThat(lender.consider(r).verdict()).isEqualTo(Verdict.ADMIT);
        assertThat(lender.consider(r).why()).isEqualTo(Why.SEEN_BEFORE);
        for (int s = 0; s < 200; s++) { // until the end of its life and past it, there is no moment at which it is taken again
            house.clock.pass(Duration.ofSeconds(1));
            assertThat(lender.consider(r).verdict()).as("after %d seconds", s + 1).isEqualTo(Verdict.REFUSE);
        }
    }

    @Test
    void sent_to_another_door() {
        var other = house.lender(house.machine("other"), offer);
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        assertThat(other.consider(r).why()).isEqualTo(Why.NOT_FOR_US);
    }

    @Test
    void refused_as_busy_and_sent_again_by_somebody_else_when_it_is_free() {
        lender.offers.set(0, offer.in(OfferState.BUSY));
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        assertThat(lender.consider(r)).isEqualTo(new AdmissionGate.Decision(Verdict.QUEUE, Why.BUSY, "busy"));
        lender.offers.set(0, offer);
        assertThat(lender.consider(r).why()).isEqualTo(Why.SEEN_BEFORE);
    }

    @Test
    void a_distant_expiry() {
        assertThat(lender.consider(house.request(living(Duration.ofDays(3650)), me, desk, box, offer)).why()).isEqualTo(Why.BAD_TIME);
        assertThat(lender.consider(house.request(living(Duration.ofSeconds(121)), me, desk, box, offer)).why()).isEqualTo(Why.BAD_TIME);
        assertThat(lender.consider(house.request(living(Duration.ofSeconds(-1)), me, desk, box, offer)).why()).isEqualTo(Why.BAD_TIME);
        assertThat(lender.consider(house.request(living(Duration.ofSeconds(120)), me, desk, box, offer)).verdict()).isEqualTo(Verdict.ADMIT);
    }

    @Test
    void a_future_date() {
        var ahead = TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), me, desk, box.id(), offer.id(), house.clock.now.plusSeconds(31));
        assertThat(lender.consider(ahead).why()).isEqualTo(Why.BAD_TIME);
        var withinSlack = TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), me, desk, box.id(), offer.id(), house.clock.now.plusSeconds(30));
        assertThat(lender.consider(withinSlack).verdict()).isEqualTo(Verdict.ADMIT);
        for (int s = 0; s < 200; s++) {
            house.clock.pass(Duration.ofSeconds(1));
            assertThat(lender.consider(withinSlack).verdict()).as("after %d seconds", s + 1).isEqualTo(Verdict.REFUSE);
        }
    }

    @Test
    void sent_again_after_the_door_restarted() {
        var ahead = TaskEnvelope.seal(TestHouse.chat(), house.id(), me.id(), me, desk, box.id(), offer.id(), house.clock.now.plusSeconds(30));
        assertThat(lender.consider(ahead).verdict()).isEqualTo(Verdict.ADMIT);
        house.clock.pass(Duration.ofMillis(1));
        var restarted = house.justStarted(box, List.of(offer), new DoorLedger.InMemory()); // it remembers nothing
        for (int s = 0; s < 200; s++) {
            assertThat(restarted.consider(ahead).verdict()).as("after %d seconds", s).isEqualTo(Verdict.REFUSE);
            house.clock.pass(Duration.ofSeconds(1));
        }
        var fresh = house.request(TestHouse.chat(), me, desk, box, offer);
        assertThat(restarted.consider(fresh).verdict()).as("and new ones are taken").isEqualTo(Verdict.ADMIT);
    }

    /** Runs until it is cancelled, or ten seconds. */
    private static final class UntilCancelled implements TaskExecutor {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch stopped = new CountDownLatch(1);
        @Override public boolean handles(String t) { return true; }
        @Override public TaskResult execute(Job job) {
            started.countDown();
            job.onCancel(stopped::countDown);
            try { stopped.await(10, TimeUnit.SECONDS); } catch (InterruptedException ex) { throw new IllegalStateException(ex); }
            return job.isCancelled() ? TaskResult.fail("", "cancelled") : TaskResult.ok("", "ran to its end");
        }
    }

    @Test
    void cancelled_while_it_runs_and_only_by_the_machine_that_sent_it() throws Exception {
        var work = new UntilCancelled();
        var door = lender.door(work);
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        var answer = new AtomicReference<Reply>();
        var running = new Thread(() -> answer.set(door.answer(r)));
        running.start();
        assertThat(work.started.await(10, TimeUnit.SECONDS)).isTrue();

        var other = house.machine("other");
        assertThat(door.cancel(Cancel.of(r, SigningKey.generate(), house.clock.now))).as("a stranger").isFalse();
        var c = Cancel.of(r, other, house.clock.now);
        door.cancel(c); // genuine, about a request of its own by that id: not this one
        assertThat(door.cancel(new Cancel(c.version(), c.houseId(), c.envelopeId(), desk.id(), c.targetId(), c.signedAt(), c.signature()))).isFalse();
        assertThat(work.stopped.getCount()).as("still running").isEqualTo(1);

        assertThat(door.cancel(Cancel.of(r, desk, house.clock.now))).isTrue();
        running.join(10_000);
        assertThat(answer.get().ok()).isFalse();
        assertThat(answer.get().reason()).isEqualTo("cancelled");
    }

    @Test
    void cancelled_in_the_moment_between_being_let_in_and_running() {
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        var door = new AtomicReference<LocalDoor>();
        door.set(new LocalDoor(house.id(), box, new AdmissionGate() {
            @Override public Decision consider(TaskEnvelope e) {
                var d = lender.gate.consider(e);
                assertThat(door.get().cancel(Cancel.of(r, desk, house.clock.now))).isTrue();
                return d;
            }
            @Override public boolean accepts(Cancel c) { return lender.gate.accepts(c); }
        }, id -> Optional.of(offer), TestHouse.echo("ran all the same")));
        assertThat(door.get().answer(r).reason()).isEqualTo("cancelled");
    }

    @Test
    void and_a_job_that_is_already_cancelled_stops_whoever_asks_late() {
        var job = new Job(house.request(TestHouse.chat(), me, desk, box, offer), offer);
        job.stop("cancelled");
        var stopped = new java.util.concurrent.atomic.AtomicInteger();
        job.onCancel(stopped::incrementAndGet);
        job.stop("cancelled");
        assertThat(stopped.get()).isEqualTo(1);

        var other = new Job(job.request(), offer);
        other.onCancel(stopped::incrementAndGet);
        other.stop("cancelled");
        other.stop("cancelled");
        assertThat(stopped.get()).as("told once, however often it is cancelled").isEqualTo(2);
    }

    @Test
    void a_cancel_is_for_one_machine_and_for_now() {
        var other = house.lender(house.machine("other"), offer);
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        var c = Cancel.of(r, desk, house.clock.now);
        assertThat(other.gate.accepts(c)).as("at another machine").isFalse();
        house.clock.pass(Duration.ofSeconds(31));
        assertThat(lender.gate.accepts(c)).as("half a minute later").isFalse();
        assertThat(lender.gate.accepts(Cancel.of(r, desk, house.clock.now.plusSeconds(31)))).as("from the future").isFalse();
        assertThat(lender.gate.accepts(Cancel.of(r, desk, house.clock.now))).isTrue();
    }

    @Test
    void a_cancel_that_overtakes_its_request() {
        var r = house.request(TestHouse.chat(), me, desk, box, offer);
        assertThat(lender.gate.accepts(Cancel.of(r, desk, house.clock.now))).isTrue();
        assertThat(lender.consider(r).why()).isEqualTo(Why.SEEN_BEFORE);
    }
}
