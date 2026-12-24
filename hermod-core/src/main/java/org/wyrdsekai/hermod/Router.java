package org.wyrdsekai.hermod;

import java.util.List;
import java.util.Optional;

/**
 * Every machine has one, and it chooses only for that machine's own requests, from what the machine has heard. Nothing
 * routes for everyone, and nothing is locked: the machine that is asked may refuse, and then the next one is tried.
 */
public interface Router {

    /**
     * The offers that could do a task, best first.
     *
     * @param task the task
     * @return the offers; empty when none fits
     */
    List<OfferTable.Listed> candidates(Task task);

    /**
     * Choose the next one to ask.
     *
     * @param task      the task
     * @param remaining the ones not asked yet
     * @return the next, or empty when none is left
     */
    Optional<OfferTable.Listed> place(Task task, List<OfferTable.Listed> remaining);
}
