package org.wyrdsekai.hermod;

/**
 * Owned by the machine that does the work, and the only thing that decides. Choosing where to send a request is a
 * proposal; this may refuse it. A refusal is normal traffic and must be cheap.
 */
public interface AdmissionGate {

    /** What a machine decided to do with a request. */
    enum Verdict {
        /** Take it and run it now. */
        ADMIT,
        /** Nothing wrong with it, but not now; the asker should try elsewhere. */
        QUEUE,
        /** No. Normal traffic, not an error. */
        REFUSE
    }

    /** Why, in one fixed word. This is what a door writes down; the longer reason goes only to whoever asked. */
    enum Why {
        /** It was taken. */
        ADMITTED,
        /** It has ended, and used less or more than its budget: the line that evens this out. */
        SETTLED,
        /** It speaks another version, or is of another house. */
        NOT_OURS,
        /** It is for another machine. */
        NOT_FOR_US,
        /** The machine or the person does not count in the house list. */
        UNKNOWN_SENDER,
        /** A signature is not good. */
        BAD_SIGNATURE,
        /** It is too old, lives too long, or is dated in the future. */
        BAD_TIME,
        /** The request was signed less than thirty seconds after this machine started, which cannot know what it saw before. */
        JUST_STARTED,
        /** It was here before. */
        SEEN_BEFORE,
        /** There is no such offer here. */
        NO_SUCH_OFFER,
        /** No grant allows it to whoever asks, or not at this hour. */
        NOT_ALLOWED,
        /** It is more than what is left of the grants that allow it. */
        OVER_LIMIT,
        /** It is larger than this machine takes. */
        TOO_LARGE,
        /** The offer is busy, lent, or coming back. */
        BUSY,
        /** Something else this gate checks. */
        OTHER;

        /**
         * Whether anybody at all can bring this about, with things they made up or copied from the wire.
         *
         * @return true if it says nothing about the person or machine it names
         */
        public boolean anybodyCanCause() {
            return switch (this) {
                case NOT_OURS, NOT_FOR_US, UNKNOWN_SENDER, BAD_SIGNATURE, BAD_TIME, JUST_STARTED, SEEN_BEFORE -> true;
                default -> false;
            };
        }
    }

    /**
     * A verdict and why.
     *
     * @param verdict what the machine decided
     * @param why     the reason in one word
     * @param reason  the reason for whoever asked
     */
    record Decision(Verdict verdict, Why why, String reason) {
        /**
         * Take it.
         *
         * @return a decision to run it
         */
        public static Decision admit() { return new Decision(Verdict.ADMIT, Why.ADMITTED, ""); }
        /**
         * Not now.
         *
         * @param reason why it cannot run now
         * @return a decision to put it off
         */
        public static Decision queue(String reason) { return new Decision(Verdict.QUEUE, Why.BUSY, reason); }
        /**
         * No.
         *
         * @param why    the reason in one word
         * @param reason the reason for whoever asked
         * @return a decision to refuse
         */
        public static Decision refuse(Why why, String reason) { return new Decision(Verdict.REFUSE, why, reason); }
        /**
         * No, for a reason of your own.
         *
         * @param reason the reason for whoever asked
         * @return a decision to refuse
         */
        public static Decision refuse(String reason) { return refuse(Why.OTHER, reason); }
    }

    /**
     * Decide on a request. Every check is made here, by the machine that would do the work, whatever the sender's
     * router believed.
     *
     * @param envelope the request
     * @return whether to run it, and why not
     */
    Decision consider(TaskEnvelope envelope);

    /**
     * An admitted request has ended, well or not. Called exactly once for each one that was admitted.
     *
     * @param envelope the request
     * @param tokens   how many tokens it used; -1 when that is not known
     */
    default void finished(TaskEnvelope envelope, long tokens) {}

    /**
     * How long an admitted request may go on when the house wants the offer back.
     *
     * @param envelope the request, while it runs
     * @return the time it has to finish
     */
    default java.time.Duration notice(TaskEnvelope envelope) { return java.time.Duration.ZERO; }

    /**
     * Whether a cancel message is genuine: signed by the machine that sent the request, for this machine, just now.
     *
     * @param cancel the message
     * @return true if it is to be obeyed
     */
    default boolean accepts(Cancel cancel) { return false; }
}
