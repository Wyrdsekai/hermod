package org.wyrdsekai.hermod;

import org.wyrdsekai.hermod.RecordBody.Grant;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A house for tests: a house key, a list, and a clock that only moves when it is told to. */
final class TestHouse {

    /** Moves by hand. */
    static final class HandClock extends Clock {
        Instant now = Instant.parse("2026-12-16T12:00:00Z");
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return this; }
        void pass(Duration d) { now = now.plus(d); }
    }

    static final Duration YEAR = Duration.ofDays(365);

    final SigningKey key = SigningKey.generate();
    final HandClock clock = new HandClock();
    final HouseList list = new HouseList(key.publicKey());

    TestHouse() { add(signed(new RecordBody.House(key.publicKey(), "home", ZoneId.of("America/New_York")), key, Duration.ZERO)); }

    String id() { return list.houseId(); }

    HouseRecord add(HouseRecord r) {
        var added = list.add(r, clock.now);
        assertThat(added.outcome()).as(r.type() + ": " + added.reason()).isEqualTo(HouseList.Outcome.KEPT);
        return r;
    }

    /** Why the list does not take it; empty if it does. */
    String refusal(HouseRecord r) { return list.add(r, clock.now).reason(); }

    /** Whose each further key is, as they last said. Everybody else signs in their own name. */
    private final Map<String, String> whose = new HashMap<>();

    String nameFor(SigningKey k) { return whose.getOrDefault(k.id(), k.id()); }

    HouseRecord signed(RecordBody body, SigningKey by, Duration lasts) {
        hearWhose(body, by);
        return list.next(body, nameFor(by), by, lasts, clock.now);
    }

    /** With the moments chosen by hand. */
    HouseRecord dated(RecordBody body, SigningKey by, Instant at, Instant since, Duration lasts) {
        hearWhose(body, by);
        return HouseRecord.sign(body, id(), nameFor(by), by, at, since, lasts);
    }

    /** What each person of a test is called, as whoever gives them something reads it. */
    private static final Map<String, String> NAMES = new java.util.concurrent.ConcurrentHashMap<>();

    /** One person, by the name that they were let in under; somebody whom no test let in is "somebody". */
    static Who.Person the(String id) { return new Who.Person(id, NAMES.getOrDefault(id, "somebody")); }

    static RecordBody.Membership in(GroupName group, String id) { return new RecordBody.Membership(group, id, NAMES.getOrDefault(id, "somebody")); }

    /** Said by a test that signs a record of somebody itself. */
    static RecordBody.Person person(byte[] key, String name, String livesOn) {
        NAMES.put(Keys.idOf(key), name);
        return new RecordBody.Person(key, name, livesOn);
    }

    private void hearWhose(RecordBody body, SigningKey by) {
        if (body instanceof RecordBody.Person p) NAMES.put(Keys.idOf(p.key()), p.name());
        hearWhoseKey(body, by);
    }

    private void hearWhoseKey(RecordBody body, SigningKey by) { if (body instanceof RecordBody.OwnKey o) whose.put(o.keyId(), by.id()); }

    /** As somebody does before they pass a phone on. */
    void giveUp(SigningKey further, SigningKey person) { list.givingUp(person.id(), further.id(), clock.now).forEach(v -> add(signed(v, person))); }

    /** Two copies meet, once. */
    void meet(HouseList a, HouseList b) {
        var toB = a.lacking(b.digest(clock.now), clock.now);
        var toA = b.lacking(a.digest(clock.now), clock.now);
        toB.forEach(r -> b.add(r, clock.now));
        toA.forEach(r -> a.add(r, clock.now));
    }

    /** How much the list keeps that somebody gave. */
    long signedInTheNameOf(SigningKey person) {
        return list.records(clock.now).stream().filter(r -> r.inNameOf().equals(person.id()) && !r.type().equals(RecordBody.REVOCATION) && !r.type().equals(RecordBody.KEY)).count();
    }

    HouseRecord signed(RecordBody body, SigningKey by) { return signed(body, by, YEAR); }

    // ── machines ──

    RecordBody.Machine machineBody(SigningKey k, String name, boolean uses, boolean shares) {
        return new RecordBody.Machine(k.publicKey(), "", name, id(), uses, shares, true, List.of(Offer.MODEL, Offer.SERVICE, Offer.CARD, Offer.STORAGE), List.of());
    }

    SigningKey machine(String name) {
        var k = SigningKey.generate();
        add(signed(machineBody(k, name, true, true), key));
        return k;
    }

    /** A machine that somebody brought. */
    SigningKey machineOf(SigningKey person, String name) {
        var k = SigningKey.generate();
        add(signed(new RecordBody.Machine(k.publicKey(), "", name, person.id(), true, true, false, List.of(Offer.MODEL, Offer.CARD), List.of()), key));
        return k;
    }

    // ── people ──

    /** Let in by the house key, and allowed nothing. */
    SigningKey person(String name) {
        var k = SigningKey.generate();
        add(signed(new RecordBody.Person(k.publicKey(), name), key));
        return k;
    }

    /** Somebody who may use models, with limits. */
    SigningKey person(String name, String... limits) {
        var k = person(name);
        grant(use(k, limits));
        return k;
    }

    /** Somebody who may use everything the house has. */
    SigningKey owner() {
        var k = person("owner");
        grant(Grant.of(id(), TestHouse.the(k.id()), new Target.Everything(), clock.now, Grant.USE));
        return k;
    }

    /** A program on a machine, which may give out what the house has, up to a limit and for a day at most. */
    SigningKey lenderOn(SigningKey machine, String... limits) {
        var k = SigningKey.generate();
        add(signed(new RecordBody.Person(k.publicKey(), "lender", machine.id()), key));
        grant(manage(k, new Target.Offers("", "", "", "")).limited(limits).givingAtMost(Duration.ofHours(24)));
        return k;
    }

    SigningKey furtherKeyOf(SigningKey person) {
        var k = SigningKey.generate();
        add(signed(RecordBody.OwnKey.of(k, person.id(), "another machine"), person));
        return k;
    }

    // ── grants ──

    /** The use of every model of the house. */
    Grant use(SigningKey who, String... limits) { return Grant.of(id(), TestHouse.the(who.id()), Target.Offers.ofKind(Offer.MODEL), clock.now, Grant.USE).limited(limits); }

    /** The use of one offer. */
    Grant use(SigningKey who, SigningKey machine, Offer offer, String... limits) {
        return Grant.of(id(), TestHouse.the(who.id()), Target.Offers.one(machine.id(), offer.id()), clock.now, Grant.USE).limited(limits);
    }

    Grant manage(SigningKey who, Target what) { return Grant.of(id(), TestHouse.the(who.id()), what, clock.now, Grant.MANAGE); }

    HouseRecord grant(Grant g) { return add(signed(g, key)); }

    GroupName group(String name) { return new GroupName(id(), name); }

    HouseRecord join(GroupName group, SigningKey who, SigningKey signer) { return add(signed(TestHouse.in(group, who.id()), signer)); }

    /** Why a record does not count now; empty if it does. */
    String problem(HouseRecord r) { return list.problemWith(r, clock.now); }

    static PrivateData photosOf(SigningKey person) { return new PrivateData(person.id(), "photos"); }

    void revoke(HouseRecord r) { add(signed(RecordBody.Revocation.of(r), key)); }

    void revoke(String type, String id) { add(signed(RecordBody.Revocation.ofRecord(type, id), key)); }

    void revokeKey(SigningKey k) { add(signed(RecordBody.Revocation.ofKey(k.id()), key)); }

    static Task chat() { return Task.of("inference.chat", Offer.MODEL, "", Map.of("prompt", "hello", "model", "m"), 100); }

    TaskEnvelope request(Task t, SigningKey person, SigningKey from, SigningKey to, Offer offer) {
        return TaskEnvelope.seal(t, id(), person.id(), person, from, to.id(), offer.id(), clock.now);
    }

    Announcement announcement(SigningKey machine, Offer... offers) {
        return Announcement.sign(id(), machine, clock.now, List.of("lan"), List.of(offers), false);
    }

    /** A machine's door, opened long enough ago that it has forgotten nothing. */
    final class Lender {
        final SigningKey machine;
        final List<Offer> offers = new ArrayList<>();
        final DoorLedger.InMemory ledger = new DoorLedger.InMemory();
        final LocalAdmissionGate gate;

        Lender(SigningKey machine, Offer... offers) {
            this.machine = machine;
            this.offers.addAll(List.of(offers));
            this.gate = justStarted(machine, this.offers, ledger);
            clock.pass(Duration.ofMinutes(1));
        }

        LocalDoor door(TaskExecutor executor) {
            return new LocalDoor(id(), machine, gate, id -> offers.stream().filter(o -> o.id().equals(id)).findFirst(), executor);
        }

        AdmissionGate.Decision consider(TaskEnvelope e) { return gate.consider(e); }
    }

    Lender lender(SigningKey machine, Offer... offers) { return new Lender(machine, offers); }

    LocalAdmissionGate justStarted(SigningKey machine, List<Offer> offers, DoorLedger ledger) {
        return new LocalAdmissionGate(list, machine.id(), list.machine(machine.id(), clock.now).body().ownerId(), id -> offers.stream().filter(o -> o.id().equals(id)).findFirst(),
            t -> t.equals("inference.chat"), 8192, ledger, clock);
    }

    static TaskExecutor echo(String tag) {
        return new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) { return TaskResult.ok(j.request().envelopeId(), tag); }
        };
    }
}
