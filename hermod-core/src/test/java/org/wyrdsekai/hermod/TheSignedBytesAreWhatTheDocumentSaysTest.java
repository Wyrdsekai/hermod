package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A second encoder, written from PROTOCOL.md and not from the classes. Somebody who writes hermod in another language
 * has only the document; if this fails, the two have parted.
 */
class TheSignedBytesAreWhatTheDocumentSaysTest {

    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(bytes);

    private void text(String s) throws IOException { raw(s.getBytes(StandardCharsets.UTF_8)); }
    private void raw(byte[] b) throws IOException { out.writeInt(b.length); out.write(b); }
    private void hash(String s) throws Exception { raw(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }

    private final SigningKey key = SigningKey.generate();
    private final Instant at = Instant.parse("2026-12-16T12:00:00.123Z");
    private final long ms = 1797422400123L;

    @Test
    void the_moment_is_milliseconds_since_1970() { assertThat(at.toEpochMilli()).isEqualTo(ms); }

    @Test
    void of_a_record() throws Exception {
        var r = new HouseRecord(3, "pairing", "the-house", "the-id", "the-signer", "the-name", at.plusNanos(999), at.minusMillis(5), 60, Map.of("b", List.of("2", "3"), "a", List.of()), new byte[0]);
        text("hermod/3"); text("record"); out.writeLong(3); text("pairing"); text("the-house"); text("the-id"); text("the-signer"); text("the-name"); out.writeLong(ms); out.writeLong(ms - 5); out.writeLong(60);
        out.writeInt(2); text("a"); out.writeInt(0); text("b"); out.writeInt(2); text("2"); text("3");
        assertThat(r.signedBytes()).isEqualTo(bytes.toByteArray());
    }

    @Test
    void of_the_id_of_an_act() throws Exception {
        var r = HouseRecord.sign(new RecordBody.Membership(new GroupName(key.id(), "friends"), key.id(), "Kim"), "the-house", "the-name", key, at, at, Duration.ofSeconds(60));
        text("hermod/3"); text("id of a record"); out.writeLong(3); text("membership"); text("the-house"); text(""); text(key.id()); text("the-name"); out.writeLong(ms); out.writeLong(ms); out.writeLong(60);
        out.writeInt(3); text("called"); out.writeInt(1); text("Kim"); text("group"); out.writeInt(1); text(key.id() + "/friends"); text("person"); out.writeInt(1); text(key.id());
        assertThat(r.id()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())));
    }

    @Test
    void of_the_proof_that_a_key_is_somebodys() throws Exception {
        var further = SigningKey.generate();
        text("hermod/3"); text("this key belongs to"); text(key.id());
        assertThat(Keys.verify(further.publicKey(), bytes.toByteArray(), RecordBody.OwnKey.of(further, key.id(), "phone").proof())).isTrue();
    }

    @Test
    void of_an_announcement() throws Exception {
        var o = Offer.of(Offer.MODEL, "m").in(OfferState.COMING_BACK).holding(new PrivateData(key.id(), "photos"));
        var a = Announcement.sign("the-house", key, at, List.of("lan", "wifi"), List.of(o), true);
        text("hermod/3"); text("announcement"); out.writeLong(3); text("the-house"); text(key.id()); out.writeLong(ms);
        out.writeInt(2); text("lan"); text("wifi"); out.writeInt(1);
        text(o.id()); text("model"); text("m"); out.writeLong(0); text("coming back"); out.writeInt(1); text(key.id() + "/photos"); out.writeLong(1);
        assertThat(a.signedBytes()).isEqualTo(bytes.toByteArray());
    }

    @Test
    void of_a_request() throws Exception {
        var house = new TestHouse();
        var proof = house.signed(RecordBody.Revocation.ofKey(key.id()), house.key); // any record will do
        var t = new Task(Keys.randomId(), "chat", "model", "m", key.id() + "/photos", "read", Map.of("prompt", "hi", "model", "m"), 77, Duration.ofSeconds(90), List.of(proof));
        var machine = SigningKey.generate();
        var e = TaskEnvelope.seal(t, "the-house", "the-person", key, machine, "the-target", "the-offer", at);
        for (var kind : List.of("request by a person", "request from a machine", "request")) {
            bytes.reset();
            text("hermod/3"); text(kind); out.writeLong(3); text("the-house"); text(e.envelopeId()); text("the-person"); text(key.id()); text(machine.id());
            text("the-target"); text("the-offer"); text("chat"); text(key.id() + "/photos"); text("read"); out.writeInt(2); text("model"); hash("m"); text("prompt"); hash("hi");
            out.writeLong(77); out.writeLong(ms); out.writeLong(ms + 90_000);
            var all = new ByteArrayOutputStream();
            all.write(proof.signedBytes());
            all.write(proof.signature());
            out.writeInt(1);
            text(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(all.toByteArray())));
            if (!kind.equals("request by a person")) raw(e.personSignature());
            if (kind.equals("request")) {
                raw(e.machineSignature());
                assertThat(e.mark()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())));
            } else {
                assertThat(kind.equals("request by a person") ? e.personBytes() : e.machineBytes()).as(kind).isEqualTo(bytes.toByteArray());
            }
        }
    }

    @Test
    void of_an_answer_and_a_cancel() throws Exception {
        var house = new TestHouse();
        var e = house.request(TestHouse.chat(), key, key, key, Offer.of(Offer.MODEL, "m"));
        var r = Reply.done(e, key, TaskExecutor.TaskResult.ok("", "out"));
        text("hermod/3"); text("reply"); out.writeLong(3); text(house.id()); text(e.mark()); text(key.id()); out.writeLong(1); out.writeLong(1); hash("out"); hash("");
        assertThat(r.signedBytes()).isEqualTo(bytes.toByteArray());

        bytes.reset();
        var c = new Cancel(3, "the-house", "the-request", "from", "to", at, new byte[0]);
        text("hermod/3"); text("cancel"); out.writeLong(3); text("the-house"); text("the-request"); text("from"); text("to"); out.writeLong(ms);
        assertThat(c.signedBytes()).isEqualTo(bytes.toByteArray());
    }

    /** PROTOCOL.md §5: a piece of an answer that is still being written. Its text is hashed, as an answer's is. */
    @Test
    void of_a_piece_of_an_answer() throws Exception {
        var p = new Piece(3, "the-house", "the-request", "the-machine", 7, "what was written since", new byte[0]);
        text("hermod/3"); text("piece"); out.writeLong(3); text("the-house"); text("the-request"); text("the-machine"); out.writeLong(7); hash("what was written since");
        assertThat(p.signedBytes()).isEqualTo(bytes.toByteArray());
    }

    @Test
    void of_what_was_used() throws Exception {
        var u = Used.sign("the-house", key, at, List.of(new Used.Sum("an-account", "a-manager", "a-person", java.time.LocalDate.parse("2026-12-16"), 1234, 2)));
        text("hermod/3"); text("used"); out.writeLong(3); text("the-house"); text(key.id()); out.writeLong(ms); out.writeInt(1);
        text("an-account"); text("a-manager"); text("a-person"); text("2026-12-16"); out.writeLong(1234); out.writeLong(2);
        assertThat(u.signedBytes()).isEqualTo(bytes.toByteArray());
    }

    @Test
    void of_what_is_revoked_which_is_its_id() throws Exception {
        text("hermod/3"); text("what is revoked"); text("machine"); text(key.id()); text("");
        assertThat(RecordBody.Revocation.ofRecord("machine", key.id()).ownId()).contains(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())));
    }
}
