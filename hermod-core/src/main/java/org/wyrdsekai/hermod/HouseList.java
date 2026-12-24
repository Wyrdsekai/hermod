package org.wyrdsekai.hermod;

import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.OwnKey;
import org.wyrdsekai.hermod.RecordBody.Person;
import org.wyrdsekai.hermod.RecordBody.Revocation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The house list: who and what belongs to the house, and who may do what with which things. Every machine of the house
 * holds a copy, and two copies that have heard the same records give the same answers, in whatever order they heard them.
 *
 * <p>The one thing it is given and does not check is the house's public key. Everything has an owner: the house, or a
 * person. Only the owner can give others something of theirs, or let somebody manage it; nobody stands above that, so
 * the house key cannot open a person's data. Nothing is good because it was good when it was signed: each answer is
 * worked out when it is asked for.</p>
 */
public final class HouseList {

    private record Place(String type, String id) {}

    /** Which key signed, and in whose name. For a person's further key the two differ. */
    private record Hand(String keyId, String inNameOf) {}

    /** A record and what it says; null for a type this version does not know. */
    private record Kept(HouseRecord record, RecordBody body) {
        Place place() { return new Place(record.type(), record.id()); }
        Hand hand() { return new Hand(record.signerId(), record.inNameOf()); }
        Grant grant() { return (Grant) body; }
    }

    /** What was signed in one person's name, by which key, oldest first. */
    private static final class Room {
        private final Map<String, TreeSet<Kept>> byKey = new HashMap<>();
        private int size;

        void add(Kept k) { if (byKey.computeIfAbsent(k.record().signerId(), x -> new TreeSet<>(OLDEST_FIRST)).add(k)) size++; }

        void remove(Kept k) {
            byKey.computeIfPresent(k.record().signerId(), (x, all) -> {
                if (all.remove(k)) size--;
                return all.isEmpty() ? null : all;
            });
        }

        List<Kept> all() { return byKey.values().stream().flatMap(Set::stream).toList(); }

        /** The newest by the key that has the most. So every key is sure of an equal share, whatever a stolen one signs. */
        Kept firstToGo() {
            return byKey.entrySet().stream().max(Comparator.comparing((Map.Entry<String, TreeSet<Kept>> e) -> e.getValue().size()).thenComparing(Map.Entry::getKey))
                .orElseThrow().getValue().last();
        }
    }

    /** One question at one moment. What has been found out for it is not worked out again. */
    private static final class Look {
        final Instant now;
        private final Map<List<Object>, Object> found = new HashMap<>();

        Look(Instant now) { this.now = now; }

        @SuppressWarnings("unchecked")
        <T> T once(Supplier<T> work, Object... about) {
            var key = List.of(about);
            var known = found.get(key);
            if (known == null) {
                known = work.get();
                found.put(key, known);
            }
            return (T) known;
        }
    }

    /**
     * What the list says about one machine, person or house, now.
     *
     * @param body    what its record says; null when it does not count
     * @param record  the record itself; null when it does not count
     * @param problem why it does not count; empty when it does
     * @param <T>     the type of body
     */
    public record Found<T extends RecordBody>(T body, HouseRecord record, String problem) {
        /**
         * Whether it counts now.
         *
         * @return true if it does
         */
        public boolean good() { return body != null; }
        private static <T extends RecordBody> Found<T> no(String problem) { return new Found<>(null, null, problem); }
    }

    /** What happened to a record that was offered to the list. */
    public enum Outcome {
        /** It was new, and is kept. */
        KEPT,
        /** The list already has this one, or a newer one by the same signer. */
        ALREADY,
        /** It is not a record of this house, or not one its signer may make now. */
        REFUSED
    }

    /**
     * The answer to {@link #add}.
     *
     * @param outcome what happened
     * @param reason  why, when it was refused
     */
    public record Added(Outcome outcome, String reason) {}

    private final byte[] houseKey;
    private final String houseId;
    private final Hand houseHand;
    /** For each record, the newest one by each hand. Whether it counts is worked out when it is asked for. */
    private final Map<Place, Map<Hand, Kept>> kept = new HashMap<>();

    // What follows can be worked out from the above, and follows every change to it.
    private final Set<String> revokedKeys = new HashSet<>();
    private final Map<Place, Set<Kept>> revokedBy = new HashMap<>();
    /** The records that say that a further key is somebody's. */
    private final Map<Hand, Set<Kept>> furtherKeys = new HashMap<>();
    private final Map<GroupName, Map<String, Set<Kept>>> members = new HashMap<>();
    /** The grants, by owner: those to manage, and the others. */
    private final Map<String, Set<Kept>> managing = new HashMap<>();
    private final Map<String, Set<Kept>> grants = new HashMap<>();
    /** What was signed in each person's name: what they gave, what they took back, and which keys are theirs. */
    private final Map<String, Room> given = new HashMap<>();
    private final Map<String, Room> taken = new HashMap<>();
    private final Map<String, Room> keysNamed = new HashMap<>();
    /** What will be forgotten, soonest first. */
    private final TreeSet<Kept> leaving = new TreeSet<>(Comparator.comparing(HouseList::forgetAt).thenComparing(OLDEST_FIRST));

    /**
     * An empty list of one house.
     *
     * @param houseKey the house's public key, which the owner gave this machine
     */
    public HouseList(byte[] houseKey) {
        this.houseId = Keys.idOf(houseKey);
        this.houseKey = houseKey.clone();
        this.houseHand = new Hand(houseId, houseId);
    }

    /**
     * The house this list is of.
     *
     * @return the fingerprint of the house key
     */
    public String houseId() { return houseId; }

    /**
     * The house's public key.
     *
     * @return X.509 SPKI bytes
     */
    public byte[] houseKey() { return houseKey.clone(); }

    // ── taking a record in ────────────────────────────────────────────────

    /** At the same moment the smaller signature is the older, so that every machine decides alike. */
    private static final Comparator<Kept> OLDEST_FIRST = Comparator.comparing((Kept k) -> k.record().signedAt())
        .thenComparing(k -> k.record().signature(), Arrays::compareUnsigned);

    /**
     * Offer a record to the list. Where it came from does not matter.
     *
     * @param r   the record
     * @param now the current time
     * @return whether it was kept, and why not if it was refused
     */
    public synchronized Added add(HouseRecord r, Instant now) {
        sweep(now);
        var look = new Look(now);
        RecordBody body;
        try {
            body = check(r, look);
        } catch (IllegalArgumentException refusal) {
            return new Added(Outcome.REFUSED, refusal.getMessage());
        }
        var k = new Kept(r, body);
        var old = kept.getOrDefault(k.place(), Map.of()).get(k.hand());
        // One that its signer may not make any more stands in the way of none that they may.
        if (old != null && OLDEST_FIRST.compare(old, k) >= 0 && signerProblem(old, look) == null) return new Added(Outcome.ALREADY, "");
        if (old != null) remove(old);
        if (body instanceof OwnKey o) {
            var others = List.copyOf(furtherKeys.getOrDefault(new Hand(o.keyId(), r.inNameOf()), Set.of()));
            if (others.stream().anyMatch(n -> takesThePlaceOf(n, k))) return new Added(Outcome.ALREADY, "");
            others.stream().filter(n -> takesThePlaceOf(k, n)).forEach(this::remove);
        }
        put(k);
        if (body instanceof Revocation v && v.isOfKey()) everythingBy(v.ofKey()).forEach(this::remove);
        return hasRoom(k, now) ? new Added(Outcome.KEPT, "") : new Added(Outcome.REFUSED, "its signer has signed too much");
    }

    /**
     * Whether a record of a further key says all that an earlier one of the same key does. Then that is not needed, and a
     * phone that is renewed every week takes one place. Also when the later one was taken back: so was what it replaced.
     */
    private static boolean takesThePlaceOf(Kept later, Kept earlier) {
        return OLDEST_FIRST.compare(earlier, later) < 0 && !later.record().since().isAfter(earlier.record().since()) && !later.record().end().isBefore(earlier.record().end());
    }

    /**
     * There is room for so many in each person's name, whatever number of keys they have. When there are more, what does
     * not count makes room first, and what is over, and then the key that has signed the most gives up its newest. Every
     * copy comes to the same, whatever order things arrive in. The records that name a person's keys have a room of their
     * own: a phone would lose all it signed if the one that names it had to go for something else.
     */
    private boolean hasRoom(Kept k, Instant now) {
        if (isHouses(k.record())) return true;
        var room = roomOf(k);
        int most = k.body() instanceof OwnKey ? Protocol.MOST_KEYS_OF_ONE : Protocol.MOST_RECORDS_OF_ONE;
        if (room.size > most) {
            var look = new Look(now);
            room.all().stream().filter(o -> signerProblem(o, look) != null || isOver(o, now)).forEach(this::remove);
            while (room.size > most) remove(room.firstToGo());
        }
        return kept.getOrDefault(k.place(), Map.of()).get(k.hand()) == k;
    }

    /** Whether something has ended of which only its renewal might still ask. A further key says even then whose word a revocation is. */
    private static boolean isOver(Kept k, Instant now) { return k.body() != null && k.body().isAct() && !(k.body() instanceof OwnKey) && hasEnded(k.record(), now); }

    private Room roomOf(Kept k) {
        var rooms = switch (k.body()) {
            case Revocation v -> taken;
            case OwnKey o -> keysNamed;
            case null, default -> given;
        };
        return rooms.computeIfAbsent(k.record().inNameOf(), p -> new Room());
    }

    private List<Kept> everythingBy(String keyId) {
        return kept.values().stream().flatMap(m -> m.values().stream()).filter(k -> k.record().signerId().equals(keyId)).toList();
    }

    private boolean isHouses(HouseRecord r) { return r.signerId().equals(houseId); }

    private void put(Kept k) {
        kept.computeIfAbsent(k.place(), p -> new HashMap<>()).put(k.hand(), k);
        if (forgetAt(k).isBefore(Instant.MAX)) leaving.add(k);
        switch (k.body()) {
            case Revocation v when v.isOfKey() -> revokedKeys.add(v.ofKey());
            case Revocation v -> with(revokedBy, new Place(v.ofType(), v.ofRecord()), k);
            case OwnKey o -> with(furtherKeys, new Hand(o.keyId(), k.record().inNameOf()), k);
            case Membership m -> with(members.computeIfAbsent(m.group(), g -> new HashMap<>()), m.personId(), k);
            case Grant g -> with(g.manages() ? managing : grants, g.ownerId(), k);
            case null, default -> { }
        }
        if (!isHouses(k.record())) roomOf(k).add(k);
    }

    private void remove(Kept k) {
        kept.computeIfPresent(k.place(), (p, versions) -> {
            versions.remove(k.hand(), k);
            return versions.isEmpty() ? null : versions;
        });
        leaving.remove(k);
        switch (k.body()) {
            case Revocation v when !v.isOfKey() -> without(revokedBy, new Place(v.ofType(), v.ofRecord()), k);
            case OwnKey o -> without(furtherKeys, new Hand(o.keyId(), k.record().inNameOf()), k);
            case Membership m -> members.computeIfPresent(m.group(), (g, of) -> {
                without(of, m.personId(), k);
                return of.isEmpty() ? null : of;
            });
            case Grant g -> without(g.manages() ? managing : grants, g.ownerId(), k);
            case null, default -> { }
        }
        if (!isHouses(k.record())) roomOf(k).remove(k);
    }

    private static <X> void with(Map<X, Set<Kept>> index, X under, Kept k) { index.computeIfAbsent(under, x -> new LinkedHashSet<>()).add(k); }

    private static <X> void without(Map<X, Set<Kept>> index, X under, Kept k) {
        index.computeIfPresent(under, (x, all) -> {
            all.remove(k);
            return all.isEmpty() ? null : all;
        });
    }

    /** Whose things a record is about, where it gives or names some. */
    private static Optional<String> ownerOf(Kept k) {
        return switch (k.body()) {
            case Grant g -> Optional.of(g.ownerId());
            case Membership m -> Optional.of(m.group().ownerId());
            case OwnKey o -> Optional.of(k.record().inNameOf());
            case null, default -> Optional.empty();
        };
    }

    private static void refuseIf(boolean problem, String reason) { if (problem) throw new IllegalArgumentException(reason); }

    /** Everything that must be so before a record is kept. The message of the exception is the reason for refusing it. */
    private RecordBody check(HouseRecord r, Look look) {
        refuseIf(r.version() != Protocol.VERSION, "it is of another protocol version");
        refuseIf(!r.houseId().equals(houseId), "it is of another house");
        var signed = r.signedBytes();
        refuseIf(signed.length > Protocol.LARGEST_RECORD, "it is too large");
        refuseIf(isHouses(r) != r.inNameOf().equals(houseId), "only the house key signs in the name of the house, and it signs in no other");
        refuseIf(isKeyRevoked(r.signerId()), "the key that signed it was revoked");
        var signerKey = keyThatSigned(r);
        refuseIf(signerKey.isEmpty(), "this list does not know who signed it");
        refuseIf(!Keys.verify(signerKey.get(), signed, r.signature()), "its signature is not good");
        refuseIf(r.signedAt().isAfter(look.now.plus(Protocol.RECORD_AHEAD)), "it is dated in the future");

        RecordBody body;
        try {
            body = RecordBody.read(r.type(), r.body()).orElse(null);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("it cannot be read: " + e.getMessage());
        }
        if (body == null) refuseIf(!Keys.isKeyId(r.id()), "its id is not an id"); // a later version's type: kept and passed on, never acted on
        else refuseIf(!r.id().equals(body.ownId().orElseGet(r::contentId)), "its id is not its own");
        refuseIf(body instanceof RecordBody.House && !r.id().equals(houseId), "it is of another house");
        refuseIf(body instanceof OwnKey o && !o.isProvenFor(r.inNameOf()), "the key has not signed that it is theirs");
        var k = new Kept(r, body);
        var length = lengthProblem(k);
        refuseIf(length != null, length);
        refuseIf(!look.now.isBefore(forgetAt(k)), "it is too old to matter");
        // Somebody who may not make it now adds nothing. When they may again, the copies that have more will send it.
        var signer = signerProblem(k, look);
        if (signer != null) throw new IllegalArgumentException(signer + whyNot(r, look));
        return body;
    }

    private String lengthProblem(Kept k) {
        var r = k.record();
        boolean byHouse = isHouses(r);
        boolean noEnd = r.validForSeconds() == 0;
        boolean tooLong = Duration.ofSeconds(r.validForSeconds()).compareTo(Protocol.LONGEST_RECORD) > 0;
        return switch (k.body()) {
            case null -> noEnd && !byHouse || tooLong ? "it lasts too long" : null;
            case RecordBody.House h -> noEnd ? null : "a house record has no end";
            case Revocation v when v.isOfKey() -> noEnd ? null : "revoking a key has no end";
            case Revocation v -> {
                if (noEnd || tooLong) yield "it lasts too long";
                // It must outlast what it voids, or that would come back.
                var act = byHouse ? null : act(v);
                boolean enough = act != null ? !r.end().isBefore(act.end()) : r.validForSeconds() == Protocol.LONGEST_RECORD.toSeconds();
                yield enough ? null : "it does not last as long as what it revokes";
            }
            case RecordBody.Invitation i -> noEnd || r.validForSeconds() > Protocol.LONGEST_INVITATION.toSeconds() ? "it lasts too long" : null;
            default -> noEnd || tooLong ? "it lasts too long" : null;
        };
    }

    /** What a revocation is about, as far as this list knows it: every version. */
    private List<Kept> targets(Revocation v) { return List.copyOf(kept.getOrDefault(new Place(v.ofType(), v.ofRecord()), Map.of()).values()); }

    /**
     * The act whose end a revocation must outlast; null if there is none, or it is not known. A further key is kept after
     * it has ended, so a revocation of one lasts as long as any can, like one of a machine or a person.
     */
    private HouseRecord act(Revocation v) {
        return targets(v).stream().filter(t -> t.body() != null && t.body().isAct() && !(t.body() instanceof OwnKey)).map(Kept::record).findFirst().orElse(null);
    }

    /** Whoever renews something late must still find out that it was taken back. So all is remembered for as long as that is allowed. */
    private static final Duration REMEMBERED = Protocol.LATE_RENEWAL.plus(Protocol.RECORD_SLACK);

    /**
     * When a record may be forgotten: that long after it cannot matter any more. For an act, that is when it has ended.
     * For a record about a key, when anything it replaced must have ended too: a machine that was off could otherwise
     * bring an older one back. For a further key, when everything it can have taken back has ended, because it shows whose
     * word that was; and for what took the key back, not before the key.
     */
    private static Instant forgetAt(Kept k) {
        var r = k.record();
        if (r.validForSeconds() == 0) return Instant.MAX;
        return switch (k.body()) {
            case OwnKey o -> r.end().plus(Protocol.RECORD_SLACK).plus(Protocol.LONGEST_RECORD).plus(REMEMBERED);
            case Revocation v when v.ofType().equals(RecordBody.KEY) -> r.signedAt().plus(Protocol.LONGEST_RECORD.multipliedBy(2)).plus(Protocol.RECORD_SLACK).plus(REMEMBERED);
            case RecordBody b when b.isAct() || b instanceof Revocation -> r.end().plus(REMEMBERED);
            case null, default -> r.signedAt().plus(Protocol.LONGEST_RECORD).plus(REMEMBERED);
        };
    }

    private void sweep(Instant now) {
        while (!leaving.isEmpty() && !now.isBefore(forgetAt(leaving.first()))) remove(leaving.first());
    }

    /** The public key that a record says it was signed with, if the list has ever been told that it is theirs. Enough to check a signature with. */
    private Optional<byte[]> keyThatSigned(HouseRecord r) {
        if (isHouses(r)) return Optional.of(houseKey);
        if (r.signerId().equals(r.inNameOf())) {
            return kept.getOrDefault(new Place(RecordBody.PERSON, r.signerId()), Map.of()).values().stream().findFirst().map(k -> ((Person) k.body()).key());
        }
        return furtherKeys.getOrDefault(new Hand(r.signerId(), r.inNameOf()), Set.of()).stream().findFirst().map(k -> ((OwnKey) k.body()).key());
    }

    // ── who may sign what ─────────────────────────────────────────────────

    /** Why a record's signer may not make it, now; null when they may. */
    private String signerProblem(Kept k, Look look) {
        var r = k.record();
        boolean byHouse = isHouses(r);
        return switch (k.body()) {
            case RecordBody.House h -> byHouse ? null : "only the house key may sign this";
            case RecordBody.Machine m -> byHouse ? null : "only the house key may sign this";
            case Person p -> byHouse ? null : giving(r, houseId, t -> t instanceof Target.People || t instanceof Target.Everything, look);
            case RecordBody.Invitation i -> byHouse ? null : giving(r, houseId, t -> t instanceof Target.People || t instanceof Target.Everything, look);
            case OwnKey o -> !byHouse && r.signerId().equals(r.inNameOf()) && isTheirWord(r, look) ? null : "only the person whose key it is may sign this";
            case Membership m -> giving(r, m.group().ownerId(), t -> t.covers(new Thing.Members(m.group())), look);
            case Grant g when g.manages() -> isOwnersWord(r, g.ownerId(), look) ? null : "only the owner of something can let somebody manage it";
            case Grant g -> giving(r, g.ownerId(), t -> t.meets(g.on()), look);
            case Revocation v -> {
                if (byHouse) yield v.ofKey().equals(houseId) ? "the house key cannot be revoked" : null;
                if (v.isOfKey()) yield "only the house key may sign this";
                var targets = targets(v);
                if (targets.isEmpty()) yield "this list does not know what it revokes";
                yield targets.stream().anyMatch(t -> stands(k, t, look)) ? null : "only whoever gave it, or whose it is, can take it back";
            }
            case null -> byHouse ? null : "only the house key may sign what this version does not know";
        };
    }

    private String giving(HouseRecord r, String ownerId, Predicate<Target> covers, Look look) {
        return isOwnersWord(r, ownerId, look) || !managers(r, ownerId, covers, look).isEmpty() ? null : "its signer may not give this";
    }

    /** More about a refusal. Only for whoever reads it: nothing is worked out from it, so it cannot go in circles. */
    private String whyNot(HouseRecord r, Look look) {
        if (isHouses(r)) return "";
        var p = letIn(r.inNameOf(), false, look).found();
        return p.good() ? "" : ": they do not count, " + p.problem();
    }

    /** Whether a record is the word of whoever owns the things it is about. */
    private boolean isOwnersWord(HouseRecord r, String ownerId, Look look) { return r.inNameOf().equals(ownerId) && isTheirWord(r, look); }

    /** Whether a record is the word of the one in whose name it is: they count now, and the key is theirs now and was when it signed. */
    private boolean isTheirWord(HouseRecord r, Look look) {
        return isHouses(r) || letIn(r.inNameOf(), false, look).found().good() && isTheirKey(r, look);
    }

    private boolean isTheirKey(HouseRecord r, Look look) {
        if (r.signerId().equals(r.inNameOf())) return true;
        var since = theirsSince(new Hand(r.signerId(), r.inNameOf()), look);
        return since.isPresent() && !r.signedAt().isBefore(since.get());
    }

    /** The same of what somebody took back, which goes on standing: the key was theirs when it signed, and was not given up. */
    private boolean wasTheirWord(HouseRecord r, Look look) {
        return isHouses(r) || r.signerId().equals(r.inNameOf()) || notGivenUp(new Hand(r.signerId(), r.inNameOf()), look).stream()
            .anyMatch(k -> !r.signedAt().isBefore(k.record().since()) && !r.signedAt().isAfter(k.record().end().plus(Protocol.RECORD_SLACK)));
    }

    /** The records that say a further key is somebody's, ended or not, but for those they took back. */
    private List<Kept> notGivenUp(Hand hand, Look look) {
        return look.once(() -> furtherKeys.getOrDefault(hand, Set.of()).stream().filter(k -> !isRevoked(k, look)).toList(), "not given up", hand);
    }

    /** Since when a further key has been somebody's without a break; empty when it is not theirs now. */
    private Optional<Instant> theirsSince(Hand hand, Look look) {
        return look.once(() -> isKeyRevoked(hand.keyId()) ? Optional.<Instant>empty()
            : notGivenUp(hand, look).stream().map(Kept::record).filter(k -> !hasEnded(k, look.now)).map(HouseRecord::since).min(Comparator.naturalOrder()), "theirs since", hand);
    }

    /** A grant that lets somebody manage, and since when it has done that for them. */
    private record Managing(Kept by, Instant since) {}

    /**
     * The grants that let whoever signed a record manage what it gives. The owner must have signed each of them, and the
     * membership if it is for a group: managing is never passed on. Whoever manages something of the house must have been
     * let in by the house key itself, and what they signed before that does not count. Nor does what anybody signed before
     * they were let manage. So "not now" ends for good what a manager of the house gave, and taking back the managing ends
     * for good what anybody gave by it.
     */
    private List<Managing> managers(HouseRecord r, String ownerId, Predicate<Target> covers, Look look) {
        // Whether they count is asked there. For what is the house's only its own word will do: two who let each other in would
        // have this go round in circles.
        if (isHouses(r) || !isTheirKey(r, look)) return List.of();
        return managedBy(r.inNameOf(), ownerId, look).stream().filter(m -> {
            var g = m.by().grant();
            return !r.signedAt().isBefore(m.since()) && (g.longest().isZero() || r.validForSeconds() <= g.longest().toSeconds()) && covers.test(g.on());
        }).toList();
    }

    /** Everything that lets a person manage things of one owner now. */
    private List<Managing> managedBy(String personId, String ownerId, Look look) {
        return look.once(() -> {
            boolean ofHouse = ownerId.equals(houseId);
            var person = letIn(personId, ofHouse, look);
            var found = new ArrayList<Managing>();
            if (!person.found().good()) return found;
            for (var k : managing.getOrDefault(ownerId, Set.of())) {
                var g = k.grant();
                var since = switch (g.who()) {
                    // By the name that they are let in under here: the house's word, where that is what it takes.
                    case Who.Person p -> p.id().equals(personId) && isCalledSo(p, person.found().body()) ? Optional.of(k.record().since()) : Optional.<Instant>empty();
                    case Who.Group group -> inSince(personId, group.name(), look).map(in -> later(in, k.record().since()));
                    case Who.Everyone e -> Optional.<Instant>empty();
                };
                if (since.isEmpty() || lifeProblem(k, look) != null || !isOwnersWord(k.record(), ownerId, look)) continue;
                // Since when they are in matters for what is the house's, and there the house key itself says it.
                found.add(new Managing(k, later(later(since.get(), g.start()), ofHouse ? person.since() : Instant.EPOCH)));
            }
            return found;
        }, "managed by", personId, ownerId);
    }

    /** Since when somebody has been in a group by the word of its owner; empty when they are not. */
    private Optional<Instant> inSince(String personId, GroupName group, Look look) {
        return look.once(() -> membershipsOf(personId, group).filter(m -> lifeProblem(m, look) == null && !isCalledOtherwise(m.body(), look) && isOwnersWord(m.record(), group.ownerId(), look))
            .map(m -> m.record().since()).min(Comparator.naturalOrder()), "in since", personId, group);
    }

    private Stream<Kept> membershipsOf(String personId, GroupName group) {
        return members.getOrDefault(group, Map.of()).getOrDefault(personId, Set.of()).stream();
    }

    // ── what still counts ─────────────────────────────────────────────────

    private static boolean hasEnded(HouseRecord r, Instant now) { return r.validForSeconds() != 0 && now.isAfter(r.end().plus(Protocol.RECORD_SLACK)); }

    /** Why a record has ended or was taken back; null while it lives. Says nothing of its signer. */
    private String lifeProblem(Kept k, Look look) {
        if (isRevoked(k, look)) return "it was revoked";
        return hasEnded(k.record(), look.now) ? "it ended at " + k.record().end() : null;
    }

    private boolean isRevoked(Kept k, Look look) {
        boolean act = k.body() != null && k.body().isAct();
        return revokedBy.getOrDefault(k.place(), Set.of()).stream().anyMatch(v -> stands(v, k, look) && (act || !k.record().signedAt().isAfter(v.record().signedAt())));
    }

    /**
     * Whether a revocation is by somebody who can take this back: the one in whose name it was signed, with whichever of
     * their keys, or the person whose things it is about. The house key can take back all but what people gave of their
     * own. It goes on standing when whoever signed it leaves: what was taken away must not come back by itself.
     */
    private boolean stands(Kept revocation, Kept target, Look look) {
        var by = revocation.record();
        var person = ownerOf(target).filter(o -> !o.equals(houseId));
        if (isHouses(by)) return person.isEmpty();
        // A further key adds no keys and takes none. So this never asks about a key to find out about a key.
        if (target.body() instanceof OwnKey) return revocation.hand().equals(target.hand());
        return (by.inNameOf().equals(target.record().inNameOf()) || person.filter(by.inNameOf()::equals).isPresent()) && wasTheirWord(by, look);
    }

    /**
     * What a key took back, and would come back if that key were revoked: everything a key signed goes with it, or else
     * whoever stole it could go on taking away. So before a key is revoked, what is in here and was meant should be taken
     * back again: what is the house's with the house key, and what is a person's own by that person, with another key.
     *
     * @param keyId the fingerprint of the key
     * @param now   the current time
     * @return the revocations, to be signed again
     */
    public synchronized List<Revocation> takenBackWith(String keyId, Instant now) {
        var look = new Look(now);
        return everythingBy(keyId).stream()
            .filter(k -> k.body() instanceof Revocation v && targets(v).stream().anyMatch(t -> stands(k, t, look) && !hasEnded(t.record(), now)))
            .map(k -> (Revocation) k.body()).distinct().toList();
    }

    /**
     * What a person signs, with the key their id is made from, to give up a further key: one revocation for each record
     * that says the key is theirs, the ended ones too. Everything it signed in their name goes with it, as in
     * {@link #takenBackWith}. Whoever passes a phone on does this first.
     *
     * @param personId the person
     * @param keyId    the fingerprint of the further key
     * @param now      the current time
     * @return the revocations, to be signed; none when there is nothing to give up
     */
    public synchronized List<Revocation> givingUp(String personId, String keyId, Instant now) {
        return notGivenUp(new Hand(keyId, personId), new Look(now)).stream().map(k -> Revocation.of(k.record())).toList();
    }

    /**
     * Whether a key was revoked. Such a key gives nothing that counts, ever again.
     *
     * @param keyId the fingerprint of the key
     * @return true if it was
     */
    public synchronized boolean isKeyRevoked(String keyId) { return revokedKeys.contains(keyId); }

    /**
     * Whether this list has ever heard of a key, in whatever state: a machine's, a person's, a further one of somebody, a
     * revoked one. Whoever is let in as somebody new must come with a key that it has not: an old one would bring back
     * what it had, under another name.
     *
     * @param keyId the fingerprint of the key
     * @return true if it has
     */
    public synchronized boolean hasHeardOf(String keyId) {
        return keyId.equals(houseId) || revokedKeys.contains(keyId) || kept.containsKey(new Place(RecordBody.PERSON, keyId)) || kept.containsKey(new Place(RecordBody.MACHINE, keyId))
            || furtherKeys.keySet().stream().anyMatch(h -> h.keyId().equals(keyId)) || !everythingBy(keyId).isEmpty();
    }

    /**
     * Why somebody may not say this, before they have signed it: so that nobody is asked to sign what would be refused.
     *
     * @param body     what they would sign
     * @param inNameOf who they are: a person's id, or the house's
     * @param now      the current time
     * @return the reason, or empty if it would count
     */
    public synchronized String problemWithSaying(RecordBody body, String inNameOf, Instant now) {
        var k = new Kept(HouseRecord.draft(body, houseId, inNameOf, inNameOf, now, now, Duration.ofDays(1)), body);
        var problem = signerProblem(k, new Look(now));
        return problem == null ? "" : problem;
    }

    /**
     * Why a record does not count now.
     *
     * @param r   the record
     * @param now the current time
     * @return the reason, or empty if it counts
     */
    public synchronized String problemWith(HouseRecord r, Instant now) {
        var k = kept.getOrDefault(new Place(r.type(), r.id()), Map.of()).get(new Hand(r.signerId(), r.inNameOf()));
        if (k == null || !k.record().equals(r)) return "it is not in the house list";
        var look = new Look(now);
        var problem = signerProblem(k, look);
        if (problem == null) problem = lifeProblem(k, look);
        if (problem == null && isCalledOtherwise(k.body(), look)) problem = "whoever it is for is not called '" + readIn(k.body()).orElseThrow().called() + "' in the house";
        return problem == null ? "" : problem;
    }

    /**
     * Whether a grant or a place in a group is good in all but one thing: whom it is for is called otherwise now than its signer read. It allows
     * nothing then. Whoever gave it, and meant them, gives it anew.
     *
     * @param r   the record
     * @param now the current time
     * @return true if that is what is wrong with it, and nothing else
     */
    public synchronized boolean isForAnotherName(HouseRecord r, Instant now) {
        var k = kept.getOrDefault(new Place(r.type(), r.id()), Map.of()).get(new Hand(r.signerId(), r.inNameOf()));
        if (k == null || !k.record().equals(r)) return false;
        var look = new Look(now);
        return signerProblem(k, look) == null && lifeProblem(k, look) == null && isCalledOtherwise(k.body(), look);
    }

    /** The one person whom something is given to, with the name that its signer read; empty for anything else. */
    private static Optional<Who.Person> readIn(RecordBody body) {
        return switch (body) {
            case Grant g when g.who() instanceof Who.Person p -> Optional.of(p);
            case Membership m -> Optional.of(new Who.Person(m.personId(), m.called()));
            case null, default -> Optional.empty();
        };
    }

    /** Whether the house knows whom something is given to now, and calls them something else than it says. */
    private boolean isCalledOtherwise(RecordBody body, Look look) {
        var p = readIn(body);
        if (p.isEmpty()) return false;
        var person = letIn(p.get().id(), false, look).found();
        return person.good() && !isCalledSo(p.get(), person.body());
    }

    /**
     * Whether a person is called what was read by whoever gave them something. This is asked wherever a grant or a place in
     * a group is matched with a person, and nowhere else: no record is refused for a name when it is taken in, because two
     * copies that heard of a name one after the other would then keep different ones. Both keys of the name have to fit.
     */
    private static boolean isCalledSo(Who.Person read, Person person) { return NameKey.isOf(read.called(), person.name()); }

    /**
     * Somebody whom the house's own key has let in, by its record of them that counts now. Whoever may let people in says
     * what those are called whom they let in, and can say another thing tomorrow, with whatever date; what the house's key
     * says of somebody nobody else changes. So what must not go to anybody else, such as somebody's camera, is only for
     * these, by the name in this record.
     *
     * @param personId the person
     * @param now      the current time
     * @return the person as the house itself has them, or why it has not confirmed them
     */
    public synchronized Found<Person> confirmed(String personId, Instant now) { return letIn(personId, true, new Look(now)).found(); }

    /**
     * Who of those whom the house's own key has let in has this name, or one that is the same ({@link NameKey}).
     *
     * @param name a name
     * @param now  the current time
     * @return their ids, in order
     */
    public synchronized List<String> confirmedAs(String name, Instant now) { return called(name, true, new Look(now)); }

    /**
     * Whether the house's own key has let somebody in, and nobody else whom it has let in has the same name, a program
     * neither. Of two who have one name, nobody can say whom whoever read it meant.
     *
     * @param personId the person
     * @param now      the current time
     * @return true if it is so
     */
    public synchronized boolean isConfirmedAlone(String personId, Instant now) {
        var look = new Look(now);
        var person = letIn(personId, true, look).found();
        return person.good() && called(person.body().name(), true, look).equals(List.of(personId));
    }

    /**
     * Who counts now and has this name, or one that is the same ({@link NameKey}). Whoever gives somebody a name asks this
     * first, and gives them another where somebody has it.
     *
     * @param name a name
     * @param now  the current time
     * @return their ids, in order
     */
    public synchronized List<String> called(String name, Instant now) { return called(name, false, new Look(now)); }

    private List<String> called(String name, boolean byHouse, Look look) {
        return kept.keySet().stream().filter(p -> p.type().equals(RecordBody.PERSON)).map(Place::id).filter(id -> {
            var p = letIn(id, byHouse, look).found();
            return p.good() && NameKey.same(p.body().name(), name);
        }).sorted().toList();
    }

    // ── asking ────────────────────────────────────────────────────────────

    /**
     * The house's own record.
     *
     * @param now the current time
     * @return the house, if its record has arrived
     */
    public synchronized Found<RecordBody.House> house(Instant now) {
        var k = kept.getOrDefault(new Place(RecordBody.HOUSE, houseId), Map.of()).get(houseHand);
        return k == null ? Found.no("it is not in the house list") : new Found<>((RecordBody.House) k.body(), k.record(), "");
    }

    /**
     * A machine. One that belongs to a person counts only while that person does.
     *
     * @param id  its id
     * @param now the current time
     * @return the machine, or why it does not count
     */
    public synchronized Found<RecordBody.Machine> machine(String id, Instant now) {
        var look = new Look(now);
        var m = machineAlone(id, look);
        if (!m.good() || m.body().ownerId().equals(houseId)) return m;
        var owner = letIn(m.body().ownerId(), false, look).found();
        return owner.good() ? m : Found.no("whoever it belongs to does not count: " + owner.problem());
    }

    /**
     * Every machine that counts now.
     *
     * @param now the current time
     * @return the machines, in order of name
     */
    public synchronized List<Found<RecordBody.Machine>> machines(Instant now) {
        return kept.keySet().stream().filter(p -> p.type().equals(RecordBody.MACHINE)).map(p -> machine(p.id(), now)).filter(Found::good)
            .sorted(Comparator.comparing((Found<RecordBody.Machine> m) -> m.body().name()).thenComparing(m -> m.record().id())).toList();
    }

    /**
     * Every machine that counts now and runs a message server for the house.
     *
     * @param now the current time
     * @return the carriers, in order of name
     */
    public List<Found<RecordBody.Machine>> carriers(Instant now) { return machines(now).stream().filter(m -> m.body().carries()).toList(); }

    private Found<RecordBody.Machine> machineAlone(String id, Look look) {
        var k = kept.getOrDefault(new Place(RecordBody.MACHINE, id), Map.of()).get(houseHand);
        if (k == null) return Found.no("it is not in the house list");
        if (isKeyRevoked(id)) return Found.no("its key was revoked");
        var problem = lifeProblem(k, look);
        return problem == null ? new Found<>((RecordBody.Machine) k.body(), k.record(), "") : Found.no(problem);
    }

    /**
     * A person.
     *
     * @param id  their id
     * @param now the current time
     * @return the person, or why they do not count
     */
    public synchronized Found<Person> person(String id, Instant now) { return letIn(id, false, new Look(now)).found(); }

    /** A person, and since when they have been let in without a break. */
    private record LetIn(Found<Person> found, Instant since) {
        static LetIn no(String problem) { return new LetIn(Found.no(problem), Instant.MAX); }
    }

    /**
     * While the house key says something of somebody, that decides; and if it put them out, only it lets them in again.
     * Otherwise it is enough that one who may let people in has done so and still may. So nobody can put out whom another
     * let in, whatever they sign about them.
     */
    private LetIn letIn(String id, boolean onlyByHouse, Look look) {
        return look.once(() -> {
            var place = new Place(RecordBody.PERSON, id);
            var versions = kept.getOrDefault(place, Map.of());
            if (isKeyRevoked(id)) return LetIn.no("its key was revoked");
            var why = "it is not in the house list";
            var byHouse = versions.get(houseHand);
            if (byHouse != null) {
                var l = letIn(byHouse, look);
                if (l.found().good() || look.now.isBefore(byHouse.record().end())) return l;
                why = l.found().problem(); // it has ended, and says nothing any more
            }
            if (revokedBy.getOrDefault(place, Set.of()).stream().anyMatch(v -> isHouses(v.record()) && !hasEnded(v.record(), look.now)
                && (byHouse == null || !byHouse.record().signedAt().isAfter(v.record().signedAt())))) return LetIn.no("it was revoked");
            if (onlyByHouse) return LetIn.no(why);
            LetIn best = null;
            for (var k : versions.values().stream().sorted(OLDEST_FIRST).toList()) {
                if (k == byHouse) continue;
                if (signerProblem(k, look) != null) { why = "whoever let them in may not do that now"; continue; }
                var l = letIn(k, look);
                if (!l.found().good()) why = l.found().problem();
                // The one that binds them to no machine speaks for them.
                else if (best == null || !best.found().body().livesOn().isEmpty() && l.found().body().livesOn().isEmpty()) best = l;
            }
            return best == null ? LetIn.no(why) : best;
        }, "let in", id, onlyByHouse);
    }

    private LetIn letIn(Kept k, Look look) {
        var problem = lifeProblem(k, look);
        if (problem != null) return LetIn.no(problem);
        var p = (Person) k.body();
        var since = k.record().since();
        if (!p.livesOn().isEmpty()) {
            var home = machineAlone(p.livesOn(), look);
            if (!home.good()) return LetIn.no("the machine it lives on does not count: " + home.problem());
            since = later(since, home.record().since());
        }
        return new LetIn(new Found<>(p, k.record(), ""), since);
    }

    /**
     * A key of a person: the one their id is made from, or a further one they signed for.
     *
     * @param personId the person
     * @param keyId    the key
     * @param now      the current time
     * @return the public key, if the person counts and the key is theirs now
     */
    public synchronized Optional<byte[]> keyOf(String personId, String keyId, Instant now) {
        var look = new Look(now);
        var person = letIn(personId, false, look).found();
        if (!person.good()) return Optional.empty();
        if (keyId.equals(personId)) return Optional.of(person.body().key());
        var hand = new Hand(keyId, personId);
        return theirsSince(hand, look).map(since -> ((OwnKey) notGivenUp(hand, look).get(0).body()).key());
    }

    /**
     * Everything that allows a person something now. The owner of a thing needs none of it.
     *
     * @param personId who asks
     * @param thing    what they want it with
     * @param verb     what they want to do, such as {@link Grant#USE}
     * @param now      the current time
     * @return the grants, those without limits first
     */
    public synchronized List<Allowance> allowances(String personId, Thing thing, String verb, Instant now) {
        var look = new Look(now);
        if (!letIn(personId, false, look).found().good()) return List.of();
        return allowances(personId, thing, verb, g -> true, look)
            .sorted(Comparator.comparing((Allowance a) -> !a.grant().limits().isEmpty()).thenComparing(Allowance::grantId).thenComparing(Allowance::viaAccount)).toList();
    }

    /**
     * What lets somebody manage is found where it is also decided whether what they sign counts, so that this never says yes
     * to somebody whose word would be refused: a place in a group of managers that another manager gave is not enough.
     */
    private Stream<Allowance> allowances(String personId, Thing thing, String verb, Predicate<Grant> which, Look look) {
        if (!verb.equals(Grant.MANAGE)) return allowances(thing, g -> which.test(g) && g.may().contains(verb) && isFor(g, personId, thing, look), look);
        return managedBy(personId, thing.ownerId(), look).stream().map(Managing::by)
            .filter(k -> !look.now.isBefore(k.grant().start()) && k.grant().on().covers(thing) && which.test(k.grant()))
            .map(k -> new Allowance(k.record().id(), accountOf(k), k.grant(), "", null, true, today(look.now)));
    }

    /** Worked out one by one, so that whoever needs only one asks for no more. */
    private Stream<Allowance> allowances(Thing thing, Predicate<Grant> which, Look look) {
        var time = timeInHouse(look.now);
        return grants.getOrDefault(thing.ownerId(), Set.of()).stream().filter(k -> {
            var g = k.grant();
            return !look.now.isBefore(g.start()) && g.on().covers(thing) && which.test(g) && lifeProblem(k, look) == null;
        }).flatMap(k -> {
            var g = k.grant();
            boolean open = isOpen(g, time);
            var day = g.when().stream().anyMatch(w -> w.isOfYesterday(time)) ? today(look.now).minusDays(1) : today(look.now);
            if (isOwnersWord(k.record(), g.ownerId(), look)) return Stream.of(new Allowance(k.record().id(), accountOf(k), g, "", null, open, day));
            return managers(k.record(), g.ownerId(), t -> t.covers(thing), look).stream()
                .map(m -> new Allowance(k.record().id(), accountOf(k), g, accountOf(m.by()), m.by().grant(), open, day));
        });
    }

    private static boolean isOpen(Grant g, ZonedDateTime time) { return g.when().isEmpty() || g.when().stream().anyMatch(w -> w.isOpen(time)); }

    /** The first grant of a line of renewals in the same name: somebody else cannot have theirs counted with it. */
    private static String accountOf(Kept k) { return k.record().inNameOf() + "/" + (k.grant().renews().isEmpty() ? k.record().id() : k.grant().renews()); }

    /** What is counted: the accounts of all grants with limits that count now. */
    synchronized Set<String> limitedAccounts(Instant now) {
        var look = new Look(now);
        return Stream.concat(grants.values().stream(), managing.values().stream()).flatMap(Set::stream)
            .filter(k -> !k.grant().limits().isEmpty() && lifeProblem(k, look) == null).map(HouseList::accountOf).collect(java.util.stream.Collectors.toSet());
    }

    /**
     * How many bytes somebody may keep at an offer, in all and for now.
     *
     * @param personId the person
     * @param thing    an offer of storage
     * @param kept     what each person keeps there, in bytes
     * @param now      the current time
     * @return the bytes; {@link Long#MAX_VALUE} when no limit says how many, and 0 when nothing allows any
     */
    public synchronized long mayKeep(String personId, Thing.OfferOf thing, Map<String, Long> kept, Instant now) {
        var look = new Look(now);
        if (!letIn(personId, false, look).found().good()) return 0;
        if (thing.ownerId().equals(personId)) return Long.MAX_VALUE;
        var others = kept.keySet().stream().filter(p -> !p.equals(personId)).toList();
        long sum = 0;
        for (var a : allowances(personId, thing, Grant.USE, g -> true, look).filter(Allowance::open).toList()) {
            long room = Math.min(roomToKeep(a.grant(), a.grant().together(), others.stream().filter(p -> isFor(a.grant(), p, thing, look)).toList(), kept),
                a.via() == null ? Long.MAX_VALUE : roomToKeep(a.via(), true, others.stream().filter(p -> allowances(p, thing, Grant.USE, g -> true, look).anyMatch(x -> x.viaAccount().equals(a.viaAccount()))).toList(), kept));
            if (room == Long.MAX_VALUE) return room;
            sum = sum + room < 0 ? Long.MAX_VALUE : sum + room;
        }
        return sum;
    }

    /** What a grant leaves; nothing under a limit for more than one machine, because no machine knows what the others keep. */
    private static long roomToKeep(Grant g, boolean together, List<String> others, Map<String, Long> kept) {
        long room = Long.MAX_VALUE;
        for (var l : g.limits()) {
            if (!l.unit().equals(Limit.BYTES)) continue;
            boolean oneMachine = g.on() instanceof Target.Offers o && (!o.machineId().isEmpty() || !o.offerId().isEmpty());
            if (!oneMachine) return 0;
            room = Math.min(room, Math.max(0, l.amount() - (together ? others.stream().mapToLong(p -> kept.getOrDefault(p, 0L)).sum() : 0)));
        }
        return room;
    }

    private boolean isFor(Grant grant, String personId, Thing thing, Look look) {
        return switch (grant.who()) {
            case Who.Person p -> p.id().equals(personId) && !isCalledOtherwise(grant, look);
            case Who.Everyone e -> true;
            // Whoever runs a group can put themselves in it. So private data opens only to groups of the person whose it is.
            case Who.Group g -> (!(thing instanceof Thing.Data) || g.name().ownerId().equals(thing.ownerId())) && isMember(personId, g.name(), look);
        };
    }

    /**
     * Whether a person is in a group.
     *
     * @param personId the person
     * @param group    the group
     * @param now      the current time
     * @return true if a membership of theirs counts now
     */
    public synchronized boolean isMember(String personId, GroupName group, Instant now) { return isMember(personId, group, new Look(now)); }

    private boolean isMember(String personId, GroupName group, Look look) {
        return look.once(() -> membershipsOf(personId, group).anyMatch(m -> lifeProblem(m, look) == null && signerProblem(m, look) == null && !isCalledOtherwise(m.body(), look))
            && letIn(personId, false, look).found().good(), "member", personId, group);
    }

    /**
     * Whether a person may do something with a thing now, limits aside: it is theirs, or a grant allows it at this hour.
     *
     * @param personId who asks
     * @param thing    with what
     * @param verb     what they want to do
     * @param now      the current time
     * @return true if they may
     */
    public synchronized boolean may(String personId, Thing thing, String verb, Instant now) {
        var look = new Look(now);
        if (!letIn(personId, false, look).found().good()) return false;
        if (thing.ownerId().equals(personId)) return true;
        var time = timeInHouse(now);
        return allowances(personId, thing, verb, g -> isOpen(g, time), look).findAny().isPresent();
    }

    /**
     * The grant an offer is being kept for, if there is one now for somebody who can use it. When there are several: the
     * owner's word before a manager's, and then the one that began first.
     *
     * @param thing the offer
     * @param now   the current time
     * @return that grant
     */
    public synchronized Optional<Allowance> holder(Thing.OfferOf thing, Instant now) {
        var look = new Look(now);
        return allowances(thing, g -> g.holds() && isForSomebody(g, look), look).filter(Allowance::open)
            .min(Comparator.comparing((Allowance a) -> a.via() != null).thenComparing(a -> a.grant().start()).thenComparing(Allowance::grantId));
    }

    private boolean isForSomebody(Grant grant, Look look) {
        return switch (grant.who()) {
            case Who.Person p -> letIn(p.id(), false, look).found().good() && !isCalledOtherwise(grant, look);
            case Who.Everyone e -> true;
            case Who.Group g -> look.once(() -> members.getOrDefault(g.name(), Map.of()).keySet().stream().anyMatch(p -> isMember(p, g.name(), look)), "somebody in", g.name());
        };
    }

    /** The time in the house, or null when the house's record has not arrived. */
    private ZonedDateTime timeInHouse(Instant now) {
        var house = house(now);
        return house.good() ? now.atZone(house.body().zone()) : null;
    }

    /**
     * What day it is in the house.
     *
     * @param now the current time
     * @return the day, by UTC when the house's record has not arrived
     */
    public LocalDate today(Instant now) {
        var time = timeInHouse(now);
        return time == null ? LocalDate.ofInstant(now, ZoneOffset.UTC) : time.toLocalDate();
    }

    // ── signing what comes next ───────────────────────────────────────────

    /**
     * Sign a record in the name that the key itself makes: the house key, or the key that a person's id is made from. See
     * {@link #next(RecordBody, String, Signs, Duration, Instant)}.
     *
     * @param body     what it says
     * @param signer   the house key, or a person's
     * @param validFor how long it lasts
     * @param now      the current time
     * @return the signed record
     */
    public HouseRecord next(RecordBody body, Signs signer, Duration validFor, Instant now) { return next(body, signer.id(), signer, validFor, now); }

    /**
     * Sign a record so that it counts: later than any version or revocation of the same machine or person this list holds,
     * and later than the signer was let in. Without that, approving a machine again on a computer whose clock is a little
     * behind would change nothing. The record is not added; give it to {@link #add}.
     *
     * @param body     what it says
     * @param inNameOf in whose name: the house, or the person whose key it is
     * @param signer   the house key, or a person's, which may be a further one
     * @param validFor how long it lasts; ignored for a house record and a revocation, whose length follows from what they say
     * @param now      the current time
     * @return the signed record
     */
    public HouseRecord next(RecordBody body, String inNameOf, Signs signer, Duration validFor, Instant now) {
        return draftNext(body, inNameOf, signer.id(), validFor, now).signedBy(signer); // and not while the list is held: a phone may take its time
    }

    private synchronized HouseRecord draftNext(RecordBody body, String inNameOf, String signerId, Duration validFor, Instant now) {
        var look = new Look(now);
        Instant since = null; // what counts now goes on counting since it did
        if (body instanceof OwnKey o) {
            since = theirsSince(new Hand(o.keyId(), inNameOf), look).orElse(null);
        } else if (!body.isAct() && !(body instanceof Revocation)) {
            var before = kept.getOrDefault(new Place(body.type(), body.ownId().orElseThrow()), Map.of()).get(new Hand(signerId, inNameOf));
            if (before != null && goesOn(before, Duration.ZERO, look)) since = before.record().since();
        }
        return draft(body, inNameOf, signerId, validFor, earliest(body, inNameOf, signerId, look), since);
    }

    /** Whether what takes the place of a record goes on where that left off: it was not taken back, and has not ended too long ago. */
    private boolean goesOn(Kept old, Duration late, Look look) {
        return signerProblem(old, look) == null && !isRevoked(old, look) && !isKeyRevoked(old.record().id()) && !hasEnded(old.record(), look.now.minus(late));
    }

    /**
     * Renew a record in the name that the key itself makes. See
     * {@link #renew(HouseRecord, RecordBody, String, Signs, Duration, Instant)}.
     *
     * @param old      the earlier record
     * @param body     what the new one says
     * @param signer   the house key, or a person's
     * @param validFor how long it lasts
     * @param now      the current time
     * @return the signed record
     */
    public HouseRecord renew(HouseRecord old, RecordBody body, Signs signer, Duration validFor, Instant now) {
        return renew(old, body, signer.id(), signer, validFor, now);
    }

    /**
     * Sign a record that renews an earlier one, also when that ended up to thirty days ago, as if there had been no break:
     * what was signed on the strength of it counts, and what was used of it today is used. Not for somebody who was out and
     * is let in again: {@link #next} makes a new beginning of that. If the earlier one was revoked, this does too, and
     * also if this list does not know it, because then it cannot tell. An earlier grant or membership is not revoked by
     * this; do that when the new one has been added.
     *
     * @param old      the earlier record
     * @param body     what the new one says
     * @param inNameOf in whose name: the house, or the person whose key it is
     * @param signer   the house key, or a person's, which may be a further one
     * @param validFor how long it lasts
     * @param now      the current time
     * @return the signed record
     */
    public HouseRecord renew(HouseRecord old, RecordBody body, String inNameOf, Signs signer, Duration validFor, Instant now) {
        return draftRenewal(old, body, inNameOf, signer.id(), validFor, now).signedBy(signer);
    }

    private synchronized HouseRecord draftRenewal(HouseRecord old, RecordBody body, String inNameOf, String signerId, Duration validFor, Instant now) {
        var look = new Look(now);
        var at = earliest(body, inNameOf, signerId, look);
        var before = keptFor(new Kept(old, RecordBody.read(old.type(), old.body()).orElseThrow()));
        if (before == null || !goesOn(before, Protocol.LATE_RENEWAL, look)) return draft(body, inNameOf, signerId, validFor, at, null);
        if (body instanceof Grant g && before.body() instanceof Grant o) {
            var next = g.renewing(o.renews().isEmpty() ? before.record().id() : o.renews());
            body = !g.start().isAfter(at) && o.start().isBefore(g.start()) ? next.from(o.start()) : next; // it began when the old one did
        }
        return draft(body, inNameOf, signerId, validFor, at, before.record().since());
    }

    /** What the list keeps of a record now: itself, or what took its place; null if neither. */
    private Kept keptFor(Kept old) {
        var itself = kept.getOrDefault(old.place(), Map.of()).get(old.hand());
        if (itself != null || !(old.body() instanceof OwnKey o)) return itself;
        return furtherKeys.getOrDefault(new Hand(o.keyId(), old.record().inNameOf()), Set.of()).stream().filter(n -> takesThePlaceOf(n, old)).findFirst().orElse(null);
    }

    private HouseRecord draft(RecordBody body, String inNameOf, String signerId, Duration validFor, Instant at, Instant since) {
        var lasts = switch (body) {
            case RecordBody.House h -> Duration.ZERO;
            case Revocation v when v.isOfKey() -> Duration.ZERO;
            case Revocation v -> {
                var act = signerId.equals(houseId) ? null : act(v);
                if (act == null) yield Protocol.LONGEST_RECORD;
                var rest = Duration.ofSeconds(Math.max(1, Duration.between(at, act.end()).toSeconds() + 1));
                yield rest.compareTo(Protocol.LONGEST_RECORD) > 0 ? Protocol.LONGEST_RECORD : rest;
            }
            default -> validFor;
        };
        return HouseRecord.draft(body, houseId, inNameOf, signerId, at, since == null || since.isAfter(at) ? at : since, lasts);
    }

    private Instant earliest(RecordBody body, String inNameOf, String signerId, Look look) {
        var at = Protocol.moment(look.now);
        if (body instanceof Revocation v) {
            for (var k : targets(v)) at = later(at, k.record().signedAt());
        }
        if (!body.isAct()) {
            var place = new Place(body.type(), body.ownId().orElseThrow());
            for (var k : kept.getOrDefault(place, Map.of()).values()) at = later(at, k.record().signedAt().plusMillis(1));
            for (var k : revokedBy.getOrDefault(place, Set.of())) at = later(at, k.record().signedAt().plusMillis(1));
        }
        // Later than the key was theirs, and than they were let manage.
        at = later(at, theirsSince(new Hand(signerId, inNameOf), look).orElse(at));
        for (var owner : managing.keySet()) for (var m : managedBy(inNameOf, owner, look)) {
            if (!m.since().isAfter(look.now.plus(Protocol.RECORD_AHEAD))) at = later(at, m.since()); // if it begins later, it is of no use yet
        }
        return at;
    }

    private static Instant later(Instant a, Instant b) { return a.isAfter(b) ? a : b; }

    // ── catching up ───────────────────────────────────────────────────────

    /**
     * What this list holds, in short: one line for each record whose signer may make it now. What somebody signed that may
     * not is left out, because another copy would not take it.
     *
     * @param now the current time
     * @return a name for each record, and a mark that changes when the record does
     */
    public synchronized Map<String, String> digest(Instant now) {
        var d = new TreeMap<String, String>();
        toShare(now).forEach(r -> d.put(nameOf(r), r.mark()));
        return d;
    }

    /**
     * What another copy of this list lacks. When two machines meet, each sends the other this; then both hold the same.
     *
     * @param theirs the other copy's {@link #digest}
     * @param now    the current time
     * @return the records to send, in an order in which they can be taken in
     */
    public synchronized List<HouseRecord> lacking(Map<String, String> theirs, Instant now) {
        return toShare(now).filter(r -> !r.mark().equals(theirs.get(nameOf(r)))).toList();
    }

    private Stream<HouseRecord> toShare(Instant now) {
        sweep(now);
        var look = new Look(now);
        return inOrder(look).filter(k -> {
            if (signerProblem(k, look) != null) return false;
            // What a person took back is worth sending only to somebody who would take what it is about.
            return isHouses(k.record()) || !(k.body() instanceof Revocation v) || targets(v).stream().anyMatch(t -> signerProblem(t, look) == null);
        }).map(Kept::record);
    }

    /**
     * Everything the list keeps, in an order in which it can be taken in.
     *
     * @param now the current time, because the order depends on who counts
     * @return the records
     */
    public synchronized List<HouseRecord> records(Instant now) { return inOrder(new Look(now)).map(Kept::record).toList(); }

    private Stream<Kept> inOrder(Look look) {
        return kept.values().stream().flatMap(m -> m.values().stream())
            .sorted(Comparator.comparing((Kept k) -> rank(k, look)).thenComparing(k -> nameOf(k.record())));
    }

    /** Nothing may come before what it needs in order to be taken in. */
    private int rank(Kept k, Look look) {
        var r = k.record();
        boolean byHouse = isHouses(r);
        return switch (k.body()) {
            case Revocation v -> byHouse ? 0 : 9;
            case null -> byHouse ? 1 : 8;
            case RecordBody b when byHouse -> 1;
            case OwnKey o -> letIn(r.inNameOf(), true, look).found().good() ? 2 : 4; // of those whom the house let in
            case Person p -> 3; // let in by one of those, perhaps with a further key
            case Grant g when g.manages() -> 5;
            case Membership m when r.inNameOf().equals(m.group().ownerId()) -> 5; // it may make somebody a manager
            case RecordBody b -> 6;
        };
    }

    private static String nameOf(HouseRecord r) { return r.type() + "/" + r.id() + "/" + r.signerId() + "/" + r.inNameOf(); }
}
