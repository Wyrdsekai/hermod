package org.wyrdsekai.hermod;

import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * The gate of one machine. It finds out who is asking before it believes anything else in a request: the machine and
 * the person must count in the house list now, and both signatures must be good. Then: is it for this machine, is it
 * fresh, was it here before, is there such an offer, is it theirs or does a grant allow it with something left, and is
 * the offer free. It writes one line for each request.
 *
 * <p>A machine has one gate. It remembers what it has seen, so a second gate beside it would let everything in twice.</p>
 */
public final class LocalAdmissionGate implements AdmissionGate {

    private final HouseList list;
    private final String machineId;
    private final String ownerId;
    private final Function<String, Optional<Offer>> ownOffers;
    private final Predicate<String> handles;
    private final long tokenCeiling;
    private final DoorLedger ledger;
    private final Clock clock;
    private final Instant startedAt;
    /** Every request whose signatures were good, taken or not, until it can no longer be good. */
    private final Map<String, Instant> seen = new HashMap<>();
    /** Requests running now, and what each counts against. */
    private final Map<String, Running> running = new HashMap<>();

    private record Running(Known known, long budget) {}

    /** Whether this machine can take one more request now, given what it is doing. */
    public interface Room {
        /**
         * Whether there is room.
         *
         * @param offer   the offer that is asked for
         * @param running the offers that the requests now running were let in for, one for each request
         * @return true if it can begin at once
         */
        boolean isFor(Offer offer, List<Offer> running);
    }

    private final Room room;
    private final Elsewhere elsewhere;
    private final Predicate<String> counts;
    private volatile Predicate<Offer> byNameOnly = offer -> false;
    private volatile Predicate<Offer> answersWhileLent = offer -> false;

    /**
     * The gate of a machine.
     *
     * @param list         the house list
     * @param machineId    this machine
     * @param ownerId      whose machine this is, as it was told when it was set up: the id of the house or of a person. If
     *                     the list says otherwise it takes nothing, so nobody can take a machine over by signing a record.
     * @param ownOffers    this machine's offers as they are now, by id
     * @param handles      whether this machine can do a kind of task
     * @param tokenCeiling the largest budget one request may have here
     * @param ledger       where requests are written down
     * @param clock        this machine's clock
     */
    public LocalAdmissionGate(HouseList list, String machineId, String ownerId, Function<String, Optional<Offer>> ownOffers,
                              Predicate<String> handles, long tokenCeiling, DoorLedger ledger, Clock clock) {
        this(list, machineId, ownerId, ownOffers, handles, tokenCeiling, ledger, clock, (offer, running) -> true, Elsewhere.NOTHING, unit -> false);
    }

    /**
     * The gate of a machine that does only so much at once, and counts together with the others.
     *
     * @param list         the house list
     * @param machineId    this machine
     * @param ownerId      whose machine this is, as it was told when it was set up
     * @param ownOffers    this machine's offers as they are now, by id
     * @param handles      whether this machine can do a kind of task
     * @param tokenCeiling the largest budget one request may have here
     * @param ledger       where requests are written down
     * @param clock        this machine's clock
     * @param room         whether it can take one more now
     * @param elsewhere    what was used at the other machines
     * @param counts       which limits are counted by whatever does the work
     */
    public LocalAdmissionGate(HouseList list, String machineId, String ownerId, Function<String, Optional<Offer>> ownOffers,
                              Predicate<String> handles, long tokenCeiling, DoorLedger ledger, Clock clock, Room room, Elsewhere elsewhere, Predicate<String> counts) {
        this.counts = counts;
        this.room = room;
        this.elsewhere = elsewhere;
        this.list = list;
        this.machineId = machineId;
        this.ownerId = ownerId;
        this.ownOffers = ownOffers;
        this.handles = handles;
        this.tokenCeiling = tokenCeiling;
        this.ledger = ledger;
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    /**
     * Says which of this machine's offers take a grant of their own. For those the door counts only grants that name
     * them: what the offer is, or the offer itself. A grant for a whole kind, for every offer of a machine or for
     * everything does not open them, though the house's list says that it covers them: a machine may ask for more
     * than the list does, never for less. Hours, limits and what is written down are then those of the grant that
     * names it. Whoever owns the offer needs none, as always; and whoever may manage it is let in by what they have,
     * since they could give themselves the grant that names it.
     *
     * @param which the offers that are opened only by name; none, until this is said
     */
    public void byNameOnly(Predicate<Offer> which) { this.byNameOnly = which; }

    /**
     * Says for which of this machine's offers the work answers also while they are lent. A request for one of those is
     * not put off because its state is {@link OfferState#LENT}: whoever has it could not give it back otherwise, nor
     * ask how it is, and the work itself says no to anybody else. Everything else is checked as for any offer, and any
     * state but free and lent puts it off as ever.
     *
     * @param which the offers whose work answers also while they are lent; none, until this is said
     */
    public void answersWhileLent(Predicate<Offer> which) { this.answersWhileLent = which; }

    /**
     * Whether a grant names an offer, and does not merely cover it.
     *
     * @param on    what the grant is for
     * @param offer the offer
     * @return true for a grant that says what the offer is, or which offer
     */
    public static boolean names(Target on, Offer offer) {
        return on instanceof Target.Offers o && (!o.what().isEmpty() && o.what().equals(offer.what()) || !o.offerId().isEmpty() && o.offerId().equals(offer.id()));
    }

    /** What is known about a request so far; only proven things are written down. */
    private static final class Known {
        String person = "";
        String machine = "";
        String grant = "";
        String via = "";
        LocalDate day;
        Offer offer;
        Duration notice = Protocol.USUAL_NOTICE;
    }

    @Override
    public synchronized Decision consider(TaskEnvelope e) {
        var now = clock.instant();
        var known = new Known();
        known.day = list.today(now);
        var decision = decide(e, now, known);
        boolean admitted = decision.verdict() == Verdict.ADMIT;
        try {
            ledger.write(new DoorLedger.Line(now, known.day, known.person, known.machine, known.grant, known.via, known.offer == null ? "" : known.offer.id(),
                known.offer == null ? "" : known.offer.kind(), e.tokenBudget(), admitted, decision.why()));
        } catch (RuntimeException ex) {
            // What cannot be written down cannot be counted against anybody, so it is not lent.
            return admitted ? Decision.refuse(Why.OTHER, "this machine cannot write down what it lends") : decision;
        }
        if (admitted) running.put(nameOf(e.machineId(), e.envelopeId()), new Running(known, e.tokenBudget()));
        return decision;
    }

    private Decision decide(TaskEnvelope e, Instant now, Known known) {
        if (e.version() != Protocol.VERSION) return Decision.refuse(Why.NOT_OURS, "this machine speaks protocol " + Protocol.VERSION);
        if (!e.houseId().equals(list.houseId())) return Decision.refuse(Why.NOT_OURS, "this machine is of another house");

        // Who sent it. Until both signatures are good, nothing in the request is believed.
        var from = list.machine(e.machineId(), now);
        if (!from.good()) return Decision.refuse(Why.UNKNOWN_SENDER, "the sending machine does not count: " + from.problem());
        if (!Keys.verify(from.body().key(), e.machineBytes(), e.machineSignature())) {
            return Decision.refuse(Why.BAD_SIGNATURE, "the sending machine's signature is not good");
        }
        known.machine = e.machineId();
        var person = list.person(e.personId(), now);
        if (!person.good()) return Decision.refuse(Why.UNKNOWN_SENDER, "the person does not count: " + person.problem());
        var key = list.keyOf(e.personId(), e.personKeyId(), now);
        if (key.isEmpty()) return Decision.refuse(Why.UNKNOWN_SENDER, "the key that signed is not one of this person's");
        if (!Keys.verify(key.get(), e.personBytes(), e.personSignature())) {
            return Decision.refuse(Why.BAD_SIGNATURE, "the person's signature is not good");
        }
        known.person = e.personId();

        if (!e.targetId().equals(machineId)) return Decision.refuse(Why.NOT_FOR_US, "this request is for another machine");
        if (!from.body().uses()) return Decision.refuse(Why.UNKNOWN_SENDER, "the sending machine may not use the pool");
        if (!person.body().livesOn().isEmpty() && !person.body().livesOn().equals(e.machineId())) {
            return Decision.refuse(Why.UNKNOWN_SENDER, "this program asks from another machine than its own");
        }

        var late = timeProblem(e, now);
        if (late != null) return late;
        // Remembered whether it is then taken or not: a request that was refused as busy must not come back by another hand.
        if (!remember(e.machineId(), e.envelopeId(), e.expiresAt().plus(Protocol.REQUEST_SLACK), now)) {
            return Decision.refuse(Why.SEEN_BEFORE, "this request was here before");
        }

        var self = list.machine(machineId, now);
        if (!self.good()) return Decision.refuse(Why.NO_SUCH_OFFER, "this machine does not count: " + self.problem());
        if (!self.body().ownerId().equals(ownerId)) return Decision.refuse(Why.NO_SUCH_OFFER, "the house list says this machine is somebody else's than it was told");
        var offer = ownOffers.apply(e.offerId()).filter(o -> self.body().shares() && self.body().offers().contains(o.kind()));
        if (offer.isEmpty()) return Decision.refuse(Why.NO_SUCH_OFFER, "this machine has no such offer");
        known.offer = offer.get();
        if (!handles.test(e.taskType())) return Decision.refuse(Why.NO_SUCH_OFFER, "this machine does not do that kind of task");
        if (e.tokenBudget() > tokenCeiling) {
            return Decision.refuse(Why.TOO_LARGE, "a budget of " + e.tokenBudget() + " is above this machine's " + tokenCeiling);
        }
        return permission(e, new Thing.OfferOf(ownerId, machineId, offer.get()), now, known);
    }

    private Decision timeProblem(TaskEnvelope e, Instant now) {
        if (e.signedAt().isAfter(now.plus(Protocol.REQUEST_SLACK))) return Decision.refuse(Why.BAD_TIME, "the request is dated in the future");
        var lives = Duration.between(e.signedAt(), e.expiresAt());
        if (lives.isNegative() || lives.compareTo(Protocol.LONGEST_REQUEST) > 0) {
            return Decision.refuse(Why.BAD_TIME, "a request lives " + Protocol.LONGEST_REQUEST.toSeconds() + " seconds at most");
        }
        if (now.isAfter(e.expiresAt().plus(Protocol.REQUEST_SLACK))) return Decision.refuse(Why.BAD_TIME, "the request has expired");
        // What was seen before a restart is forgotten, so nothing that could have been seen then is taken now.
        if (e.signedAt().isBefore(startedAt.plus(Protocol.REQUEST_SLACK))) {
            return Decision.refuse(Why.JUST_STARTED, "this machine has just started; ask again in a moment");
        }
        return null;
    }

    private boolean remember(String fromMachine, String envelopeId, Instant until, Instant now) {
        seen.values().removeIf(now::isAfter);
        return seen.putIfAbsent(nameOf(fromMachine, envelopeId), until) == null;
    }

    private Decision permission(TaskEnvelope e, Thing.OfferOf thing, Instant now, Known known) {
        var refusedProof = "";
        for (var r : e.proof()) {
            var added = list.add(r, now);
            if (added.outcome() == HouseList.Outcome.REFUSED && refusedProof.isEmpty()) refusedProof = " (what came with the request was refused: " + added.reason() + ")";
        }
        if (!Task.NONE.equals(e.dataDomain())) {
            var data = PrivateData.parse(e.dataDomain());
            if (!thing.offer().residency().contains(e.dataDomain())) return Decision.refuse(Why.NO_SUCH_OFFER, "'" + data.name() + "' does not live here");
            if (!list.may(e.personId(), new Thing.Data(data), e.dataAccess(), now)) {
                return Decision.refuse(Why.NOT_ALLOWED, "the person whose '" + data.name() + "' this is has not let you " + e.dataAccess() + " it" + refusedProof);
            }
        }

        var holder = list.holder(thing, now);
        boolean theirs = thing.ownerId().equals(e.personId());
        if (!theirs || holder.isPresent()) {
            var covering = list.allowances(e.personId(), thing, Grant.USE, now);
            // An offer that takes a grant of its own: one for every service, or for everything, was not meant to say this.
            boolean byName = byNameOnly.test(thing.offer()) && !list.may(e.personId(), thing, Grant.MANAGE, now);
            var allowed = byName ? covering.stream().filter(a -> names(a.grant().on(), thing.offer())).toList() : covering;
            if (allowed.isEmpty() && !theirs) return Decision.refuse(Why.NOT_ALLOWED, (covering.isEmpty() ? "nothing allows you this " + thing.offer().kind() : "this takes a grant of its own, which names it") + refusedProof);
            if (holder.isPresent()) { // it is being kept for somebody; only that grant will do
                allowed = allowed.stream().filter(a -> a.grantId().equals(holder.get().grantId())).toList();
                if (allowed.isEmpty()) return Decision.queue("lent");
            }
            if (allowed.stream().noneMatch(Allowance::open)) return Decision.refuse(Why.NOT_ALLOWED, "not at this hour");
            String full = null;
            for (var a : allowed) {
                if (!a.open()) continue;
                full = fullness(a, e);
                if (full == null) {
                    known.grant = a.account();
                    known.via = a.viaAccount();
                    known.day = a.day();
                    known.notice = a.grant().notice();
                    break;
                }
            }
            if (full != null) return Decision.refuse(Why.OVER_LIMIT, full);
        }
        if (!room.isFor(thing.offer(), running.values().stream().map(r -> r.known().offer).toList())) return Decision.queue("lent"); // to others, for now
        return switch (thing.offer().state()) {
            case FREE -> Decision.admit();
            case LENT -> holder.isPresent() || answersWhileLent.test(thing.offer()) ? Decision.admit() : Decision.queue("lent");
            default -> Decision.queue("busy"); // and nobody is told why
        };
    }

    /** Why a grant has no room for this request; null when it has. Its own limits, and those of the manager who gave it. */
    private String fullness(Allowance a, TaskEnvelope e) {
        var each = a.grant().together() ? "" : e.personId();
        var owner = a.grant().ownerId();
        var own = fullness(a.grant().limits(), e.tokenBudget(), () -> running(k -> k.grant.equals(a.account()) && (each.isEmpty() || k.person.equals(each))) + elsewhere.running(a.account(), each, owner),
            () -> ledger.tokensUnder(a.account(), each, a.day()) + elsewhere.tokens(a.account(), each, a.day(), owner));
        if (own != null || a.via() == null) return own;
        return fullness(a.via().limits(), e.tokenBudget(), () -> running(k -> k.via.equals(a.viaAccount())) + elsewhere.runningVia(a.viaAccount(), owner),
            () -> ledger.tokensVia(a.viaAccount(), a.day()) + elsewhere.tokensVia(a.viaAccount(), a.day(), owner));
    }

    private long running(Predicate<Known> which) { return running.values().stream().map(Running::known).filter(which).count(); }

    private String fullness(List<Limit> limits, long budget, LongSupplier runs, LongSupplier usedToday) {
        for (var l : limits) {
            switch (l.unit()) {
                case Limit.AT_ONCE -> {
                    if (runs.getAsLong() >= l.amount()) return l.amount() + " at once, and they are running";
                }
                case Limit.TOKENS_A_DAY -> {
                    if (budget <= 0) return "a request that is counted in tokens must say how many";
                    boolean alone = elsewhere.isCutOff();
                    long left = Math.max(0, (alone ? l.amount() / Protocol.PART_WHEN_CUT_OFF : l.amount()) - usedToday.getAsLong());
                    if (budget > left) return left + " tokens are left for today" + (alone ? ", while this machine cannot hear the others" : "");
                }
                // A limit nobody counts is not a limit, so it lets nothing through.
                default -> { if (!counts.test(l.unit())) return "this machine cannot count '" + l.unit() + "'"; }
            }
        }
        return null;
    }

    private static String nameOf(String fromMachine, String envelopeId) { return fromMachine + "/" + envelopeId; }

    @Override
    public synchronized void finished(TaskEnvelope e, long tokens) {
        var r = running.remove(nameOf(e.machineId(), e.envelopeId()));
        if (r == null || tokens < 0 || tokens == r.budget()) return;
        var k = r.known();
        try {
            ledger.write(new DoorLedger.Line(clock.instant(), k.day, k.person, k.machine, k.grant, k.via, k.offer.id(), k.offer.kind(), tokens - r.budget(), true, Why.SETTLED));
        } catch (RuntimeException ex) { /* then it counts with its whole budget */ }
    }

    @Override
    public synchronized Duration notice(TaskEnvelope e) {
        var r = running.get(nameOf(e.machineId(), e.envelopeId()));
        return r == null ? Duration.ZERO : r.known().notice;
    }

    /**
     * What was lent here under grants with limits, yesterday and today, and what of it runs now. Other doors count it too.
     *
     * @return the sums; none of what is used without a limit, which is nobody's business
     */
    public synchronized List<Used.Sum> used() {
        var now = clock.instant();
        var limited = list.limitedAccounts(now);
        record Key(String account, String via, String person, LocalDate day) {}
        var sums = new java.util.LinkedHashMap<Key, long[]>();
        for (var s : ledger.sums(list.today(now).minusDays(1))) sums.put(new Key(s.account(), s.viaAccount(), s.personId(), s.day()), new long[]{s.tokens(), 0});
        for (var r : running.values()) if (!r.known().grant.isEmpty()) sums.computeIfAbsent(new Key(r.known().grant, r.known().via, r.known().person, r.known().day), k -> new long[2])[1]++;
        return sums.entrySet().stream().filter(s -> limited.contains(s.getKey().account()) || limited.contains(s.getKey().via()))
            .map(s -> new Used.Sum(s.getKey().account(), s.getKey().via(), s.getKey().person(), s.getKey().day(), s.getValue()[0], s.getValue()[1])).toList();
    }

    @Override
    public synchronized boolean accepts(Cancel c) {
        var now = clock.instant();
        if (c.version() != Protocol.VERSION || !c.houseId().equals(list.houseId()) || !c.targetId().equals(machineId)) return false;
        if (Duration.between(c.signedAt(), now).abs().compareTo(Protocol.REQUEST_SLACK) > 0) return false;
        var from = list.machine(c.machineId(), now);
        if (!from.good() || !Keys.verify(from.body().key(), c.signedBytes(), c.signature())) return false;
        // If the request is still on its way, it must not be taken when it arrives.
        remember(c.machineId(), c.envelopeId(), now.plus(Protocol.LONGEST_REQUEST).plus(Protocol.REQUEST_SLACK).plus(Protocol.REQUEST_SLACK), now);
        return true;
    }
}
