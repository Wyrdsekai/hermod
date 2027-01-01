package org.wyrdsekai.hermod;

/**
 * A machine's answer to one request, signed by that machine. Whether it took the work and how the work went travel
 * together.
 *
 * @param version    the protocol version
 * @param houseId    the house
 * @param answersTo  the {@link TaskEnvelope#mark} of the request it answers. Not just its id, which others can read and
 *                   use; empty when it answers no request in particular.
 * @param machineId  the machine that answers
 * @param admitted   whether it took the work
 * @param ok         whether the work then succeeded
 * @param output     the result, when it did
 * @param reason     why it refused, or what went wrong
 * @param signature  the machine's signature over everything above
 */
public record Reply(int version, String houseId, String answersTo, String machineId, boolean admitted, boolean ok,
                    String output, String reason, byte[] signature) {

    /** Checks that nothing is missing. */
    public Reply {
        Protocol.need(houseId, "houseId");
        Protocol.need(answersTo, "answersTo");
        Protocol.need(machineId, "machineId");
        Protocol.need(output, "output");
        Protocol.need(reason, "reason");
        Protocol.need(signature, "signature");
    }

    /**
     * A refusal.
     *
     * @param request the request
     * @param machine this machine's key
     * @param reason  why
     * @return the signed answer
     */
    public static Reply refused(TaskEnvelope request, SigningKey machine, String reason) {
        return sign(request.houseId(), request.mark(), machine, false, false, "", reason);
    }

    /**
     * A refusal that answers no request in particular, so that it cannot be passed off as the answer to one.
     *
     * @param houseId the house
     * @param machine this machine's key
     * @param reason  why
     * @return the signed answer
     */
    public static Reply toNobody(String houseId, SigningKey machine, String reason) {
        return sign(houseId, "", machine, false, false, "", reason);
    }

    /**
     * The result of work that was taken.
     *
     * @param request the request
     * @param machine this machine's key
     * @param result  how it went
     * @return the signed answer
     */
    public static Reply done(TaskEnvelope request, SigningKey machine, TaskExecutor.TaskResult result) {
        return sign(request.houseId(), request.mark(), machine, true, result.ok(), result.output(), result.error());
    }

    /**
     * The same, with the mark already worked out for this request's pieces or for an answer-size check.
     *
     * @param request     the request
     * @param requestMark the precomputed request fingerprint ({@link TaskEnvelope#mark()})
     * @param machine     the key of the machine that answered
     * @param result      the executor's result
     * @return the signed answer
     */
    public static Reply done(TaskEnvelope request, String requestMark, SigningKey machine, TaskExecutor.TaskResult result) {
        return sign(request.houseId(), requestMark, machine, true, result.ok(), result.output(), result.error());
    }

    private static Reply sign(String houseId, String answersTo, SigningKey machine, boolean admitted, boolean ok, String output, String reason) {
        var draft = new Reply(Protocol.VERSION, houseId, answersTo, machine.id(), admitted, ok, output, reason, new byte[0]);
        return new Reply(draft.version, houseId, answersTo, draft.machineId, admitted, ok, output, reason, machine.sign(draft.signedBytes()));
    }

    /**
     * The bytes the signature covers (PROTOCOL.md §5).
     *
     * @return those bytes
     */
    public byte[] signedBytes() {
        return new SignedBytes("reply").number(version).text(houseId).text(answersTo).text(machineId).flag(admitted).flag(ok)
            .hashOf(output).hashOf(reason).done();
    }

    /**
     * Whether this is the answer to a request, given by the machine it was sent to.
     *
     * @param request the request
     * @param list    the house list, which holds that machine's key
     * @param now     the current time
     * @return true only then
     */
    public boolean answers(TaskEnvelope request, HouseList list, java.time.Instant now) { return answers(request, request.mark(), list, now); }

    /**
     * The same, with the request's mark already worked out while its pieces were checked.
     *
     * @param request     the request
     * @param requestMark the precomputed request fingerprint ({@link TaskEnvelope#mark()})
     * @param list        the house's list
     * @param now         the current time
     * @return true only then
     */
    public boolean answers(TaskEnvelope request, String requestMark, HouseList list, java.time.Instant now) {
        if (version != Protocol.VERSION || !houseId.equals(request.houseId()) || !answersTo.equals(requestMark)
                || !machineId.equals(request.targetId())) return false;
        var machine = list.machine(machineId, now);
        return machine.good() && Keys.verify(machine.body().key(), signedBytes(), signature);
    }
}
