package org.wyrdsekai.hermod;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * The bytes a signature covers. Every field is written as its length and then its bytes, so moving a character from
 * one field to the next changes what was signed. The first two fields are the protocol and what kind of thing this
 * is, so a signature on one kind can never be passed off as a signature on another.
 *
 * <p>No limit on size: a field that may be large is written as its SHA-256.</p>
 */
final class SignedBytes {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream(512);

    SignedBytes(String kindOfThing) {
        text("hermod/" + Protocol.VERSION);
        text(kindOfThing);
    }

    SignedBytes text(String s) { return bytes(s.getBytes(StandardCharsets.UTF_8)); }

    SignedBytes bytes(byte[] b) {
        out.writeBytes(ByteBuffer.allocate(4).putInt(b.length).array());
        out.writeBytes(b);
        return this;
    }

    SignedBytes number(long n) {
        out.writeBytes(ByteBuffer.allocate(8).putLong(n).array());
        return this;
    }

    SignedBytes count(int n) {
        out.writeBytes(ByteBuffer.allocate(4).putInt(n).array());
        return this;
    }

    SignedBytes flag(boolean b) { return number(b ? 1 : 0); }

    SignedBytes moment(Instant i) { return number(i.toEpochMilli()); }

    SignedBytes texts(List<String> all) {
        count(all.size());
        all.forEach(this::text);
        return this;
    }

    /** For a field that may be large, such as a prompt or an answer. */
    SignedBytes hashOf(String s) { return bytes(Keys.sha256(s.getBytes(StandardCharsets.UTF_8))); }

    byte[] done() { return out.toByteArray(); }
}
