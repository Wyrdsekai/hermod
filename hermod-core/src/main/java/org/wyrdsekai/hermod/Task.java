package org.wyrdsekai.hermod;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Work that somebody wants done, before it is known which machine will do it. For each machine it is offered to, it
 * becomes a {@link TaskEnvelope}: addressed to that machine and signed. It does not say under which grant it is asked:
 * the door finds one that allows it.
 *
 * @param id          an id for whoever asks; it does not travel
 * @param taskType    what to do, such as {@code "inference.chat"}
 * @param kind        the kind of offer that can do it
 * @param what        which one, such as a model's name; empty when any will do
 * @param dataDomain  private data it touches, named as {@link PrivateData} does; {@code "none"} if none
 * @param dataAccess  what it does with that: {@code "read"} or {@code "write"}; {@code "none"} if none
 * @param params      what the work needs
 * @param tokenBudget the most it may use, for work that is counted in tokens
 * @param lives       how long a machine may take to accept it; two minutes at most
 * @param proof       records that the machine may not have heard of yet, such as a grant that was just signed
 */
public record Task(String id, String taskType, String kind, String what, String dataDomain, String dataAccess, Map<String, String> params,
                   long tokenBudget, Duration lives, List<HouseRecord> proof) {

    /** For a task that touches no private data: both its domain and its access. */
    public static final String NONE = "none";

    /** Copies the parameters and the proof. */
    public Task { params = Map.copyOf(params); proof = List.copyOf(proof); }

    /**
     * A task that touches no private data.
     *
     * @param taskType    what to do
     * @param kind        the kind of offer that can do it
     * @param what        which one, or empty
     * @param params      what the work needs
     * @param tokenBudget the most it may use
     * @return the task, with a new id
     */
    public static Task of(String taskType, String kind, String what, Map<String, String> params, long tokenBudget) {
        return new Task(Keys.randomId(), taskType, kind, what, NONE, NONE, params, tokenBudget, Protocol.LONGEST_REQUEST, List.of());
    }

    /**
     * The same task, reading somebody's private data.
     *
     * @param data whose and which
     * @return the task
     */
    public Task reading(PrivateData data) { return touching(data, RecordBody.Grant.READ); }

    /**
     * The same task, changing somebody's private data.
     *
     * @param data whose and which
     * @return the task
     */
    public Task writing(PrivateData data) { return touching(data, RecordBody.Grant.WRITE); }

    private Task touching(PrivateData data, String access) {
        return new Task(id, taskType, kind, what, data.toString(), access, params, tokenBudget, lives, proof);
    }

    /**
     * The same task, with records for a machine that may not have heard of them.
     *
     * @param records the records
     * @return the task
     */
    public Task with(HouseRecord... records) {
        var all = new ArrayList<>(proof);
        all.addAll(List.of(records));
        return new Task(id, taskType, kind, what, dataDomain, dataAccess, params, tokenBudget, lives, all);
    }

    /**
     * Whether this touches private data.
     *
     * @return true if it does
     */
    public boolean touchesPrivateData() { return !NONE.equals(dataDomain); }
}
