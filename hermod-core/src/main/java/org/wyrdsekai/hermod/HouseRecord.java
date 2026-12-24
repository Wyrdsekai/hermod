package org.wyrdsekai.hermod;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * One signed record of the house list. A copy can come from anywhere, because the content proves itself.
 *
 * @param version         the protocol version
 * @param type            what it is; a type this version does not know is kept and passed on, and never acted on
 * @param houseId         the house it belongs to
 * @param id              its own id, which follows from what it says
 * @param signerId        the id of the key that signed it
 * @param inNameOf        in whose name: the id of the house or of a person. The same as {@code signerId}, unless a person
 *                        signed with a further key of theirs. A key that changes hands speaks for nobody by itself.
 * @param signedAt        when, to the millisecond
 * @param since           since when it, or what it renews, has counted without a break; never later than
 *                        {@code signedAt}. What somebody signed before they were let in, or let in again, does not count.
 * @param validForSeconds how long it lasts from when it was signed; 0 means it has no end
 * @param body            what it says
 * @param signature       the signer's Ed25519 signature over everything above
 */
public record HouseRecord(int version, String type, String houseId, String id, String signerId, String inNameOf, Instant signedAt, Instant since,
                          long validForSeconds, Map<String, List<String>> body, byte[] signature) {

    /** Checks that nothing is missing, and copies the body. */
    public HouseRecord {
        Protocol.need(type, "type");
        Protocol.need(houseId, "houseId");
        Protocol.need(id, "id");
        Protocol.need(signerId, "signerId");
        Protocol.need(inNameOf, "inNameOf");
        Protocol.need(signature, "signature");
        signedAt = Protocol.moment(signedAt);
        since = Protocol.moment(since);
        if (since.isAfter(signedAt)) throw new IllegalArgumentException("a record that counts from later than it was signed");
        if (validForSeconds < 0) throw new IllegalArgumentException("a record that ended before it began");
        var copy = new TreeMap<String, List<String>>();
        Protocol.need(body, "body").forEach((k, v) -> copy.put(k, List.copyOf(v)));
        body = Collections.unmodifiableMap(copy);
    }

    /**
     * Sign a record in the name that the key itself makes. {@link HouseList#next} and {@link HouseList#renew} choose the two moments so that it counts; use
     * those.
     *
     * @param body     what it says
     * @param houseId  the house
     * @param signer   whose word it is
     * @param signedAt the moment of signing
     * @param since    since when it has counted
     * @param validFor how long it lasts; zero for no end
     * @return the signed record
     */
    public static HouseRecord sign(RecordBody body, String houseId, Signs signer, Instant signedAt, Instant since, Duration validFor) {
        return sign(body, houseId, signer.id(), signer, signedAt, since, validFor);
    }

    /**
     * Sign a record. {@link HouseList#next} and {@link HouseList#renew} choose the two moments so that it counts; use
     * those.
     *
     * @param body     what it says
     * @param houseId  the house
     * @param inNameOf in whose name: the house, or a person of whom this is a key
     * @param signer   whose word it is
     * @param signedAt the moment of signing
     * @param since    since when it has counted
     * @param validFor how long it lasts; zero for no end
     * @return the signed record
     */
    public static HouseRecord sign(RecordBody body, String houseId, String inNameOf, Signs signer, Instant signedAt, Instant since, Duration validFor) {
        return draft(body, houseId, inNameOf, signer.id(), signedAt, since, validFor).signedBy(signer);
    }

    /** Everything but the signature. */
    static HouseRecord draft(RecordBody body, String houseId, String inNameOf, String signerId, Instant signedAt, Instant since, Duration validFor) {
        var draft = new HouseRecord(Protocol.VERSION, body.type(), houseId, "", signerId, inNameOf, signedAt, since, validFor.toSeconds(), body.fields(), new byte[0]);
        return draft.with(body.ownId().orElseGet(draft::contentId), new byte[0]);
    }

    private HouseRecord with(String newId, byte[] newSignature) {
        return new HouseRecord(version, type, houseId, newId, signerId, inNameOf, signedAt, since, validForSeconds, body, newSignature);
    }

    HouseRecord signedBy(Signs signer) { return with(id, signer.sign(signedBytes())); }

    /** The id of an act: the fingerprint of all it says but the id and the signature. */
    String contentId() { return Keys.hex(Keys.sha256(fields("id of a record", "").done())); }

    /**
     * The bytes the signature covers: everything but the signature (PROTOCOL.md §1).
     *
     * @return those bytes
     */
    public byte[] signedBytes() { return fields("record", id).done(); }

    private SignedBytes fields(String kindOfThing, String withId) {
        var b = new SignedBytes(kindOfThing).number(version).text(type).text(houseId).text(withId).text(signerId).text(inNameOf).moment(signedAt).moment(since)
            .number(validForSeconds).count(body.size());
        body.forEach((name, values) -> b.text(name).texts(values));
        return b;
    }

    /**
     * The fingerprint of this exact record: what was signed, and the signature.
     *
     * @return 64 hex digits
     */
    public String mark() {
        var signed = signedBytes();
        var all = Arrays.copyOf(signed, signed.length + signature.length);
        System.arraycopy(signature, 0, all, signed.length, signature.length);
        return Keys.hex(Keys.sha256(all));
    }

    /** When it ends; the far future when it has no end. */
    Instant end() { return validForSeconds == 0 ? Instant.MAX : signedAt.plusSeconds(validForSeconds); }

    @Override
    public boolean equals(Object o) {
        return o instanceof HouseRecord r && Arrays.equals(signature, r.signature) && Arrays.equals(signedBytes(), r.signedBytes());
    }

    @Override
    public int hashCode() { return Arrays.hashCode(signature); }
}
