package org.wyrdsekai.hermod.nats;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.AdmissionGate;
import org.wyrdsekai.hermod.Cancel;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Pins the door on the wire: requests with and without a loan, answers and refusals; whatever arrives gets an answer. */
class AKnockAndItsAnswerSurviveTheWireTest {

    private final SmallHouse house = new SmallHouse();

    private TaskEnvelope envelope(Task t) {
        return TaskEnvelope.seal(t, house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), Instant.now());
    }

    private static Task chat() { return Task.of("inference.chat", "model", "", Map.of("prompt", "p"), 64); }

    private LocalDoor door(AdmissionGate gate) { return new LocalDoor(house.list.houseId(), house.box, gate, id -> java.util.Optional.of(house.offer), SmallHouse.echo("carried home ")); }

    @Test
    void anEnvelopeWithAGrantRoundTrips() throws Exception {
        var loan = house.add(house.loan(house.me), house.key);
        var e = envelope(chat().reading(house.photos).with(loan));
        var back = DoorWire.decodeEnvelope(DoorWire.encodeEnvelope(e));
        assertEquals(e.envelopeId(), back.envelopeId());
        assertEquals(house.photos.toString(), back.dataDomain());
        assertEquals(java.util.List.of(loan), back.proof());
        assertEquals("read", back.dataAccess());
    }

    @Test
    void aGrantlessEnvelopeRoundTripsWithEmptyOptional() throws Exception {
        assertTrue(DoorWire.decodeEnvelope(DoorWire.encodeEnvelope(envelope(chat()))).proof().isEmpty());
    }

    @Test
    void theServerHalfAnswersAKnockEndToEnd() throws Exception {
        var e = envelope(chat());
        var reply = DoorWire.decodeReply(DoorWire.answer(DoorWire.encodeEnvelope(e), door(x -> AdmissionGate.Decision.admit())));
        assertTrue(reply.answers(e, house.list, Instant.now()), "signed by the machine that was asked");
        assertTrue(reply.admitted() && reply.ok());
        assertEquals("carried home p", reply.output());
    }

    @Test
    void aRefusingDoorDeclinesOverTheWire() throws Exception {
        var e = envelope(chat());
        var reply = DoorWire.decodeReply(DoorWire.answer(DoorWire.encodeEnvelope(e), door(x -> AdmissionGate.Decision.refuse("not charging"))));
        assertTrue(reply.answers(e, house.list, Instant.now()), "a refusal is signed too");
        assertFalse(reply.admitted());
        assertEquals("not charging", reply.reason());
    }

    @Test
    void anOversizedAnswerBecomesASmallSignedFailureAndItsUseIsStillSettled() throws Exception {
        var ledger = new org.wyrdsekai.hermod.DoorLedger.InMemory();
        var later = new SmallHouse.Shifted();
        var gate = new org.wyrdsekai.hermod.LocalAdmissionGate(house.list, house.box.id(), house.list.houseId(), id -> java.util.Optional.of(house.offer),
            t -> true, 100, ledger, later);
        later.by = java.time.Duration.ofMinutes(1);
        var work = new org.wyrdsekai.hermod.TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public org.wyrdsekai.hermod.TaskExecutor.TaskResult execute(org.wyrdsekai.hermod.Job j) {
                for (var word : java.util.List.of("one ", "two ")) j.piece(word);
                return org.wyrdsekai.hermod.TaskExecutor.TaskResult.ok(j.request().envelopeId(), "x".repeat(2_000), 17);
            }
        };
        var door = new LocalDoor(house.list.houseId(), house.box, gate, id -> java.util.Optional.of(house.offer), work);
        var e = TaskEnvelope.seal(Task.of("inference.chat", "model", "m", Map.of("prompt", "p", org.wyrdsekai.hermod.Protocol.PIECES, "yes"), 20),
            house.list.houseId(), house.me.id(), house.me, house.desk, house.box.id(), house.offer.id(), later.instant());
        var pieces = new java.util.ArrayList<org.wyrdsekai.hermod.Piece>();
        var encoded = DoorWire.answer(DoorWire.encodeEnvelope(e), door, p -> {
            try { pieces.add(DoorWire.decodePiece(p)); } catch (java.io.IOException impossible) { throw new AssertionError(impossible); }
        }, 1_000, r -> {
            try { return DoorWire.encodeReply(r).length; } catch (java.io.IOException impossible) { throw new AssertionError(impossible); }
        });
        var reply = DoorWire.decodeReply(encoded);
        assertTrue(reply.admitted(), reply.reason());
        assertFalse(reply.ok());
        assertEquals("", reply.output());
        assertEquals("the answer is too large for the carrier; ask for less", reply.reason());
        assertTrue(reply.answers(e, house.list, later.instant()));
        assertTrue(encoded.length < 1_000);
        assertEquals(2, pieces.size());
        assertTrue(pieces.get(0).continues(e, 0, house.list, later.instant()));
        assertTrue(pieces.get(1).continues(e, 1, house.list, later.instant()));
        assertEquals(2, ledger.lines().size(), ledger.lines().toString());
        assertTrue(ledger.lines().get(0).admitted());
        assertEquals(20, ledger.lines().get(0).tokens());
        assertEquals(-3, ledger.lines().get(1).tokens());
        assertEquals(org.wyrdsekai.hermod.AdmissionGate.Why.SETTLED, ledger.lines().get(1).why());
    }

    @Test
    void aMalformedKnockDeclinesInsteadOfExploding() throws Exception {
        for (var bad : new String[]{"not json, but private", "", "null", "[]", "{}", "{\"version\":3}", "{\"params\":{\"a\":null}}"}) {
            var reply = DoorWire.decodeReply(DoorWire.answer(bad.getBytes(), door(x -> AdmissionGate.Decision.admit())));
            assertFalse(reply.admitted(), bad);
            assertEquals("this is not a request", reply.reason(), "and nothing of it is repeated");
            assertFalse(reply.answers(envelope(chat()), house.list, Instant.now()), "it answers no real request");
        }
    }

    @Test
    void aCancelRoundTrips() throws Exception {
        var e = envelope(chat());
        var c = DoorWire.decodeCancel(DoorWire.encodeCancel(Cancel.of(e, house.desk, Instant.now())));
        assertEquals(e.envelopeId(), c.envelopeId());
        assertEquals(64, c.signature().length);
        for (var bad : new String[]{"null", "", "[]", "{}"}) {
            assertThrows(Exception.class, () -> DoorWire.decodeCancel(bad.getBytes()), bad);
            assertThrows(Exception.class, () -> DoorWire.decodeReply(bad.getBytes()), bad);
            assertThrows(Exception.class, () -> NatsGossip.decode(bad.getBytes()), bad);
        }
        assertThrows(java.io.IOException.class, () -> RecordWire.decode("[null]".getBytes()));
        assertThrows(java.io.IOException.class, () -> DoorWire.decodeCancel("null".getBytes()), "and not some other exception, which nobody would catch");
        assertNotEquals(DoorWire.doorSubject("h", "m"), DoorWire.cancelSubject("h", "m"));
    }
}
