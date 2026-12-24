package org.wyrdsekai.hermod;

/**
 * One admitted request while it runs: what was asked, which offer does it, and whether the asker still wants it.
 *
 * <p>The offer says what may be used: a request for one model must not get another. And a request gets no private data
 * but the domain it names: {@link TaskEnvelope#dataDomain} and {@link TaskEnvelope#dataAccess} are
 * what the door found open to whoever asked.</p>
 */
public final class Job {

    private final TaskEnvelope request;
    private final Offer offer;
    private final java.util.function.Consumer<String> pieces;
    private Runnable whenCancelled;
    private boolean cancelled;
    private String why = "";

    /**
     * A job.
     *
     * @param request the request, admitted
     * @param offer   the offer it was admitted for
     */
    public Job(TaskEnvelope request, Offer offer) { this(request, offer, null); }

    /**
     * A job whose asker wants what is written of the answer as it comes.
     *
     * @param request the request, admitted
     * @param offer   the offer it was admitted for
     * @param pieces  takes each piece and carries it to the asker; nothing when none are wanted
     */
    public Job(TaskEnvelope request, Offer offer, java.util.function.Consumer<String> pieces) {
        this.request = request;
        this.offer = offer;
        this.pieces = pieces;
    }

    /**
     * Whether the asker wants what is written of the answer as it comes. Work that can say so hands it on with
     * {@link #piece}; work that cannot answers whole, as it would have.
     *
     * @return true if pieces are carried on
     */
    public boolean wantsPieces() { return pieces != null; }

    /**
     * Hand on what was written since the last piece. It is for whoever reads along: the answer that the work returns
     * is still the whole, and is what counts. Nothing happens when no pieces are wanted, or once the job was stopped.
     *
     * @param text what was written
     */
    public void piece(String text) {
        if (pieces == null || text == null || text.isEmpty() || isCancelled()) return;
        pieces.accept(text);
    }

    /**
     * What was asked.
     *
     * @return the request
     */
    public TaskEnvelope request() { return request; }

    /**
     * What does the work.
     *
     * @return this machine's offer
     */
    public Offer offer() { return offer; }

    /**
     * Whether the asker no longer wants it, or the house wants the offer back and its time is over.
     *
     * @return true once it is to stop
     */
    public synchronized boolean isCancelled() { return cancelled; }

    /**
     * Say how to stop this work. Called once, from another thread, when the asker no longer wants it; at once, if that
     * is already so. Work that says nothing here runs to its end.
     *
     * @param stop stops it
     */
    public void onCancel(Runnable stop) {
        synchronized (this) {
            if (!cancelled) {
                whenCancelled = stop;
                return;
            }
        }
        stop.run();
    }

    /** Why it was stopped; empty while it was not. */
    synchronized String why() { return why; }

    void stop(String because) {
        Runnable stop;
        synchronized (this) {
            if (cancelled) return;
            cancelled = true;
            why = because;
            stop = whenCancelled;
        }
        if (stop != null) stop.run();
    }
}
