package org.wyrdsekai.hermod;

/**
 * A piece of an answer that is still being written, signed by the machine that writes it. An asker who asked for
 * pieces is sent them as they come, before the answer. They are what was written so far, for whoever reads along: the
 * answer, whole and signed, is what counts and what is counted.
 *
 * @param version   the protocol version
 * @param houseId   the house
 * @param answersTo the {@link TaskEnvelope#mark} of the request that it is a piece of the answer to
 * @param machineId the machine that writes the answer
 * @param number    which piece it is: 0, and then one more each time
 * @param text      what was written since the piece before
 * @param signature the machine's signature over everything above
 */
public record Piece(int version, String houseId, String answersTo, String machineId, long number, String text, byte[] signature) {

    /** Checks that nothing is missing. */
    public Piece {
        Protocol.need(houseId, "houseId");
        Protocol.need(answersTo, "answersTo");
        Protocol.need(machineId, "machineId");
        Protocol.need(text, "text");
        Protocol.need(signature, "signature");
        if (number < 0) throw new IllegalArgumentException("a piece before the first");
    }

    /**
     * Sign a piece of the answer to a request.
     *
     * @param request the request
     * @param machine the key of the machine that was asked
     * @param number  which piece it is
     * @param text    what was written since the one before
     * @return the piece
     */
    public static Piece of(TaskEnvelope request, SigningKey machine, long number, String text) { return of(request, request.mark(), machine, number, text); }

    /**
     * The same, when the caller has already worked out this request's mark for its other pieces.
     *
     * @param request     the request
     * @param requestMark the precomputed request fingerprint ({@link TaskEnvelope#mark()})
     * @param machine     the key of the machine that was asked
     * @param number      which piece it is
     * @param text        what was written since the one before
     * @return the piece
     */
    public static Piece of(TaskEnvelope request, String requestMark, SigningKey machine, long number, String text) {
        var draft = new Piece(Protocol.VERSION, request.houseId(), requestMark, machine.id(), number, text, new byte[0]);
        return new Piece(draft.version, draft.houseId, draft.answersTo, draft.machineId, number, text, machine.sign(draft.signedBytes()));
    }

    /**
     * What the machine signs.
     *
     * @return the bytes
     */
    public byte[] signedBytes() {
        return new SignedBytes("piece").number(version).text(houseId).text(answersTo).text(machineId).number(number).hashOf(text).done();
    }

    /**
     * Whether this is the next piece of the answer to that request, from the machine that was asked. A message server,
     * or anybody else who can send to where the answer goes, could otherwise write into what somebody reads.
     *
     * @param request the request
     * @param next    the number that the next piece has
     * @param list    the house's list
     * @param now     the current time
     * @return true if it is
     */
    public boolean continues(TaskEnvelope request, long next, HouseList list, java.time.Instant now) { return continues(request, request.mark(), next, list, now); }

    /**
     * The same, with the mark already worked out once for this stream of pieces.
     *
     * @param request     the request
     * @param requestMark the precomputed request fingerprint ({@link TaskEnvelope#mark()})
     * @param next        the number that the next piece has
     * @param list        the house's list
     * @param now         the current time
     * @return true if it is
     */
    public boolean continues(TaskEnvelope request, String requestMark, long next, HouseList list, java.time.Instant now) {
        if (version != Protocol.VERSION || number != next || !houseId.equals(request.houseId()) || !answersTo.equals(requestMark)
                || !machineId.equals(request.targetId())) return false;
        var machine = list.machine(machineId, now);
        return machine.good() && Keys.verify(machine.body().key(), signedBytes(), signature);
    }
}
