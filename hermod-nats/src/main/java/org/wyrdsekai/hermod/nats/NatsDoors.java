package org.wyrdsekai.hermod.nats;

import io.nats.client.Connection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.Cancel;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Requests and answers over NATS: one side answers this machine's own door, the other asks at any machine's. A machine
 * that cannot be reached or stays silent is no answer, and the asker tries the next one.
 */
public final class NatsDoors implements Function<String, Mesh.Door> {

    private static final Logger log = LoggerFactory.getLogger(NatsDoors.class);
    private static final long LOOK_AGAIN = Duration.ofSeconds(5).toNanos();

    private final Connection nats;
    private final HouseList list;
    private final SigningKey machineKey;
    private final Clock clock;
    private final Duration patience;
    private final Predicate<String> isThere;
    private static final int AT_ONCE = 64;
    /**
     * So many pieces of one answer are sent at most; what is written after them comes with the answer. A message
     * server of the house lets a machine send that many and the answer to where a request said, and nothing after.
     */
    public static final int MOST_PIECES = 10_000;
    /** Work may take minutes, and whoever comes meanwhile must hear "lent" and not wait. */
    private final ExecutorService work = new ThreadPoolExecutor(0, AT_ONCE, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
        var t = new Thread(r, "hermod-door");
        t.setDaemon(true);
        return t;
    }, new ThreadPoolExecutor.CallerRunsPolicy());

    /**
     * Doors over a NATS connection.
     *
     * @param nats       an open connection
     * @param list       the house list, to tell whose an answer is
     * @param machineKey this machine's key, to sign a cancel message
     * @param clock      this machine's clock
     * @param patience   how long to wait for an answer, the work included
     * @param isThere    whether a machine is there now: nobody goes on waiting for one that has gone
     */
    public NatsDoors(Connection nats, HouseList list, SigningKey machineKey, Clock clock, Duration patience, Predicate<String> isThere) {
        this.nats = nats;
        this.list = list;
        this.machineKey = machineKey;
        this.clock = clock;
        this.patience = patience;
        this.isThere = isThere;
    }

    /**
     * Doors over a NATS connection.
     *
     * @param nats       an open connection
     * @param list       the house list, to tell whose an answer is
     * @param machineKey this machine's key, to sign a cancel message
     * @param clock      this machine's clock
     * @param patience   how long to wait for an answer, the work included
     */
    public NatsDoors(Connection nats, HouseList list, SigningKey machineKey, Clock clock, Duration patience) {
        this(nats, list, machineKey, clock, patience, id -> true);
    }

    /**
     * Answer this machine's own door.
     *
     * @param ownDoor decides and runs
     */
    public void serve(LocalDoor ownDoor) {
        nats.createDispatcher(msg -> work.execute(() -> {
            // What is written of the answer goes where the answer will go, before it: to an asker who asked for pieces, and to no other.
            var to = msg.getReplyTo();
            long allowed = nats.getMaxPayload();
            var sent = new java.util.concurrent.atomic.AtomicInteger();
            var answer = DoorWire.answer(msg.getData(), ownDoor, to == null ? null : piece -> {
                if (sent.incrementAndGet() > MOST_PIECES || allowed > 0 && piece.length > allowed) return; // the whole answer is what counts
                try { nats.publish(to, piece); } catch (IllegalStateException | IllegalArgumentException e) { /* the answer will say what there is to say */ }
            }, allowed, r -> {
                try { return DoorWire.encodeReply(r).length; } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            });
            try {
                if (msg.getReplyTo() != null) {
                    if (allowed > 0 && answer.length > allowed) throw new IllegalArgumentException("the answer is larger than a message may be");
                    nats.publish(msg.getReplyTo(), answer);
                }
            } catch (IllegalStateException | IllegalArgumentException e) {
                log.debug("hermod: an answer could not be sent: {}", e.getMessage()); // the connection is gone, or a route allows less
            }
        })).subscribe(DoorWire.doorSubject(list.houseId(), machineKey.id()));
        // Its own dispatcher, and so its own thread: a request that runs must not keep its own cancel waiting.
        nats.createDispatcher(msg -> {
            try {
                ownDoor.cancel(DoorWire.decodeCancel(msg.getData()));
            } catch (IOException | IllegalArgumentException e) {
                log.debug("hermod: something that is not a cancel message was dropped");
            }
        }).subscribe(DoorWire.cancelSubject(list.houseId(), machineKey.id()));
        log.info("hermod: the door of {} is open", machineKey.id());
    }

    /**
     * Another machine's door.
     *
     * @param machineId the machine
     * @return a way to ask it
     */
    @Override
    public Mesh.Door apply(String machineId) {
        return new Mesh.Door() {
            @Override public Mesh.Knock knock(TaskEnvelope e) { return ask(machineId, e, null); }
            @Override public Mesh.Knock knock(TaskEnvelope e, java.util.function.Consumer<String> pieces) { return ask(machineId, e, pieces); }
        };
    }

    private Mesh.Knock ask(String machineId, TaskEnvelope e, java.util.function.Consumer<String> pieces) {
        var inbox = nats.createInbox();
        var answers = nats.subscribe(inbox);
        try {
            var encoded = DoorWire.encodeEnvelope(e);
            long allowed = nats.getMaxPayload();
            if (allowed > 0 && encoded.length > allowed) throw new Mesh.PayloadTooLarge(encoded.length, allowed);
            nats.publish(DoorWire.doorSubject(list.houseId(), machineId), inbox, encoded);
            var requestMark = e.mark();
            long until = System.nanoTime() + patience.toNanos();
            boolean others = false;
            long next = 0; // the number that the next piece has
            for (long left = patience.toNanos(); left > 0; left = until - System.nanoTime()) {
                var msg = answers.nextMessage(Duration.ofNanos(Math.min(left, LOOK_AGAIN)));
                if (msg == null) {
                    if (isThere.test(machineId)) continue;
                    return new Mesh.NoAnswer("it went away while it worked");
                }
                if (msg.isStatusMessage()) return new Mesh.NoAnswer("nobody is at its door");
                // Somebody else may answer first. That must neither be believed nor keep the real answer out.
                try {
                    var reply = DoorWire.decodeReply(msg.getData());
                    if (reply.answers(e, requestMark, list, clock.instant())) return new Mesh.Answered(reply);
                } catch (IOException | IllegalArgumentException notAReply) {
                    // like any other answer that is not its own
                }
                // A piece of the answer, if pieces were asked for: signed by that machine, for this request, and the next in turn.
                // Its own piece that is not the next is passed over: one that was read already and comes again, or one from
                // further on when one was lost on the way. So what is read is always the beginning of the answer, in order.
                // Anything else that says it is a piece is passed over as an answer from somebody else is.
                if (pieces != null) {
                    try {
                        var piece = DoorWire.decodePiece(msg.getData());
                        if (piece.continues(e, requestMark, next, list, clock.instant())) {
                            next++;
                            pieces.accept(piece.text());
                            continue;
                        }
                        if (piece.continues(e, requestMark, piece.number(), list, clock.instant())) continue;
                    } catch (IOException | IllegalArgumentException notAPiece) {
                        // like any other answer that is not its own
                    }
                }
                others = true;
            }
            cancel(machineId, e);
            return new Mesh.NoAnswer(others ? "it did not answer, and something else did" : "it did not answer");
        } catch (InterruptedException ex) {
            cancel(machineId, e);
            Thread.currentThread().interrupt();
            return new Mesh.NoAnswer("the asker stopped waiting");
        } catch (IOException | IllegalStateException | IllegalArgumentException ex) {
            return new Mesh.NoAnswer("it cannot be reached: " + ex.getMessage());
        } finally {
            if (answers.isActive()) answers.unsubscribe();
        }
    }

    /**
     * Tell a machine that a request is no longer wanted.
     *
     * @param machineId the machine
     * @param e         the request
     */
    public void cancel(String machineId, TaskEnvelope e) {
        try {
            nats.publish(DoorWire.cancelSubject(list.houseId(), machineId), DoorWire.encodeCancel(Cancel.of(e, machineKey, clock.instant())));
        } catch (IOException | IllegalStateException ex) {
            log.debug("hermod: a cancel message could not be sent: {}", ex.getMessage());
        }
    }
}
