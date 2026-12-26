package org.wyrdsekai.hermod.node;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Space on this machine's disks that it lends. Each person has a place of their own here and sees no other. What they
 * keep was locked by them before it came, so this machine knows how much it is and since when, and not what. The bytes
 * come from restic, straight from the machine of whoever keeps them, with a pass that the door gave out; this speaks the
 * protocol that restic has for such a place.
 *
 * <p>What is kept stays as it is: a pass that only adds can neither change nor remove anything, so a program that runs wild
 * on somebody's computer cannot spoil their copies.</p>
 */
final class Space implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Space.class);
    static final int PORT = 4244;
    static final Duration PASS_LASTS = Duration.ofHours(12);
    /** A first copy may take days, and a pass that is used does not end in the middle of it. */
    private static final Duration WHILE_USED = Duration.ofHours(1);
    private static final int MOST_PASSES = 20;
    private static final int MOST_LOCKS = 100;
    private static final long LARGEST_LOCK = 64 << 10;
    private static final long LARGEST = 1L << 30;
    /** In a directory that was set aside for this. A disk that is not there leaves an empty directory behind, and that has none. */
    static final String MARK = "hermod-space";
    private static final Pattern PLACE = Pattern.compile("/(data|keys|locks|snapshots|index)/([0-9a-f]{64})?");
    /**
     * A place of its own inside somebody's, for the copies that root keeps of one of their machines. Those are locked with
     * that machine's own key, and somebody's place has only one key: so they are a second place, and count as theirs.
     */
    private static final Pattern WITHIN = Pattern.compile("/(machine-[0-9a-f]{32})(/.*)");

    /** Who may keep how much. Asked each time, so that what was taken back ends at once. */
    interface Rights {
        long mayKeep(String personId, Map<String, Long> kept);
        /** Whether they are in the house at all. */
        default boolean isIn(String personId) { return true; }
    }

    /** @param removes whether what is kept can be removed with it */
    private record Pass(String personId, boolean writes, boolean removes, Instant until) {}

    private final Path dir;
    private final long most;
    private final Rights rights;
    private final Clock clock;
    private final TlsServer https;
    private final List<Forwarder> forwarders = new ArrayList<>();
    private final Map<String, Pass> passes = new HashMap<>();
    private final Map<String, Long> kept = new TreeMap<>();
    private final Map<String, Long> coming = new HashMap<>();
    private volatile java.util.function.Supplier<Map<String, Long>> also = Map::of;

    /**
     * Lend it.
     *
     * @param dir  where; it is this program's alone
     * @param most how many bytes the house may have of it in all
     */
    Space(Path dir, long most, String address, int port, PageCertificate certificate, Rights rights, Clock clock) throws IOException {
        this.dir = dir;
        this.most = most;
        this.rights = rights;
        this.clock = clock;
        if (!isThere()) throw new IOException("there is no space at " + dir + ". Is its disk there?");
        try (var people = Files.list(dir)) {
            for (var p : people.filter(p -> p.getFileName().toString().matches("[0-9a-f]{64}")).toList()) {
                for (var place : places(p)) clear(place.resolve("coming"));
                kept.put(p.getFileName().toString(), size(p));
            }
        }
        var addresses = List.of(address.split(","));
        https = new TlsServer("hermod-space", addresses.get(0), port, certificate.context(), this::serve);
        for (int i = 1; i < addresses.size(); i++) {
            forwarders.add(new Forwarder(addresses.get(i) + ":" + https.port(), addresses.get(0) + ":" + https.port()));
        }
    }

    int port() { return https.port(); }

    /**
     * What people keep on this disk by another way than this one, such as folders that their own devices carry here. It is
     * theirs as much as the rest, so it counts toward what they may keep and toward what the house has of the disk.
     *
     * @param also bytes for each person, as they are now; asked often, so it must not wait for anything
     */
    void also(java.util.function.Supplier<Map<String, Long>> also) { this.also = also; }

    /** Set a directory aside. */
    static void make(Path dir) throws IOException {
        Files.createDirectories(dir);
        if (!Files.exists(dir.resolve(MARK))) Files.writeString(dir.resolve(MARK), "What is in here belongs to people of the house, and only they can read it. hermod keeps it.\n");
    }

    private boolean isThere() { return Files.isRegularFile(dir.resolve(MARK)); }

    // ── what it knows ──

    /** How much each person keeps. */
    synchronized Map<String, Long> kept() {
        var out = new TreeMap<>(kept);
        also.get().forEach((p, n) -> out.merge(p, n, Long::sum));
        out.values().removeIf(n -> n == 0);
        return out;
    }

    /** Somebody's place, and the places in it of the copies of their machines. */
    private static List<Path> places(Path own) throws IOException {
        var all = new ArrayList<>(List.of(own));
        if (!Files.isDirectory(own)) return all;
        try (var s = Files.list(own)) { s.filter(p -> p.getFileName().toString().matches("machine-[0-9a-f]{32}") && Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).sorted().forEach(all::add); }
        return all;
    }

    /** When somebody last put something here. */
    java.util.Optional<Instant> lastKept(String personId) {
        try {
            var last = java.util.Optional.<Instant>empty();
            for (var place : places(dir.resolve(personId))) {
                for (var f : files(place.resolve("snapshots"))) {
                    var t = Files.getLastModifiedTime(f).toInstant();
                    if (last.isEmpty() || t.isAfter(last.get())) last = java.util.Optional.of(t);
                }
            }
            return last;
        } catch (IOException | UncheckedIOException e) {
            return java.util.Optional.empty();
        }
    }

    /** What is still to be had of it, for everybody together; -1 when its disk is not there. */
    synchronized long free() { return isThere() ? Math.max(0, Math.min(most - sum(), onDisk())) : -1; }

    private long sum() {
        return kept.values().stream().mapToLong(Long::longValue).sum() + coming.values().stream().mapToLong(Long::longValue).sum()
            + also.get().values().stream().mapToLong(Long::longValue).sum();
    }

    /** The disk is the machine's own too, so a twentieth of it, and no more than 20 GB, is never lent. */
    private long onDisk() {
        try {
            var s = Files.getFileStore(dir);
            return s.getUsableSpace() - Math.min(20L << 30, s.getTotalSpace() / 20);
        } catch (IOException e) {
            return 0; // a disk that is not there has no room
        }
    }

    /**
     * When each copy came, by its id, on this machine's clock. What a copy says of its own time is whatever somebody wrote
     * into it, so nothing is decided by that.
     */
    Map<String, Long> arrived(String personId) {
        var all = new TreeMap<String, Long>();
        try {
            for (var place : places(dir.resolve(personId))) {
                for (var f : files(place.resolve("snapshots"))) all.put(f.getFileName().toString(), Files.getLastModifiedTime(f).toMillis());
            }
        } catch (IOException | UncheckedIOException e) { /* then nothing is said of them */ }
        return all;
    }

    // ── passes ──

    /** Let somebody in for a while. Only whoever was asked at the door calls this. */
    synchronized String pass(String personId, boolean writes, boolean removes) {
        var now = clock.instant();
        passes.values().removeIf(p -> !now.isBefore(p.until()));
        if (passes.values().stream().filter(p -> p.personId().equals(personId)).count() >= MOST_PASSES) passes.entrySet().stream().filter(p -> p.getValue().personId().equals(personId)).min(Map.Entry.comparingByValue(java.util.Comparator.comparing(Pass::until))).map(Map.Entry::getKey).ifPresent(passes::remove);
        var b = new byte[24];
        new SecureRandom().nextBytes(b);
        var pass = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        passes.put(fingerprint(pass.getBytes(StandardCharsets.US_ASCII)), new Pass(personId, writes, removes, now.plus(PASS_LASTS)));
        return pass;
    }

    private synchronized Pass passOf(TlsServer.Request q) {
        var h = q.header("authorization");
        if (!h.startsWith("Basic ")) return null;
        String given;
        try { given = new String(Base64.getDecoder().decode(h.substring(6).strip()), StandardCharsets.UTF_8); } catch (IllegalArgumentException e) { return null; }
        var key = fingerprint(given.substring(given.indexOf(':') + 1).getBytes(StandardCharsets.UTF_8));
        var p = passes.get(key);
        var now = clock.instant();
        if (p == null || !now.isBefore(p.until()) || !rights.isIn(p.personId())) return null;
        if (p.until().isBefore(now.plus(WHILE_USED))) {
            p = new Pass(p.personId(), p.writes(), p.removes(), now.plus(WHILE_USED));
            passes.put(key, p);
        }
        return p;
    }

    private static String fingerprint(byte[] b) { return HexFormat.of().formatHex(sha256().digest(b)); }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (GeneralSecurityException e) { throw new IllegalStateException("every Java has this", e); }
    }

    // ── answering ──

    private void serve(TlsServer.Request q, TlsServer.Reply r) throws IOException {
        var pass = passOf(q);
        if (pass == null) { r.with("WWW-Authenticate", "Basic realm=\"hermod\"").send(401); return; }
        r.isKnown();
        var own = dir.resolve(pass.personId());
        var path = q.path();
        var within = WITHIN.matcher(path);
        if (within.matches()) {
            own = own.resolve(within.group(1));
            path = within.group(2);
        }
        try {
            var m = PLACE.matcher(path);
            if (path.equals("/") && q.method().equals("POST") && q.query().equals("create=true")) {
                r.send(pass.writes() ? 200 : 403); // the places are made when something comes
            } else if (path.equals("/config")) {
                if (q.method().equals("POST")) put(q, r, pass, own, "config", "config");
                else if (q.method().equals("DELETE")) r.send(403);
                else give(q, r, own.resolve("config"));
            } else if (m.matches() && m.group(2) == null) {
                if (q.method().equals("GET")) list(q, r, own.resolve(m.group(1))); else r.send(405);
            } else if (m.matches()) {
                switch (q.method()) {
                    case "GET", "HEAD" -> give(q, r, at(own, m.group(1), m.group(2)));
                    case "POST" -> put(q, r, pass, own, m.group(1), m.group(2));
                    case "DELETE" -> remove(r, pass, at(own, m.group(1), m.group(2)), m.group(1));
                    default -> r.send(405);
                }
            } else {
                r.send(q.method().equals("DELETE") ? 403 : 404);
            }
        } catch (NoSuchFileException e) {
            r.send(404);
        }
    }

    private static Path at(Path own, String kind, String name) { return kind.equals("data") ? own.resolve(kind).resolve(name.substring(0, 2)).resolve(name) : own.resolve(kind).resolve(name); }

    private static void give(TlsServer.Request q, TlsServer.Reply r, Path file) throws IOException {
        try (var in = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = in.size();
            long from = 0;
            long to = size;
            var range = Pattern.compile("bytes=([0-9]{1,18})-([0-9]{0,18})").matcher(q.header("range"));
            boolean part = range.matches();
            if (part) {
                from = Long.parseLong(range.group(1));
                if (!range.group(2).isEmpty()) to = Math.min(size, Long.parseLong(range.group(2)) + 1);
                if (from >= size || to <= from) { r.with("Content-Range", "bytes */" + size).send(416); return; }
                r.with("Content-Range", "bytes " + from + "-" + (to - 1) + "/" + size);
            }
            r.with("Content-Type", "application/octet-stream").with("Accept-Ranges", "bytes");
            var out = r.begin(part ? 206 : 200, to - from);
            if (q.method().equals("HEAD")) return;
            var b = java.nio.ByteBuffer.allocate(64 << 10);
            for (long at = from; at < to; ) {
                b.clear().limit((int) Math.min(b.capacity(), to - at));
                int n = in.read(b, at);
                if (n < 0) throw new IOException("the file became shorter");
                out.write(b.array(), 0, n);
                at += n;
            }
        }
    }

    private static void list(TlsServer.Request q, TlsServer.Reply r, Path at) throws IOException {
        boolean sizes = q.header("accept").contains("vnd.x.restic.rest.v2");
        var a = LocalSocket.JSON.createArrayNode();
        for (var f : files(at)) {
            if (sizes) a.addObject().put("name", f.getFileName().toString()).put("size", Files.size(f)); else a.add(f.getFileName().toString());
        }
        r.send(200, "application/vnd.x.restic.rest." + (sizes ? "v2" : "v1"), LocalSocket.JSON.writeValueAsBytes(a));
    }

    private static List<Path> files(Path at) throws IOException {
        if (!Files.isDirectory(at)) return List.of();
        try (var s = Files.walk(at, 2)) { return s.filter(Files::isRegularFile).toList(); } catch (UncheckedIOException e) { throw e.getCause(); }
    }

    private void put(TlsServer.Request q, TlsServer.Reply r, Pass pass, Path own, String kind, String name) throws IOException {
        if (!pass.writes()) { r.send(403); return; }
        if (q.length() <= 0 || q.length() > LARGEST) { r.send(q.length() <= 0 ? 411 : 413); return; }
        boolean config = kind.equals("config");
        var to = config ? own.resolve("config") : at(own, kind, name);
        if (Files.exists(to)) { // it has the same in it, because it is called by what is in it; but there is only one config
            r.send(config ? 403 : 200);
            return;
        }
        if (!isThere()) { r.send(507); return; }
        if (kind.equals("keys") && !pass.removes() && !mayBringKey(own, pass.personId())) { r.send(403); return; }
        if (kind.equals("locks")) { // a small sign that somebody works here; also whoever has no room left needs it, to remove something
            if (q.length() > LARGEST_LOCK || files(own.resolve(kind)).size() >= MOST_LOCKS) { r.send(403); return; }
            synchronized (this) { coming.merge(pass.personId(), q.length(), Long::sum); }
        } else if (!reserve(pass, q.length())) {
            r.send(507);
            return;
        }
        boolean there = false;
        var part = own.resolve("coming").resolve(org.wyrdsekai.hermod.Keys.randomId());
        try {
            Files.createDirectories(part.getParent());
            var hash = sha256();
            try (var out = FileChannel.open(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                var b = new byte[64 << 10];
                for (int n; (n = q.body().read(b, 0, b.length)) >= 0; ) {
                    hash.update(b, 0, n);
                    for (var w = java.nio.ByteBuffer.wrap(b, 0, n); w.hasRemaining(); ) out.write(w);
                }
                out.force(true);
            }
            if (!config && !HexFormat.of().formatHex(hash.digest()).equals(name)) { r.send(400); return; } // it was changed on the way
            Files.createDirectories(to.getParent());
            synchronized (this) {
                if (Files.exists(to)) { r.send(config ? 403 : 200); return; }
                Files.move(part, to, StandardCopyOption.ATOMIC_MOVE);
                there = true;
            }
            // Or the file may be gone after a power cut, and whoever sent it was told that it is kept.
            for (var d = to.getParent(); !d.equals(dir); d = d.getParent()) written(d);
            written(dir);
            r.send(200);
        } catch (FileAlreadyExistsException e) {
            r.send(200);
        } finally {
            Files.deleteIfExists(part);
            synchronized (this) {
                coming.computeIfPresent(pass.personId(), (p, n) -> n - q.length() <= 0 ? null : n - q.length());
                if (there) kept.merge(pass.personId(), q.length(), Long::sum);
            }
        }
    }

    /**
     * A place has one key, which comes with its beginning. A second one that opens something else would make restic take
     * the wrong one, and everything there could be read no more. One that was left by a beginning that was broken off goes.
     */
    private synchronized boolean mayBringKey(Path own, String personId) throws IOException {
        if (Files.exists(own.resolve("config"))) return false;
        for (var k : files(own.resolve("keys"))) {
            if (Files.getLastModifiedTime(k).toInstant().isAfter(clock.instant().minus(Duration.ofMinutes(10)))) return false;
            long size = Files.size(k);
            Files.delete(k);
            kept.computeIfPresent(personId, (p, n) -> Math.max(0, n - size));
        }
        return true;
    }

    private static void written(Path directory) {
        try (var c = FileChannel.open(directory, StandardOpenOption.READ)) { c.force(true); } catch (IOException e) { /* a system that does not do this for directories */ }
    }

    /** Whether there is room for so much more, and it is kept for it. To remove something, a little must be written first. */
    private synchronized boolean reserve(Pass pass, long bytes) {
        var elsewhere = also.get();
        long theirs = kept.getOrDefault(pass.personId(), 0L) + coming.getOrDefault(pass.personId(), 0L) + elsewhere.getOrDefault(pass.personId(), 0L);
        var withComing = new HashMap<>(kept); // what is on its way to others counts too, where a limit is for several people
        coming.forEach((p, n) -> withComing.merge(p, n, Long::sum));
        elsewhere.forEach((p, n) -> withComing.merge(p, n, Long::sum));
        long may = rights.mayKeep(pass.personId(), withComing);
        if (pass.removes() && may < Long.MAX_VALUE) may += may / 20;
        if (theirs + bytes > may || sum() + bytes > most || !isThere() || coming.values().stream().mapToLong(Long::longValue).sum() + bytes > onDisk()) return false;
        coming.merge(pass.personId(), bytes, Long::sum);
        return true;
    }

    private void remove(TlsServer.Reply r, Pass pass, Path file, String kind) throws IOException {
        if (!pass.removes() && !(kind.equals("locks") && pass.writes())) { r.send(403); return; }
        synchronized (this) {
            long size = Files.size(file);
            Files.delete(file);
            kept.computeIfPresent(pass.personId(), (p, n) -> Math.max(0, n - size));
        }
        r.send(200);
    }

    /** Everything that somebody keeps here, gone. The owner of the space does this, or the person. */
    synchronized void drop(String personId) throws IOException {
        if (!personId.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("that is nobody");
        passes.values().removeIf(p -> p.personId().equals(personId));
        clear(dir.resolve(personId));
        kept.remove(personId);
    }

    private static void clear(Path at) throws IOException {
        if (!Files.exists(at)) return;
        List<Path> all;
        try (var s = Files.walk(at)) { all = new ArrayList<>(s.toList()); }
        java.util.Collections.reverse(all);
        for (var f : all) Files.deleteIfExists(f);
    }

    private static long size(Path at) throws IOException {
        try (Stream<Path> s = Files.walk(at, new FileVisitOption[0])) {
            return s.filter(Files::isRegularFile).mapToLong(f -> { try { return Files.size(f); } catch (IOException e) { throw new UncheckedIOException(e); } }).sum();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    @Override
    public void close() {
        forwarders.forEach(Forwarder::close);
        forwarders.clear();
        https.close();
    }
}
