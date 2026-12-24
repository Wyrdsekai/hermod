package org.wyrdsekai.hermod.nats;

import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.GossipTransport;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.TaskExecutor;
import org.wyrdsekai.hermod.Who;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Two machines and an owner, for tests of the wire. */
final class SmallHouse {

    final SigningKey key = SigningKey.generate();
    final HouseList list = new HouseList(key.publicKey());
    final SigningKey desk = SigningKey.generate();
    final SigningKey box = SigningKey.generate();
    final SigningKey me = SigningKey.generate();
    final PrivateData photos = new PrivateData(me.id(), "photos");
    final Offer offer = Offer.of(Offer.MODEL, "m").holding(photos);

    SmallHouse() {
        add(new RecordBody.House(key.publicKey(), "home", ZoneOffset.UTC), key);
        add(machine(desk, "desk"), key);
        add(machine(box, "box"), key);
        add(new RecordBody.Person(me.publicKey(), "me"), key);
        add(RecordBody.Grant.of(list.houseId(), new Who.Person(me.id(), "me"), new Target.Everything(), Instant.now(), RecordBody.Grant.USE), key);
    }

    RecordBody.Machine machine(SigningKey k, String name) {
        return new RecordBody.Machine(k.publicKey(), "", name, list.houseId(), true, true, true, List.of(Offer.MODEL), List.of());
    }

    HouseRecord add(RecordBody body, SigningKey signer) {
        var r = list.next(body, signer, Duration.ofDays(1), Instant.now());
        var added = list.add(r, Instant.now());
        if (added.outcome() != HouseList.Outcome.KEPT) throw new AssertionError(added.reason());
        return r;
    }

    /** Let in, and allowed nothing. */
    SigningKey friend() {
        var k = SigningKey.generate();
        add(new RecordBody.Person(k.publicKey(), "friend"), key);
        return k;
    }

    RecordBody.Grant loan(SigningKey to) {
        return RecordBody.Grant.of(list.houseId(), new Who.Person(to.id(), list.person(to.id(), Instant.now()).body().name()), Target.Offers.one(box.id(), offer.id()), Instant.now(), RecordBody.Grant.USE).limited("at-once 1");
    }

    /** A clock that says it is later than it is, for doors that have been open for a while. */
    static final class Shifted extends Clock {
        volatile Duration by = Duration.ZERO;
        @Override public Instant instant() { return Instant.now().plus(by); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return this; }
    }

    /** What every machine says reaches every machine. */
    static final class Loop implements GossipTransport {
        final List<Announcement> said = new CopyOnWriteArrayList<>();
        private final List<Consumer<Announcement>> hearers = new CopyOnWriteArrayList<>();
        @Override public void publish(Announcement a) { said.add(a); hearers.forEach(h -> h.accept(a)); }
        @Override public void subscribe(Consumer<Announcement> h) { hearers.add(h); }
    }

    static TaskExecutor echo(String tag) {
        return new TaskExecutor() {
            @Override public boolean handles(String t) { return t.equals("inference.chat"); }
            @Override public TaskResult execute(Job j) { return TaskResult.ok("", tag + j.request().params().get("prompt")); }
        };
    }
}
