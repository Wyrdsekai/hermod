package org.wyrdsekai.hermod.node;

import io.nats.client.Connection;
import io.nats.client.ConnectionListener;
import io.nats.client.NKey;
import io.nats.client.Nats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.GossipTransport;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Used;
import org.wyrdsekai.hermod.nats.Carriers;
import org.wyrdsekai.hermod.nats.NatsDoors;
import org.wyrdsekai.hermod.nats.NatsGossip;
import org.wyrdsekai.hermod.nats.NatsLists;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * This machine's way to the others. It looks for a carrier for ever, and the program runs and shows its own state while
 * there is none. Whenever it finds one it catches up.
 */
final class HouseLink implements GossipTransport, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(HouseLink.class);

    private final HouseList list;
    private final SigningKey machineKey;
    private final NKey natsKey;
    private final Clock clock;
    private final Runnable changed;
    private final List<Consumer<Announcement>> hearers = new CopyOnWriteArrayList<>();
    private final Set<String> toMeet = ConcurrentHashMap.newKeySet();
    /** Carriers that did not answer the last time. */
    private final Set<String> silent = ConcurrentHashMap.newKeySet();
    /** How often a carrier that is not heard is looked for at its own message server. One try is a connection that is refused, or waited for three seconds. */
    static final java.time.Duration SILENT_EVERY = java.time.Duration.ofSeconds(10);
    private final ScheduledExecutorService meetings = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "hermod-meetings"));
    private volatile Connection nats;
    private volatile NatsGossip gossip;
    private volatile NatsDoors doors;
    private volatile NatsLists lists;
    private volatile boolean closed;
    private LocalDoor door;
    private Predicate<String> isThere = id -> true;
    private final List<Consumer<Used>> counters = new CopyOnWriteArrayList<>();
    private volatile Runnable speak = () -> { };
    private final AtomicBoolean aboutToSpeak = new AtomicBoolean();

    HouseLink(HouseList list, SigningKey machineKey, NKey natsKey, Clock clock, Runnable changed) {
        this.list = list;
        this.machineKey = machineKey;
        this.natsKey = natsKey;
        this.clock = clock;
        this.changed = changed;
    }

    private static Thread daemon(Runnable r, String name) {
        var t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /**
     * Begin to look for a carrier.
     *
     * @param door  this machine's door
     * @param speak says what this machine offers: done when it finds the others
     * @param isThere whether another machine is there now
     */
    void start(LocalDoor door, Runnable speak, Predicate<String> isThere) {
        this.isThere = isThere;
        this.speak = speak;
        this.door = door;
        daemon(this::connect, "hermod-link").start();
        meetings.scheduleWithFixedDelay(this::meetCarriers, 10, 10, TimeUnit.MINUTES);
        // A carrier that nobody hears is gone to at its own door every few seconds: when it comes back it does not know
        // what was signed meanwhile, and until somebody tells it, it and whoever is with it are alone. Nothing else
        // brings a machine there: its own connection stays with the carrier that it has.
        meetings.scheduleWithFixedDelay(() -> List.copyOf(silent).forEach(this::meetCarrier), SILENT_EVERY.toSeconds(), SILENT_EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    private void connect() {
        while (!closed) {
            try {
                if (!list.carriers(clock.instant()).isEmpty()) {
                    var c = Nats.connectReconnectOnConnect(Carriers.options(list, machineKey.id(), natsKey, clock).connectionListener(this::event).errorListener(QUIET).build());
                    if (closed) { c.close(); return; }
                    if (c.getStatus() == Connection.Status.CLOSED) throw new IOException("it was closed at once");
                    nats = c;
                    gossip = new NatsGossip(c, list.houseId());
                    gossip.subscribe(a -> hearers.forEach(h -> h.accept(a)));
                    if (!counters.isEmpty()) gossip.hear(u -> counters.forEach(h -> h.accept(u)));
                    doors = new NatsDoors(c, list, machineKey, clock, Carriers.LONGEST_WORK, isThere);
                    doors.serve(door);
                    lists = new NatsLists(c, list, machineKey.id(), clock, Duration.ofSeconds(10), changed, this::meetSoon);
                    lists.serve();
                    speakSoon();
                    meetings.execute(this::meetCarriers);
                    return;
                }
            } catch (IOException | RuntimeException e) {
                log.debug("hermod: no carrier: {}", e.getMessage());
            } catch (InterruptedException e) {
                return;
            }
            try { Thread.sleep(3_000); } catch (InterruptedException e) { return; }
        }
    }

    /**
     * The library gives up for good when the servers have refused it a few times. But a machine that was refused may be
     * approved, or the carriers may hear of it a little later than it was told, so then this begins anew.
     */
    /**
     * A message server that is away is normal traffic, and is said once, in a line. The library's own note of every
     * try that fails is not written: two lines marked SEVERE for each, on every machine of the house.
     */
    /** Whether it has been said that no message server answers, and not yet that one does again. */
    private volatile boolean away;

    private static final io.nats.client.ErrorListener QUIET = new io.nats.client.ErrorListener() {
        @Override public void errorOccurred(Connection c, String error) { log.warn("hermod: the message server says: {}", error); }
    };

    private void event(Connection c, ConnectionListener.Events what) {
        // Once when it goes and once when one is back, however many tries lie between: each of those ends in this same event.
        if (what == ConnectionListener.Events.DISCONNECTED && !closed && !away) { away = true; log.info("hermod: the message server does not answer; it is asked again until one does"); }
        if ((what == ConnectionListener.Events.RECONNECTED || what == ConnectionListener.Events.CONNECTED) && away) { away = false; log.info("hermod: a message server answers again"); }
        if (what == ConnectionListener.Events.CLOSED && !closed && c == nats) {
            nats = null;
            daemon(this::connect, "hermod-link").start();
            return;
        }
        if (what != ConnectionListener.Events.RECONNECTED) return;
        speakSoon();
        try { meetings.schedule(this::meetCarriers, 500, TimeUnit.MILLISECONDS); } catch (RejectedExecutionException e) { /* it is closing */ }
    }

    private void speakSoon() {
        if (!aboutToSpeak.compareAndSet(false, true)) return;
        try {
            meetings.schedule(() -> { aboutToSpeak.set(false); speak.run(); }, 300, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) { /* it is closing */ }
    }

    private void meetCarriers() {
        for (var c : list.carriers(clock.instant())) if (!c.record().id().equals(machineKey.id())) meetCarrier(c.record().id());
    }

    /**
     * Meet a carrier through the one this machine is connected to, or else at its own message server. One that was off when
     * another was added does not know that one and refuses it, and would stay alone for ever if nobody went there.
     */
    private void meetCarrier(String carrierId) {
        if (meet(carrierId)) { silent.remove(carrierId); return; }
        silent.add(carrierId);
        if (list.carriers(clock.instant()).stream().noneMatch(c -> c.record().id().equals(carrierId))) { silent.remove(carrierId); return; }
        try (var there = Nats.connect(Carriers.toOne(list, machineKey.id(), natsKey, clock, carrierId).build())) {
            if (new NatsLists(there, list, machineKey.id(), clock, Duration.ofSeconds(10), changed, m -> { }).meet(carrierId)) log.info("hermod: met a carrier that the others do not reach, at its own door");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            log.debug("hermod: {} is not there either: {}", carrierId, e.getMessage());
        }
    }

    private boolean meet(String machineId) {
        try {
            var l = lists;
            return l != null && l.meet(machineId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.debug("hermod: no meeting with {}: {}", machineId, e.getMessage());
        }
        return false;
    }

    /**
     * A machine is heard that was not there before. What was told while one of the two was not listening would otherwise
     * wait for the next meeting; so whoever carries compares lists with whoever comes, and everybody with a carrier that does.
     */
    void newcomer(String machineId) {
        var now = clock.instant();
        if (list.carriers(now).stream().anyMatch(c -> c.record().id().equals(machineId) || c.record().id().equals(machineKey.id()))) meetSoon(machineId);
    }

    /** Somebody has something that could not be taken in by itself. A moment later, so that many such news make one meeting. */
    private void meetSoon(String machineId) {
        if (!toMeet.add(machineId)) return;
        try {
            meetings.schedule(() -> { toMeet.remove(machineId); meet(machineId); }, 1, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) { /* it is closing */ }
    }

    /** Tell everybody what was signed here. */
    void tell(List<HouseRecord> records) {
        var l = lists;
        if (l != null) l.tell(records);
    }

    /** Another machine's door. */
    Mesh.Door door(String machineId) {
        return new Mesh.Door() {
            @Override public Mesh.Knock knock(org.wyrdsekai.hermod.TaskEnvelope e) { return doors == null || !isConnected() ? new Mesh.NoAnswer("this machine reaches no carrier of the house") : doors.apply(machineId).knock(e); }
            @Override public Mesh.Knock knock(org.wyrdsekai.hermod.TaskEnvelope e, java.util.function.Consumer<String> pieces) {
                return doors == null || !isConnected() ? new Mesh.NoAnswer("this machine reaches no carrier of the house") : doors.apply(machineId).knock(e, pieces);
            }
        };
    }

    boolean isConnected() { var c = nats; return c != null && c.getStatus() == Connection.Status.CONNECTED; }

    /** The carrier it is connected to, by address. */
    Optional<String> carrier() { var c = nats; return isConnected() && c != null ? Optional.ofNullable(c.getConnectedUrl()).map(u -> u.replaceFirst("^[a-z]+://", "")) : Optional.empty(); }

    @Override public void publish(Announcement a) { if (isConnected()) gossip.publish(a); }

    @Override public void tell(Used u) { if (isConnected()) gossip.tell(u); }

    @Override public void hear(Consumer<Used> onUsed) { counters.add(onUsed); }

    @Override public void subscribe(Consumer<Announcement> onAnnouncement) { hearers.add(onAnnouncement); }

    /** What was said is on its way before the program ends. */
    void flush() {
        var c = nats;
        try { if (c != null && isConnected()) c.flush(Duration.ofSeconds(1)); } catch (Exception e) { /* the others will notice in ninety seconds */ }
    }

    @Override
    public void close() {
        closed = true;
        meetings.shutdownNow();
        var c = nats;
        try { if (c != null) c.close(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
