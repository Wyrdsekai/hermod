package org.wyrdsekai.hermod.nats;

import org.wyrdsekai.hermod.Cancel;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.Reply;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.io.IOException;

/** A request, its answer and a cancel message on the wire, and the subjects they travel on. */
public final class DoorWire {

    private DoorWire() {}

    /**
     * Where a machine listens for requests.
     *
     * @param houseId   the house
     * @param machineId the machine
     * @return the subject
     */
    public static String doorSubject(String houseId, String machineId) { return "hermod3." + houseId + ".door." + machineId; }

    /**
     * Where a machine listens for cancel messages. Not its door, so that one is heard while a request runs.
     *
     * @param houseId   the house
     * @param machineId the machine
     * @return the subject
     */
    public static String cancelSubject(String houseId, String machineId) { return "hermod3." + houseId + ".cancel." + machineId; }

    /**
     * Write a request.
     *
     * @param e the request
     * @return JSON
     * @throws IOException if it cannot be written
     */
    public static byte[] encodeEnvelope(TaskEnvelope e) throws IOException {
        return Json.MAPPER.writeValueAsBytes(e);
    }

    /**
     * Read a request.
     *
     * @param json what arrived
     * @return the request, not yet checked
     * @throws IOException if it is not one
     */
    public static TaskEnvelope decodeEnvelope(byte[] json) throws IOException {
        var e = Json.MAPPER.readValue(json, TaskEnvelope.class);
        if (e == null) throw new IOException("not a request");
        return e;
    }

    /**
     * Write an answer.
     *
     * @param r the answer
     * @return JSON
     * @throws IOException if it cannot be written
     */
    public static byte[] encodeReply(Reply r) throws IOException { return Json.MAPPER.writeValueAsBytes(r); }

    /**
     * Read an answer. Whose it is has still to be checked, with {@link Reply#answers}.
     *
     * @param json what arrived
     * @return the answer
     * @throws IOException if it is not one
     */
    public static Reply decodeReply(byte[] json) throws IOException {
        var r = Json.MAPPER.readValue(json, Reply.class);
        if (r == null) throw new IOException("not an answer");
        return r;
    }

    /**
     * Write a cancel message.
     *
     * @param c the message
     * @return JSON
     * @throws IOException if it cannot be written
     */
    public static byte[] encodeCancel(Cancel c) throws IOException { return Json.MAPPER.writeValueAsBytes(c); }

    /**
     * Write a piece of an answer.
     *
     * @param p the piece
     * @return JSON
     * @throws IOException if it cannot be written
     */
    public static byte[] encodePiece(org.wyrdsekai.hermod.Piece p) throws IOException { return Json.MAPPER.writeValueAsBytes(p); }

    /**
     * Read a piece of an answer.
     *
     * @param json as {@link #encodePiece} writes it
     * @return the piece, not yet checked
     * @throws IOException if it is not one
     */
    public static org.wyrdsekai.hermod.Piece decodePiece(byte[] json) throws IOException {
        var p = Json.MAPPER.readValue(json, org.wyrdsekai.hermod.Piece.class);
        if (p == null) throw new IOException("not a piece");
        return p;
    }

    /**
     * Read a cancel message.
     *
     * @param json what arrived
     * @return the message, not yet checked
     * @throws IOException if it is not one
     */
    public static Cancel decodeCancel(byte[] json) throws IOException {
        var c = Json.MAPPER.readValue(json, Cancel.class);
        if (c == null) throw new IOException("not a cancel message");
        return c;
    }

    /**
     * The machine's side of one request: read it, put it to this machine's door, write the answer. What cannot be read
     * is refused, in the same words whatever it was.
     *
     * @param request what arrived
     * @param ownDoor this machine's door
     * @return the signed answer, as JSON
     */
    public static byte[] answer(byte[] request, LocalDoor ownDoor) { return answer(request, ownDoor, null); }

    /**
     * The same, and the pieces of the answer are sent on the way, if the request asks for them.
     *
     * @param request the bytes that arrived
     * @param ownDoor this machine's door
     * @param pieces  carries one piece, as JSON, to where the answer goes; nothing when there is no way to
     * @return the signed answer, as JSON
     */
    public static byte[] answer(byte[] request, LocalDoor ownDoor, java.util.function.Consumer<byte[]> pieces) { return answer(request, ownDoor, pieces, 0, null); }

    /**
     * The same, with a bound on the encoded answer. The door settles actual use before making a small failure.
     *
     * @param request      the incoming request, as JSON
     * @param ownDoor      the door answering this request
     * @param pieces       carries one piece, as JSON, to where the answer goes; nothing when there is no way to
     * @param largestReply maximum encoded answer size in bytes, or {@code <= 0} for unbounded
     * @param encodedSize  measures the encoded wire size of a reply
     * @return the signed answer, as JSON
     */
    public static byte[] answer(byte[] request, LocalDoor ownDoor, java.util.function.Consumer<byte[]> pieces, long largestReply, java.util.function.ToLongFunction<Reply> encodedSize) {
        TaskEnvelope envelope = null;
        try {
            envelope = decodeEnvelope(request);
        } catch (IOException | IllegalArgumentException e) {
            // refused below
        }
        try {
            return encodeReply(envelope == null ? ownDoor.unreadable() : largestReply > 0
                ? ownDoor.answer(envelope, pieces == null ? null : p -> {
                    try { pieces.accept(encodePiece(p)); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                }, largestReply, encodedSize)
                : ownDoor.answer(envelope, pieces == null ? null : p -> {
                    try { pieces.accept(encodePiece(p)); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                }));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
