package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Syncthing, run as a child of this program for the folders that people's own devices carry here. It is a part: it
 * carries, and {@link Folders} decides. Its settings are written by this program each time it starts, and nobody else
 * comes at them: it answers on this machine only, and only whoever has the key that is made anew each time. It looks for
 * nobody beyond the network that it is on, goes through no relay, reports nothing to its makers and does not update
 * itself. What it says while it runs is thrown away, because it names folders as their owners named them.
 */
final class Syncthing implements Folders.Part, AutoCloseable {

    static final int PORT = 22000;
    /** What this was written against and tried with. Another one may ask and answer differently. */
    static final String VERSION = "v2.2.";
    /** Where it is on a machine that was installed. */
    static volatile Path program = Path.of(System.getenv().getOrDefault("HERMOD_SYNCTHING",
        System.getProperty("os.name", "").startsWith("Windows") ? System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files") + "\\hermod\\syncthing.exe" : "/opt/hermod/syncthing"));
    private static final Duration TO_START = Duration.ofSeconds(40);
    private static final Pattern PASSWORD = Pattern.compile("<password>([^<]+)</password>");

    private final Process running;
    private final String id;
    private final String key;
    private final String at;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();

    private Syncthing(Process running, String id, String key, int port) {
        this.running = running;
        this.id = id;
        this.key = key;
        this.at = "http://127.0.0.1:" + port;
    }

    /**
     * Start it.
     *
     * @param program syncthing
     * @param keys    where it keeps who it is; this program's alone
     * @param index   where it keeps what it knows of the folders; beside them, on their disk
     * @param address the address of this machine at which devices reach it
     * @param port    and the port
     * @throws IOException if it is not there, is another version, or does not come up
     */
    static Syncthing start(Path program, Path keys, Path index, String address, int port) throws IOException {
        if (!Files.isExecutable(program)) throw new IOException("there is no syncthing on this machine (" + program + "): ./scripts/fetch-syncthing.sh, and then hermod install once more");
        var version = said(program, null, "--version");
        if (!version.startsWith("syncthing " + VERSION)) throw new IOException("this was made for Syncthing " + VERSION + "x, and " + program + " is " + version.lines().findFirst().orElse("something else"));
        try {
            Files.createDirectories(keys, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException e) {
            Files.createDirectories(keys);
        }
        Files.createDirectories(index);
        var hashed = keys.resolve("password");
        var where = List.of("--config", keys.toString(), "--data", index.toString());
        if (!Files.exists(keys.resolve("key.pem")) || !Files.exists(hashed)) {
            // Its settings page would be open to every program on this machine otherwise. Nobody needs this password: the key is used.
            said(program, random().getBytes(StandardCharsets.US_ASCII), with(List.of("generate"), where, "--no-port-probing", "--gui-user=hermod", "--gui-password=-"));
            var m = PASSWORD.matcher(Files.readString(keys.resolve("config.xml")));
            if (!m.find() || !m.group(1).startsWith("$2")) throw new IOException("syncthing made no password for its settings");
            KeyFile.writePrivate(hashed, m.group(1).getBytes(StandardCharsets.US_ASCII));
        }
        var id = said(program, null, with(List.of("device-id"), where)).strip();
        if (!Folders.isDevice(id)) throw new IOException("syncthing does not say who it is: " + id);
        var key = random();
        int gui;
        try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { gui = s.getLocalPort(); }
        // The folders and devices that it had stay in its settings. Begun without them, it forgets what it has of each
        // folder; told of the folder again a moment later, it takes the files that lie there for somebody else's, sets
        // each aside as a clash and fetches all of it once more: everything twice after every start, and three times
        // after the next. Whatever of it should not be there is taken out at the first look, as always.
        var had = Files.exists(keys.resolve("config.xml")) ? carried(Files.readString(keys.resolve("config.xml")), id) : "";
        KeyFile.replacePrivate(keys.resolve("config.xml"), settings(id, address, port, gui, Files.readString(hashed).strip(), key, had).getBytes(StandardCharsets.UTF_8));
        if (!address.matches("[0-9A-Za-z.:-]{1,64}")) throw new IOException("that is no address: " + address);
        endLeftOver(program, keys);
        var b = new ProcessBuilder(List.of(with(List.of(program.toString(), "serve"), where, "--no-browser", "--no-restart", "--no-upgrade", "--log-level=WARN"))).redirectErrorStream(true);
        own(b).put("STNOUPGRADE", "1");
        var p = b.start();
        long began = System.nanoTime();
        Files.writeString(keys.resolve("pid"), Long.toString(p.pid()));
        var last = new StringBuilder();
        var reader = new Thread(() -> { // what it says is read and forgotten; the last of it is kept only until it is up
            try (var in = p.getInputStream()) {
                var buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) >= 0; ) {
                    synchronized (last) {
                        if (last.length() > 4096) continue;
                        last.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
                    }
                }
            } catch (IOException e) { /* it has ended */ }
        }, "hermod-folders-said");
        reader.setDaemon(true);
        reader.start();
        var it = new Syncthing(p, id, key, gui);
        long until = System.nanoTime() + TO_START.toNanos();
        while (true) {
            if (!p.isAlive()) { synchronized (last) { throw new IOException("syncthing ended at once: " + lastLine(last.toString())); } }
            try {
                // Something else on this machine may have taken the port first. Then syncthing ends within a second, so the key
                // is told only to what answers there when syncthing has lived longer than that.
                if (it.http.send(HttpRequest.newBuilder(URI.create(it.at + "/rest/noauth/health")).timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.discarding()).statusCode() == 200
                    && System.nanoTime() - began > 2_500_000_000L && p.isAlive() && id.equals(it.get("/rest/system/status").path("myID").asText())) break;
            } catch (IOException e) { /* not yet */
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); it.close(); throw new IOException("interrupted"); }
            if (System.nanoTime() > until) { it.close(); throw new IOException("syncthing does not come up"); }
            try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); it.close(); throw new IOException("interrupted"); }
        }
        synchronized (last) { last.setLength(4097); } // nothing more is kept
        // It comes up also when it cannot listen for devices, and says so only when asked.
        for (int i = 0; i < 25; i++) {
            var listening = it.get("/rest/system/status").path("connectionServiceStatus");
            if (!listening.isEmpty() && listening.properties().stream().allMatch(l -> l.getValue().path("error").isNull() || l.getValue().path("error").asText().isEmpty())) return it;
            var wrong = listening.properties().stream().map(l -> l.getValue().path("error").asText()).filter(e -> !e.isEmpty() && !e.equals("null")).findFirst();
            if (wrong.isPresent() && i >= 5) { it.close(); throw new IOException("nothing can listen for devices at " + address + " port " + port + ": " + wrong.get().replaceFirst("^listen tcp[46]? [^ ]+: ", "")); }
            try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); it.close(); throw new IOException("interrupted"); }
        }
        it.close();
        throw new IOException("syncthing does not listen for devices at " + address + " port " + port);
    }

    /** Its own settings go by what is written for it, and by nothing that happens to be set where this program was started. */
    private static Map<String, String> own(ProcessBuilder b) {
        b.environment().keySet().removeIf(k -> k.startsWith("ST"));
        return b.environment();
    }

    /** One that an earlier run of this program left behind, where nothing ends its children with it: it would go on with what it was last told. */
    private static void endLeftOver(Path program, Path keys) {
        try {
            var file = keys.resolve("pid");
            if (!Files.exists(file)) return;
            var old = ProcessHandle.of(Long.parseLong(Files.readString(file).strip()));
            if (old.isPresent() && old.get().isAlive() && isOurs(old.get().info(), program, keys)) {
                var both = old.get().descendants().toList();
                old.get().destroy();
                if (old.get().onExit().completeOnTimeout(null, 15, TimeUnit.SECONDS).join() == null) old.get().destroyForcibly();
                both.forEach(ProcessHandle::destroyForcibly);
            }
            Files.deleteIfExists(file);
        } catch (IOException | RuntimeException e) { /* then there is none that can be ended */ }
    }

    /**
     * Whether a program that still runs is the Syncthing that this started here. Windows does not say with which words a
     * program was started, only which program it is; and this one, in this place, is nobody's but Hermod's.
     */
    static boolean isOurs(ProcessHandle.Info info, Path program, Path keys) {
        var line = info.commandLine();
        if (line.isPresent()) return line.get().contains(program.toString()) && line.get().contains(keys.toString());
        return info.command().map(c -> Path.of(c).equals(program)).orElse(false);
    }

    private static String lastLine(String s) {
        var lines = s.strip().lines().toList();
        return lines.isEmpty() ? "it said nothing" : lines.get(lines.size() - 1).replaceFirst("^[0-9: -]+", "");
    }

    private static String random() {
        var b = new byte[24];
        new SecureRandom().nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    private static String[] with(List<String> first, List<String> where, String... more) {
        var all = new ArrayList<>(first);
        all.addAll(where);
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    private static String said(Path program, byte[] typed, String... words) throws IOException {
        var command = new ArrayList<String>();
        command.add(program.toString());
        command.addAll(List.of(words));
        var b = new ProcessBuilder(command).redirectErrorStream(true);
        own(b);
        var p = b.start();
        try (var out = p.getOutputStream()) { if (typed != null) out.write(typed); }
        var said = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (!p.waitFor(30, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("syncthing " + words[0] + " does not end"); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new IOException("interrupted");
        }
        if (p.exitValue() != 0) throw new IOException("syncthing " + words[0] + " ended with " + p.exitValue() + ": " + lastLine(said));
        return said;
    }

    /** Everything that it is to do and not to do. Whatever is not said here is as its makers have it. */
    static String settings(String id, String address, int port, int gui, String hashed, String key) { return settings(id, address, port, gui, hashed, key, ""); }

    /**
     * The folders and the devices of others in settings that Syncthing wrote, as they stand there.
     *
     * @param own this one's own id, which the new settings name themselves
     * @return their text, or nothing if the settings cannot be read
     */
    static String carried(String settings, String own) {
        try {
            var f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var root = f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(settings.getBytes(StandardCharsets.UTF_8))).getDocumentElement();
            var t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
            var out = new java.io.StringWriter();
            for (var n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof org.w3c.dom.Element e)) continue;
                if (e.getTagName().equals("folder") || e.getTagName().equals("device") && !e.getAttribute("id").equals(own)) {
                    t.transform(new javax.xml.transform.dom.DOMSource(e), new javax.xml.transform.stream.StreamResult(out));
                    out.write("\n");
                }
            }
            return out.toString();
        } catch (Exception e) {
            return ""; // then it begins with nothing, and fetches what it carries once more
        }
    }

    static String settings(String id, String address, int port, int gui, String hashed, String key, String had) {
        var listen = "tcp://" + (address.contains(":") ? "[" + address + "]" : address) + ":" + port;
        // On the network that it is on, it says where it is, so that a device there finds it by its id alone.
        boolean alone = address.startsWith("127.") || address.equals("::1");
        return """
            <configuration version="52">
                <device id="%s" name="house">
                    <address>dynamic</address>
                </device>
            %s
                <gui enabled="true" tls="false">
                    <address>127.0.0.1:%d</address>
                    <user>hermod</user>
                    <password>%s</password>
                    <apikey>%s</apikey>
                </gui>
                <options>
                    <listenAddress>%s</listenAddress>
                    <globalAnnounceEnabled>false</globalAnnounceEnabled>
                    <localAnnounceEnabled>%s</localAnnounceEnabled>
                    <relaysEnabled>false</relaysEnabled>
                    <natEnabled>false</natEnabled>
                    <startBrowser>false</startBrowser>
                    <urAccepted>-1</urAccepted>
                    <autoUpgradeIntervalH>0</autoUpgradeIntervalH>
                    <crashReportingEnabled>false</crashReportingEnabled>
                </options>
            </configuration>
            """.formatted(id, had, gui, hashed, key, listen, !alone);
    }

    // ── what is asked of it ──

    private HttpResponse<String> ask(String method, String path, JsonNode body) throws IOException {
        var b = HttpRequest.newBuilder(URI.create(at + path)).timeout(Duration.ofSeconds(20)).header("X-API-Key", key)
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString()));
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    JsonNode get(String path) throws IOException {
        var r = ask("GET", path, null);
        if (r.statusCode() != 200) throw new IOException("syncthing answers " + r.statusCode() + " to " + path.replaceFirst("[?].*", ""));
        return LocalSocket.JSON.readTree(r.body());
    }

    void tell(String method, String path, JsonNode body) throws IOException {
        var r = ask(method, path, body);
        if (r.statusCode() / 100 != 2) throw new IOException("syncthing answers " + r.statusCode() + " to " + method + " " + path.replaceFirst("[?].*", "").replaceFirst("(/rest/config/[a-z]+)/.*", "$1/…"));
    }

    private static String in(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

    private static ObjectNode object() { return LocalSocket.JSON.createObjectNode(); }

    @Override public boolean alive() { return running.isAlive(); }

    @Override public String id() { return id; }

    @Override
    public Set<String> devices() throws IOException {
        var out = new TreeSet<String>();
        for (var d : get("/rest/config/devices")) if (!d.path("deviceID").asText().equals(id)) out.add(d.path("deviceID").asText());
        return out;
    }

    @Override
    public void know(String deviceId) throws IOException {
        var d = object().put("deviceID", deviceId).put("name", "").put("introducer", false).put("autoAcceptFolders", false);
        d.putArray("addresses").add("dynamic");
        tell("POST", "/rest/config/devices", d);
    }

    @Override
    public void forget(String deviceId) throws IOException { tell("DELETE", "/rest/config/devices/" + in(deviceId), null); }

    @Override
    public List<Folders.Offered> offered() throws IOException {
        var out = new ArrayList<Folders.Offered>();
        for (var f : get("/rest/cluster/pending/folders").properties()) {
            for (var d : f.getValue().path("offeredBy").properties()) {
                out.add(new Folders.Offered(f.getKey(), d.getKey(), d.getValue().path("label").asText(), d.getValue().path("receiveEncrypted").asBoolean()));
            }
        }
        return out;
    }

    @Override
    public Map<String, Folders.Kept> folders() throws IOException {
        var out = new LinkedHashMap<String, Folders.Kept>();
        for (var f : get("/rest/config/folders")) {
            var with = new TreeSet<String>();
            for (var d : f.path("devices")) if (!d.path("deviceID").asText().equals(id)) with.add(d.path("deviceID").asText());
            out.put(f.path("id").asText(), new Folders.Kept(Path.of(f.path("path").asText()), with, f.path("paused").asBoolean(), below(f.path("minDiskFree")), f.path("type").asText().equals("receiveencrypted")));
        }
        return out;
    }

    private static long below(JsonNode free) {
        double value = free.path("value").asDouble();
        return switch (free.path("unit").asText()) {
            case "%" -> value >= 100 ? Long.MAX_VALUE : 0;
            case "kB" -> (long) (value * 1e3);
            case "MB" -> (long) (value * 1e6);
            case "GB" -> (long) (value * 1e9);
            case "TB" -> (long) (value * 1e12);
            default -> (long) value;
        };
    }

    @Override
    public void keep(String folderId, Path at, Set<String> devices) throws IOException {
        boolean there = ask("GET", "/rest/config/folders/" + in(folderId), null).statusCode() == 200;
        var f = object().put("path", at.toString());
        var with = f.putArray("devices");
        for (var d : devices) with.addObject().put("deviceID", d);
        if (there) {
            tell("PATCH", "/rest/config/folders/" + in(folderId), f);
        } else {
            // It keeps what it cannot read, so it has nothing to watch for and nothing to hold back. One file at a time, so that
            // the room is asked for again before the next one begins.
            f.put("id", folderId).put("label", "").put("type", "receiveencrypted").put("fsWatcherEnabled", false).put("rescanIntervalS", 86_400).put("copiers", 1).put("pullerMaxPendingKiB", 1024);
            f.putObject("minDiskFree").put("value", 100).put("unit", "%"); // nothing comes until somebody has said how much may
            tell("POST", "/rest/config/folders", f);
        }
        // It tells a device that is connected nothing of a change, so the connection is made anew.
        for (var d : devices) {
            tell("POST", "/rest/system/pause?device=" + in(d), null);
            tell("POST", "/rest/system/resume?device=" + in(d), null);
        }
    }

    @Override
    public void hold(String folderId, long below) throws IOException {
        var f = object();
        var free = f.putObject("minDiskFree");
        if (below == Long.MAX_VALUE) free.put("value", 100).put("unit", "%");
        else if (below <= 0) free.put("value", 1).put("unit", "%");
        else free.put("value", (Math.min(below, Long.MAX_VALUE - 999) + 999) / 1000).put("unit", "kB");
        tell("PATCH", "/rest/config/folders/" + in(folderId), f);
    }

    @Override
    public void still(String folderId, boolean still) throws IOException { tell("PATCH", "/rest/config/folders/" + in(folderId), object().put("paused", still)); }

    @Override
    public void drop(String folderId) throws IOException { tell("DELETE", "/rest/config/folders/" + in(folderId), null); }

    @Override
    public Map<String, Long> received() throws IOException {
        var out = new LinkedHashMap<String, Long>();
        for (var c : get("/rest/system/connections").path("connections").properties()) {
            if (c.getValue().path("connected").asBoolean()) out.put(c.getKey(), c.getValue().path("inBytesTotal").asLong());
        }
        return out;
    }

    @Override
    public Folders.Wanted wants(String folderId) throws IOException {
        var s = get("/rest/db/status?folder=" + in(folderId));
        return new Folders.Wanted(s.path("needBytes").asLong(), s.path("needTotalItems").asLong(), s.path("globalTotalItems").asLong());
    }

    /** Ended without a word, as a fault or a power cut ends it. For trying what that leaves behind. */
    void endAtOnce() {
        var both = running.descendants().toList();
        running.destroyForcibly();
        both.forEach(ProcessHandle::destroyForcibly);
        running.onExit().completeOnTimeout(null, 10, TimeUnit.SECONDS).join();
    }

    /** It runs as two processes, one that watches the other. Asked to end, both do; whatever is left after that is ended. */
    @Override
    public void close() {
        var both = running.descendants().toList();
        running.destroy();
        try {
            if (!running.waitFor(15, TimeUnit.SECONDS)) running.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            for (var p : both) {
                if (p.isAlive() && !p.onExit().completeOnTimeout(null, 5, TimeUnit.SECONDS).thenApply(x -> x != null).join()) p.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running.destroyForcibly();
            both.forEach(ProcessHandle::destroyForcibly);
        }
    }
}
