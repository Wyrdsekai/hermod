package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Copies of somebody's folders on a machine of the house that lends space. It runs as that person, because nobody else may
 * read their files; the program on the machine asks for the way in, and gives the key that comes from their 24 words.
 * restic does the copying and the locking. Once a week some files are fetched back and compared: a copy that nobody has
 * ever had back is a hope.
 *
 * <p>Root keeps copies of the machine itself in the place of one of its people, but under a key of its own, made here
 * and kept where root alone reads it. Never under the key that the program hands over: the program has no rights of its
 * own, and a program that was taken over would then hold the key of the machine's settings, its keys among them, and
 * could have them sent wherever it said, and say what came back.</p>
 */
final class Keeping {

    /** Asks the program on this machine. */
    interface Ask { JsonNode ask(String what, Map<String, String> args) throws IOException; }

    /** Runs a command of the system, such as the one for what happens once a day, and says whether it went well. */
    interface Does { boolean it(String... command); }

    private static final Duration TEST_EVERY = Duration.ofDays(7);
    /** When it is worth saying that the last copy is old. */
    private static final Duration OLD = Duration.ofDays(3);
    private static final int TRY = 10;
    private static final long TRY_UP_TO = 50_000_000;
    private static final int NO_REPOSITORY = 10;
    private static final int PART_UNREAD = 3;
    private static final int WRONG_KEY = 12;

    private final Path home;
    private final Path restic;
    /** The line of restic that what is said to it here, and what is read from it, was tried with. */
    static final String RESTIC = "0.20.";
    private volatile boolean asked;
    private final Ask ask;
    private final Consumer<String> say;
    private final Clock clock;
    private final Does does;
    /** Empty, or for root: as which of the people of this machine it keeps the copies of the machine itself. */
    private final String forUser;

    /** Where the system keeps what it runs by itself, under this. */
    private final Path system;
    /** Which system this is, as Java names it: each has its own way to do something once a day. */
    private final String os;

    Keeping(Path home, Path restic, Ask ask, Consumer<String> say, Clock clock, Does does) { this(home, restic, ask, say, clock, does, "", Path.of("/")); }

    Keeping(Path home, Path restic, Ask ask, Consumer<String> say, Clock clock, Does does, String forUser, Path system) { this(home, restic, ask, say, clock, does, forUser, system, System.getProperty("os.name", "")); }

    Keeping(Path home, Path restic, Ask ask, Consumer<String> say, Clock clock, Does does, String forUser, Path system, String os) {
        this.os = os;
        this.does = does;
        this.forUser = forUser;
        this.system = system;
        this.home = home;
        this.restic = restic;
        this.ask = ask;
        this.say = say;
        this.clock = clock;
    }

    /** For whoever types. */
    /**
     * What 'hermod status' adds about the copies of whoever asks. Root that came from nobody's sudo is nobody in the
     * house and keeps nothing yet: then there is nothing to add, and the status is still the status. (It ended in "root
     * is nobody in the house", and the scripts that wait for the service by asking its status, as root, waited in vain
     * on a machine whose administrator comes in as root.)
     */
    static String worryHere(Ask ask) {
        Keeping mine;
        try { mine = here(ask); } catch (IllegalArgumentException nobody) { return ""; }
        return mine.worry();
    }

    static Keeping here(Ask ask) {
        var own = System.getenv("HERMOD_RESTIC");
        var home = Path.of(System.getProperty("user.home"));
        var whose = "";
        if (System.getProperty("user.name").equals("root")) { // of the machine itself, such as its settings: as whoever said so first
            try {
                var state = home.resolve(".config/hermod/keep.json");
                whose = Files.exists(state) ? LocalSocket.JSON.readTree(Files.readAllBytes(state)).path("as").asText() : "";
            } catch (IOException e) { /* then it is asked for below */ }
            if (whose.isEmpty()) whose = System.getenv().getOrDefault("SUDO_USER", "");
            if (whose.isEmpty() || whose.equals("root")) throw new IllegalArgumentException("root is nobody in the house. With sudo, the copies are yours: " + OnAMac.sudoHermod() + " keep /etc");
        }
        return new Keeping(home, Path.of(own != null ? own : System.getProperty("os.name", "").startsWith("Windows") ? System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files") + "\\hermod\\restic.exe" : "/opt/hermod/restic"), ask, System.out::println, Clock.systemDefaultZone(), Keeping::does, whose, Path.of("/"));
    }

    // ── what is written down of it ──

    private Path file() { return home.resolve(".config/hermod/keep.json"); }

    private ObjectNode state() throws IOException {
        return Files.exists(file()) ? (ObjectNode) LocalSocket.JSON.readTree(Files.readAllBytes(file())) : LocalSocket.JSON.createObjectNode();
    }

    private void write(ObjectNode s) throws IOException {
        Files.createDirectories(file().getParent());
        Home.replace(file(), LocalSocket.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(s));
    }

    private static List<String> folders(ObjectNode s) {
        var all = new ArrayList<String>();
        s.path("folders").forEach(f -> all.add(f.asText()));
        return all;
    }

    /** One line when something is wrong with somebody's copies, for {@code hermod status}; empty when not. */
    String worry() {
        try {
            var s = state();
            if (folders(s).isEmpty()) return "";
            if (!s.path("problem").asText().isEmpty()) return "Your copies: " + s.path("problem").asText();
            var last = s.path("last").asText();
            if (last.isEmpty()) return "Your copies: none has been made yet: hermod keep --now";
            return clock.instant().isAfter(Instant.parse(last).plus(OLD)) ? "Your copies: the last one is of " + day(Instant.parse(last)) + ": hermod keep --now" : "";
        } catch (IOException | RuntimeException e) {
            return "Your copies: " + file() + " cannot be read";
        }
    }

    private static String day(Instant t) { return DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(t.atZone(ZoneId.systemDefault())); }

    // ── restic ──

    private record Result(int code, String out, String err) {
        String why() { return err.lines().filter(l -> !l.isBlank() && !l.startsWith("\t") && !l.startsWith("goroutine") && !l.startsWith("github.com")).reduce((a, b) -> b).orElse(out.strip()); }
    }

    /** The way to the place where the copies are, for as long as it is needed. */
    private final class Way implements AutoCloseable {
        final JsonNode is;
        final boolean onlyFetches;
        private final Path certificate;

        Way(JsonNode is, boolean onlyFetches) throws IOException {
            this.is = is;
            this.onlyFetches = onlyFetches;
            this.certificate = Files.createTempFile("hermod", ".pem"); // for its owner only
            Files.writeString(certificate, is.path("certificate").asText());
        }

        String machine() { return is.path("machine").asText(); }

        /** When a copy came, as the machine that keeps it says. */
        Instant arrived(String id, Instant otherwise) {
            var t = is.path("arrived").path(id);
            return t.isNumber() ? Instant.ofEpochMilli(t.asLong()) : otherwise;
        }

        /** How much more there may be. */
        long room() { return Math.max(0, Math.min(is.path("may").asLong() - is.path("kept").asLong(), is.path("free").asLong())); }

        Process start(List<String> args) throws IOException {
            if (!Files.isExecutable(restic)) throw new IOException("there is no restic on this machine (" + restic + "): ./scripts/fetch-restic.sh, and then hermod install once more");
            if (!asked) {
                Parts.heldTo(restic, "restic " + RESTIC, "./scripts/fetch-restic.sh, and then hermod install once more", "version");
                asked = true;
            }
            var command = new ArrayList<>(List.of(restic.toString()));
            if (onlyFetches) command.add("--no-lock");
            command.addAll(args);
            var b = new ProcessBuilder(command);
            var env = b.environment();
            env.keySet().removeIf(k -> k.startsWith("RESTIC_"));
            // Where the program says. What lies there is locked with a key that, for root, the program never had.
            var candidates = new ArrayList<String>();
            if (is.path("urls").isArray()) is.path("urls").forEach(u -> { if (u.isTextual() && !u.asText().isEmpty()) candidates.add(u.asText()); });
            if (candidates.isEmpty()) candidates.add(is.path("url").asText());
            var url = Reachable.pickUrl(candidates).replaceFirst("/*$", "/");
            env.put("RESTIC_REPOSITORY", "rest:" + url + (ofTheMachine() ? placeOf(machineKey(false)) + "/" : ""));
            env.put("RESTIC_REST_USERNAME", "hermod");
            env.put("RESTIC_REST_PASSWORD", is.path("pass").asText());
            env.put("RESTIC_PASSWORD", ofTheMachine() ? machineKey(false) : is.path("key").asText());
            env.put("RESTIC_CACERT", certificate.toString());
            env.put("RESTIC_CACHE_DIR", home.resolve(".cache/hermod/copies").toString());
            return b.start();
        }

        Result run(String... args) throws IOException {
            var p = start(List.of(args));
            p.getOutputStream().close();
            var err = CompletableFuture.supplyAsync(() -> read(p.getErrorStream()));
            var out = read(p.getInputStream());
            return new Result(ended(p), out, err.join());
        }

        @Override public void close() throws IOException { Files.deleteIfExists(certificate); }
    }

    private static String read(InputStream in) {
        try (in) {
            var b = new ByteArrayOutputStream();
            in.transferTo(b);
            return b.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static int ended(Process p) throws IOException {
        try { return p.waitFor(); } catch (InterruptedException e) { p.destroy(); Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
    }

    private Way way(Map<String, String> more) throws IOException {
        var args = new HashMap<>(more);
        if (!forUser.isEmpty()) args.put("for-user", forUser);
        var on = state().path("machine").asText();
        if (!on.isEmpty()) args.putIfAbsent("machine", on);
        return new Way(ask.ask("keep-open", args), args.containsKey("fetch"));
    }

    /** To have something back. That goes also when nothing new may be kept any more. */
    private Way wayBack() throws IOException {
        try { return way(Map.of()); } catch (IllegalArgumentException mayNot) { return way(Map.of("fetch", "yes")); }
    }

    // ── keeping ──

    /** Keep copies of one more folder from now on. */
    void add(String typed, String machine) throws IOException {
        var folder = Path.of(typed).toRealPath();
        if (!Files.isDirectory(folder)) throw new IllegalArgumentException(folder + " is not a folder");
        var s = state();
        var all = folders(s);
        for (var f : all) if (folder.startsWith(f)) { say.accept(folder + " is kept already" + (folder.toString().equals(f) ? "" : ", with " + f)); return; }
        all.removeIf(f -> Path.of(f).startsWith(folder));
        all.add(folder.toString());
        if (!machine.isEmpty()) {
            if (s.has("machine") && !s.path("machine").asText().equalsIgnoreCase(machine) && s.has("last")) throw new IllegalArgumentException("your copies are on " + s.path("machine").asText() + "; one person's are on one machine");
            s.put("machine", machine);
        }
        var before = Files.exists(file()) ? Files.readAllBytes(file()) : null;
        var a = s.putArray("folders");
        all.forEach(a::add);
        if (!forUser.isEmpty()) s.put("as", forUser);
        write(s);
        try { now(); }
        catch (IOException | RuntimeException e) { // so that what cannot be kept is not tried each day
            if (before == null) Files.deleteIfExists(file()); else Home.replace(file(), before);
            throw e;
        }
        if (everyDay()) { say.accept("And once a day from now on" + (forUser.isEmpty() ? ", while you are logged in." : ".")); return; }
        notEveryDay();
        say.accept("No daily copy could be arranged here, so do it yourself now and then: hermod keep --now");
    }

    /** Keep no more copies of a folder. What is kept already stays. */
    void stop(String typed) throws IOException {
        var s = state();
        var all = folders(s);
        var folder = all.contains(typed) ? typed : real(typed).toString();
        if (!all.remove(folder)) throw new IllegalArgumentException("no copies are kept of " + folder);
        var a = s.putArray("folders");
        all.forEach(a::add);
        s.remove("problem");
        write(s);
        if (all.isEmpty()) notEveryDay();
        say.accept("no new copies of " + folder + "; the old ones stay: hermod back");
    }

    /** What was typed, without the links on the way to it, as far as it is there: that is how it is kept. */
    private static Path real(String typed) throws IOException {
        var p = Path.of(typed).toAbsolutePath().normalize();
        var rest = new java.util.ArrayDeque<Path>();
        var at = p;
        while (at != null && !Files.exists(at)) {
            rest.push(at.getFileName());
            at = at.getParent();
        }
        if (at == null) return p;
        at = at.toRealPath();
        for (var r : rest) at = at.resolve(r);
        return at;
    }

    void now() throws IOException { now(false); }

    /**
     * A copy of everything, now. What went wrong is written down too, for whoever looks later.
     *
     * @param again whether to begin anew where the earlier copies are gone
     */
    void now(boolean again) throws IOException {
        var s = state();
        if (folders(s).isEmpty()) throw new IllegalArgumentException("nothing is kept yet: hermod keep <folder>");
        try {
            var problem = copy(s, again);
            if (problem.isEmpty()) s.remove("problem"); else s.put("problem", problem);
            write(s);
            if (!problem.isEmpty()) say.accept(problem);
        } catch (IOException | RuntimeException e) {
            s.put("problem", String.valueOf(e.getMessage()));
            write(s);
            throw e;
        }
    }

    private String copy(ObjectNode s, boolean again) throws IOException {
        var there = folders(s).stream().filter(f -> Files.isDirectory(Path.of(f))).toList();
        var missing = folders(s).stream().filter(f -> !there.contains(f)).toList();
        if (there.isEmpty()) throw new IOException("none of the folders is there: " + String.join(", ", missing));
        if (ofTheMachine()) machineKey(true);
        try (var w = way(Map.of())) {
            s.put("machine", w.machine()); // the first time it was chosen by who has the most room
            var problem = new ArrayList<String>();
            var known = w.run("cat", "config");
            if (known.code() == NO_REPOSITORY && s.has("last") && !again) {
                throw new IOException("everything that you kept on " + w.machine() + " is gone: its disk was changed, or somebody removed it. To begin anew there: hermod keep --begin-again");
            }
            var lastCopy = s.path("lastCopy").asText();
            if (known.code() == 0 && !lastCopy.isEmpty() && !w.is.path("arrived").has(lastCopy) && !again) {
                problem.add("the copy of " + day(Instant.parse(s.path("last").asText())) + " is not on " + w.machine() + " any more, and nobody here let it go");
            }
            if (known.code() == NO_REPOSITORY) {
                var begun = w.run("init"); // another computer of this person may be doing the same just now
                if (begun.code() != 0 && w.run("cat", "config").code() != 0) must(begun);
            }
            else if (known.code() == WRONG_KEY) throw new IOException("what you keep on " + w.machine() + " was locked with another key");
            else must(known);
            var command = new ArrayList<>(List.of("backup", "--json", "--exclude-caches", "--tag", "hermod", "--host", thisMachine()));
            command.add("--");
            command.addAll(there);
            var look = new ArrayList<>(command);
            look.add(1, "--dry-run");
            // A copy that broke off for want of room would fill what room there is, with nothing to show for it.
            var would = summary(unlocked(w, look)).path("data_added_packed").asLong();
            if (would > w.room()) throw new IOException("that is " + Operations.amount(would) + " more, and " + w.machine() + " has room for " + Operations.amount(w.room()) + " of yours");
            var r = unlocked(w, command);
            var sum = summary(r);
            s.put("last", clock.instant().toString()).put("lastCopy", sum.path("snapshot_id").asText());
            say.accept("kept on " + w.machine() + ": " + sum.path("total_files_processed").asLong() + " files, " + Operations.amount(sum.path("total_bytes_processed").asLong()) + ", of which " + Operations.amount(sum.path("data_added_packed").asLong()) + " new");
            var tested = s.path("tested").asText();
            if (tested.isEmpty() || clock.instant().isAfter(Instant.parse(tested).plus(TEST_EVERY))) test(s, w);
            if (r.code() == PART_UNREAD) problem.add("some files could not be read, and are not in the copy of " + day(clock.instant()));
            if (!missing.isEmpty()) problem.add("not there, so not copied: " + String.join(", ", missing));
            return String.join("; ", problem);
        }
    }

    private String thisMachine() throws IOException {
        for (var m : ask.ask("status", Map.of()).path("machines")) if (m.path("here").asBoolean()) return m.path("name").asText();
        throw new IOException("this machine belongs to no house");
    }

    /** A copy that was broken off leaves its lock behind. One that nobody holds any more can go. */
    private static Result locked(Way w, List<String> command) throws IOException {
        var r = w.run(command.toArray(String[]::new));
        if (r.code() == 0 || !r.err().contains("unlock")) return r;
        w.run("unlock");
        return w.run(command.toArray(String[]::new));
    }

    private static Result unlocked(Way w, List<String> command) throws IOException {
        var r = locked(w, command);
        if (r.code() == 0 || r.code() == PART_UNREAD) return r;
        if ((r.err() + r.out()).contains("(507)")) throw new IOException(w.machine() + " has no more room for you. Older copies can go: hermod keep --tidy");
        return must(r);
    }

    private static Result must(Result r) throws IOException {
        if (r.code() != 0) throw new IOException("restic could not do it: " + r.why());
        return r;
    }

    private static JsonNode summary(Result r) throws IOException {
        for (var l : r.out().lines().toList()) {
            if (!l.startsWith("{")) continue;
            var o = LocalSocket.JSON.readTree(l);
            if (o.path("message_type").asText().equals("summary")) return o;
        }
        throw new IOException("restic said something else than it did");
    }

    // ── the machine's own key ──

    /** Where root keeps the key of the machine's own copies: beside what is written down of them, in its own home. */
    private Path machineKeyFile() { return home.resolve(".config/hermod/keep.key"); }

    /**
     * The key of the machine's own copies, made the first time they are kept. It is used only as root's own: a file of
     * whoever runs this, that nobody else may read.
     */
    private String machineKey(boolean make) throws IOException {
        var file = machineKeyFile();
        if (make && !Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            var b = new byte[32];
            new java.security.SecureRandom().nextBytes(b);
            KeyFile.writePrivate(file, (java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b) + "\n").getBytes(StandardCharsets.US_ASCII));
            say.accept("The copies of this machine are locked with a key of its own, which only root can read: " + file
                + ". Keep a copy of that file somewhere else: if this machine is lost, they cannot be read without it.");
        }
        if (!Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("this machine has no key of its own for its copies at " + file + ". To have back what another machine kept, put the key of that one there");
        }
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            || !Files.getOwner(file, java.nio.file.LinkOption.NOFOLLOW_LINKS).equals(Files.getOwner(home))) throw new IOException(file + " is not root's own, so its key is not used");
        KeyFile.needPrivate(file);
        var key = Files.readString(file, StandardCharsets.US_ASCII).strip();
        if (!key.matches("[A-Za-z0-9_-]{43}")) throw new IOException(file + " holds no key");
        return key;
    }

    /** The place of a machine's own copies, inside the person's: found by its key, and so found again by it on another machine. */
    static String placeOf(String key) {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256").digest(("hermod: the place of what this key locks: " + key).getBytes(StandardCharsets.US_ASCII));
            return "machine-" + java.util.HexFormat.of().formatHex(hash).substring(0, 32);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has this", e);
        }
    }

    // ── having it back ──

    /** Fetch some files back now and compare them. */
    void test() throws IOException {
        var s = state();
        try (var w = wayBack()) { test(s, w); } finally { write(s); }
    }

    private void test(ObjectNode s, Way w) throws IOException {
        // Everything that is kept is read in turn, a part each time, no more than about 20 GB, and in a quarter of a year at the latest for most.
        int parts = (int) Math.max(4, Math.min(256, w.is.path("kept").asLong() / 20_000_000_000L + 1));
        int part = s.path("part").asInt() % parts + 1;
        var whole = locked(w, List.of("check", "--read-data-subset=" + part + "/" + parts));
        if (whole.code() != 0) {
            s.put("problem", "what is kept on " + w.machine() + " is spoiled in part. Do not rely on it: hermod back --test");
            throw new IOException("what is kept on " + w.machine() + " is spoiled in part: " + whole.why());
        }
        s.put("part", part);
        var files = new ArrayList<JsonNode>();
        for (var l : must(w.run(latest(s, "ls", "--json"))).out().lines().toList()) {
            var o = LocalSocket.JSON.readTree(l);
            if (o.path("type").asText().equals("file") && o.path("size").asLong() <= TRY_UP_TO && isUnchanged(o)) files.add(o);
        }
        Collections.shuffle(files);
        int same = 0;
        for (var f : files) {
            if (same == TRY) break;
            var here = Path.of(onDisk(f.path("path").asText(), windows()));
            var asked = new ArrayList<>(List.of(latest(s, "dump")));
            asked.add(f.path("path").asText());
            var p = w.start(asked);
            p.getOutputStream().close();
            var err = CompletableFuture.supplyAsync(() -> read(p.getErrorStream()));
            boolean equal;
            try (var copy = p.getInputStream(); var own = Files.newInputStream(here)) {
                equal = equal(copy, own);
                copy.transferTo(java.io.OutputStream.nullOutputStream());
            }
            boolean good = ended(p) == 0 && equal;
            if (!good && !isUnchanged(f)) continue; // somebody is working on it just now
            if (!good) {
                s.put("problem", "a file that was fetched back is not what it was. Do not rely on these copies: hermod back --test");
                throw new IOException("a file that was fetched back is not what it was: " + here + (err.join().isBlank() ? "" : " (" + err.join().strip() + ")"));
            }
            same++;
        }
        s.put("tested", clock.instant().toString()).put("testedFiles", same);
        say.accept((same == 0 ? "no small file to compare" : "fetched back and compared: " + same + " files, all the same") + "; and a part of all that is kept was read, " + part + " of " + parts);
    }

    /** A command for the last copy of these folders from this machine: there may be others of the same person, and of root. */
    private String[] latest(ObjectNode s, String... command) throws IOException {
        var all = new ArrayList<>(List.of(command));
        all.addAll(List.of("--host", thisMachine()));
        for (var f : folders(s)) if (Files.isDirectory(Path.of(f))) all.addAll(List.of("--path", f));
        all.add("latest");
        return all.toArray(String[]::new);
    }

    // restic writes what it keeps of a Windows machine as /C/Users/…, whatever the folder was called when it was given,
    // and wants it asked for that way. A folder on another machine (one whose name begins with two backslashes) is not thought of here.

    /** What something on this machine's disk is called inside a copy. */
    static String inCopy(String onDisk, boolean windows) {
        return windows && onDisk.matches("[A-Za-z]:[\\\\/].*") ? "/" + onDisk.charAt(0) + onDisk.substring(2).replace('\\', '/').replaceAll("/+$", "") : onDisk;
    }

    /** Where something in a copy is on this machine's disk. */
    static String onDisk(String inCopy, boolean windows) {
        return windows && inCopy.matches("/[A-Za-z](/.*)?") ? inCopy.charAt(1) + ":" + (inCopy.length() == 2 ? "\\" : inCopy.substring(2).replace('/', '\\')) : inCopy;
    }

    private boolean isUnchanged(JsonNode f) {
        try {
            var here = Path.of(onDisk(f.path("path").asText(), windows()));
            return Files.isRegularFile(here) && Files.isReadable(here) && Files.size(here) == f.path("size").asLong()
                && Math.abs(Duration.between(OffsetDateTime.parse(f.path("mtime").asText()).toInstant(), Files.getLastModifiedTime(here).toInstant()).toMillis()) < 1;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean equal(InputStream a, InputStream b) throws IOException {
        var x = new byte[64 << 10];
        var y = new byte[64 << 10];
        while (true) {
            int n = a.readNBytes(x, 0, x.length);
            int m = b.readNBytes(y, 0, y.length);
            if (n != m || !java.util.Arrays.equals(x, 0, n, y, 0, m)) return false;
            if (n == 0) return true;
        }
    }

    /** @param at when it came to the machine that keeps it */
    private record Copy(String id, Instant at, String host, List<String> paths) {}

    private static List<Copy> copies(Way w) throws IOException {
        var r = w.run("snapshots", "--json");
        if (r.code() == NO_REPOSITORY) return List.of();
        var all = new ArrayList<Copy>();
        for (var c : LocalSocket.JSON.readTree(must(r).out())) {
            var paths = new ArrayList<String>();
            c.path("paths").forEach(p -> paths.add(p.asText()));
            all.add(new Copy(c.path("id").asText(), w.arrived(c.path("id").asText(), OffsetDateTime.parse(c.path("time").asText()).toInstant()), c.path("hostname").asText(), paths));
        }
        all.sort(java.util.Comparator.comparing(Copy::at));
        return all;
    }

    /** Which copies there are. */
    void list() throws IOException {
        try (var w = wayBack()) {
            var all = copies(w);
            for (var c : all) say.accept(c.id().substring(0, 8) + "  " + day(c.at()) + "  " + c.host() + ": " + String.join(", ", c.paths()));
            if (all.isEmpty()) say.accept("no copies yet: hermod keep <folder>");
        }
    }

    /**
     * Have something back, beside what is there and never over it.
     *
     * @param path a folder or a file as it was called
     * @param of   the first digits of a copy, or a day, for how it was at the end of that; empty for the last one
     * @param to   where to; empty for a new folder at home
     * @param from of which machine; empty for this one, or if nothing of it was kept here, of whichever it was
     */
    void back(String path, String of, String to, String from) throws IOException {
        var what = real(path);
        var target = to.isEmpty() ? home.resolve("back-" + DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").format(clock.instant().atZone(ZoneId.systemDefault()))) : Path.of(to).toAbsolutePath().normalize();
        if (Files.exists(target) && (!Files.isDirectory(target) || target.toFile().list().length > 0)) throw new IllegalArgumentException(target + " is there already, and nothing is written over it");
        try (var w = wayBack()) {
            var all = copies(w).stream().filter(c -> c.paths().stream().anyMatch(p -> what.startsWith(p) || Path.of(p).startsWith(what))).filter(c -> isOf(c, of)).filter(c -> from.isEmpty() || c.host().equalsIgnoreCase(from)).toList();
            var here = thisMachine();
            var own = all.stream().filter(c -> c.host().equals(here)).toList();
            var copy = (own.isEmpty() ? all : own).stream().max(java.util.Comparator.comparing(Copy::at))
                .orElseThrow(() -> new IllegalArgumentException("there is no copy of " + what + (of.isEmpty() ? "" : " of " + of) + ": hermod back"));
            String type = "";
            var kept = inCopy(what.toString(), windows());
            for (var l : must(w.run("ls", "--json", copy.id(), kept)).out().lines().toList()) {
                var o = LocalSocket.JSON.readTree(l);
                if (o.path("path").asText().equals(kept)) type = o.path("type").asText();
            }
            if (type.isEmpty()) throw new IllegalArgumentException(what + " was not in the copy of " + day(copy.at()));
            var at = target.resolve(what.getFileName() == null ? "all" : what.getFileName().toString());
            Files.createDirectories(target);
            if (type.equals("dir")) must(w.run("restore", copy.id() + ":" + kept, "--target", at.toString()));
            else must(w.run("dump", "--target", at.toString(), copy.id(), kept));
            say.accept("as it was on " + day(copy.at()) + (copy.host().equals(here) ? "" : ", on " + copy.host()) + ": " + at);
        }
    }

    private static boolean isOf(Copy c, String of) {
        if (of.isEmpty()) return true;
        if (of.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return c.at().isBefore(LocalDate.parse(of).plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
        return of.length() >= 6 && c.id().startsWith(of);
    }

    /** Types something in, when it is known what for. */
    interface Types { String in() throws IOException; }

    /**
     * Let older copies go: of each folder the last of each day for two weeks stays, of each week for two months, of each
     * month for two years, and of each year. Which day that is, the machine that keeps them says: whoever can write a copy
     * can write any day into it, and could have the real ones thrown away for it.
     */
    void tidy(Types pin) throws IOException {
        List<Copy> go;
        long before;
        try (var w = way(Map.of())) {
            before = w.is.path("kept").asLong();
            var all = copies(w);
            var stay = staying(all);
            go = all.stream().filter(c -> !stay.contains(c.id())).toList();
            if (go.isEmpty()) { say.accept("nothing to let go: " + all.size() + " copies, the oldest of " + (all.isEmpty() ? "" : day(all.get(0).at()))); return; }
            say.accept(go.size() + " copies go, from " + day(go.get(0).at()) + " to " + day(go.get(go.size() - 1).at()) + "; " + stay.size() + " stay:");
            all.stream().filter(c -> stay.contains(c.id())).forEach(c -> say.accept("  " + c.id().substring(0, 8) + "  " + day(c.at()) + "  " + c.host() + ": " + String.join(", ", c.paths())));
        }
        var typed = pin.in();
        if (typed.isEmpty()) { say.accept("left as it was"); return; }
        try (var w = way(Map.of("removes", "yes", "pin", typed))) {
            for (int i = 0; i < go.size(); i += 200) {
                var command = new ArrayList<>(List.of("forget"));
                go.subList(i, Math.min(go.size(), i + 200)).forEach(c -> command.add(c.id()));
                must(locked(w, command));
            }
            must(locked(w, List.of("prune")));
        }
        try (var w = way(Map.of())) { say.accept("now " + Operations.amount(w.is.path("kept").asLong()) + " on " + w.machine() + ", and before " + Operations.amount(before)); }
    }

    /** The ids of those that stay, of copies in the order in which they came. */
    private static java.util.Set<String> staying(List<Copy> all) {
        var stay = new java.util.LinkedHashSet<String>();
        var groups = new java.util.LinkedHashMap<String, List<Copy>>();
        for (var c : all) groups.computeIfAbsent(c.host() + "\n" + String.join("\n", c.paths()), k -> new ArrayList<>()).add(c);
        for (var g : groups.values()) {
            stay.add(g.get(0).id());
            var rules = new java.util.LinkedHashMap<java.util.function.Function<LocalDate, Object>, Integer>();
            rules.put(d -> d, 14);
            rules.put(d -> d.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR) * 100 + d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR), 8);
            rules.put(java.time.YearMonth::from, 24);
            rules.put(LocalDate::getYear, Integer.MAX_VALUE);
            rules.forEach((of, most) -> {
                var seen = new java.util.HashSet<Object>();
                for (int i = g.size() - 1; i >= 0 && seen.size() < most; i--) if (seen.add(of.apply(LocalDate.ofInstant(g.get(i).at(), ZoneId.systemDefault())))) stay.add(g.get(i).id());
            });
        }
        return stay;
    }

    /** What is kept, where, and how it goes. */
    void show() throws IOException {
        var s = state();
        if (folders(s).isEmpty()) { say.accept("nothing is kept yet: hermod keep <folder>"); return; }
        folders(s).forEach(say);
        say.accept("on " + s.path("machine").asText() + (s.has("last") ? ", the last time " + day(Instant.parse(s.path("last").asText())) : ", never yet"));
        if (s.has("tested")) say.accept("fetched back and compared " + day(Instant.parse(s.path("tested").asText())) + ": " + s.path("testedFiles").asInt() + " files, all the same");
        if (s.has("problem")) say.accept(s.path("problem").asText());
        try (var w = way(Map.of())) {
            long may = w.is.path("may").asLong();
            say.accept("you keep " + Operations.amount(w.is.path("kept").asLong()) + " there" + (may == Long.MAX_VALUE ? "" : " of the " + Operations.amount(may) + " that you may"));
        } catch (IllegalArgumentException e) {
            say.accept("and now: " + e.getMessage());
        }
    }

    // ── once a day ──

    private static final String NAME = "org.wyrdsekai.hermod.keep";

    private boolean mac() { return os.startsWith("Mac"); }

    private boolean windows() { return os.startsWith("Windows"); }

    private boolean ofTheMachine() { return !forUser.isEmpty(); }

    private Path units() { return ofTheMachine() ? system.resolve("etc/systemd/system") : home.resolve(".config/systemd/user"); }

    private Path agent() { return ofTheMachine() ? system.resolve("Library/LaunchDaemons/" + NAME + ".plist") : home.resolve("Library/LaunchAgents/" + NAME + ".plist"); }

    private String[] systemctl(String... what) {
        var all = new ArrayList<>(List.of("systemctl"));
        if (!ofTheMachine()) all.add("--user");
        all.addAll(List.of(what));
        return all.toArray(String[]::new);
    }

    // On Windows it is a task of this person in the Task Scheduler. It runs while they are logged on, with no more
    // rights than they have without being asked; a day that was missed, because the machine was off at that hour, is
    // made up for when it is on again, as a timer of systemd does.

    /** Who this is to Windows, as its Task Scheduler wants it. */
    private static String windowsUser() {
        var name = System.getenv().getOrDefault("USERNAME", System.getProperty("user.name", ""));
        var domain = System.getenv().getOrDefault("USERDOMAIN", "");
        return domain.isEmpty() ? name : domain + "\\" + name;
    }

    /** One for each person of the machine: the names of tasks are the machine's, and a person can change only their own. */
    static String task(String user) { return "hermod-keep-" + user.substring(user.lastIndexOf('\\') + 1).replaceAll("[^A-Za-z0-9._-]", "_"); }

    private static String xml(String text) { return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    /**
     * The task, as the Task Scheduler reads it.
     *
     * @param program the command that starts this program on that machine; it is started without a window of its own
     */
    static String task(String user, String program) {
        return """
            <?xml version="1.0" encoding="UTF-16"?>
            <Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
              <RegistrationInfo><Description>Copies of your folders on a machine of the house, once a day</Description></RegistrationInfo>
              <Triggers>
                <CalendarTrigger>
                  <StartBoundary>2026-01-01T12:00:00</StartBoundary>
                  <RandomDelay>PT2H</RandomDelay>
                  <Enabled>true</Enabled>
                  <ScheduleByDay><DaysInterval>1</DaysInterval></ScheduleByDay>
                </CalendarTrigger>
              </Triggers>
              <Principals><Principal id="Author"><UserId>%s</UserId><LogonType>InteractiveToken</LogonType><RunLevel>LeastPrivilege</RunLevel></Principal></Principals>
              <Settings>
                <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
                <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
                <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
                <StartWhenAvailable>true</StartWhenAvailable>
                <ExecutionTimeLimit>PT12H</ExecutionTimeLimit>
                <Priority>7</Priority>
                <Enabled>true</Enabled>
              </Settings>
              <Actions Context="Author"><Exec><Command>conhost.exe</Command><Arguments>--headless &quot;%s&quot; keep --now</Arguments></Exec></Actions>
            </Task>
            """.formatted(xml(user), xml(program));
    }

    private boolean everyDayOnWindows() throws IOException {
        if (ofTheMachine()) return false; // an administrator is nobody of the house there, and the system's own account is nobody at all
        var file = Files.createTempFile("hermod-keep", ".xml");
        try {
            // The Task Scheduler reads it in two bytes a letter, with the mark in front that says in which order.
            Files.write(file, ("\uFEFF" + task(windowsUser(), System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files") + "\\hermod\\hermod.cmd")).getBytes(StandardCharsets.UTF_16LE));
            return does.it("schtasks", "/Create", "/TN", task(windowsUser()), "/XML", file.toString(), "/F");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** With what each system has for it: as this person and not as root, but for the copies of the machine itself. */
    boolean everyDay() throws IOException {
        if (windows()) return everyDayOnWindows();
        if (mac()) {
            var where = ofTheMachine() ? "system" : "gui/" + uid();
            Files.createDirectories(agent().getParent());
            Files.writeString(agent(), """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0"><dict>
                  <key>Label</key><string>%s</string>
                  <key>ProgramArguments</key><array><string>/opt/hermod/bin/hermod</string><string>keep</string><string>--now</string></array>
                  <key>StartInterval</key><integer>86400</integer>
                  <key>ProcessType</key><string>Background</string>
                </dict></plist>
                """.formatted(NAME));
            does.it("/bin/launchctl", "bootout", where + "/" + NAME);
            return does.it("/bin/launchctl", "bootstrap", where, agent().toString());
        }
        Files.createDirectories(units());
        Files.writeString(units().resolve("hermod-keep.service"), "[Unit]\nDescription=Copies of " + (ofTheMachine() ? "this machine's" : "your") + " folders on a machine of the house\n\n[Service]\nType=oneshot\nExecStart=/usr/local/bin/hermod keep --now\nNice=10\nIOSchedulingClass=idle\n");
        Files.writeString(units().resolve("hermod-keep.timer"), "[Unit]\nDescription=Copies of folders, once a day\n\n[Timer]\nOnCalendar=daily\nRandomizedDelaySec=2h\nPersistent=true\n\n[Install]\nWantedBy=timers.target\n");
        return does.it(systemctl("daemon-reload")) && does.it(systemctl("enable", "--now", "hermod-keep.timer"));
    }

    void notEveryDay() throws IOException {
        if (windows()) { does.it("schtasks", "/Delete", "/TN", task(windowsUser()), "/F"); return; }
        if (mac()) does.it("/bin/launchctl", "bootout", (ofTheMachine() ? "system" : "gui/" + uid()) + "/" + NAME); else does.it(systemctl("disable", "--now", "hermod-keep.timer"));
        for (var f : List.of(agent(), units().resolve("hermod-keep.service"), units().resolve("hermod-keep.timer"))) Files.deleteIfExists(f);
        if (!mac()) does.it(systemctl("daemon-reload"));
    }

    private long uid() throws IOException { return ((Number) Files.getAttribute(home, "unix:uid")).longValue(); }

    private static boolean does(String... command) {
        try { return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0; }
        catch (IOException e) { return false; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
    }
}
