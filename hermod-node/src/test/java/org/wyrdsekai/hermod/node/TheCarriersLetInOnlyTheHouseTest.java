package org.wyrdsekai.hermod.node;

import io.nats.client.Connection;
import io.nats.client.NKey;
import io.nats.client.Nats;
import io.nats.client.Options;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.DoorLedger;
import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Revocation;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskExecutor;
import org.wyrdsekai.hermod.Who;
import org.wyrdsekai.hermod.nats.Carriers;
import org.wyrdsekai.hermod.nats.DoorWire;
import org.wyrdsekai.hermod.nats.HermodService;
import org.wyrdsekai.hermod.nats.NatsDoors;
import org.wyrdsekai.hermod.nats.NatsGossip;
import org.wyrdsekai.hermod.nats.NatsLists;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Two carriers with a real message server each, and the others of a house. Skipped unless {@code HERMOD_TEST_NATS_SERVER}
 * holds the path of a nats-server, because the build must not need one.
 */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_NATS_SERVER", matches = ".+")
class TheCarriersLetInOnlyTheHouseTest {

    private static final Path SERVER = Path.of(String.valueOf(System.getenv("HERMOD_TEST_NATS_SERVER")));

    @TempDir Path dir;
    private final SigningKey houseKey = SigningKey.generate();
    private final SigningKey me = SigningKey.generate();
    private final Clock clock = Clock.systemUTC();
    private final List<AutoCloseable> open = new ArrayList<>();

    /** A machine with a copy of the list of its own. */
    private final class Box {
        final SigningKey key = SigningKey.generate();
        final NKey nats;
        final HouseList list = new HouseList(houseKey.publicKey());
        final String name;
        RecordBody.Machine body;
        MessageServer server;

        Box(String name) throws Exception {
            this.name = name;
            this.nats = NKey.createUser(new SecureRandom());
            this.body = new RecordBody.Machine(key.publicKey(), new String(nats.getPublicKey()), name, houseKey.id(), true, true, true, List.of(Offer.MODEL), List.of());
        }

        Box carrying() throws IOException {
            var at = List.of("127.0.0.1:" + freePort());
            var cert = ServerCertificate.loadOrCreate(dir.resolve(name), at);
            body = body.carrying(at, cert.der());
            server = new MessageServer(SERVER, dir.resolve(name), list, key.id(), cert, clock);
            open.add(server);
            return this;
        }

        Options.Builder options() { return Carriers.options(list, key.id(), nats, clock); }

        Connection connect() throws Exception {
            var c = Nats.connectReconnectOnConnect(options().build());
            open.add(c);
            return c;
        }

        NatsLists lists(Connection c, AtomicInteger changed) {
            var l = new NatsLists(c, list, key.id(), clock, Duration.ofSeconds(5), changed::incrementAndGet, from -> { });
            l.serve();
            return l;
        }
    }

    private Box east;
    private Box west;
    private Box laptop;
    private Box tv;
    private List<Box> all;

    private static int freePort() throws IOException {
        for (;;) {
            try (var a = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                if (a.getLocalPort() + Carriers.BETWEEN_CARRIERS > 65_000) continue;
                try (var b = new ServerSocket(a.getLocalPort() + Carriers.BETWEEN_CARRIERS, 1, InetAddress.getLoopbackAddress())) { return a.getLocalPort(); } catch (IOException taken) { /* another */ }
            }
        }
    }

    private HouseRecord sign(RecordBody body, SigningKey by, Box at) {
        var r = at.list.next(body, by, Duration.ofDays(30), Instant.now());
        assertThat(at.list.add(r, Instant.now()).reason()).isEmpty();
        return r;
    }

    private void copyTo(Box from, Box... to) {
        for (var b : to) from.list.records(Instant.now()).forEach(r -> b.list.add(r, Instant.now()));
    }

    @BeforeEach
    void twoCarriersAndTwoOthers() throws Exception {
        east = new Box("east").carrying();
        west = new Box("west").carrying();
        laptop = new Box("laptop");
        tv = new Box("tv");
        all = List.of(east, west, laptop, tv);
        sign(new RecordBody.House(houseKey.publicKey(), "home", ZoneOffset.UTC), houseKey, laptop);
        for (var b : all) sign(b.body, houseKey, laptop);
        sign(new RecordBody.Person(me.publicKey(), "me"), houseKey, laptop);
        sign(RecordBody.Grant.of(houseKey.id(), new Who.Person(me.id(), "me"), new Target.Everything(), Instant.now(), RecordBody.Grant.USE), houseKey, laptop);
        copyTo(laptop, east, west, tv);
        east.server.update();
        west.server.update();
    }

    @AfterEach
    void stopAll() throws Exception {
        for (int i = open.size() - 1; i >= 0; i--) open.get(i).close();
    }

    private static void soon(String what, BooleanSupplier is) throws InterruptedException {
        for (int i = 0; i < 150 && !is.getAsBoolean(); i++) Thread.sleep(100);
        assertThat(is.getAsBoolean()).as(what).isTrue();
    }

    private static boolean connected(Connection c) { return c.getStatus() == Connection.Status.CONNECTED; }

    /** The library may say that it is connected a moment before it says where. */
    private static boolean isAt(Connection c, Box carrier) {
        var url = c.getConnectedUrl();
        return connected(c) && url != null && url.endsWith(carrier.body.carrierAt().get(0));
    }

    /** Connected to one carrier and not the other. */
    private Connection at(Box who, Box carrier) throws Exception {
        for (int i = 0; i < 20; i++) {
            var c = Nats.connectReconnectOnConnect(who.options().build());
            if (isAt(c, carrier)) { open.add(c); return c; }
            c.close();
            var first = Nats.connectReconnectOnConnect(Carriers.options(only(carrier), who.key.id(), who.nats, clock).build());
            if (isAt(first, carrier)) { open.add(first); return first; }
            first.close();
        }
        throw new AssertionError("never connected to " + carrier.name);
    }

    /** A list in which there is only one carrier. */
    private HouseList only(Box carrier) {
        var l = new HouseList(houseKey.publicKey());
        laptop.list.records(Instant.now()).stream().filter(r -> !r.type().equals(RecordBody.MACHINE) || r.id().equals(carrier.key.id())).forEach(r -> l.add(r, Instant.now()));
        return l;
    }

    @Test
    void nobody_connects_without_a_key_that_the_house_list_names() throws Exception {
        var mine = at(laptop, east);
        assertThat(connected(mine)).isTrue();
        assertThat(mine.getMaxPayload()).isEqualTo(Carriers.LARGEST_MESSAGE);
        var url = "tls://" + east.body.carrierAt().get(0);
        assertThatThrownBy(() -> Nats.connect(laptop.options().authHandler(null).maxReconnects(0).build())).isInstanceOf(Exception.class);
        var stranger = new Box("stranger");
        copyTo(laptop, stranger);
        assertThatThrownBy(() -> Nats.connect(stranger.options().build())).as("a key of its own making").isInstanceOf(Exception.class);
        assertThatThrownBy(() -> Nats.connect(new Options.Builder().server(url.replace("tls:", "nats:")).maxReconnects(0).build())).as("nothing at all").isInstanceOf(Exception.class);
    }

    @Test
    void a_machine_speaks_only_as_itself_and_hears_no_other_machines_door() throws Exception {
        var mine = at(laptop, east);
        var theirs = at(tv, east);
        var house = houseKey.id();
        var heard = new AtomicInteger();
        theirs.createDispatcher(m -> heard.incrementAndGet()).subscribe(NatsGossip.subject(house, "*"));
        theirs.flush(Duration.ofSeconds(2));
        mine.publish(NatsGossip.subject(house, tv.key.id()), "as if I were the tv".getBytes());
        mine.publish(NatsGossip.subject(house, laptop.key.id()), "myself".getBytes());
        mine.flush(Duration.ofSeconds(2));
        soon("one of the two is heard", () -> heard.get() == 1);
        var listening = new AtomicInteger();
        mine.createDispatcher(m -> listening.incrementAndGet()).subscribe(DoorWire.doorSubject(house, tv.key.id()));
        mine.createDispatcher(m -> listening.incrementAndGet()).subscribe(Carriers.replyPrefix(house, tv.key.id()) + ">");
        mine.createDispatcher(m -> listening.incrementAndGet()).subscribe(">");
        mine.flush(Duration.ofSeconds(2));
        theirs.publish(DoorWire.doorSubject(house, tv.key.id()), "a request with a prompt in it".getBytes());
        theirs.publish(DoorWire.doorSubject(house, laptop.key.id()), "for the laptop".getBytes());
        theirs.flush(Duration.ofSeconds(2));
        Thread.sleep(300);
        assertThat(listening.get()).isZero();
        assertThat(heard.get()).isEqualTo(1);
    }

    @Test
    void a_server_with_another_certificate_is_not_believed() throws Exception {
        var imposter = new Box("imposter").carrying();
        var told = new HouseList(houseKey.publicKey()); // this machine is told of east, at the address where the imposter sits
        laptop.list.records(Instant.now()).stream().filter(r -> !r.type().equals(RecordBody.MACHINE)).forEach(r -> told.add(r, Instant.now()));
        told.add(told.next(east.body.carrying(imposter.body.carrierAt(), east.body.carrierCert()), houseKey, Duration.ofDays(1), Instant.now()), Instant.now());
        copyTo(laptop, imposter);
        sign(imposter.body, houseKey, imposter); // a house list of its own, in which it is a carrier
        imposter.server.update();
        Thread.sleep(500);
        assertThatThrownBy(() -> Nats.connect(Carriers.options(told, laptop.key.id(), laptop.nats, clock).maxReconnects(0).build())).isInstanceOf(Exception.class);
        soon("the imposter's server does run", () -> {
            try (var c = Nats.connect(Carriers.options(imposter.list, laptop.key.id(), laptop.nats, clock).build())) { return connected(c); } catch (Exception e) { return false; }
        });
    }

    @Test
    void a_request_goes_from_one_carrier_to_the_other_and_goes_on_when_one_of_them_stops() throws Exception {
        var later = Clock.offset(clock, Duration.ofMinutes(1)); // a door takes nothing in its first half minute
        var offer = Offer.of(Offer.MODEL, "m");
        var lends = at(tv, west);
        var asks = laptop.connect();
        var ownDoor = new HermodService(new NatsGossip(lends, houseKey.id()), tv.list, tv.key, houseKey.id(), List.of(offer), echo(), new DoorLedger.InMemory(), new Shifting());
        var desk = new HermodService(new NatsGossip(asks, houseKey.id()), laptop.list, laptop.key, houseKey.id(), List.of(), null, new DoorLedger.InMemory(), later);
        open.add(ownDoor);
        open.add(desk);
        desk.remoteDoors(new NatsDoors(asks, laptop.list, laptop.key, later, Duration.ofSeconds(5)));
        new NatsDoors(lends, tv.list, tv.key, later, Duration.ofSeconds(5)).serve(ownDoor.door());
        desk.start();
        asks.flush(Duration.ofSeconds(2));
        soon("the tv is heard", () -> { ownDoor.state(offer.id(), org.wyrdsekai.hermod.OfferState.FREE); return desk.table().snapshot(later.instant()).size() == 1; });
        var task = Task.of("inference.chat", Offer.MODEL, "m", Map.of("prompt", "hello"), 10);
        assertThat(desk.mesh(me.id(), me).submit(task).output()).isEqualTo("did hello");

        var there = isAt(asks, east) ? east : west;
        there.server.close();
        soon("the laptop goes to the other", () -> isAt(asks, there == east ? west : east));
        soon("and so does the tv", () -> isAt(lends, there == east ? west : east) || connected(lends));
        soon("and it answers", () -> { ownDoor.state(offer.id(), org.wyrdsekai.hermod.OfferState.FREE); return desk.mesh(me.id(), me).submit(Task.of("inference.chat", Offer.MODEL, "m", Map.of("prompt", "again"), 10)).ok(); });
    }

    /** Says that it is a minute later than when it was made, once it has been made. */
    private final class Shifting extends Clock {
        private boolean opened;
        @Override public Instant instant() {
            var now = opened ? clock.instant().plus(Duration.ofMinutes(1)) : clock.instant();
            opened = true;
            return now;
        }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId z) { return this; }
    }

    private static TaskExecutor echo() {
        return new TaskExecutor() {
            @Override public boolean handles(String t) { return true; }
            @Override public TaskResult execute(Job j) { return TaskResult.ok("", "did " + j.request().params().get("prompt")); }
        };
    }

    @Test
    void a_machine_that_was_off_hears_what_it_missed_however_much_that_is() throws Exception {
        var changed = new AtomicInteger();
        var eastList = east.lists(at(east, east), new AtomicInteger());
        laptop.lists(laptop.connect(), changed);
        // While the laptop was off: many places in a group, and the tv was sent away.
        for (int i = 0; i < 1_500; i++) sign(new RecordBody.Membership(new GroupName(me.id(), "g" + i), me.id(), "me"), me, east);
        sign(Revocation.ofRecord(RecordBody.MACHINE, tv.key.id()), houseKey, east);
        // And what the laptop signed there, which nobody has heard.
        sign(new RecordBody.Membership(new GroupName(me.id(), "from-the-laptop"), me.id(), "me"), me, laptop);
        var connection = laptop.connect();
        var meeting = laptop.lists(connection, changed);
        assertThat(meeting.meet(east.key.id())).isTrue();
        assertThat(laptop.list.digest(Instant.now())).isEqualTo(east.list.digest(Instant.now())).hasSizeGreaterThan(1_500);
        assertThat(laptop.list.machine(tv.key.id(), Instant.now()).problem()).isEqualTo("it was revoked");
        assertThat(changed.get()).as("so that it is kept").isPositive();
        assertThat(meeting.meet(tv.key.id())).as("who is not there does not answer").isFalse();
        assertThat(eastList).isNotNull();
    }

    @Test
    void a_message_server_that_dies_is_started_again() throws Exception {
        var mine = at(laptop, east);
        ProcessHandle.current().children().filter(p -> p.info().arguments().map(a -> String.join(" ", a).contains(dir.resolve("east").toString())).orElse(false)).forEach(ProcessHandle::destroyForcibly);
        soon("it is gone", () -> !isAt(mine, east));
        soon("and back", () -> east.server.isRunning());
        var again = at(tv, east);
        assertThat(connected(again)).isTrue();
    }

    /**
     * A test here failed once in fourteen runs: somebody who had been put out read as connected seconds later. Both carriers
     * are told of it a moment apart, and whoever is hung up on by the first goes to the second at once, which hangs up too;
     * the library on their side may go on saying that it is connected for some seconds. What counts is whether they hear
     * anything more, and that is what is asked here, many times over.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_STRESS", matches = ".+")
    void nobody_who_was_put_out_hears_anything_more() throws Exception {
        var mine = laptop.connect();
        var subject = "hermod3." + houseKey.id() + ".announce.";
        int heardAfter = 0;
        int saidConnected = 0;
        int times = Integer.parseInt(System.getenv("HERMOD_STRESS"));
        for (int i = 0; i < times; i++) {
            var box = new Box("guest" + i);
            sign(box.body, houseKey, laptop);
            copyTo(laptop, east, west, box);
            east.server.update();
            west.server.update();
            var theirs = at(box, east);
            var heard = new AtomicInteger();
            theirs.createDispatcher(m -> heard.incrementAndGet()).subscribe(subject + "*");
            theirs.flush(Duration.ofSeconds(2));
            soon("it hears while it is in the house", () -> {
                mine.publish(subject + laptop.key.id(), new byte[]{1});
                return heard.get() > 0;
            });
            var gone = sign(Revocation.ofRecord(RecordBody.MACHINE, box.key.id()), houseKey, laptop);
            for (var b : List.of(east, west)) b.list.add(gone, Instant.now());
            // Two machines that hear of it a moment apart, as they do.
            var first = java.util.concurrent.CompletableFuture.runAsync(() -> { try { east.server.update(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); } });
            Thread.sleep(5 + i % 6 * 5);
            west.server.update();
            first.join();
            Thread.sleep(300); // a carrier has been told, and does it in a moment
            int before = heard.get();
            for (int n = 0; n < 10; n++) {
                mine.publish(subject + laptop.key.id(), new byte[]{1});
                mine.flush(Duration.ofSeconds(2));
                Thread.sleep(300);
            }
            if (heard.get() > before) heardAfter++;
            if (connected(theirs)) saidConnected++;
            theirs.close();
        }
        System.out.println("PUT OUT " + times + " times: heard something afterwards " + heardAfter + ", still said to be connected three seconds later " + saidConnected);
        assertThat(heardAfter).as("of " + times).isZero();
    }

    @Test
    void what_is_new_reaches_everybody_at_once_and_who_was_revoked_is_put_out() throws Exception {
        var mine = laptop.connect();
        var lists = laptop.lists(mine, new AtomicInteger());
        for (var b : List.of(east, west)) b.lists(b.connect(), new AtomicInteger());
        var theirs = tv.connect();
        mine.flush(Duration.ofSeconds(2));
        Thread.sleep(300);
        assertThat(connected(theirs)).isTrue();
        lists.tell(List.of(sign(Revocation.ofRecord(RecordBody.MACHINE, tv.key.id()), houseKey, laptop)));
        soon("both carriers heard it", () -> !east.list.machine(tv.key.id(), Instant.now()).good() && !west.list.machine(tv.key.id(), Instant.now()).good());
        east.server.update();
        west.server.update();
        // What its own library says of the connection may lag by some seconds, so it is asked what it hears.
        var heard = new AtomicInteger();
        var subject = "hermod3." + houseKey.id() + ".announce.";
        Thread.sleep(500);
        try { theirs.createDispatcher(m -> heard.incrementAndGet()).subscribe(subject + "*"); } catch (IllegalStateException closed) { /* all the better */ }
        for (int n = 0; n < 10; n++) {
            mine.publish(subject + laptop.key.id(), new byte[]{1});
            mine.flush(Duration.ofSeconds(2));
            Thread.sleep(300);
        }
        assertThat(heard.get()).as("the tv hears nothing more").isZero();
        soon("and its connection is gone", () -> !connected(theirs));
        assertThat(connected(mine)).as("nobody else was disturbed").isTrue();
    }
}
