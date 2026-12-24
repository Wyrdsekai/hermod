package org.wyrdsekai.hermod;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a record of the house list says. On the wire a body is a map from a field's name to a list of texts, so a
 * machine can keep and pass on a type it does not know, with the signature still good.
 *
 * <p>Some records are <b>about a key</b>: the house, a machine, a person. Their id is the key's fingerprint, and a newer
 * one takes the place of an older one. The others are <b>acts</b>: a person's further key, a grant, a membership, an
 * invitation. Their id is made from what they say, so an act never changes: it ends, or it is revoked.</p>
 */
public sealed interface RecordBody {

    /** The house: its public key, its name, and its time zone. Signed by the house key; it has no end. */
    String HOUSE = "house";
    /** A machine of the house. */
    String MACHINE = "machine";
    /** Someone who belongs to the house; a program is a person with its own key. */
    String PERSON = "person";
    /** A further key of a person, on another machine of theirs. */
    String KEY = "key";
    /** Somebody is in a group. */
    String MEMBERSHIP = "membership";
    /** Somebody may do something with some things. */
    String GRANT = "grant";
    /** A one-time key that may only ask to join. */
    String INVITATION = "invitation";
    /** Something that no longer counts. */
    String REVOCATION = "revocation";

    /**
     * The type of record this is the body of.
     *
     * @return one of the names above
     */
    String type();

    /**
     * The body as it travels and as it is signed.
     *
     * @return field names and their texts
     */
    Map<String, List<String>> fields();

    /**
     * The id this record must have because of what it is about.
     *
     * @return the fingerprint of its key, or of what it revokes; empty for an act
     */
    default Optional<String> ownId() { return Optional.empty(); }

    /**
     * Whether this is an act, which never changes.
     *
     * @return true for a grant, a membership and an invitation
     */
    default boolean isAct() { return ownId().isEmpty(); }

    /**
     * Read a body.
     *
     * @param type   the record's type
     * @param fields its fields
     * @return the body, or empty for a type this version does not know
     * @throws IllegalArgumentException if the type is known and the fields do not make one
     */
    static Optional<RecordBody> read(String type, Map<String, List<String>> fields) {
        var f = new FieldReader(fields);
        return Optional.ofNullable(switch (type) {
            case HOUSE -> new House(f.key("key"), f.one("name"), f.zone("zone"));
            case MACHINE -> new Machine(f.key("key"), f.one("natsKey"), f.one("name"), f.one("owner"), f.flag("uses"), f.flag("shares"),
                f.flag("expected"), f.many("offers"), f.many("speaksFor"), f.many("carrierAt"), f.bytes("carrierCert"));
            case PERSON -> new Person(f.key("key"), f.one("name"), f.one("livesOn"));
            case KEY -> new OwnKey(f.key("key"), f.one("name"), f.bytes("proof"));
            case MEMBERSHIP -> new Membership(GroupName.parse(f.one("group")), f.one("person"), f.one("called"));
            case GRANT -> new Grant(f.one("owner"), Who.parse(f.one("who"), f.oneOrNone("called")), target(f), f.many("may"), f.many("limits").stream().map(Limit::parse).toList(),
                f.either("counted", "together", "each"), f.many("when").stream().map(Window::parse).toList(), f.moment("start"), f.flag("holds"),
                Duration.ofSeconds(f.number("noticeSeconds")), Duration.ofSeconds(f.number("longestSeconds")), f.one("renews"));
            case INVITATION -> new Invitation(f.key("key"));
            case REVOCATION -> new Revocation(f.one("ofType"), f.one("ofRecord"), f.one("ofKey"));
            default -> null;
        });
    }

    private static Target target(FieldReader f) {
        var on = f.one("on");
        var names = List.of(f.one("kind"), f.one("what"), f.one("machine"), f.one("offer"), f.one("data"), f.one("group"));
        Target t = switch (on) {
            case "everything" -> new Target.Everything();
            case "offers" -> new Target.Offers(names.get(0), names.get(1), names.get(2), names.get(3));
            case "data" -> new Target.Data(names.get(4));
            case "group" -> new Target.Members(names.get(5));
            case "people" -> new Target.People();
            default -> throw new IllegalArgumentException("'on' is nothing this version knows");
        };
        // A field that would be passed over must not be there: whoever signed it meant it to narrow something.
        if (!names.equals(names(t))) throw new IllegalArgumentException("'on' does not go with what it names");
        return t;
    }

    private static List<String> names(Target t) {
        return switch (t) {
            case Target.Offers o -> List.of(o.kind(), o.what(), o.machineId(), o.offerId(), "", "");
            case Target.Data d -> List.of("", "", "", "", d.name(), "");
            case Target.Members m -> List.of("", "", "", "", "", m.name());
            default -> List.of("", "", "", "", "", "");
        };
    }

    /**
     * The house itself.
     *
     * @param key  the house's public key
     * @param name what its people call it
     * @param zone the time zone of its days and hours
     */
    record House(byte[] key, String name, ZoneId zone) implements RecordBody {
        @Override public String type() { return HOUSE; }
        @Override public Optional<String> ownId() { return Optional.of(Keys.idOf(key)); }
        @Override public Map<String, List<String>> fields() {
            return new FieldWriter().key("key", key).one("name", name).one("zone", zone.getId()).done();
        }
    }

    /**
     * A machine of the house.
     *
     * @param key         the machine's own key
     * @param natsKey     its key for the message server, or empty
     * @param name        what its people call it
     * @param ownerId     whose it is: the house, or a person who brought it. What it offers is theirs to grant.
     * @param uses        may send requests into the pool
     * @param shares      may offer something to the pool
     * @param expected    its absence is worth a line to the owner
     * @param offers      the kinds of offer it may make
     * @param speaksFor   ids of machines that cannot run hermod and that it answers for
     * @param carrierAt   where the others reach the message server it runs, such as {@code "10.0.0.2:4222"}; none if it
     *                    runs none
     * @param carrierCert the certificate of that server, whole, in DER; empty if it runs none. The others believe this one
     *                    and no other.
     */
    record Machine(byte[] key, String natsKey, String name, String ownerId, boolean uses, boolean shares, boolean expected,
                   List<String> offers, List<String> speaksFor, List<String> carrierAt, byte[] carrierCert) implements RecordBody {

        private static final String ADDRESS = "([A-Za-z0-9-]{1,63}(\\.[A-Za-z0-9-]{1,63})*|\\[[0-9a-fA-F:]{2,39}\\]):[0-9]{1,5}";

        /**
         * One that runs no message server.
         *
         * @param key       the machine's own key
         * @param natsKey   its key for the message server, or empty
         * @param name      what its people call it
         * @param ownerId   whose it is
         * @param uses      may send requests into the pool
         * @param shares    may offer something to the pool
         * @param expected  its absence is worth a line to the owner
         * @param offers    the kinds of offer it may make
         * @param speaksFor ids of machines that it answers for
         */
        public Machine(byte[] key, String natsKey, String name, String ownerId, boolean uses, boolean shares, boolean expected, List<String> offers, List<String> speaksFor) {
            this(key, natsKey, name, ownerId, uses, shares, expected, offers, speaksFor, List.of(), new byte[0]);
        }

        /**
         * The same machine, with a message server.
         *
         * @param at   where the others reach it
         * @param cert its certificate, in DER
         * @return the machine as a carrier
         */
        public Machine carrying(List<String> at, byte[] cert) { return new Machine(key, natsKey, name, ownerId, uses, shares, expected, offers, speaksFor, at, cert); }

        /**
         * Whether it runs a message server for the house.
         *
         * @return true if it does
         */
        public boolean carries() { return !carrierAt.isEmpty(); }

        /** Copies the lists and checks the ids and addresses. */
        public Machine {
            carrierAt = List.copyOf(carrierAt);
            carrierAt.forEach(a -> { if (!a.matches(ADDRESS)) throw new IllegalArgumentException("'carrierAt' is not an address and a port"); });
            if (carrierAt.isEmpty() != (carrierCert.length == 0)) throw new IllegalArgumentException("a message server has both an address and a certificate");
            Protocol.needKeyId(ownerId, "owner");
            offers = List.copyOf(offers);
            speaksFor = List.copyOf(speaksFor);
            speaksFor.forEach(id -> Protocol.needKeyId(id, "speaksFor"));
        }
        @Override public String type() { return MACHINE; }
        @Override public Optional<String> ownId() { return Optional.of(Keys.idOf(key)); }
        @Override public Map<String, List<String>> fields() {
            return new FieldWriter().key("key", key).one("natsKey", natsKey).one("name", name).one("owner", ownerId).flag("uses", uses).flag("shares", shares)
                .flag("expected", expected).many("offers", offers).many("speaksFor", speaksFor).many("carrierAt", carrierAt).bytes("carrierCert", carrierCert).done();
        }
    }

    /**
     * Someone who belongs to the house. That alone allows them nothing: what they may do is in grants, to them or to a
     * group they are in.
     *
     * @param key     the key their id is made from. Further keys they add themselves, with {@link OwnKey}.
     * @param name    what they are called
     * @param livesOn for a program: the machine it runs on, the only one it may ask from. When that machine does not
     *                count, neither does the program. Empty for anybody who moves about.
     */
    record Person(byte[] key, String name, String livesOn) implements RecordBody {
        /** Checks the id. */
        public Person { if (!livesOn.isEmpty()) Protocol.needKeyId(livesOn, "livesOn"); }
        /**
         * Somebody who moves about.
         *
         * @param key  their key
         * @param name what they are called
         */
        public Person(byte[] key, String name) { this(key, name, ""); }
        @Override public String type() { return PERSON; }
        @Override public Optional<String> ownId() { return Optional.of(Keys.idOf(key)); }
        @Override public Map<String, List<String>> fields() { return new FieldWriter().key("key", key).one("name", name).one("livesOn", livesOn).done(); }
    }

    /**
     * A further key of a person. They sign it with the key their id is made from, and the new key signs that it is
     * theirs. Nobody else can give a person a key, and nobody can claim a key that is not theirs. To add the same key
     * again later is another act, and changes nothing about what the key signed under this one.
     *
     * @param key   the further key
     * @param name  what they call it, such as the machine it is on
     * @param proof the further key's own signature, see {@link #of}
     */
    record OwnKey(byte[] key, String name, byte[] proof) implements RecordBody {
        /**
         * Make one.
         *
         * @param further  the further key
         * @param personId whose it is to be
         * @param name     what they call it
         * @return the body, for that person to sign
         */
        public static OwnKey of(SigningKey further, String personId, String name) {
            return new OwnKey(further.publicKey(), name, further.sign(claim(personId)));
        }
        private static byte[] claim(String personId) { return new SignedBytes("this key belongs to").text(personId).done(); }
        /**
         * Whether whoever has the key has signed that it is this person's.
         *
         * @param personId the person's id
         * @return true if they have
         */
        public boolean isProvenFor(String personId) { return Keys.verify(key, claim(personId), proof); }
        String keyId() { return Keys.idOf(key); }
        @Override public String type() { return KEY; }
        @Override public Map<String, List<String>> fields() { return new FieldWriter().key("key", key).one("name", name).bytes("proof", proof).done(); }
    }

    /**
     * Somebody is in a group. Signed by the group's owner, or by somebody they let manage it.
     *
     * @param group    the group
     * @param personId who is in it
     * @param called   what its signer read them to be called; they are in it only while the house calls them so, as with a
     *                 grant ({@link Who.Person})
     */
    record Membership(GroupName group, String personId, String called) implements RecordBody {
        /** Checks the id, and that the name is one. */
        public Membership {
            Protocol.needKeyId(personId, "person");
            Protocol.needCalled(called);
        }
        @Override public String type() { return MEMBERSHIP; }
        @Override public Map<String, List<String>> fields() { return new FieldWriter().one("group", group.toString()).one("person", personId).one("called", called).done(); }
    }

    /**
     * Somebody may do something with some things. A loan is a grant that ends soon.
     *
     * <p>Grants only allow, and each one stands by itself: what two of them allow adds up, and what none allows is
     * refused. Signed by the owner of the things, or by somebody the owner lets manage them.</p>
     *
     * @param ownerId whose things: the id of the house or of a person
     * @param who     whom it is for
     * @param on      which of the owner's things
     * @param may     {@link #USE} offers, {@link #READ} or {@link #WRITE} private data, {@link #READ} the people of a house, or {@link #MANAGE} and nothing else
     * @param limits  how much; none means no limit. Under {@link #MANAGE}, the most that everything they give away may
     *                come to, at each machine.
     * @param together whether the limits are for all whom it is for together, and not for each of them
     * @param when    the hours it holds; none means always
     * @param start   from when
     * @param holds   whether the one offer it names is kept for them while it holds, so that nobody else gets it
     * @param notice  how long running work gets when the house wants the offer back
     * @param longest under {@link #MANAGE}, the longest grant they may give; zero for no limit of its own
     * @param renews  the first grant of which this is a renewal, or empty. What was used under that one today counts here.
     */
    record Grant(String ownerId, Who who, Target on, List<String> may, List<Limit> limits, boolean together, List<Window> when, Instant start,
                 boolean holds, Duration notice, Duration longest, String renews) implements RecordBody {

        /** Use an offer. */
        public static final String USE = "use";
        /** Have private data read for oneself. */
        public static final String READ = "read";
        /** Change private data, or add to it. */
        public static final String WRITE = "write";
        /** Give others the use of it, in the owner's name. It does not include using it. */
        public static final String MANAGE = "manage";

        /** Copies the lists, and refuses what would not mean what it says. */
        public Grant {
            Protocol.needKeyId(ownerId, "owner");
            may = List.copyOf(may);
            limits = List.copyOf(limits);
            when = List.copyOf(when);
            start = Protocol.moment(start);
            if (may.isEmpty()) throw new IllegalArgumentException("a grant that allows nothing");
            may.forEach(m -> Protocol.needName(m, "may"));
            boolean manages = may.contains(MANAGE);
            if (manages && may.size() > 1) throw new IllegalArgumentException("'manage' stands alone");
            if (manages && who instanceof Who.Everyone) throw new IllegalArgumentException("everyone cannot manage");
            boolean others = who instanceof Who.Group g && !g.name().ownerId().equals(ownerId);
            // Whoever runs a group decides who is in it. So only a group of the owner's own will do for these two.
            if (others && manages) throw new IllegalArgumentException("only the owner's own group can manage");
            if (others && on instanceof Target.Data) throw new IllegalArgumentException("private data is shared with a group of one's own");
            if (manages && !when.isEmpty()) throw new IllegalArgumentException("'manage' has no hours");
            if (!manages && !longest.isZero()) throw new IllegalArgumentException("only 'manage' has a longest grant");
            if (!manages && on instanceof Target.Members) throw new IllegalArgumentException("a group can only be managed");
            // To read the people of a house is to be told its list: who is in it, and who may what. Nothing else is done with them.
            if (!manages && on instanceof Target.People && !may.equals(List.of(READ))) throw new IllegalArgumentException("the people of a house can be read or managed");
            // How often somebody may write to private data is counted where it is written. Nothing else is counted in times,
            // and writing in nothing else: no door is asked to keep a limit that it does not count.
            boolean writes = may.equals(List.of(WRITE)) && on instanceof Target.Data;
            boolean inTimes = limits.stream().anyMatch(l -> l.unit().equals(Limit.TIMES_A_DAY));
            if (inTimes && !writes) throw new IllegalArgumentException("only writing private data is counted in times a day");
            if (writes && limits.stream().anyMatch(l -> !l.unit().equals(Limit.TIMES_A_DAY))) throw new IllegalArgumentException("writing private data is limited in times a day, and in nothing else");
            if (!limits.isEmpty() && !manages && !writes && !may.equals(List.of(USE))) throw new IllegalArgumentException("only 'use' and 'manage' have limits");
            if (together && limits.isEmpty()) throw new IllegalArgumentException("nothing to count together");
            if (holds && !(may.equals(List.of(USE)) && on instanceof Target.Offers o && !o.offerId().isEmpty())) throw new IllegalArgumentException("only one offer can be held");
            if (!renews.isEmpty()) Protocol.needKeyId(renews, "renews");
            if (notice.isNegative() || longest.isNegative()) throw new IllegalArgumentException("a time below zero");
        }

        /**
         * A grant from now on, at all hours, without limits.
         *
         * @param ownerId whose things
         * @param who     whom it is for
         * @param on      which things
         * @param now     the current time
         * @param may     what they may do
         * @return the grant, to be narrowed and signed
         */
        public static Grant of(String ownerId, Who who, Target on, Instant now, String... may) {
            return new Grant(ownerId, who, on, List.of(may), List.of(), false, List.of(), now, false, Duration.ZERO, Duration.ZERO, "");
        }
        /**
         * With limits, for each person it is for.
         *
         * @param text such as {@code "tokens-a-day 200000"}
         * @return the narrower grant
         */
        public Grant limited(String... text) { return new Grant(ownerId, who, on, may, limits(text), false, when, start, holds, notice, longest, renews); }
        /**
         * With limits for all of them together.
         *
         * @param text such as {@code "at-once 2"}
         * @return the narrower grant
         */
        public Grant limitedTogether(String... text) { return new Grant(ownerId, who, on, may, limits(text), true, when, start, holds, notice, longest, renews); }
        private static List<Limit> limits(String... text) { return java.util.Arrays.stream(text).map(Limit::parse).toList(); }
        /**
         * Only at some hours.
         *
         * @param text such as {@code "sat 18:00-23:00"}
         * @return the narrower grant
         */
        public Grant at(String... text) {
            return new Grant(ownerId, who, on, may, limits, together, java.util.Arrays.stream(text).map(Window::parse).toList(), start, holds, notice, longest, renews);
        }
        /**
         * Only from some moment on.
         *
         * @param moment when it begins
         * @return the narrower grant
         */
        public Grant from(Instant moment) { return new Grant(ownerId, who, on, may, limits, together, when, moment, holds, notice, longest, renews); }
        /**
         * With the offer kept for them.
         *
         * @return the grant
         */
        public Grant holding() { return new Grant(ownerId, who, on, may, limits, together, when, start, true, notice, longest, renews); }
        /**
         * With a notice before it is taken back.
         *
         * @param d how long running work gets
         * @return the grant
         */
        public Grant withNotice(Duration d) { return new Grant(ownerId, who, on, may, limits, together, when, start, holds, d, longest, renews); }
        /**
         * For {@link #MANAGE}: nothing they give may last longer than this.
         *
         * @param d the longest
         * @return the narrower grant
         */
        public Grant givingAtMost(Duration d) { return new Grant(ownerId, who, on, may, limits, together, when, start, holds, notice, d, renews); }

        /**
         * What its signer read the one person to be called whom it is for.
         *
         * @return the name; empty when it is for a group or for everyone
         */
        public String called() { return who instanceof Who.Person p ? p.called() : ""; }

        Grant renewing(String first) { return new Grant(ownerId, who, on, may, limits, together, when, start, holds, notice, longest, first); }

        boolean manages() { return may.contains(MANAGE); }

        @Override public String type() { return GRANT; }
        @Override public Map<String, List<String>> fields() {
            var n = names(on);
            var kind = switch (on) {
                case Target.Everything e -> "everything";
                case Target.Offers o -> "offers";
                case Target.Data d -> "data";
                case Target.Members m -> "group";
                case Target.People p -> "people";
            };
            var f = new FieldWriter();
            if (who instanceof Who.Person p) f.one("called", p.called()); // and of a group or everyone there is no such field
            return f.one("owner", ownerId).one("who", who.toString()).one("on", kind).one("kind", n.get(0)).one("what", n.get(1)).one("machine", n.get(2))
                .one("offer", n.get(3)).one("data", n.get(4)).one("group", n.get(5)).many("may", may).many("limits", limits.stream().map(Limit::toString).toList())
                .one("counted", together ? "together" : "each").many("when", when.stream().map(Window::toString).toList()).one("start", start.toString()).flag("holds", holds)
                .one("noticeSeconds", Long.toString(notice.toSeconds())).one("longestSeconds", Long.toString(longest.toSeconds())).one("renews", renews).done();
        }
    }

    /**
     * A key that is good for one thing: asking to join.
     *
     * @param key the one-time public key
     */
    record Invitation(byte[] key) implements RecordBody {
        @Override public String type() { return INVITATION; }
        @Override public Map<String, List<String>> fields() { return new FieldWriter().key("key", key).done(); }
    }

    /**
     * What no longer counts: one record, or one key.
     *
     * <p>Revoking a <b>record</b> about a machine or a person means "not now": it voids every version signed up to the
     * moment of the revocation, so that the same one can be approved again later. An act is revoked for good. Revoking a
     * <b>key</b> is for a key that was lost or stolen: it voids everything the key signed, whatever date was written on
     * it, and it has no end. That includes what the key had revoked: see {@link HouseList#takenBackWith}.</p>
     *
     * @param ofType   the type of the record, or empty when a key is revoked
     * @param ofRecord the id of the record, or empty when a key is revoked
     * @param ofKey    the id of the key, or empty when a record is revoked
     */
    record Revocation(String ofType, String ofRecord, String ofKey) implements RecordBody {
        /** Checks that it names a record or a key, and not both. */
        public Revocation {
            boolean record = ofType.matches("[a-z]{1,32}") && Keys.isKeyId(ofRecord) && ofKey.isEmpty();
            boolean key = ofType.isEmpty() && ofRecord.isEmpty() && Keys.isKeyId(ofKey);
            if (!record && !key) throw new IllegalArgumentException("a revocation names one record or one key");
            if (ofType.equals(HOUSE)) throw new IllegalArgumentException("the house key cannot be revoked");
            if (ofType.equals(REVOCATION)) throw new IllegalArgumentException("a revocation cannot be revoked");
        }

        /**
         * Void a record as it stands now.
         *
         * @param type its type
         * @param id   its id
         * @return the revocation
         */
        public static Revocation ofRecord(String type, String id) { return new Revocation(type, id, ""); }

        /**
         * Void a record as it stands now.
         *
         * @param r the record
         * @return the revocation
         */
        public static Revocation of(HouseRecord r) { return ofRecord(r.type(), r.id()); }

        /**
         * Void a key for good.
         *
         * @param keyId the fingerprint of the key
         * @return the revocation
         */
        public static Revocation ofKey(String keyId) { return new Revocation("", "", keyId); }

        boolean isOfKey() { return !ofKey.isEmpty(); }

        /** The fingerprint of what it revokes, so that a revocation can never be replaced by one of something else. */
        @Override public Optional<String> ownId() {
            return Optional.of(Keys.hex(Keys.sha256(new SignedBytes("what is revoked").text(ofType).text(ofRecord).text(ofKey).done())));
        }

        @Override public String type() { return REVOCATION; }
        @Override public Map<String, List<String>> fields() {
            return new FieldWriter().one("ofType", ofType).one("ofRecord", ofRecord).one("ofKey", ofKey).done();
        }
    }
}
