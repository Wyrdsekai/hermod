package org.wyrdsekai.hermod;

import java.time.Instant;

/**
 * "Never mind": the machine that sent a request no longer wants it. Signed by that machine.
 *
 * @param version    the protocol version
 * @param houseId    the house
 * @param envelopeId the request
 * @param machineId  the machine that sent it
 * @param targetId   the machine it was sent to
 * @param signedAt   when, to the millisecond
 * @param signature  the sender's signature over everything above
 */
public record Cancel(int version, String houseId, String envelopeId, String machineId, String targetId, Instant signedAt, byte[] signature) {

    /** Checks that nothing is missing. */
    public Cancel {
        Protocol.need(houseId, "houseId");
        Protocol.need(envelopeId, "envelopeId");
        Protocol.need(machineId, "machineId");
        Protocol.need(targetId, "targetId");
        Protocol.need(signature, "signature");
        signedAt = Protocol.moment(signedAt);
    }

    /**
     * Cancel a request.
     *
     * @param request the request
     * @param machine the key of the machine that sent it
     * @param now     the current time
     * @return the signed message
     */
    public static Cancel of(TaskEnvelope request, SigningKey machine, Instant now) {
        var draft = new Cancel(Protocol.VERSION, request.houseId(), request.envelopeId(), machine.id(), request.targetId(), now, new byte[0]);
        return new Cancel(draft.version, draft.houseId, draft.envelopeId, draft.machineId, draft.targetId, draft.signedAt, machine.sign(draft.signedBytes()));
    }

    /**
     * The bytes the signature covers (PROTOCOL.md §5).
     *
     * @return those bytes
     */
    public byte[] signedBytes() {
        return new SignedBytes("cancel").number(version).text(houseId).text(envelopeId).text(machineId).text(targetId).moment(signedAt).done();
    }
}
