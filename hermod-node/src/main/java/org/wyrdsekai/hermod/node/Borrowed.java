package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * What people at this machine have borrowed of the devices of other machines, or of this one: the end of each loan that
 * is here. One loan for each device and machine that lends it. The machine that lends decides who has it and for how
 * long; this end only follows. It ends when its person gives it back, when its time is over, when the house list here
 * says that they may have it no more, when its end of the protected way has died, and when the machine that lends says,
 * asked every little while, that it took it back. For the first four but the time, the machine that lends is told, so
 * that the device is free there at once and not when the time is over.
 *
 * <p>Like the loans themselves, it does not outlive the service: what is left on the disk from before is thrown away at
 * the start.</p>
 */
final class Borrowed implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Borrowed.class);
    /** More than this past the time that was asked for, an answer is not believed: clocks are a little apart, and no more. */
    static final Duration SLACK = Duration.ofMinutes(2);
    /**
     * So often the machine that lends is asked whether it still lends the device to this loan: nothing tells this end
     * when it was taken back there, and a way that waits for many connections does not end by itself when it was.
     */
    static final Duration ASKS_EVERY = Duration.ofSeconds(30);
    /**
     * For so long an answer of a machine that lends a camera or a microphone is waited for, and then it is asked again. It
     * takes back what nobody asks for ({@link Devices#UNHEARD}), and one lost message is no reason for that.
     */
    static final Duration GIVES_UP = Duration.ofSeconds(20);

    /** The door of the machine that lends one device, asked as the person who borrows it. It answers in JSON, or says why not. */
    interface Door { String ask(Map<String, String> params) throws IOException; }

    /** Whether somebody may still have a device of another machine, as the house list here has it. Asked at each look. */
    interface Rights {
        boolean may(String personId, String machineId, String what);
        /**
         * Whether the machine that lends announces the device as busy. One that somebody has reads lent there, and never
         * busy; so a loan of a device that reads busy is over, though its door answers nobody about it now.
         */
        default boolean busy(String machineId, String what) { return false; }
    }

    /**
     * One loan, as this end has it, with the door that tells the machine that lends when it ends.
     *
     * @param lender the certificate of the lending end of this loan, by which an answer of that machine is known to be of this loan
     * @param socket  where this end of the way waits
     * @param account the account of this machine that borrowed it, as the system told who asked; empty where nobody said
     * @param takes   what a device that takes a stream takes, or one that gives a stream gives, as the machine that lends said; null for any other
     * @param asked  when that machine was last asked how the device is
     * @param asking whether that asking has not ended yet: a machine that never answers is not asked again meanwhile,
     *               and so keeps no more than one asking of each loan waiting
     */
    private record Borrow(String what, String machineId, String personId, Instant until, LoanKeys keys, Process way, Path socket, String account, String takes, Devices.Carrier carrier, Door door, String lender,
                          java.util.concurrent.atomic.AtomicReference<Instant> asked, java.util.concurrent.atomic.AtomicBoolean asking) {}

    /**
     * What somebody has borrowed, as they are told it. For a USB device neither a port nor a path: what uses it is the
     * carrier's matter.
     *
     * @param way     where a device that takes a stream takes it, or one that gives one gives it, which one account reaches; null for any other
     * @param takes   and what it takes, or gives
     * @param account that account
     */
    record Had(String what, String machineId, String personId, Instant until, Path way, String takes, String account) {}

    /** What the machine that lends answered, as far as it is believed. Everything else in it is passed over. */
    private record Answer(String certificate, List<String> addresses, int port, Instant until, boolean once, Map<String, String> told) {}

    private final Path under;
    private final Path reached;
    private final Map<String, Devices.Carrier> carriers;
    private final Supplier<Pipes> pipes;
    private final Rights rights;
    private final Clock clock;
    /** By the machine that lends and the device's {@code what}. A loan is in it only once all of this end was made. */
    private final Map<String, Borrow> borrows = new ConcurrentHashMap<>();
    /** One at a time works on a loan here: begins it, or ends it. An end still at work would undo the beginning after. */
    private final Map<String, ReentrantLock> working = new ConcurrentHashMap<>();
    private final ReentrantLock looking = new ReentrantLock();
    private volatile String problem = "";
    private volatile boolean closed;
    private ScheduledExecutorService timer;

    /**
     * @param under    where each loan keeps the keys of this end, and its end of the way, while it lasts, for the service alone
     * @param carriers what carries each sort, by the sort
     * @param pipes    the ends of the protected way
     */
    Borrowed(Path under, Map<String, Devices.Carrier> carriers, Supplier<Pipes> pipes, Rights rights, Clock clock) { this(under, under.resolveSibling("borrowed"), carriers, pipes, rights, clock); }

    /**
     * @param reached where the borrowing end of a device that takes a stream waits, each in a folder of its loan: in a
     *                place that every account of the machine comes as far as, because one of them is let further
     */
    Borrowed(Path under, Path reached, Map<String, Devices.Carrier> carriers, Supplier<Pipes> pipes, Rights rights, Clock clock) {
        this.under = under;
        this.reached = reached;
        this.carriers = carriers;
        this.pipes = pipes;
        this.rights = rights;
        this.clock = clock;
        Devices.clear(under);
        Devices.clear(reached);
    }

    /** Look every few seconds from now on. */
    void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-borrowed"); t.setDaemon(true); return t; });
        timer.scheduleWithFixedDelay(() -> {
            try { look(); } catch (Throwable e) { said(String.valueOf(e.getMessage())); } // a look says what it could not do itself; this is for what nobody foresaw
        }, 1, Devices.LOOKS_EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    private void said(String why) {
        if (!why.isEmpty() && !why.equals(problem)) log.warn("hermod: the devices that were borrowed are not all looked after now: {}", why);
        problem = why;
    }

    /**
     * Of a camera or a microphone each person has a loan of their own here, though the machine that lends lets only one of
     * them have it: were one kept for all, somebody else at this computer would hear from here that it is in use, and not
     * from its own machine what everybody hears.
     */
    private static String key(String machineId, String what, String personId) { return machineId + " " + what + (Senses.isSense(Devices.sortOf(what)) ? " " + personId : ""); }

    private static String key(Borrow b) { return key(b.machineId(), b.what(), b.personId()); }

    private ReentrantLock lock(String key) { return working.computeIfAbsent(key, k -> new ReentrantLock()); }

    /**
     * Borrow a device of a machine for somebody here. If any step fails, all of it is undone; and once the request was
     * sent, the machine that lends is told to take it back, whether or not it answered.
     *
     * @param machineId the machine that lends it
     * @param what      the device, as its offer says it
     * @param door      that machine's door, asked as the person
     */
    ObjectNode use(String personId, String machineId, String what, int minutes, Door door) throws IOException { return use(personId, machineId, what, minutes, Map.of(), door); }

    /**
     * @param allowed what the person who borrows allowed here, for the carrier at this end alone: never sent to the
     *                machine that lends, and never taken from it
     */
    ObjectNode use(String personId, String machineId, String what, int minutes, Map<String, String> allowed, Door door) throws IOException { return use(personId, "", machineId, what, minutes, allowed, false, door); }

    /**
     * @param account the account of this machine from which they ask, as the system told this service, and never as a
     *                word of what was asked: what takes a stream lets that one in, and no other
     */
    ObjectNode use(String personId, String account, String machineId, String what, int minutes, Map<String, String> allowed, Door door) throws IOException { return use(personId, account, machineId, what, minutes, allowed, false, door); }

    /** @param writes whether the machine that lends is asked for a loan that may write */
    ObjectNode use(String personId, String account, String machineId, String what, int minutes, Map<String, String> allowed, boolean writes, Door door) throws IOException {
        var carrier = carriers.get(Devices.sortOf(what));
        if (carrier == null) throw new IllegalArgumentException("this machine cannot borrow that yet");
        var key = key(machineId, what, personId);
        var one = lock(key);
        if (!one.tryLock()) throw new IllegalArgumentException("it is being worked on here; ask again in a moment");
        boolean asked = false;
        try {
            if (closed) throw new IllegalArgumentException("this machine borrows nothing now");
            var held = borrows.get(key);
            if (held != null && !held.personId().equals(personId)) throw new IllegalArgumentException("it is in use");
            carrier.ready(account); // what is missing here is said before the machine that lends is asked for anything
            var keys = LoanKeys.make(under, "");
            boolean streams = StreamCarrier.SORTS.contains(Devices.sortOf(what));
            var word = StreamCarrier.word(Devices.sortOf(what));
            var socket = streams ? reached.resolve(keys.dir().getFileName()).resolve(Pipes.WAY) : Pipes.socket(keys);
            boolean begun = false;
            Process way = null;
            Borrow b;
            try {
                asked = true; // from here on it may have been let in there, whether or not an answer comes
                var answer = checked(LocalSocket.JSON.readTree(door.ask(writes ? Map.of("open", "", "certificate", keys.shown(), "for", Integer.toString(minutes), "write", "") : Map.of("open", "", "certificate", keys.shown(), "for", Integer.toString(minutes)))), minutes);
                keys.trusting(answer.certificate());
                // What they had of it is ended here only now that the machine that lends has answered: it ended its own end when they asked anew.
                if (held != null) { end(held); held = null; }
                if (streams) place(socket.getParent());
                var chosen = Reachable.pick(answer.addresses(), answer.port());
                way = Senses.isSense(Devices.sortOf(what)) || WorkCarrier.isWork(Devices.sortOf(what)) ? pipes.get().receive(keys, chosen, answer.port(), socket) : streams ? pipes.get().borrow(keys, chosen, answer.port(), answer.once(), socket) : pipes.get().borrow(keys, chosen, answer.port(), answer.once());
                begun = true;
                carrier.borrow(what, socket, answer.told(), Map.copyOf(allowed), account);
                b = new Borrow(what, machineId, personId, answer.until(), keys, way, socket, account, streams ? answer.told().get(word) : null, carrier, door, LoanKeys.read(answer.certificate()), new java.util.concurrent.atomic.AtomicReference<>(clock.instant()),
                    new java.util.concurrent.atomic.AtomicBoolean());
            } catch (IOException | RuntimeException e) {
                if (begun) { try { carrier.giveUp(what, socket); } catch (RuntimeException again) { log.warn("hermod: a device ({}) whose loan did not begin here could not be given up", Devices.sortOf(what)); } }
                if (way != null) Pipes.stop(way);
                if (streams) displace(socket.getParent());
                keys.remove();
                // The machine that lends is told to take it back, and that ends what they had of it there too; so here.
                if (held != null) end(held);
                throw e;
            }
            borrows.put(key, b);
            if (closed) { // this ended while it began: nothing would look after it
                end(b);
                throw new IllegalArgumentException("this machine borrows nothing now");
            }
            asked = false;
            var said = LocalSocket.JSON.createObjectNode().put("borrowed", true).put("name", Devices.nameOf(what)).put("sort", Devices.sortOf(what)).put("until", b.until().toEpochMilli());
            return streams ? said.put("way", socket.toString()).put(word, b.takes()) : said;
        } finally {
            one.unlock();
            if (asked) told(door);
        }
    }

    /**
     * The folder in which the way of one loan waits: nobody's but the service's until the carrier lets one account in. The
     * folder around it lets every account pass and none look, and so nobody learns which loans there are.
     */
    private void place(Path folder) throws IOException {
        Files.createDirectories(reached);
        Files.setPosixFilePermissions(reached, PosixFilePermissions.fromString("rwx--x--x"));
        Files.createDirectory(folder, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    }

    /** And gone again: the socket, and the folder. */
    private static void displace(Path folder) {
        for (var p : List.of(folder.resolve(Pipes.WAY), folder)) { try { Files.deleteIfExists(p); } catch (IOException left) { /* it goes with the next start of the service */ } }
    }

    /**
     * What the machine that lends answered, if it can be believed: that it lent it, its certificate, an address of
     * another machine and a port, a time no later than was asked for, and what its carrier said as it may be said.
     */
    private Answer checked(JsonNode a, int minutes) {
        if (!a.path("lent").asBoolean()) throw new IllegalArgumentException("it was not lent");
        var address = a.path("address").asText("");
        var port = a.path("port");
        var until = a.path("until");
        var now = clock.instant();
        if (!Pipes.isReachable(address) || !port.isInt() || port.asInt() < 1 || port.asInt() > 65535 || !until.canConvertToLong()) throw new IllegalArgumentException("the machine that lends it answered something else than it was asked");
        var ends = Instant.ofEpochMilli(until.asLong());
        if (!ends.isAfter(now)) throw new IllegalArgumentException("the machine that lends it said no time that is still to come");
        if (ends.isAfter(now.plus(Duration.ofMinutes(minutes)).plus(SLACK))) throw new IllegalArgumentException("the machine that lends it said a longer time than was asked for");
        var told = new HashMap<String, String>();
        var t = a.path("told");
        if (!t.isMissingNode() && !t.isObject()) throw new IllegalArgumentException("the machine that lends it answered something else than it was asked");
        for (var e : t.properties()) {
            if (!e.getValue().isTextual()) throw new IllegalArgumentException("what the carrier of the device said is not as it may be");
            told.put(e.getKey(), e.getValue().asText());
        }
        var addresses = new ArrayList<String>();
        addresses.add(address);
        var more = a.path("addresses");
        if (more.isArray()) {
            for (var item : more) {
                var extra = item.asText("");
                if (Pipes.isReachable(extra) && !addresses.contains(extra) && addresses.size() < 4) addresses.add(extra);
            }
        }
        return new Answer(a.path("certificate").isTextual() ? a.path("certificate").asText() : null, List.copyOf(addresses), port.asInt(), ends, a.path("once").asBoolean(false), Devices.told(told));
    }

    /**
     * Give a device back. This end is ended, and the machine that lends is told, in the person's name.
     *
     * @param personId whose it is; null for root, who may end anybody's here, and names the person where it is a camera or a microphone
     * @return whether that machine was told
     */
    boolean stop(String personId, String machineId, String what) throws IOException { return end(personId, machineId, what).told(); }

    /** Whether the machine that lends has let go of what was given back to it, as it says: yes, not yet, or nobody knows, because it did not answer. */
    enum Back { YES, NOT_YET, NOT_KNOWN }

    /** @param told whether the machine that lends was told; @param unplug whether it says that storage can be pulled out there, because it has just looked */
    record Stopped(boolean told, Back back, boolean unplug) {}

    /** The same, with what the machine that lends said of it. */
    Stopped end(String personId, String machineId, String what) throws IOException {
        var key = key(machineId, what, personId);
        var one = lock(key);
        Borrow held;
        try {
            if (!one.tryLock(10, TimeUnit.SECONDS)) throw new IllegalArgumentException("it is being worked on here; try again in a moment");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        try {
            held = borrows.get(key);
            if (held == null || personId != null && !held.personId().equals(personId)) throw new IllegalArgumentException("you have not borrowed " + Devices.nameOf(what) + " here");
            end(held);
        } finally {
            one.unlock();
        }
        // Where it reads busy, that machine took it back already, and there is nothing to tell it.
        try {
            var said = LocalSocket.JSON.readTree(held.door().ask(Map.of("close", "")));
            boolean back = said.path("back").asBoolean(true);
            return new Stopped(true, back ? Back.YES : Back.NOT_YET, back && said.path("unplug").asBoolean(false));
        } catch (IOException | RuntimeException e) {
            return new Stopped(isBusy(machineId, what), Back.NOT_KNOWN, false);
        }
    }

    private boolean isBusy(String machineId, String what) {
        try { return rights.busy(machineId, what); } catch (RuntimeException cannotTell) { return false; }
    }

    /** What somebody has borrowed here; everybody's for null. */
    List<Had> of(String personId) {
        return borrows.values().stream().filter(b -> personId == null || b.personId().equals(personId)).sorted(Comparator.comparing(Borrow::what).thenComparing(Borrow::machineId))
            .map(b -> new Had(b.what(), b.machineId(), b.personId(), b.until(), b.takes() == null ? null : b.socket(), b.takes(), b.account())).toList();
    }

    /**
     * End this end of every loan whose time is over, whose person may have it no more, or whose way has died; and but
     * for the first, tell the machine that lends. And every {@link #ASKS_EVERY}, ask the machine that lends how each
     * device is: where it says that it does not lend it to this loan any more, because it was taken back there, this end
     * is ended too. A machine that lends and is not heard changes nothing. It never throws.
     *
     * @return what could not be looked at; empty when everything was
     */
    String look() {
        var tell = new ArrayList<Door>();
        var ask = new ArrayList<Borrow>();
        var trouble = "";
        looking.lock();
        try {
            var now = clock.instant();
            for (var b : borrows.values().stream().sorted(Comparator.comparing(Borrow::what)).toList()) {
                boolean late = !now.isBefore(b.until());
                boolean over = late || !b.way().isAlive();
                if (!over) {
                    // This machine only follows: where it cannot be told here, the machine that lends decides, as always.
                    try { over = !rights.may(b.personId(), b.machineId(), b.what()); } catch (RuntimeException e) { trouble = "who may have a device cannot be told here now"; }
                }
                if (!over) {
                    boolean sense = Senses.isSense(Devices.sortOf(b.what()));
                    var since = b.asked().get();
                    if (b.asking().get() ? sense && !now.isBefore(since.plus(GIVES_UP)) : !now.isBefore(since.plus(ASKS_EVERY)) && b.asking().compareAndSet(false, true)) {
                        b.asked().set(now);
                        ask.add(b);
                    }
                    continue;
                }
                var one = lock(key(b));
                if (!one.tryLock()) continue; // somebody is at it; the next look is in a few seconds
                try {
                    if (end(b) && !late) tell.add(b.door());
                } finally {
                    one.unlock();
                }
            }
        } catch (RuntimeException e) {
            trouble = "the devices that were borrowed could not all be looked at";
        } finally {
            looking.unlock();
        }
        said(trouble);
        tell(tell, Duration.ofSeconds(30));
        // Not with a lock held, as for telling: the machine that lends may take its time to answer.
        for (var b : takenBack(ask, Duration.ofSeconds(20))) {
            var one = lock(key(b));
            if (!one.tryLock()) continue; // somebody is at it; it is asked again in a while
            try {
                end(b); // and that machine is not told: it ended its own already
            } finally {
                one.unlock();
            }
        }
        return trouble;
    }

    /**
     * Of these loans, those that the machine that lends says it does not lend to them any more: it lends the device to
     * nobody, or to the same person at another loan. Asked side by side, and no longer than so long for all of them;
     * one that does not answer in time, or answers what is not understood, is not among them. One that has not answered
     * goes on being asked in its own thread, and its loan is not asked again until it has.
     */
    private List<Borrow> takenBack(List<Borrow> all, Duration within) {
        if (all.isEmpty()) return List.of();
        var gone = java.util.Collections.synchronizedList(new ArrayList<Borrow>());
        var asking = all.stream().map(b -> Thread.ofVirtual().start(() -> {
            try {
                if (notLentTo(b)) gone.add(b);
            } finally {
                b.asking().set(false);
            }
        })).toList();
        long until = System.nanoTime() + within.toNanos();
        for (var t : asking) {
            try {
                long left = until - System.nanoTime();
                if (left > 0) t.join(Duration.ofNanos(left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        synchronized (gone) { return List.copyOf(gone); }
    }

    /** Whether the machine that lends answered that this loan is not lent any more. Its certificate tells this loan from any other. */
    private boolean notLentTo(Borrow b) {
        try {
            var a = LocalSocket.JSON.readTree(b.door().ask(Map.of()));
            if (a == null || !a.path("lent").isBoolean()) return false;
            if (!a.path("lent").asBoolean()) return true;
            return a.path("certificate").isTextual() && !LoanKeys.read(a.path("certificate").asText()).equals(b.lender());
        } catch (IOException | RuntimeException notHeard) {
            return isBusy(b.machineId(), b.what());
        }
    }

    /**
     * This end of a loan: what uses the device lets it go, the way is stopped, the keys are thrown away. Each once, and
     * each also when another fails.
     *
     * @return whether this ended it, and not somebody before
     */
    private boolean end(Borrow b) {
        if (!borrows.remove(key(b), b)) return false;
        boolean whole = true;
        try { b.carrier().giveUp(b.what(), b.socket()); } catch (RuntimeException e) { whole = false; }
        try { Pipes.stop(b.way()); } catch (RuntimeException e) { whole = false; }
        if (StreamCarrier.SORTS.contains(Devices.sortOf(b.what()))) displace(b.socket().getParent());
        try { b.keys().remove(); } catch (RuntimeException e) { whole = false; }
        if (!whole) log.warn("hermod: a device ({}) that was borrowed was not given up in full", Devices.sortOf(b.what()));
        return true;
    }

    /** Tell the machine that lends that this end has ended. Not with a lock held; and if it is not reached, that is that: it ends its own when the time is over. */
    private static boolean told(Door door) {
        try {
            door.ask(Map.of("close", ""));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** The same for several, side by side, and no longer than so long for all of them. */
    private static void tell(List<Door> all, Duration within) {
        if (all.isEmpty()) return;
        var asking = all.stream().map(d -> Thread.ofVirtual().start(() -> told(d))).toList();
        long until = System.nanoTime() + within.toNanos();
        for (var t : asking) {
            try {
                long left = until - System.nanoTime();
                if (left > 0) t.join(Duration.ofNanos(left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    String problem() { return problem; }

    /** Everything borrowed here ends with the service; each machine that lends is told, for ten seconds at most. */
    @Override
    public void close() {
        closed = true;
        if (timer != null) timer.shutdownNow();
        var tell = new ArrayList<Door>();
        for (var b : List.copyOf(borrows.values())) {
            var one = lock(key(b));
            boolean got;
            try { got = one.tryLock(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); got = false; }
            try {
                if (end(b)) tell.add(b.door());
            } finally {
                if (got) one.unlock();
            }
        }
        tell(tell, Duration.ofSeconds(10));
    }
}
