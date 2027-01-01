package org.wyrdsekai.hermod.nats;

import io.nats.client.Nats;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.wyrdsekai.hermod.DoorLedger;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.Reply;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.TaskExecutor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two machines and an attacker on a NATS server. Skipped unless {@code HERMOD_TEST_NATS} holds its address, because
 * the build must not need one.
 */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_NATS", matches = ".+")
class OverARealMessageServerTest {

    private static final String URL = System.getenv("HERMOD_TEST_NATS");

    private final SmallHouse house = new SmallHouse();
    private final SmallHouse.Shifted clock = new SmallHouse.Shifted();

    private static Task chat(String prompt) { return Task.of("inference.chat", "model", "m", Map.of("prompt", prompt), 10); }

    private TaskEnvelope request() {
        return TaskEnvelope.seal(chat("x"), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
    }

    @Test
    void a_request_goes_there_and_its_answer_comes_back_past_somebody_who_answers_first() throws Exception {
        try (var a = Nats.connect(URL); var b = Nats.connect(URL); var evil = Nats.connect(URL);
             var box = new HermodService(new NatsGossip(b, house.list.houseId()), house.list, house.box, house.list.houseId(), List.of(house.offer), SmallHouse.echo("did "), new DoorLedger.InMemory(), clock);
             var desk = new HermodService(new NatsGossip(a, house.list.houseId()), house.list, house.desk, house.list.houseId(), List.of(), null, new DoorLedger.InMemory(), clock)) {
            clock.by = Duration.ofMinutes(1);
            var thief = SigningKey.generate();
            evil.createDispatcher(m -> {
                try {
                    var e = DoorWire.decodeEnvelope(m.getData());
                    evil.publish(m.getReplyTo(), "junk".getBytes());
                    evil.publish(m.getReplyTo(), DoorWire.encodeReply(Reply.done(e, thief, TaskExecutor.TaskResult.ok("", "a lie"))));
                    evil.flush(Duration.ofSeconds(1));
                } catch (Exception ex) { throw new IllegalStateException(ex); }
            }).subscribe(DoorWire.doorSubject(house.list.houseId(), "*"));
            evil.flush(Duration.ofSeconds(1));
            var slow = new TaskExecutor() {
                @Override public boolean handles(String t) { return true; }
                @Override public TaskResult execute(Job j) {
                    try { Thread.sleep(300); } catch (InterruptedException ex) { throw new IllegalStateException(ex); }
                    return TaskResult.ok("", "the truth");
                }
            };
            var slowBox = new HermodService(new SmallHouse.Loop(), house.list, house.box, house.list.houseId(), List.of(house.offer), slow, new DoorLedger.InMemory(), clock);
            clock.by = Duration.ofMinutes(2);
            new NatsDoors(b, house.list, house.box, clock, Duration.ofSeconds(5)).serve(slowBox.door());
            b.flush(Duration.ofSeconds(1));
            desk.remoteDoors(new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(5)));
            desk.start();
            Thread.sleep(200);
            box.start();
            Thread.sleep(500);
            var r = desk.mesh(house.me.id(), house.me).submit(chat("this"));
            assertThat(r.error()).isEmpty();
            assertThat(r.output()).isEqualTo("the truth");
        }
    }

    private static Task inPieces(String prompt) { return Task.of("inference.chat", "model", "m", Map.of("prompt", prompt, org.wyrdsekai.hermod.Protocol.PIECES, "yes"), 10); }


    @Test
    void the_pieces_of_an_answer_come_in_order_before_it_and_what_somebody_else_sends_as_one_is_not_read() throws Exception {
        try (var a = Nats.connect(URL); var b = Nats.connect(URL); var evil = Nats.connect(URL)) {
            var writes = new TaskExecutor() {
                @Override public boolean handles(String t) { return true; }
                @Override public TaskResult execute(Job j) {
                    for (var word : List.of("the ", "truth, ", "in ", "pieces")) {
                        j.piece(word);
                        try { Thread.sleep(150); } catch (InterruptedException ex) { throw new IllegalStateException(ex); }
                    }
                    return TaskResult.ok("", "the truth, in pieces" + (j.wantsPieces() ? "" : " (whole)"));
                }
            };
            // Somebody who hears every request and can send to where its answer goes: a stranger's piece, a piece signed
            // by another machine of the house, and words of its own under a real piece's signature.
            var thief = SigningKey.generate();
            evil.createDispatcher(m -> {
                try {
                    var e = DoorWire.decodeEnvelope(m.getData());
                    evil.publish(m.getReplyTo(), DoorWire.encodePiece(org.wyrdsekai.hermod.Piece.of(e, thief, 0, "a stranger's lie, ")));
                    var others = org.wyrdsekai.hermod.Piece.of(e, house.desk, 0, "another machine's lie, ");
                    evil.publish(m.getReplyTo(), DoorWire.encodePiece(others));
                    evil.publish(m.getReplyTo(), DoorWire.encodePiece(new org.wyrdsekai.hermod.Piece(others.version(), others.houseId(), others.answersTo(), house.box.id(), 0, others.text(), others.signature())));
                    evil.flush(Duration.ofSeconds(1));
                } catch (Exception ex) { throw new IllegalStateException(ex); }
            }).subscribe(DoorWire.doorSubject(house.list.houseId(), "*"));
            evil.flush(Duration.ofSeconds(1));
            var box = new HermodService(new SmallHouse.Loop(), house.list, house.box, house.list.houseId(), List.of(house.offer), writes, new DoorLedger.InMemory(), clock);
            clock.by = Duration.ofMinutes(2);
            new NatsDoors(b, house.list, house.box, clock, Duration.ofSeconds(5)).serve(box.door());
            b.flush(Duration.ofSeconds(1));
            var doors = new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(5));
            var read = new java.util.concurrent.CopyOnWriteArrayList<String>();
            var at = new java.util.concurrent.CopyOnWriteArrayList<Long>();
            var request = TaskEnvelope.seal(inPieces("x"), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
            var k = doors.apply(house.box.id()).knock(request, piece -> { read.add(piece); at.add(System.nanoTime()); });
            long done = System.nanoTime();
            assertThat(k).isInstanceOf(Mesh.Answered.class);
            assertThat(((Mesh.Answered) k).reply().answers(request, house.list, clock.instant())).isTrue();
            assertThat(((Mesh.Answered) k).reply().output()).isEqualTo("the truth, in pieces");
            assertThat(read).as("the machine's own pieces, in order, and nobody else's").containsExactly("the ", "truth, ", "in ", "pieces");
            assertThat(done - at.get(0)).as("the first was read while the rest was still being written").isGreaterThan(Duration.ofMillis(300).toNanos());

            // Whoever does not ask for pieces is sent none: neither by asking without the word, nor by only listening.
            read.clear();
            var plain = TaskEnvelope.seal(chat("x"), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
            assertThat(((Mesh.Answered) doors.apply(house.box.id()).knock(plain, read::add)).reply().output()).isEqualTo("the truth, in pieces (whole)");
            var unheard = TaskEnvelope.seal(inPieces("x"), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
            assertThat(((Mesh.Answered) doors.apply(house.box.id()).knock(unheard)).reply().output()).as("asked for, and nobody reads them: the answer is as whole as ever").isEqualTo("the truth, in pieces");
            assertThat(read).isEmpty();
        }
    }

    @Test
    void only_the_next_piece_is_read_whatever_comes_again_or_too_early_and_the_answer_still_counts() throws Exception {
        try (var a = Nats.connect(URL); var b = Nats.connect(URL)) {
            clock.by = Duration.ofMinutes(2);
            // On the way one piece arrives twice, as when somebody sends a real one again; one comes before its turn and is not sent again; and the last is lost.
            b.createDispatcher(m -> {
                try {
                    var e = DoorWire.decodeEnvelope(m.getData());
                    for (int n : new int[] {0, 0, 1, 3, 2, 2}) b.publish(m.getReplyTo(), DoorWire.encodePiece(org.wyrdsekai.hermod.Piece.of(e, house.box, n, "piece " + n + " ")));
                    b.publish(m.getReplyTo(), DoorWire.encodeReply(Reply.done(e, house.box, TaskExecutor.TaskResult.ok("", "piece 0 piece 1 piece 2 piece 3 piece 4 "))));
                } catch (Exception ex) { throw new IllegalStateException(ex); }
            }).subscribe(DoorWire.doorSubject(house.list.houseId(), house.box.id()));
            b.flush(Duration.ofSeconds(1));
            var read = new java.util.concurrent.CopyOnWriteArrayList<String>();
            var request = TaskEnvelope.seal(inPieces("x"), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
            var k = new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(5)).apply(house.box.id()).knock(request, read::add);
            assertThat(read).as("each once and in its turn: what is read is the beginning of the answer, and nothing after a piece that never came in its turn").containsExactly("piece 0 ", "piece 1 ", "piece 2 ");
            assertThat(((Mesh.Answered) k).reply().output()).isEqualTo("piece 0 piece 1 piece 2 piece 3 piece 4 ");
        }
    }

    /** The library example of README.md, as it stands there. Change both or neither. */
    @Test
    void the_example_in_the_readme() throws Exception {
        byte[] housePublicKey = house.key.publicKey();
        var records = RecordWire.decode(RecordWire.encode(house.list.records(Instant.now())));
        var machineKey = house.desk;
        var personKey = house.me;
        var personId = house.me.id();
        this.clock.by = Duration.ofSeconds(-40); // the box opened its door a while ago
        try (var b = Nats.connect(URL);
             var box = new HermodService(new NatsGossip(b, house.list.houseId()), house.list, house.box, house.list.houseId(), List.of(Offer.of(Offer.MODEL, "default")),
                 SmallHouse.echo("did "), new DoorLedger.InMemory(), this.clock)) {
            new NatsDoors(b, house.list, house.box, this.clock, Duration.ofSeconds(5)).serve(box.door());
            this.clock.by = Duration.ZERO;

            var clock = Clock.systemUTC();
            var list = new HouseList(housePublicKey);
            records.forEach(r -> list.add(r, clock.instant()));

            var nats = Nats.connect(URL);
            var service = new HermodService(new NatsGossip(nats, list.houseId()), list, machineKey, list.houseId(),
                List.of(), null,
                new DoorLedger.InMemory(), clock);
            service.remoteDoors(new NatsDoors(nats, list, machineKey, clock, Duration.ofSeconds(150)));
            service.start();

            Thread.sleep(300);
            box.start();
            Thread.sleep(300); // until the box is heard
            var task = Task.of("inference.chat", Offer.MODEL, "default",
                Map.of("prompt", "hello"), 256);
            var result = service.mesh(personId, personKey).submit(task);
            assertThat(result.error()).isEmpty();
            assertThat(result.output()).isEqualTo("did hello");
            service.close();
            nats.close();
        }
    }

    @Test
    void a_request_too_large_for_the_connected_carrier_fails_before_it_is_sent() throws Exception {
        try (var a = Nats.connect(URL)) {
            long allowed = a.getMaxPayload();
            var e = TaskEnvelope.seal(chat("x".repeat((int) Math.min(Carriers.LARGEST_MESSAGE + 1, allowed + 1))), house.list.houseId(), house.me.id(), house.me,
                house.desk, house.box.id(), house.offer.id(), clock.instant());
            var encoded = DoorWire.encodeEnvelope(e);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(1)).apply(house.box.id()).knock(e))
                .isInstanceOfSatisfying(Mesh.PayloadTooLarge.class, tooLarge -> {
                    assertThat(tooLarge.bytes).isEqualTo(encoded.length);
                    assertThat(tooLarge.allowed).isEqualTo(allowed);
                    assertThat(tooLarge.getMessage()).contains("upgrade every carrier");
                });
        }
    }

    @Test
    void a_large_stream_hashes_its_request_once_for_all_its_pieces_and_the_answer() throws Exception {
        var work = new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) {
                for (int i = 0; i < 20; i++) j.piece("piece " + i + " ");
                return TaskResult.ok(j.request().envelopeId(), "whole", 7);
            }
        };
        try (var a = Nats.connect(URL); var b = Nats.connect(URL)) {
            var box = new HermodService(new SmallHouse.Loop(), house.list, house.box, house.list.houseId(), List.of(house.offer), work, new DoorLedger.InMemory(), clock);
            clock.by = Duration.ofMinutes(1);
            new NatsDoors(b, house.list, house.box, clock, Duration.ofSeconds(5)).serve(box.door());
            b.flush(Duration.ofSeconds(1));
            var request = TaskEnvelope.seal(inPieces("x".repeat(2_000_000)), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
            var read = new java.util.concurrent.CopyOnWriteArrayList<String>();
            long before = org.wyrdsekai.hermod.Keys.largeHashes();
            var k = new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(5)).apply(house.box.id()).knock(request, read::add);
            long hashes = org.wyrdsekai.hermod.Keys.largeHashes() - before;
            assertThat(k).isInstanceOf(Mesh.Answered.class);
            assertThat(read).hasSize(20).first().isEqualTo("piece 0 ");
            assertThat(((Mesh.Answered) k).reply().answers(request, house.list, clock.instant())).isTrue();
            assertThat(hashes).as("cached mark avoids per-piece rehashing of 20 pieces").isLessThanOrEqualTo(4);
            assertThat(DoorWire.encodeEnvelope(request).length).isGreaterThan(2_000_000);
        }
    }

    @Test
    void an_oversized_answer_is_a_prompt_signed_failure_not_a_timeout() throws Exception {
        try (var a = Nats.connect(URL); var b = Nats.connect(URL)) {
            int tooBig = (int) Math.min(Carriers.LARGEST_MESSAGE + 1, a.getMaxPayload() + 1);
            var work = new TaskExecutor() {
                @Override public boolean handles(String t) { return true; }
                @Override public TaskResult execute(Job j) { return TaskResult.ok(j.request().envelopeId(), "x".repeat(tooBig), 7); }
            };
            var box = new HermodService(new SmallHouse.Loop(), house.list, house.box, house.list.houseId(), List.of(house.offer), work, new DoorLedger.InMemory(), clock);
            clock.by = Duration.ofMinutes(1);
            new NatsDoors(b, house.list, house.box, clock, Duration.ofSeconds(5)).serve(box.door());
            b.flush(Duration.ofSeconds(1));
            var request = TaskEnvelope.seal(chat("x"), house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), clock.instant());
            var k = new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(5)).apply(house.box.id()).knock(request);
            assertThat(k).isInstanceOf(Mesh.Answered.class);
            var reply = ((Mesh.Answered) k).reply();
            assertThat(reply.answers(request, house.list, clock.instant())).isTrue();
            assertThat(reply.admitted()).isTrue();
            assertThat(reply.ok()).isFalse();
            assertThat(reply.output()).isEmpty();
            assertThat(reply.reason()).isEqualTo("the answer is too large for the carrier; ask for less");
        }
    }

    @Test
    void nobody_at_the_door_is_known_at_once() throws Exception {
        try (var a = Nats.connect(URL)) {
            var began = System.nanoTime();
            var k = new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(20)).apply(house.box.id()).knock(request());
            assertThat(k).isEqualTo(new Mesh.NoAnswer("nobody is at its door"));
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void an_asker_who_stops_waiting_stops_the_work() throws Exception {
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var executor = new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) {
                started.countDown();
                j.onCancel(cancelled::countDown);
                try { cancelled.await(20, TimeUnit.SECONDS); } catch (InterruptedException ex) { throw new IllegalStateException(ex); }
                return TaskResult.fail("", "cancelled");
            }
        };
        try (var a = Nats.connect(URL); var b = Nats.connect(URL)) {
            var box = new HermodService(new SmallHouse.Loop(), house.list, house.box, house.list.houseId(), List.of(house.offer), executor, new DoorLedger.InMemory(), clock);
            clock.by = Duration.ofMinutes(1);
            new NatsDoors(b, house.list, house.box, clock, Duration.ofSeconds(5)).serve(box.door());
            b.flush(Duration.ofSeconds(1));
            for (var junk : List.of("null", "", "{}")) a.publish(DoorWire.cancelSubject(house.list.houseId(), house.box.id()), junk.getBytes());
            var k = new NatsDoors(a, house.list, house.desk, clock, Duration.ofSeconds(1)).apply(house.box.id()).knock(request());
            assertThat(k).isEqualTo(new Mesh.NoAnswer("it did not answer"));
            assertThat(started.getCount()).isZero();
            assertThat(cancelled.await(5, TimeUnit.SECONDS)).as("while the door's own thread was still running it").isTrue();
        }
    }
}
