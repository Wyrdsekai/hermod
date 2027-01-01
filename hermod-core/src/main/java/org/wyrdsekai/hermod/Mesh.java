package org.wyrdsekai.hermod;

import java.time.Clock;
import java.util.ArrayList;
import java.util.function.Function;

/**
 * The asker's loop: rank the offers, send a signed request to each machine in turn, take the first result. Deciding and
 * running are answered together, so a machine far away costs one exchange and not two. A refusal is normal and moves on
 * to the next machine. When nobody can do it, the answer says why.
 *
 * <p>An answer counts only when the machine that was asked has signed it. That is checked here, so that no transport
 * can forget to.</p>
 */
public final class Mesh {

    /** A way to reach one machine. */
    public interface Door {
        /**
         * Send it a request, and wait.
         *
         * @param envelope the request
         * @return its answer, or that there was none
         */
        Knock knock(TaskEnvelope envelope);

        /**
         * Knock, and be handed what is written of the answer as it comes. A door that carries no pieces answers whole.
         *
         * @param envelope the request; it asks for pieces with the param {@link Protocol#PIECES}
         * @param pieces   takes each piece, in order, as that machine signed it
         * @return its answer, or that there was none
         */
        default Knock knock(TaskEnvelope envelope, java.util.function.Consumer<String> pieces) { return knock(envelope); }
    }

    /** What came back. */
    public sealed interface Knock permits Answered, NoAnswer {}

    /**
     * Something answered. Whether it was the right machine is still to be checked.
     *
     * @param reply the answer
     */
    public record Answered(Reply reply) implements Knock {}

    /**
     * Nothing answered.
     *
     * @param why what is known about it
     */
    public record NoAnswer(String why) implements Knock {}

    /** The exact encoded request cannot travel now. This is not a refusal: trying another machine cannot make it smaller. */
    public static final class PayloadTooLarge extends RuntimeException {
        private static final long serialVersionUID = 1;
        /** Measured encoded request size in bytes. */
        public final long bytes;
        /** Maximum payload size allowed by the connected carrier in bytes. */
        public final long allowed;

        /**
         * Creates an exception recording the measured and permitted transport sizes.
         *
         * @param bytes   measured encoded request size in bytes
         * @param allowed maximum payload size allowed by the connected carrier in bytes
         */
        public PayloadTooLarge(long bytes, long allowed) {
            super("the request needs " + bytes + " bytes on the way, but this carrier allows " + allowed + "; upgrade every carrier of the house");
            this.bytes = bytes;
            this.allowed = allowed;
        }
    }

    /** Turns a task into a request for one offer, signed by the person who asks and by this machine. */
    public interface Sealer {
        /**
         * Address and sign a task.
         *
         * @param task the task
         * @param to   the offer it is sent to
         * @return the request
         */
        TaskEnvelope seal(Task task, OfferTable.Listed to);
    }

    private final HouseList list;
    private final Router router;
    private final Function<String, Door> doorOf;
    private final Sealer sealer;
    private final Clock clock;

    /**
     * One person's view of the pool, from one machine.
     *
     * @param list   the house list, which holds the key of each machine
     * @param router picks offers from what this machine has heard
     * @param doorOf how to reach a machine, by id
     * @param sealer signs each request
     * @param clock  this machine's clock
     */
    public Mesh(HouseList list, Router router, Function<String, Door> doorOf, Sealer sealer, Clock clock) {
        this.list = list;
        this.router = router;
        this.doorOf = doorOf;
        this.sealer = sealer;
        this.clock = clock;
    }

    /**
     * Offer a task to each machine in turn and return the first result.
     *
     * @param task the task
     * @return the first result; or a failure that says whether nobody offers this, or everybody declined and why
     */
    public TaskExecutor.TaskResult submit(Task task) { return submit(task, null); }

    /**
     * The same, and be handed what is written of the answer as it comes. The task asks for that with the param
     * {@link Protocol#PIECES}; without it no machine sends any.
     *
     * @param task   the task
     * @param pieces takes each piece; or nothing
     * @return the first result, whole
     */
    public TaskExecutor.TaskResult submit(Task task, java.util.function.Consumer<String> pieces) {
        boolean inPieces = pieces != null && task.params().containsKey(Protocol.PIECES);
        var remaining = new ArrayList<>(router.candidates(task));
        var refusals = new ArrayList<String>();
        while (true) {
            var next = router.place(task, remaining);
            if (next.isEmpty()) {
                return TaskExecutor.TaskResult.fail(task.id(), refusals.isEmpty() ? nobody(task) : "all declined: " + String.join("; ", refusals));
            }
            var target = next.get();
            remaining.remove(target);
            var request = sealer.seal(task, target);
            var door = doorOf.apply(target.machineId());
            switch (inPieces ? door.knock(request, pieces) : door.knock(request)) {
                case NoAnswer n -> refusals.add(nameOf(target) + ": " + n.why());
                case Answered a when !a.reply().answers(request, list, clock.instant()) ->
                    refusals.add(nameOf(target) + ": the answer was not signed by that machine");
                case Answered a when !a.reply().admitted() -> refusals.add(nameOf(target) + ": " + a.reply().reason());
                case Answered a -> {
                    return a.reply().ok() ? TaskExecutor.TaskResult.ok(task.id(), a.reply().output())
                        : TaskExecutor.TaskResult.fail(task.id(), a.reply().reason());
                }
            }
        }
    }

    private static String nobody(Task t) {
        return "no machine offers a " + t.kind() + (t.what().isEmpty() ? "" : " '" + t.what() + "'") + " that is free"
            + (!t.touchesPrivateData() ? "" : " where '" + PrivateData.parse(t.dataDomain()).name() + "' lives");
    }

    private String nameOf(OfferTable.Listed l) {
        var m = list.machine(l.machineId(), clock.instant());
        return m.good() ? m.body().name() : l.machineId();
    }
}
