package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Folders that people's own devices carry to this machine, and between each other through it: the pictures of a phone, or
 * the same papers on a phone and a laptop. Another program carries them, the {@link Part}; this decides, and the part is
 * told. Whatever the part knows that this did not tell it is taken out of it again.
 *
 * <p>The rules are those of everything else. A device is answered only if somebody of the house has said that it is
 * theirs, and no longer than they are in the house. A folder is taken only locked, so this machine keeps what it cannot
 * read, as with copies. It belongs to whoever brought it, and counts toward what they may keep here together with their
 * copies. What does not fit does not come at all, as a copy does not either: a folder of which half is here is worth
 * little, and its owner is told how much is missing.</p>
 *
 * <p>Whatever a device says is taken as said by a stranger: the id and the name of a folder, how large it is and of how
 * many files. One folder or one person that cannot be dealt with does not hold up the others.</p>
 */
final class Folders implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Folders.class);
    static final int MOST_DEVICES = 8;
    static final int MOST_FOLDERS = 20;
    static final Duration LOOKS_EVERY = Duration.ofSeconds(2);
    static final Duration BEFORE_AGAIN = Duration.ofMinutes(10);
    private static final Duration COUNTS_AT_LEAST_EVERY = Duration.ofMinutes(1);
    /** What others may write to the same disk between two looks without holding somebody's folder up. */
    private static final long ROOM_FOR_OTHERS = 16L << 20;
    /** A disk's free space moves a little by itself. */
    private static final long NOISE = 1L << 20;
    /** What a directory takes on a disk, whatever is in it. */
    static final long A_DIRECTORY = 4096;
    /** About what the part writes down for each file and directory that a device says it has. */
    static final long A_LINE = 1024;
    /** A folder that is closed still grows by the list of what its devices have. So much of that, and it is stopped. */
    static final long LIST_WHILE_CLOSED = 8L << 20;
    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    /** Ids go into addresses that the part is asked at, and it reads some of them as a way out of the place they stand in. */
    private static final String FOLDER_ID = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";

    /** Whatever carries the folders. It does what it is told and decides nothing. */
    interface Part {
        boolean alive();
        /** Who this machine is to the devices. */
        String id();
        /** The devices that it answers. */
        Set<String> devices() throws IOException;
        void know(String deviceId) throws IOException;
        void forget(String deviceId) throws IOException;
        /** The folders that devices which it answers would like to bring. */
        List<Offered> offered() throws IOException;
        Map<String, Kept> folders() throws IOException;
        /** Take a folder, or change where it is and which devices carry it. */
        void keep(String folderId, Path at, Set<String> devices) throws IOException;
        /** Nothing new begins in a folder while the disk has fewer bytes free than this. {@link Long#MAX_VALUE}: nothing at all. */
        void hold(String folderId, long below) throws IOException;
        /** Stop a folder altogether, so that it hears nothing of its devices either, or let it go on. */
        void still(String folderId, boolean still) throws IOException;
        /** Know a folder no more. What is on the disk stays. */
        void drop(String folderId) throws IOException;
        /** For each device that is connected, the bytes that have come from it. */
        Map<String, Long> received() throws IOException;
        /** What its devices say of a folder. */
        Wanted wants(String folderId) throws IOException;
    }

    /** @param locked whether what would come is locked, so that this machine cannot read it */
    record Offered(String folderId, String deviceId, String label, boolean locked) {}

    /** @param below see {@link Part#hold} */
    record Kept(Path at, Set<String> devices, boolean still, long below, boolean locked) {}

    /**
     * @param bytes  how much is with the devices and not here yet
     * @param things how many files and directories of it are not here yet
     * @param all    how many files and directories the devices say it has
     */
    record Wanted(long bytes, long things, long all) {}

    /** Who may. Asked each time, so that what was taken back ends at once. */
    interface Rights {
        boolean isIn(String personId);
        /** How many bytes somebody may still add here, when everything of theirs that is here is counted; below zero when that is more than they may. */
        long room(String personId);
        /**
         * Whether somebody has given a folder of theirs to somebody else, now. Only its owner can, and the house list says so.
         *
         * @param folder the name of its directory here, by which it is given
         */
        default boolean shared(String ownerId, String folder, String personId) { return false; }
    }

    /** What a folder is called as somebody's private data, when they give it to another: nothing that says what is in it. */
    static String dataName(String folder) { return "folder-" + folder; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Device(String person, String since) {}

    /** @param dir the name of its directory, which says nothing; @param label what its owner calls it, shown to them alone */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Folder(String person, String dir, String label, List<String> devices, String since) {
        Folder with(List<String> d) { return new Folder(person, dir, label, List.copyOf(d), since); }
    }

    /**
     * @param gone    folders that their owners had taken away, and whose they were: not taken again until they say so
     * @param stopped folders that were stopped because the list of what would come was too much, and since when
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Known(Map<String, Device> devices, Map<String, Folder> folders, Map<String, String> gone, Map<String, String> stopped) {}

    /**
     * @param done     what is here whole, with what its directories take
     * @param underWay what has begun to come and is not whole yet, at its whole size
     * @param wants    what is to come, with what its directories will take
     * @param list     about what the part has written down of it
     */
    private record Count(long done, long underWay, long wants, long list, Map<String, Long> each, Instant at) {
        long all() { return sum(sum(done, underWay), list); }
        /** To be counted again at the next look. */
        Count old() { return new Count(done, underWay, wants, list, each, Instant.EPOCH); }
    }

    private record Refused(String label, String why) {}

    private final Part part;
    private final Path dir;
    private final Path known;
    private final Rights rights;
    private final Clock clock;
    private final Map<String, Device> devices = new TreeMap<>();
    private final Map<String, Folder> folders = new TreeMap<>();
    private final Map<String, String> gone = new TreeMap<>();
    private final Map<String, String> stopped = new TreeMap<>();
    private final Map<String, Count> counts = new HashMap<>();
    private final Map<String, Long> wants = new HashMap<>();
    private final Map<String, List<Refused>> refused = new HashMap<>();
    /** Whose folders are closed because what wants to come does not fit: how much wants to come, and how much may. */
    private final Map<String, long[]> waiting = new HashMap<>();
    /** By how much the list of somebody's closed folders has grown since they were last open. */
    private final Map<String, Long> grown = new HashMap<>();
    private Map<String, Long> came = Map.of();
    private volatile Map<String, Long> kept = Map.of();
    private volatile Instant looked;
    private String problem = "";
    private ScheduledExecutorService timer;
    /** How many bytes the disk has free. */
    LongSupplier free;

    /**
     * @param part   what carries them
     * @param dir    where they are kept; this program's alone, on the disk that is lent
     * @param known  the file with whose devices and folders they are
     * @param rights who may
     * @param clock  this machine's clock
     */
    Folders(Part part, Path dir, Path known, Rights rights, Clock clock) throws IOException {
        this.part = part;
        this.dir = dir;
        this.known = known;
        this.rights = rights;
        this.clock = clock;
        this.looked = clock.instant();
        this.free = () -> { try { return Files.getFileStore(dir).getUsableSpace(); } catch (IOException e) { throw new UncheckedIOException(e); } };
        Files.createDirectories(dir);
        if (Files.exists(known)) {
            var k = LocalSocket.JSON.readValue(known.toFile(), Known.class);
            if (k.devices() != null) devices.putAll(k.devices());
            if (k.folders() != null) folders.putAll(k.folders());
            if (k.gone() != null) gone.putAll(k.gone());
            if (k.stopped() != null) stopped.putAll(k.stopped());
        }
        try (var people = Files.list(dir)) {
            for (var p : people.filter(p -> p.getFileName().toString().matches("[0-9a-f]{64}")).toList()) counts.put(p.getFileName().toString(), count(p.getFileName().toString(), 0, 0).old());
        }
        publish();
    }

    /** Look every two seconds from now on. */
    void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-folders"); t.setDaemon(true); return t; });
        timer.scheduleWithFixedDelay(() -> {
            try {
                look();
                said("");
            } catch (Throwable e) { // whatever it is, the next look is not to be lost with it
                said(String.valueOf(e.getMessage()));
            }
        }, 0, LOOKS_EVERY.toMillis(), TimeUnit.MILLISECONDS);
    }

    private synchronized void said(String why) {
        if (!why.isEmpty() && !why.equals(problem)) log.warn("hermod: the folders are not all looked after now: {}", why);
        problem = why;
    }

    boolean alive() { return part.alive(); }

    /** When it last looked at everything. If that is long ago, nothing holds anybody to their amount any more. */
    Instant looked() { return looked; }

    /** For each person, what their folders take here, in bytes. Read without waiting for anything. */
    Map<String, Long> kept() { return kept; }

    /** Two amounts together; everything, where that is more than can be said. */
    private static long sum(long a, long b) {
        if (a < 0 || b < 0) return Long.MAX_VALUE; // nothing here is ever less than nothing, so somebody lies
        long s = a + b;
        return s < 0 ? Long.MAX_VALUE : s;
    }

    private static long times(long n, long each) { return n < 0 || n > Long.MAX_VALUE / each ? Long.MAX_VALUE : n * each; }

    // ── device ids ──

    /** Whether this is the id of a device, as Syncthing writes them: 52 letters of a key's fingerprint and four that check them. */
    static boolean isDevice(String id) {
        if (!id.matches("([A-Z2-7]{7}-){7}[A-Z2-7]{7}")) return false;
        var s = id.replace("-", "");
        for (int k = 0; k < 56; k += 14) {
            int factor = 1;
            int sum = 0;
            for (int i = k; i < k + 13; i++) {
                int addend = factor * LETTERS.indexOf(s.charAt(i));
                factor = factor == 2 ? 1 : 2;
                sum += addend / 32 + addend % 32;
            }
            if (LETTERS.charAt((32 - sum % 32) % 32) != s.charAt(k + 13)) return false;
        }
        return true;
    }

    /** A device id as somebody typed or pasted it, written the one way. */
    static String device(String typed) {
        var s = typed.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "");
        var id = s.length() == 56 ? String.join("-", s.split("(?<=\\G.{7})")) : s;
        if (!isDevice(id)) throw new IllegalArgumentException("that is not the id of a device: it has 56 letters and digits, in eight groups, and the app shows it");
        return id;
    }

    // ── what people say ──

    /** Somebody says that a device is theirs. From then on it is answered. */
    synchronized void mine(String personId, String typed) throws IOException {
        var d = device(typed);
        if (d.equals(part.id())) throw new IllegalArgumentException("that is the id of this machine; say the one of your device");
        if (!rights.isIn(personId)) throw new IllegalArgumentException("the house does not know you");
        var it = devices.get(d);
        if (it != null && !it.person().equals(personId)) throw new IllegalArgumentException("somebody else has said that this device is theirs");
        if (it != null) return;
        if (devices.values().stream().filter(x -> x.person().equals(personId)).count() >= MOST_DEVICES) throw new IllegalArgumentException("you have " + MOST_DEVICES + " devices here; take one out first");
        devices.put(d, new Device(personId, clock.instant().toString()));
        save();
        part.know(d);
    }

    /** A device of theirs is answered no more. Their folders stay. */
    synchronized void notMine(String personId, String typed) throws IOException {
        var d = device(typed);
        var it = devices.get(d);
        if (it == null || !it.person().equals(personId)) throw new IllegalArgumentException("that is not a device of yours here");
        out(d);
        save();
        part.forget(d);
    }

    private void out(String deviceId) {
        devices.remove(deviceId);
        folders.replaceAll((id, f) -> f.devices().contains(deviceId) ? f.with(f.devices().stream().filter(x -> !x.equals(deviceId)).toList()) : f);
    }

    /** A folder of theirs, gone from here. Their devices keep theirs, and it is not taken again until its owner says so. */
    synchronized void drop(String personId, String name) throws IOException {
        var id = folders.entrySet().stream().filter(e -> e.getValue().person().equals(personId) && e.getValue().dir().equals(name)).map(Map.Entry::getKey).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("you have no folder " + name + " here"));
        gone(id);
        gone.put(id, personId);
        save();
        counts.put(personId, count(personId, 0, 0).old());
        publish();
    }

    /** What was stopped goes on, and what was taken away may be brought again. Not all the time: each try costs this machine something. */
    synchronized void again(String personId) throws IOException {
        var now = clock.instant();
        for (var e : stopped.entrySet()) {
            var f = folders.get(e.getKey());
            if (f == null || !f.person().equals(personId)) continue;
            var since = Instant.parse(e.getValue());
            if (now.isBefore(since.plus(BEFORE_AGAIN))) throw new IllegalArgumentException("it was stopped " + Math.max(1, Duration.between(since, now).toMinutes()) + " minutes ago; try again when it is " + BEFORE_AGAIN.toMinutes());
        }
        boolean any = stopped.keySet().removeIf(id -> folders.containsKey(id) && folders.get(id).person().equals(personId));
        any |= gone.values().removeIf(personId::equals);
        if (!any) throw new IllegalArgumentException("nothing of yours was stopped or taken away here");
        grown.remove(personId);
        save();
    }

    /** Everything that somebody has here, gone: their folders, and their devices are answered no more. */
    synchronized void dropAll(String personId) throws IOException {
        for (var id : folders.entrySet().stream().filter(e -> e.getValue().person().equals(personId)).map(Map.Entry::getKey).toList()) gone(id);
        for (var d : devices.entrySet().stream().filter(e -> e.getValue().person().equals(personId)).map(Map.Entry::getKey).toList()) { part.forget(d); out(d); }
        gone.values().removeIf(personId::equals);
        clear(dir.resolve(personId));
        save();
        counts.remove(personId);
        waiting.remove(personId);
        grown.remove(personId);
        publish();
    }

    /** The same while nothing carries folders here: what somebody had is taken from the disk, and from what is known. */
    static void dropAll(Path dir, Path known, String personId) throws IOException {
        if (!personId.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("that is nobody");
        if (Files.exists(known)) {
            var k = LocalSocket.JSON.readValue(known.toFile(), Known.class);
            var d = new TreeMap<>(k.devices() == null ? Map.<String, Device>of() : k.devices());
            var f = new TreeMap<>(k.folders() == null ? Map.<String, Folder>of() : k.folders());
            var g = new TreeMap<>(k.gone() == null ? Map.<String, String>of() : k.gone());
            var s = new TreeMap<>(k.stopped() == null ? Map.<String, String>of() : k.stopped());
            f.entrySet().stream().filter(e -> e.getValue().person().equals(personId)).map(Map.Entry::getKey).toList().forEach(id -> { f.remove(id); s.remove(id); });
            d.values().removeIf(x -> x.person().equals(personId));
            g.values().removeIf(personId::equals);
            KeyFile.replacePrivate(known, LocalSocket.JSON.writeValueAsBytes(new Known(d, f, g, s)));
        }
        clear(dir.resolve(personId));
    }

    /** First the part, so that a folder which it does not let go is still known here. */
    private void gone(String folderId) throws IOException {
        var f = folders.get(folderId);
        if (part.folders().containsKey(folderId)) part.drop(folderId);
        folders.remove(folderId);
        stopped.remove(folderId);
        wants.remove(folderId);
        clear(dir.resolve(f.person()).resolve(f.dir()));
    }

    /** What somebody has here, for themselves: only they are told what their folders are called. */
    synchronized ObjectNode of(String personId) {
        var o = LocalSocket.JSON.createObjectNode().put("id", part.id());
        var ds = o.putArray("devices");
        devices.forEach((id, d) -> { if (d.person().equals(personId)) ds.addObject().put("id", id).put("here", came.containsKey(id)); });
        var fs = o.putArray("folders");
        var c = counts.get(personId);
        folders.forEach((id, f) -> {
            if (!f.person().equals(personId)) return;
            fs.addObject().put("folder", f.dir()).put("label", f.label()).put("bytes", c == null ? 0 : c.each().getOrDefault(f.dir(), 0L)).put("wants", wants.getOrDefault(id, 0L)).put("devices", f.devices().size()).put("stopped", stopped.containsKey(id));
        });
        // What others have given them: by the id that a device has to name to have it, and never by what its owner calls it.
        var ss = o.putArray("shared");
        folders.forEach((id, f) -> {
            if (f.person().equals(personId) || !rights.shared(f.person(), f.dir(), personId)) return;
            boolean joined = f.devices().stream().anyMatch(d -> { var whose = devices.get(d); return whose != null && whose.person().equals(personId); });
            ss.addObject().put("id", id).put("folder", f.dir()).put("of", f.person()).put("joined", joined);
        });
        var rs = o.putArray("refused");
        refused.getOrDefault(personId, List.of()).forEach(r -> rs.addObject().put("label", r.label()).put("why", r.why()));
        var w = waiting.get(personId);
        if (w != null) o.putObject("waiting").put("wants", w[0]).put("room", w[1]);
        return o.put("bytes", c == null ? 0 : c.all());
    }

    // ── the look ──

    /**
     * Bring the part in line with who is in the house and with what they may keep. Every two seconds.
     *
     * @throws IOException if the part does not answer, or something could not be done; what could be done was done
     */
    synchronized void look() throws IOException {
        var now = clock.instant();
        String trouble = null;
        boolean changed = false;

        // Whoever is in the house no more has no device here.
        for (var d : devices.entrySet().stream().filter(e -> !rights.isIn(e.getValue().person())).map(Map.Entry::getKey).toList()) { out(d); changed = true; }
        var answered = part.devices();
        for (var d : answered) if (!devices.containsKey(d)) part.forget(d);
        for (var d : devices.keySet()) if (!answered.contains(d)) part.know(d);

        // A device of somebody else is in a folder only for as long as its owner gives it to them.
        for (var e : List.copyOf(folders.entrySet())) {
            var f = e.getValue();
            var still = f.devices().stream().filter(d -> { var whose = devices.get(d); return whose != null && (whose.person().equals(f.person()) || rights.shared(f.person(), f.dir(), whose.person())); }).toList();
            if (still.size() != f.devices().size()) { folders.put(e.getKey(), f.with(still)); changed = true; }
        }

        // What devices would like to bring.
        refused.clear();
        for (var o : part.offered()) {
            var by = devices.get(o.deviceId());
            if (by == null) continue;
            var f = folders.get(o.folderId());
            String why = null;
            if (!o.folderId().matches(FOLDER_ID)) why = "its id has signs in it that are not taken here: give the folder an id of letters, digits and dashes";
            else if (f != null && !f.person().equals(by.person()) && !rights.shared(f.person(), f.dir(), by.person())) why = "somebody else has a folder with the same id here; give yours another id";
            else if (by.person().equals(gone.get(o.folderId()))) why = "you had it taken away from here. To bring it again: hermod folders --again";
            else if (!o.locked()) why = "it is not locked: in the app, give the folder a password for this machine, so that nobody here can read it";
            else if (f == null && folders.values().stream().filter(x -> x.person().equals(by.person())).count() >= MOST_FOLDERS) why = "you have " + MOST_FOLDERS + " folders here; take one away first";
            else if (f == null && rights.room(by.person()) <= 0) why = "you may keep no more here than you do";
            if (why != null) {
                var theirs = refused.computeIfAbsent(by.person(), p -> new ArrayList<>());
                if (theirs.size() < 2 * MOST_FOLDERS) theirs.add(new Refused(shown(o.label()), why));
            } else if (f == null) {
                var name = name(o.folderId());
                Files.createDirectories(dir.resolve(by.person()).resolve(name));
                folders.put(o.folderId(), new Folder(by.person(), name, shown(o.label()), List.of(o.deviceId()), now.toString()));
                changed = true;
            } else if (!f.devices().contains(o.deviceId())) {
                var with = new ArrayList<>(f.devices());
                with.add(o.deviceId());
                folders.put(o.folderId(), f.with(with));
                changed = true;
            }
        }
        if (changed) save();

        // The part has these folders, with these devices, and no others.
        var there = part.folders();
        boolean told = false;
        for (var id : there.keySet()) {
            if (folders.containsKey(id)) continue;
            try { part.drop(id); told = true; } catch (IOException | RuntimeException e) { trouble = "a folder that should not be there is not let go"; }
        }
        for (var e : folders.entrySet()) {
            try {
                var f = e.getValue();
                var at = dir.resolve(f.person()).resolve(f.dir());
                var t = there.get(e.getKey());
                if (t != null && !t.locked()) { part.drop(e.getKey()); t = null; } // it would write what can be read
                boolean still = stopped.containsKey(e.getKey());
                if (t == null || !t.at().toAbsolutePath().normalize().equals(at.toAbsolutePath().normalize()) || !t.devices().equals(new TreeSet<>(f.devices()))) {
                    part.keep(e.getKey(), at, new TreeSet<>(f.devices()));
                    if (still) part.still(e.getKey(), true);
                    told = true;
                } else if (t.still() != still) {
                    part.still(e.getKey(), still);
                    told = true;
                }
            } catch (IOException | RuntimeException wrong) {
                trouble = "a folder cannot be set up";
            }
        }
        if (told) there = part.folders();

        // How much there is, and whether what wants to come fits.
        var comes = part.received();
        var people = new TreeSet<String>();
        folders.values().forEach(f -> people.add(f.person()));
        var before = new HashMap<String, Long>();
        for (var p : people) {
            try {
                boolean busy = devices.entrySet().stream().anyMatch(e -> e.getValue().person().equals(p) && !Objects.equals(comes.get(e.getKey()), came.get(e.getKey())));
                var c = counts.get(p);
                if (c != null && !c.at().equals(Instant.EPOCH)) before.put(p, c.all()); // or it was not counted whole, and says nothing of growing
                if (c == null || busy || Duration.between(c.at(), now).compareTo(waiting.containsKey(p) ? Duration.ofSeconds(10) : COUNTS_AT_LEAST_EVERY) >= 0) {
                    var w = wanted(p);
                    counts.put(p, count(p, w[0], w[1]));
                }
            } catch (IOException | RuntimeException wrong) {
                trouble = "what somebody has here cannot be counted";
            }
        }
        came = comes;
        publish();
        long disk = free.getAsLong();
        for (var p : people) {
            var has = there;
            var theirs = folders.entrySet().stream().filter(e -> e.getValue().person().equals(p) && has.containsKey(e.getKey())).map(Map.Entry::getKey).toList();
            try {
                var c = counts.get(p);
                if (c == null) throw new IOException("not counted");
                long room = rights.room(p); // what has begun to come is counted in it as theirs already, at its whole size
                long roomWhenDone = room > 0 ? sum(room, c.underWay()) : room + c.underWay();
                boolean fits = c.wants() <= roomWhenDone;
                boolean here = devices.entrySet().stream().anyMatch(e -> e.getValue().person().equals(p) && comes.containsKey(e.getKey()));
                if (!fits && c.wants() > 0) waiting.put(p, new long[]{c.wants(), Math.max(0, roomWhenDone)}); else waiting.remove(p);
                if (!fits || c.wants() == 0 || !here) {
                    // Closed: nothing begins. It stays so while nothing wants to come and while none of their devices is here, so
                    // that nothing begins before it has been looked at.
                    for (var id : theirs) if (there.get(id).below() != Long.MAX_VALUE) part.hold(id, Long.MAX_VALUE);
                    if (!fits && c.underWay() > 0) {
                        cut(p, theirs);
                        counts.put(p, count(p, c.wants(), c.list()));
                        publish();
                    }
                    // What its devices say they have is still written down while it is closed, and directories are made for it.
                    // Whoever has more than they may and still grows is stopped: then nothing of theirs is heard at all.
                    long more = counts.get(p).all() - before.getOrDefault(p, counts.get(p).all());
                    if (room < 0 && more > 0) {
                        long all = sum(grown.getOrDefault(p, 0L), more);
                        grown.put(p, all);
                        if (all > LIST_WHILE_CLOSED) {
                            for (var id : theirs) {
                                if (stopped.putIfAbsent(id, now.toString()) == null) part.still(id, true);
                            }
                            save();
                        }
                    }
                    continue;
                }
                grown.remove(p);
                // Everything that wants to come fits. The part cannot count for a person, but it can stop when the disk has less
                // free than a mark; so the mark is put as far below what is free now as may come: what wants to, and a little more
                // for what others write to the same disk meanwhile, and never more than this person's room. What they write
                // themselves does not move the mark. How much of what is under way is written already is not known, so by that
                // much the mark may be off before it is put anew.
                long most = Math.max(0, room);
                long let = Math.min(most, sum(c.wants(), Math.max(c.wants(), ROOM_FOR_OTHERS)));
                long begun = Math.min(c.underWay(), disk);
                for (var id : theirs) {
                    long set = there.get(id).below();
                    boolean tooMuch = set < disk - most - begun - NOISE;
                    boolean tooLittle = set > disk - c.wants() + begun + NOISE;
                    if (set == Long.MAX_VALUE || tooMuch || tooLittle) part.hold(id, Math.max(1, Math.min(disk, disk - let))); // between all that is free and that less their room
                }
            } catch (IOException | RuntimeException wrong) {
                trouble = "somebody's folders cannot be held to what they may keep, and are closed if they can be";
                for (var id : theirs) {
                    try { part.hold(id, Long.MAX_VALUE); } catch (IOException | RuntimeException e) { /* then the part does not answer, and that is seen below */ }
                }
            }
        }
        looked = clock.instant();
        if (trouble != null) throw new IOException(trouble);
    }

    /** What wants to come of somebody's folders, with the room that its directories will take; and about what the part has written down. */
    private long[] wanted(String personId) throws IOException {
        long sum = 0;
        long list = 0;
        for (var e : folders.entrySet()) {
            if (!e.getValue().person().equals(personId) || stopped.containsKey(e.getKey())) continue;
            var w = part.wants(e.getKey());
            long one = sum(w.bytes(), times(w.things(), A_DIRECTORY));
            wants.put(e.getKey(), one);
            sum = sum(sum, one);
            list = sum(list, times(w.all(), A_LINE));
        }
        return new long[]{sum, list};
    }

    /** Stop what is coming, and take away what has come of it. What is whole stays. */
    private void cut(String personId, List<String> theirs) throws IOException {
        try {
            for (var id : theirs) part.still(id, true);
            Files.walkFileTree(dir.resolve(personId), new SimpleFileVisitor<>() {
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                    if (underWay(file)) Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }
            });
        } finally {
            IOException last = null;
            for (var id : theirs) {
                if (stopped.containsKey(id)) continue;
                try { part.still(id, false); } catch (IOException e) { last = e; }
            }
            if (last != null) throw last;
        }
    }

    private static boolean underWay(Path file) {
        var n = file.getFileName().toString();
        return n.startsWith(".syncthing.") && n.endsWith(".tmp");
    }

    private Count count(String personId, long wants, long list) throws IOException {
        long[] got = new long[2];
        var each = new HashMap<String, Long>();
        var at = dir.resolve(personId);
        if (Files.isDirectory(at)) {
            Files.walkFileTree(at, new SimpleFileVisitor<>() {
                private void add(Path of, int which, long n) {
                    got[which] = sum(got[which], n);
                    var rest = at.relativize(of);
                    if (rest.getNameCount() > 0) each.merge(rest.getName(0).toString(), n, Folders::sum);
                }
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) {
                    if (!d.equals(at)) add(d, 0, A_DIRECTORY);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) {
                    if (a.isRegularFile()) add(file, underWay(file) ? 1 : 0, a.size());
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path file, IOException e) { return FileVisitResult.CONTINUE; }
            });
        }
        return new Count(got[0], got[1], wants, list, Map.copyOf(each), clock.instant());
    }

    private void publish() {
        var out = new TreeMap<String, Long>();
        counts.forEach((p, c) -> { if (c.all() > 0) out.put(p, c.all()); });
        kept = Map.copyOf(out);
    }

    /** A name for a directory that says nothing of the folder. */
    private static String name(String folderId) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(folderId.getBytes(StandardCharsets.UTF_8)), 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What a device calls a folder, made fit to show: it comes from outside. */
    private static String shown(String label) {
        var s = label.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip();
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    private void save() throws IOException {
        KeyFile.replacePrivate(known, LocalSocket.JSON.writeValueAsBytes(new Known(devices, folders, gone, stopped)));
    }

    private static void clear(Path at) throws IOException {
        if (!Files.exists(at)) return;
        List<Path> all;
        try (var s = Files.walk(at)) { all = new ArrayList<>(s.toList()); }
        java.util.Collections.reverse(all);
        for (var f : all) Files.deleteIfExists(f);
    }

    @Override
    public void close() {
        if (timer != null) timer.shutdownNow();
        if (part instanceof AutoCloseable c) {
            try { c.close(); } catch (Exception e) { /* it is ended as well as it can be */ }
        }
    }
}
