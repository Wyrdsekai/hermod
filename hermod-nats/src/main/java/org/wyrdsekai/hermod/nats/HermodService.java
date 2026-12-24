package org.wyrdsekai.hermod.nats;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.AdmissionGate;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.Cancel;
import org.wyrdsekai.hermod.DefaultRouter;
import org.wyrdsekai.hermod.DoorLedger;
import org.wyrdsekai.hermod.GossipTransport;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.LocalAdmissionGate;
import org.wyrdsekai.hermod.LocalDoor;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.OfferTable;
import org.wyrdsekai.hermod.Protocol;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.TaskExecutor;
import org.wyrdsekai.hermod.Thing;
import org.wyrdsekai.hermod.UseTable;
import org.wyrdsekai.hermod.Used;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * One for each machine: it announces what the machine offers, hears the others, and holds the machine's one door.
 *
 * <p>The house's key and the machine's key are two things here. The house list holds the first, as a public key only;
 * the second is this machine's own and signs what it announces, what it asks and what it answers.</p>
 */
public final class HermodService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(HermodService.class);
    private static final long TOKEN_CEILING = 8192;

    private final GossipTransport transport;
    private final HouseList list;
    private final SigningKey machineKey;
    private final String ownerId;
    private final Clock clock;
    private final OfferTable table;
    private final LocalDoor door;
    private final LocalAdmissionGate gate;
    private final UseTable elsewhere;
    private Instant lastTold = Instant.EPOCH;
    private boolean toldUsed;
    private volatile Runnable ended = () -> { };
    private final Map<String, Offer> offers = new LinkedHashMap<>();
    private List<String> networks = List.of();
    private Function<String, Mesh.Door> remoteDoors = id -> e -> new Mesh.NoAnswer("this machine has no way to reach others");
    private Instant lastSigned = Instant.EPOCH;
    private final Map<String, Instant> known = new ConcurrentHashMap<>();
    private final AtomicBoolean greeting = new AtomicBoolean();
    private volatile Consumer<String> newcomer = id -> { };
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "hermod-heartbeat");
        t.setDaemon(true);
        return t;
    });

    /**
     * The service of one machine.
     *
     * @param transport  how announcements travel
     * @param list       the house list
     * @param machineKey this machine's own key
     * @param ownerId    whose machine this is, as it was told when it was set up: the id of the house or of a person
     * @param offers     what it offers; nothing, for a machine that only uses the pool
     * @param executor   what runs admitted requests; null for a machine that only uses the pool
     * @param ledger     where requests are written down
     * @param clock      this machine's clock
     */
    public HermodService(GossipTransport transport, HouseList list, SigningKey machineKey, String ownerId, List<Offer> offers, TaskExecutor executor,
                         DoorLedger ledger, Clock clock) {
        this(transport, list, machineKey, ownerId, offers, executor, ledger, clock, (offer, running) -> true, () -> false, TOKEN_CEILING);
    }

    /**
     * The service of a machine that does only so much at once.
     *
     * @param transport    how announcements travel
     * @param list         the house list
     * @param machineKey   this machine's own key
     * @param ownerId      whose machine this is, as it was told when it was set up
     * @param offers       what it offers
     * @param executor     what runs admitted requests
     * @param ledger       where requests are written down
     * @param clock        this machine's clock
     * @param room         whether it can take one more request now
     * @param cutOff       whether it hears none of the others now
     * @param tokenCeiling the largest budget one request may have here
     */
    public HermodService(GossipTransport transport, HouseList list, SigningKey machineKey, String ownerId, List<Offer> offers, TaskExecutor executor,
                         DoorLedger ledger, Clock clock, LocalAdmissionGate.Room room, BooleanSupplier cutOff, long tokenCeiling) {
        this.transport = transport;
        this.list = list;
        this.machineKey = machineKey;
        this.ownerId = ownerId;
        this.clock = clock;
        this.table = new OfferTable(list);
        offers.forEach(o -> this.offers.put(o.id(), o));
        this.elsewhere = new UseTable(list, machineKey.id(), clock, id -> table.isThere(id, clock.instant()), cutOff);
        this.gate = new LocalAdmissionGate(list, machineKey.id(), ownerId, this::offer, t -> executor != null && executor.handles(t), tokenCeiling, ledger, clock, room, elsewhere, unit -> executor != null && executor.counts(unit));
        this.door = new LocalDoor(list.houseId(), machineKey, telling(gate), this::offer, executor);
    }

    /**
     * Says which of this machine's offers take a grant of their own: see {@link LocalAdmissionGate#byNameOnly}.
     *
     * @param which the offers that only a grant naming them opens
     */
    public void byNameOnly(java.util.function.Predicate<Offer> which) { gate.byNameOnly(which); }

    /**
     * Says for which of this machine's offers the work answers also while they are lent: see {@link LocalAdmissionGate#answersWhileLent}.
     *
     * @param which the offers that a request is let through to although they are lent
     */
    public void answersWhileLent(java.util.function.Predicate<Offer> which) { gate.answersWhileLent(which); }

    /** The gate, and whatever it counts is told to the other doors. */
    private AdmissionGate telling(LocalAdmissionGate g) {
        return new AdmissionGate() {
            @Override public Decision consider(TaskEnvelope e) {
                var d = g.consider(e);
                if (d.verdict() == Verdict.ADMIT) tellUsed();
                return d; // what does the work says itself when it begins
            }
            @Override public void finished(TaskEnvelope e, long tokens) {
                g.finished(e, tokens);
                ended.run();
                tellUsed();
            }
            @Override public java.time.Duration notice(TaskEnvelope e) { return g.notice(e); }
            @Override public boolean accepts(Cancel c) { return g.accepts(c); }
        };
    }

    /** Only when there is something to tell, or there was: what is used without a limit is nobody's business. */
    private void tellUsed() {
        try {
            heartbeat.execute(() -> {
                try {
                    var sums = gate.used();
                    if (sums.isEmpty() && !toldUsed) return;
                    toldUsed = !sums.isEmpty();
                    var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
                    lastTold = now.isAfter(lastTold) ? now : lastTold.plusMillis(1);
                    transport.tell(Used.sign(list.houseId(), machineKey, lastTold, sums));
                } catch (RuntimeException e) {
                    log.debug("hermod: what was used could not be told: {}", e.getMessage());
                }
            });
        } catch (RejectedExecutionException e) { /* it is closing */ }
    }

    /**
     * Be told when a request has ended, so that what was lent can be said to be free again.
     *
     * @param r run on the thread that did the work
     */
    public void onEnd(Runnable r) { this.ended = r; }

    /**
     * Offer something else from now on, and tell everybody at once.
     *
     * @param now everything this machine offers
     */
    public void offers(List<Offer> now) {
        synchronized (this) {
            offers.clear();
            now.forEach(o -> offers.put(o.id(), o));
        }
        announce(false);
    }

    private synchronized Optional<Offer> offer(String id) { return Optional.ofNullable(offers.get(id)); }

    /**
     * Say how to reach other machines.
     *
     * @param doors from a machine's id to its door
     */
    public synchronized void remoteDoors(Function<String, Mesh.Door> doors) { this.remoteDoors = doors; }

    /**
     * Say which networks this machine is on.
     *
     * @param names the names the house uses for them
     */
    public synchronized void networks(List<String> names) { this.networks = List.copyOf(names); }

    /**
     * Change the state of an offer, and tell everybody at once.
     *
     * @param offerId the offer
     * @param state   its state now
     * @throws IllegalArgumentException if this machine has no such offer, or cannot say that about itself
     */
    public void state(String offerId, OfferState state) {
        synchronized (this) {
            var o = offers.get(offerId);
            if (o == null) throw new IllegalArgumentException("this machine has no such offer");
            if (state == OfferState.AWAY || state == OfferState.ASLEEP) throw new IllegalArgumentException("a machine cannot say it is " + state.word());
            offers.put(offerId, o.in(state));
        }
        announce(false);
    }

    /** Start to listen, and to announce every thirty seconds. */
    public void start() {
        table.attach(transport, clock);
        transport.subscribe(this::greet);
        var self = list.machine(machineKey.id(), clock.instant());
        if (self.good() && self.body().shares()) transport.hear(elsewhere::hear);
        if (!self.good()) log.warn("hermod: nobody will hear this machine, {}: {}", machineKey.id(), self.problem());
        announce(false); // now, so that this machine sees itself from the first moment
        heartbeat.scheduleAtFixedRate(() -> announce(false), Protocol.ANNOUNCE_EVERY.toSeconds(), Protocol.ANNOUNCE_EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Be told when a machine is heard that was not there before. Two that have just found each other may each know something
     * that the other does not.
     *
     * @param c given the machine's id, on the thread that hears the others
     */
    public void onNewcomer(Consumer<String> c) { this.newcomer = c; }

    /** Say now what this machine offers, without waiting for the next half minute: for one that has just found the others. */
    public void speak() { announce(false); }

    /** Somebody new has not heard this machine yet, so it speaks. Once for all who came in the same moment, and the two do not go on for ever. */
    private void greet(Announcement a) {
        if (a.machineId().equals(machineKey.id())) return;
        var now = clock.instant();
        var before = a.leaving() ? known.remove(a.machineId()) : known.put(a.machineId(), now);
        if (a.leaving() || before != null && before.plus(Protocol.ANNOUNCEMENT_LASTS).isAfter(now) || !table.isThere(a.machineId(), now)) return;
        newcomer.accept(a.machineId());
        tellUsed(); // it may have just started, and remember nothing of what was told
        if (!greeting.compareAndSet(false, true)) return;
        try {
            heartbeat.schedule(() -> { greeting.set(false); announce(false); }, 200, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) { /* it is closing */ }
    }

    private void announce(boolean leaving) {
        try {
            Announcement a;
            synchronized (this) { // and not while sending: the door needs this lock, and a message server may keep us waiting
                var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
                lastSigned = now.isAfter(lastSigned) ? now : lastSigned.plusMillis(1); // each one later than the last
                a = Announcement.sign(list.houseId(), machineKey, lastSigned, networks, leaving ? List.of() : offers.values().stream().map(this::asLent).toList(), leaving);
            }
            table.hear(a, clock.instant()); // a machine always sees itself, with or without a message server
            transport.publish(a);
        } catch (RuntimeException e) {
            log.debug("hermod: an announcement was skipped: {}", e.getMessage());
        }
    }

    /** An offer that is being kept for somebody is said to be lent. */
    private Offer asLent(Offer o) {
        return o.state() == OfferState.FREE && list.holder(new Thing.OfferOf(ownerId, machineKey.id(), o), clock.instant()).isPresent() ? o.in(OfferState.LENT) : o;
    }

    /**
     * This machine's id.
     *
     * @return the fingerprint of its key
     */
    public String machineId() { return machineKey.id(); }

    /**
     * What this machine has heard.
     *
     * @return the table of offers
     */
    public OfferTable table() { return table; }

    /**
     * This machine's door. There is one, and it remembers what came through it.
     *
     * @return the door
     */
    public LocalDoor door() { return door; }

    /**
     * The pool as one person sees it from this machine. Each request is signed for them and for this machine.
     *
     * @param personId  who asks
     * @param personKey one of their keys
     * @return the way to submit tasks
     */
    public Mesh mesh(String personId, SigningKey personKey) {
        return new Mesh(list, new DefaultRouter(table, clock, l -> list.may(personId, l.thing(), RecordBody.Grant.USE, clock.instant())), id -> id.equals(machineKey.id()) ? door : doorTo(id),
            (task, to) -> TaskEnvelope.seal(task, list.houseId(), personId, personKey, machineKey, to.machineId(), to.offer().id(), clock.instant()), clock);
    }

    private synchronized Mesh.Door doorTo(String id) { return remoteDoors.apply(id); }

    /** Say goodbye and stop. */
    @Override
    public void close() {
        heartbeat.shutdownNow();
        announce(true);
    }
}
