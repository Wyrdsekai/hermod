package org.wyrdsekai.hermod;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** This machine's own door: the gate decides, the executor runs, and every answer is signed with the machine's key. */
public final class LocalDoor implements Mesh.Door {

    /** What an asker is told whose work was stopped because the house wants the offer. They may ask elsewhere. */
    public static final String WANTED_BACK = "the house wants it back";

    /**
     * Work that this machine is doing for somebody.
     *
     * @param offer  what does it
     * @param notice how long it may go on when the house wants the offer back
     * @param job    the work
     */
    public record Underway(Offer offer, Duration notice, Job job) {
        /** Stop it: its time is over. Whoever asked is told that the house wants the offer back. */
        public void stop() { job.stop(WANTED_BACK); }
    }

    private final String houseId;
    private final SigningKey machineKey;
    private final AdmissionGate gate;
    private final Function<String, Optional<Offer>> ownOffers;
    private final TaskExecutor executor;
    private final Map<String, Job> running = new HashMap<>();
    /** Genuine cancel messages for which nothing was running, in case the request is just being let in. */
    private final Map<String, Instant> early = new HashMap<>();

    /**
     * A door.
     *
     * @param houseId    the house
     * @param machineKey this machine's key
     * @param gate       decides
     * @param ownOffers  this machine's offers as they are now, by id
     * @param executor   runs what was admitted; null for a machine that only uses the pool
     */
    public LocalDoor(String houseId, SigningKey machineKey, AdmissionGate gate, Function<String, Optional<Offer>> ownOffers, TaskExecutor executor) {
        this.houseId = houseId;
        this.machineKey = machineKey;
        this.gate = gate;
        this.ownOffers = ownOffers;
        this.executor = executor;
    }

    @Override
    public Mesh.Knock knock(TaskEnvelope e) { return new Mesh.Answered(answer(e)); }

    /** Asked on this machine itself: the pieces are handed over as they are, and nobody stands between who could change them. */
    @Override
    public Mesh.Knock knock(TaskEnvelope e, java.util.function.Consumer<String> pieces) { return new Mesh.Answered(answer(e, p -> pieces.accept(p.text()))); }

    /**
     * Decide on a request, run it if it is admitted, and sign the answer.
     *
     * @param e the request
     * @return the signed answer
     */
    public Reply answer(TaskEnvelope e) { return answer(e, null); }

    /**
     * An answer no larger than the transport allowance, with the executor's actual use still settled at this door.
     * The allowance is only a backstop; the model itself has a tighter bound.
     *
     * @param e              the request
     * @param largestEncoded maximum encoded answer size in bytes, or {@code <= 0} for unbounded
     * @param encodedSize    measures the encoded wire size of a reply
     * @return the signed answer
     */
    public Reply answer(TaskEnvelope e, long largestEncoded, java.util.function.ToLongFunction<Reply> encodedSize) {
        return answer(e, null, largestEncoded, encodedSize);
    }

    /**
     * Answer a request, and send what is written of the answer as it comes, if the request asks for that and the work
     * says it. Each piece is signed by this machine and numbered. The answer comes after the last of them.
     *
     * @param e    the request
     * @param send carries a piece to the asker; nothing when there is no way to
     * @return the signed answer
     */
    public Reply answer(TaskEnvelope e, java.util.function.Consumer<Piece> send) { return answer(e, send, 0, null); }

    /**
     * The same, with streaming pieces and a bound on the encoded whole answer.
     *
     * @param e              the request
     * @param send           carries a piece to the asker; nothing when there is no way to
     * @param largestEncoded maximum encoded answer size in bytes, or {@code <= 0} for unbounded
     * @param encodedSize    measures the encoded wire size of a reply
     * @return the signed answer
     */
    public Reply answer(TaskEnvelope e, java.util.function.Consumer<Piece> send, long largestEncoded, java.util.function.ToLongFunction<Reply> encodedSize) {
        var decision = gate.consider(e);
        // Whoever sends a copy of a request must not get an answer that its real sender would believe.
        if (decision.why() == AdmissionGate.Why.SEEN_BEFORE) return Reply.toNobody(houseId, machineKey, decision.reason());
        if (decision.verdict() != AdmissionGate.Verdict.ADMIT) return Reply.refused(e, machineKey, decision.reason());
        var name = nameOf(e.machineId(), e.envelopeId());
        var requestMark = e.mark();
        long tokens = 0;
        try {
            var offer = ownOffers.apply(e.offerId());
            if (offer.isEmpty() || executor == null || !executor.handles(e.taskType())) {
                return Reply.refused(e, machineKey, "this machine does not do that kind of task");
            }
            var numbers = new java.util.concurrent.atomic.AtomicLong();
            // One after the other, and numbered in that order: whatever writes the answer may do so from more than one thread.
            java.util.function.Consumer<String> pieces = send == null || !e.params().containsKey(Protocol.PIECES) ? null
                : text -> { synchronized (numbers) { send.accept(Piece.of(e, requestMark, machineKey, numbers.getAndIncrement(), text)); } };
            var job = new Job(e, offer.get(), pieces);
            boolean cancelled;
            synchronized (running) {
                running.put(name, job);
                cancelled = early.remove(name) != null;
            }
            if (cancelled) return Reply.done(e, machineKey, TaskExecutor.TaskResult.fail(e.envelopeId(), "cancelled"));
            tokens = -1;
            var result = executor.execute(job);
            tokens = result.tokens();
            var reply = Reply.done(e, requestMark, machineKey, result.ok() || job.why().isEmpty() ? result : TaskExecutor.TaskResult.fail(e.envelopeId(), job.why()));
            if (largestEncoded > 0 && encodedSize.applyAsLong(reply) > largestEncoded) {
                return Reply.done(e, requestMark, machineKey, new TaskExecutor.TaskResult(e.envelopeId(), false, "", "the answer is too large for the carrier; ask for less", tokens));
            }
            return reply;
        } catch (RuntimeException ex) {
            // The type only: a message may carry what was asked.
            return Reply.done(e, machineKey, TaskExecutor.TaskResult.fail(e.envelopeId(), "the work failed: " + ex.getClass().getSimpleName()));
        } finally {
            synchronized (running) { running.remove(name); }
            gate.finished(e, tokens);
        }
    }

    /**
     * Say no to something that could not be read as a request.
     *
     * @return a signed refusal that answers no request in particular
     */
    public Reply unreadable() { return Reply.toNobody(houseId, machineKey, "this is not a request"); }

    /**
     * Stop a request, if the message is genuine.
     *
     * @param cancel the message
     * @return true if it was genuine, whether or not the request was running
     */
    public boolean cancel(Cancel cancel) {
        if (!gate.accepts(cancel)) return false;
        var name = nameOf(cancel.machineId(), cancel.envelopeId());
        Job job;
        synchronized (running) {
            job = running.get(name);
            if (job == null) {
                early.values().removeIf(at -> at.isBefore(cancel.signedAt().minus(Duration.ofMinutes(5))));
                early.put(name, cancel.signedAt());
            }
        }
        if (job != null) job.stop("cancelled");
        return true;
    }

    /**
     * What runs here now.
     *
     * @return the work, and how long each may go on when the house wants its offer back
     */
    public java.util.List<Underway> underway() {
        synchronized (running) { return running.values().stream().map(j -> new Underway(j.offer(), gate.notice(j.request()), j)).toList(); }
    }

    private static String nameOf(String machineId, String envelopeId) { return machineId + "/" + envelopeId; }
}
