package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Rooms on this machine: a place of their own for somebody of the house, or a guest, to run programs in, with so many
 * processors, so much memory and so much disk, and with the machine's card for as long as they may have it. Another
 * program makes the rooms, the {@link Part}; this decides whose they are and how long they last.
 *
 * <p>Somebody has one room here, opened with a key of theirs for SSH, and comes into it through a port of this machine
 * that the machine's owner has led to that room's place and to nowhere else. A room whose owner may no longer have one
 * is stopped at once; what is in it stays for two weeks, and for as long as the owner of the machine likes if the
 * person may have a room again by then. The card is in a room only while its person may use that card and nobody has
 * said "mine now". Taken out, the room is started anew: a program that had the card in its hands would keep it
 * otherwise.</p>
 *
 * <p>Whoever is in a room may be anybody. Nothing that a room does or fails to do holds up the looking after the
 * others, and a room that this does not know of is stopped and left for the owner of the machine to see.</p>
 */
final class Rooms implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Rooms.class);
    static final Duration LOOKS_EVERY = Duration.ofSeconds(5);
    /** How long what is in a room stays after its owner may no longer have one. */
    static final Duration KEPT_FOR = Duration.ofDays(14);
    /** A room that is not there in so many looks one after another is forgotten: one look may be wrong. */
    private static final int MISSED = 3;
    /** A public key as SSH writes it. Only the kind and the key are kept: whatever follows them could say anything. */
    private static final Pattern KEY = Pattern.compile("(ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp(?:256|384|521)|sk-ssh-ed25519@openssh\\.com|sk-ecdsa-sha2-nistp256@openssh\\.com) ([A-Za-z0-9+/]{40,2000}={0,3})( [\\x20-\\x7e]{0,200})?");

    /** Whatever makes the rooms. It does what it is told and decides nothing. */
    interface Part {
        /** Whether it is the one that this was tried with. Asked once. */
        void ready() throws IOException;
        /** The rooms that there are. */
        Map<String, There> rooms() throws IOException;
        /**
         * @param address its place on the rooms' network, which its door leads to
         * @param forCard whether it is made ready for a card, which can only be done when it is made
         */
        void make(String name, int cpus, long megabytes, String address, boolean forCard) throws IOException;
        /** From now on this key opens it, and no other. */
        void key(String name, String key) throws IOException;
        /** The key by which whoever comes in knows that it is their room; empty if it cannot be read. */
        String itsKey(String name) throws IOException;
        /** Exactly these cards, each under the name that it has here. If one is taken out, the room is started anew. */
        void cards(String name, Map<String, String> cards) throws IOException;
        void start(String name) throws IOException;
        void stop(String name) throws IOException;
        /** Gone, with everything in it. */
        void drop(String name) throws IOException;
    }

    /** @param cards the names that its cards have here */
    record There(boolean runs, Set<String> cards) {}

    /** Who may. Asked each time, so that what was taken back ends at once. */
    interface Rights {
        boolean may(String personId);
        /** The cards of this machine that they may have in their room now, by their ids. */
        List<String> cards(String personId);
        /** Which day it is in the house, for the count of how long rooms ran. */
        default java.time.LocalDate today(Instant now) { return java.time.LocalDate.ofInstant(now, java.time.ZoneOffset.UTC); }
    }

    /** @param ended since when its person may no longer have one; empty while they may */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Room(String person, int slot, String since, String ended) {
        Room { ended = ended == null ? "" : ended; }
        Room ended(String when) { return new Room(person, slot, since, when); }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Known(Map<String, Room> rooms) {}

    private final Part part;
    private final Path known;
    private volatile Home.SharedRooms settings;
    private final Rights rights;
    private final Clock clock;
    /** Whose rooms there are. Read and changed only with this object held, and never for longer than that takes. */
    private final Map<String, Room> rooms = new TreeMap<>();
    /** One at a time works on a room: what the part does may take long, and a room's own doing may make it take longer. */
    private final Map<String, ReentrantLock> working = new ConcurrentHashMap<>();
    private final Map<String, Integer> missed = new HashMap<>();
    private final Map<String, String> itsKeys = new ConcurrentHashMap<>();
    private final ReentrantLock looking = new ReentrantLock();
    /** How long each room ran, as far as this saw it. */
    private final RoomsRan ran;
    /** Up to when that is counted. */
    private Instant counted;
    private volatile Set<String> strangers = Set.of();
    private volatile String problem = "";
    private volatile boolean asked;
    private volatile boolean closed;
    private ScheduledExecutorService timer;

    Rooms(Part part, Path known, Home.SharedRooms settings, Rights rights, Clock clock) throws IOException {
        this.part = part;
        this.known = known;
        this.settings = settings;
        this.rights = rights;
        this.clock = clock;
        this.ran = new RoomsRan(known.resolveSibling("rooms-ran.json"));
        if (Files.exists(known)) {
            var k = LocalSocket.JSON.readValue(known.toFile(), Known.class);
            if (k.rooms() != null) rooms.putAll(k.rooms());
        }
    }

    /** Look every few seconds from now on. */
    void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-rooms"); t.setDaemon(true); return t; });
        timer.scheduleWithFixedDelay(() -> {
            try {
                said(look());
            } catch (Throwable e) {
                said(String.valueOf(e.getMessage()));
            }
        }, 1, LOOKS_EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    private void said(String why) {
        if (!why.isEmpty() && !why.equals(problem)) log.warn("hermod: the rooms are not all looked after now: {}", why);
        problem = why;
    }

    Home.SharedRooms settings() { return settings; }

    /** Other numbers from now on. The rooms that there are stay as they were made. */
    void settings(Home.SharedRooms now) { settings = now; }

    /** Whatever makes the rooms is asked once whether it is the one that this was tried with. Until it is, nothing is made. */
    private void ready() throws IOException {
        if (asked) return;
        part.ready();
        asked = true;
    }

    /** Why not every room is as it should be; empty when all are. */
    String problem() { return problem; }

    /** The name of somebody's room. Nobody else's id gives the same, try as they may. */
    static String name(String personId) {
        try {
            return "r" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(personId.getBytes(StandardCharsets.UTF_8)), 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The name that a card has in a room, which is all that the part is asked about it later. */
    static String cardName(String cardId) {
        try {
            return "card" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cardId.getBytes(StandardCharsets.UTF_8)), 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A key for SSH as somebody gave it, with nothing but its kind and itself. */
    static String key(String given) {
        var m = KEY.matcher(given == null ? "" : given.strip());
        if (!m.matches()) throw new IllegalArgumentException("that is not a public key for SSH. It is one line, such as the one in ~/.ssh/id_ed25519.pub");
        return m.group(1) + " " + m.group(2);
    }

    /** What SSH shows of a key, so that it can be compared: SHA256 and then letters. */
    static String print(String publicKey) {
        try {
            var blob = Base64.getDecoder().decode(key(publicKey).split(" ")[1]);
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob));
        } catch (NoSuchAlgorithmException | IllegalArgumentException e) {
            return "";
        }
    }

    private static String address(Home.SharedRooms settings, int slot) { return settings.bridge().substring(0, settings.bridge().lastIndexOf('.') + 1) + (11 + slot); }

    private ReentrantLock lock(String name) { return working.computeIfAbsent(name, n -> new ReentrantLock()); }

    private Map<String, String> wanted(String personId, boolean withCard) {
        var out = new TreeMap<String, String>();
        if (withCard) for (var id : rights.cards(personId)) out.put(cardName(id), id);
        return out;
    }

    /**
     * Somebody opens their room: it is made, or started again, and their key opens it.
     *
     * @param given    their public key for SSH
     * @param withCard whether they would like the machine's card in it
     */
    ObjectNode open(String personId, String given, boolean withCard) throws IOException {
        var key = key(given);
        var settings = this.settings;
        if (!rights.may(personId)) throw new IllegalArgumentException("you may not have a room here");
        try { ready(); } catch (IOException e) { throw new IllegalArgumentException("no rooms are given here now; whoever runs the machine can see why"); }
        if (withCard && !settings.card()) throw new IllegalArgumentException("this machine lends no card to rooms");
        if (withCard && rights.cards(personId).isEmpty()) throw new IllegalArgumentException("you may not have this machine's card now: somebody keeps it, or nobody has given you its use");
        var name = name(personId);
        var one = lock(name);
        if (!one.tryLock()) throw new IllegalArgumentException("your room is being worked on; ask again in a moment");
        try {
            Room room;
            boolean isNew;
            synchronized (this) {
                room = rooms.get(name);
                isNew = room == null;
                if (room != null && !room.person().equals(personId)) throw new IllegalArgumentException("that room is somebody else's");
                if (isNew) {
                    if (rooms.size() >= settings.most()) throw new IllegalArgumentException(taken(settings));
                    int slot = 0;
                    while (taken(slot)) slot++;
                    if (slot >= settings.most()) throw new IllegalArgumentException(taken(settings));
                    room = new Room(personId, slot, clock.instant().toString(), "");
                    rooms.put(name, room);
                    save();
                }
                // Fewer rooms are given than when this one was made, and no door leads to its place any more.
                if (room.slot() >= settings.most()) throw new IllegalArgumentException("this machine gives fewer rooms than it did, and yours is beyond them. Whoever runs the machine can give more again, or take yours away");
            }
            try {
                var there = part.rooms().get(name);
                if (isNew && there != null) throw new IllegalArgumentException("a room of yours stands on this machine that it lost track of. Its owner has to look at it: hermod rooms");
                if (there == null && !isNew) throw new IllegalArgumentException("your room is gone from this machine. Whoever runs it may know why; it is forgotten here when it has not been seen for a while");
                if (there == null) part.make(name, settings.cpus(), settings.megabytes(), address(settings, room.slot()), settings.card());
                else if (!there.runs()) part.start(name);
                part.key(name, key);
                part.cards(name, wanted(personId, withCard));
                itsKeys.remove(name);
            } catch (IOException | RuntimeException e) {
                if (isNew) {
                    try { if (part.rooms().containsKey(name) && !(e instanceof IllegalArgumentException)) part.drop(name); } catch (IOException gone) { /* then it is seen at the next look */ }
                    synchronized (this) { rooms.remove(name); save(); }
                }
                throw e;
            }
            synchronized (this) {
                if (rooms.containsKey(name) && !rooms.get(name).ended().isEmpty()) { rooms.put(name, rooms.get(name).ended("")); save(); }
            }
            return of(personId);
        } finally {
            one.unlock();
        }
    }

    /** Whether a room runs on this machine now, whoever's. Where that cannot be looked at, it is taken that one does. */
    boolean anyRuns() {
        try { return part.rooms().values().stream().anyMatch(There::runs); } catch (IOException e) { return true; }
    }

    private boolean taken(int slot) { return rooms.values().stream().anyMatch(r -> r.slot() == slot); }

    private static String taken(Home.SharedRooms settings) { return settings.most() == 1 ? "the one room of this machine is taken" : "all " + settings.most() + " rooms of this machine are taken"; }

    private synchronized Room theirs(String personId) {
        var r = rooms.get(name(personId));
        if (r == null || !r.person().equals(personId)) throw new IllegalArgumentException("you have no room here");
        return r;
    }

    /** Their room is stopped. What is in it stays. */
    ObjectNode close(String personId) throws IOException {
        theirs(personId);
        var name = name(personId);
        var one = lock(name);
        one.lock();
        try {
            var there = part.rooms().get(name);
            if (there != null && there.runs()) part.stop(name);
            if (there != null && !there.cards().isEmpty()) part.cards(name, Map.of());
        } finally {
            one.unlock();
        }
        return of(personId);
    }

    /** Their room is gone, with everything in it. Its owner says so. */
    void drop(String personId) throws IOException {
        theirs(personId);
        gone(name(personId));
    }

    /** The same, said by whoever owns the machine: of a room by its name, also one that nobody here knows. */
    void dropByName(String name) throws IOException {
        if (!name.matches("r[0-9a-f]{12,32}")) throw new IllegalArgumentException("that is no room's name");
        gone(name);
    }

    private void gone(String name) throws IOException {
        var one = lock(name);
        one.lock();
        try {
            if (part.rooms().containsKey(name)) part.drop(name);
            synchronized (this) {
                if (rooms.remove(name) != null) save();
            }
            itsKeys.remove(name);
        } finally {
            one.unlock();
        }
    }

    /** Every room is stopped, and holds no card. For when this machine gives rooms no more; what is in them stays. */
    void stopAll() throws IOException {
        IOException last = null;
        for (var e : part.rooms().entrySet()) {
            try {
                if (e.getValue().runs()) part.stop(e.getKey());
                if (!e.getValue().cards().isEmpty()) part.cards(e.getKey(), Map.of());
            } catch (IOException wrong) {
                last = wrong;
            }
        }
        if (last != null) throw last;
    }

    /** What somebody has here. */
    ObjectNode of(String personId) throws IOException {
        var o = LocalSocket.JSON.createObjectNode();
        var settings = this.settings;
        var name = name(personId);
        Room r;
        int free;
        synchronized (this) {
            r = rooms.get(name);
            free = settings.most() - rooms.size();
        }
        if (r == null || !r.person().equals(personId)) return o.put("room", false).put("free", free);
        var there = part.rooms().get(name);
        boolean runs = there != null && there.runs();
        if (runs && !itsKeys.containsKey(name)) {
            try { itsKeys.put(name, print(part.itsKey(name))); } catch (IOException | RuntimeException e) { /* then it is not said */ }
        }
        return o.put("room", true).put("runs", runs).put("card", there != null && !there.cards().isEmpty()).put("address", settings.address()).put("outside", settings.outside()).put("port", settings.firstPort() + r.slot()).put("user", "guest")
            .put("door", r.slot() < settings.most()).put("key", runs ? itsKeys.getOrDefault(name, "") : "").put("since", r.since()).put("cpus", settings.cpus()).put("megabytes", settings.megabytes()).put("gigabytes", settings.gigabytes());
    }

    /** What there is, for the owner of the machine: whose, since when, whether it runs. Never what is in one. */
    ObjectNode all() throws IOException {
        var o = LocalSocket.JSON.createObjectNode().put("most", settings.most()).put("problem", problem);
        var there = part.rooms();
        Map<String, Room> now;
        synchronized (this) { now = new TreeMap<>(rooms); }
        var a = o.putArray("rooms");
        now.forEach((name, r) -> a.addObject().put("person", r.person()).put("room", name).put("since", r.since()).put("ended", r.ended())
            .put("runs", there.containsKey(name) && there.get(name).runs()).put("card", there.containsKey(name) && !there.get(name).cards().isEmpty()));
        var s = o.putArray("strangers");
        strangers.forEach(s::add);
        return o;
    }

    /**
     * Bring the rooms in line with who may have one, and the cards with who may have those. Every few seconds.
     *
     * @return what could not be done; empty when everything is as it should be
     * @throws IOException if the part does not answer
     */
    String look() throws IOException {
        looking.lock();
        try {
            return looked();
        } finally {
            looking.unlock();
        }
    }

    private String looked() throws IOException {
        ready();
        var there = part.rooms();
        Map<String, Room> now;
        synchronized (this) { now = new TreeMap<>(rooms); }
        var trouble = "";
        var when = clock.instant();
        // How long each ran since the last look. A longer gap than a few looks is a time when nobody looked, and is not
        // counted: a room may have been stopped and started in it.
        long seen = counted == null ? 0 : Duration.between(counted, when).toSeconds();
        if (seen > 3 * LOOKS_EVERY.toSeconds() || seen < 0) { seen = 0; counted = when; } else counted = counted == null ? when : counted.plusSeconds(seen);
        var today = rights.today(when);
        for (var e : now.entrySet()) {
            var name = e.getKey();
            var room = e.getValue();
            var here = there.get(name);
            if (here != null && here.runs()) ran.add(today, room.person(), seen, !here.cards().isEmpty());
            var one = lock(name);
            if (!one.tryLock()) continue; // somebody is at it; the next look is in a few seconds
            try {
                var t = there.get(name);
                if (t == null) {
                    // One look that does not show it may be wrong, and whoever forgets a room for that loses it.
                    if (missed.merge(name, 1, Integer::sum) >= MISSED) { synchronized (this) { rooms.remove(name); save(); } missed.remove(name); }
                    continue;
                }
                missed.remove(name);
                if (!rights.may(room.person())) {
                    // Stopped first, and by itself: if its card cannot be taken out, it still does not run.
                    if (t.runs()) { try { part.stop(name); } catch (IOException | RuntimeException wrong) { trouble = "a room that should be stopped is not"; } }
                    if (!t.cards().isEmpty()) { try { part.cards(name, Map.of()); } catch (IOException | RuntimeException wrong) { if (trouble.isEmpty()) trouble = "a card that should be out of a room is not"; } }
                    if (room.ended().isEmpty()) { synchronized (this) { rooms.put(name, room.ended(when.toString())); save(); } }
                    else if (Instant.parse(room.ended()).plus(KEPT_FOR).isBefore(when)) {
                        try { part.drop(name); synchronized (this) { rooms.remove(name); save(); } } catch (IOException | RuntimeException wrong) { if (trouble.isEmpty()) trouble = "a room whose time is over could not be taken away"; }
                    }
                } else {
                    if (!room.ended().isEmpty()) { synchronized (this) { rooms.put(name, room.ended("")); save(); } }
                    var may = new TreeSet<String>();
                    for (var id : rights.cards(room.person())) may.add(cardName(id));
                    if (!may.containsAll(t.cards())) {
                        var keeps = new TreeMap<String, String>();
                        for (var id : rights.cards(room.person())) if (t.cards().contains(cardName(id))) keeps.put(cardName(id), id);
                        try { part.cards(name, keeps); } catch (IOException | RuntimeException wrong) { if (trouble.isEmpty()) trouble = "a card that should be out of a room is not"; }
                    }
                }
            } finally {
                one.unlock();
            }
        }
        // What stands there and is nobody's here: stopped, never taken away, and shown to the owner of the machine.
        var unknown = new TreeSet<String>();
        for (var e : there.entrySet()) {
            if (now.containsKey(e.getKey())) continue;
            boolean known;
            synchronized (this) { known = rooms.containsKey(e.getKey()); }
            if (known || lock(e.getKey()).isLocked()) continue; // it is just being made
            unknown.add(e.getKey());
            if (e.getValue().runs()) { try { part.stop(e.getKey()); } catch (IOException | RuntimeException wrong) { if (trouble.isEmpty()) trouble = "a room that nobody here knows of runs and cannot be stopped"; } }
        }
        strangers = Set.copyOf(unknown);
        try { ran.keep(when, today, false); } catch (IOException e) { if (trouble.isEmpty()) trouble = "how long the rooms ran cannot be written down"; }
        return trouble;
    }

    /** How long whose room ran, each day from that one on. */
    List<RoomsRan.Total> ran(java.time.LocalDate first) { return ran.since(first); }

    private void save() throws IOException {
        if (closed) throw new IOException("rooms are given here no more");
        KeyFile.replacePrivate(known, LocalSocket.JSON.writeValueAsBytes(new Known(rooms)));
    }

    /** Persons whose rooms these are, by the room's name; for the owner's commands. */
    synchronized Map<String, String> whose() {
        var out = new TreeMap<String, String>();
        rooms.forEach((name, r) -> out.put(name, r.person()));
        return out;
    }

    @Override
    public synchronized void close() {
        try { ran.keep(clock.instant(), rights.today(clock.instant()), true); } catch (IOException | RuntimeException e) { /* then the last minute is not counted */ }
        closed = true; // whatever is still at work on a room writes nothing down any more: another may have taken this one's place
        if (timer != null) timer.shutdownNow();
    }
}
