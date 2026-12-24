package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Incus, which makes the rooms. It is a part: it is told, and {@link Rooms} decides. This program has no rights of its
 * own with it either: the owner of the machine has set a place aside in which it can make containers that are nobody
 * on the machine, with limits, and nothing else ({@code rooms.sh}). Not even a door: those the owner made, to fixed
 * places on the rooms' network, and a room is put at one of those. Every room begins as the image {@code hermod-room}.
 */
final class Incus implements Rooms.Part {

    static volatile Path program = Path.of(System.getenv().getOrDefault("HERMOD_INCUS", "/usr/bin/incus"));
    /** Who says where a card is in the machine. */
    static volatile Nvidia.Run cards = Nvidia::run;
    /** What this was written against and tried with. Another one may answer differently. */
    /** The long-term lines of Incus that this was tried with: the one that Debian 13 and Ubuntu 26.04 bring, and the one after it. */
    static final List<String> TRIED = List.of("6.0.", "7.0.");
    /**
     * Each room makes keys of its own for its SSH when it is first opened: the image has none, or all rooms would have the
     * same. Until then its SSH has tried to start and given up, which is forgotten before it is started. Then the key that
     * opens the room is put in the place of any other.
     */
    private static final String KEYS = "ls /etc/ssh/ssh_host_ed25519_key >/dev/null 2>&1 || { ssh-keygen -A >/dev/null 2>&1; systemctl reset-failed ssh >/dev/null 2>&1; systemctl restart ssh >/dev/null 2>&1; }; "
        + "install -d -m 700 -o guest -g guest /home/guest/.ssh && cat > /home/guest/.ssh/authorized_keys && chown guest:guest /home/guest/.ssh/authorized_keys && chmod 600 /home/guest/.ssh/authorized_keys";

    /** What every room begins as is made in this one, by whoever owns the machine. It is no room. */
    static final String BUILDS = "hermod-room-build";

    private final Path settings;

    /** @param settings where the program keeps what it needs to speak with Incus; this program's alone */
    Incus(Path settings) { this.settings = settings; }

    private static Thread reading(InputStream in, AtomicReference<String> into) {
        var t = new Thread(() -> { try { into.set(new String(in.readAllBytes(), StandardCharsets.UTF_8)); } catch (IOException e) { /* it has ended */ } }, "hermod-rooms-said");
        t.setDaemon(true);
        t.start();
        return t;
    }

    static String run(Path settings, byte[] typed, int seconds, List<String> words) throws IOException {
        var command = new ArrayList<String>();
        command.add(program.toString());
        command.addAll(words);
        var b = new ProcessBuilder(command); // what it says beside its answer, such as a greeting the first time, is kept apart from the answer
        if (settings != null) b.environment().put("INCUS_CONF", settings.toString());
        var p = b.start();
        var said = new AtomicReference<>("");
        var beside = new AtomicReference<>("");
        var one = reading(p.getInputStream(), said);
        var two = reading(p.getErrorStream(), beside);
        try (var out = p.getOutputStream()) { if (typed != null) out.write(typed); } catch (IOException e) { /* it did not want it; how it ends says why */ }
        try {
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("incus " + words.get(0) + " does not end"); }
            one.join(5000);
            two.join(5000);
            // Why it failed is said to whoever looks after the machine, and not to whoever asked: it may name what is another's.
            if (p.exitValue() != 0) throw new IOException("incus " + words.get(0) + " ended with " + p.exitValue() + ": " + beside.get().strip().lines().reduce((a, c) -> c).orElse(""));
            return said.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new IOException("interrupted");
        }
    }

    private String run(byte[] typed, int seconds, String... words) throws IOException { return run(settings, typed, seconds, List.of(words)); }

    @Override
    public void ready() throws IOException {
        var is = run(null, 20, "version").lines().filter(l -> l.startsWith("Server version:")).map(l -> l.substring(15).strip()).findFirst().orElse("unknown");
        if (TRIED.stream().noneMatch(is::startsWith)) throw new IOException("this was made for Incus " + String.join("x and ", TRIED) + "x and tried with them, and this machine has " + is + ": no rooms until that one has been tried too");
    }

    @Override
    public Map<String, Rooms.There> rooms() throws IOException {
        var out = new TreeMap<String, Rooms.There>();
        for (var i : LocalSocket.JSON.readTree(run(null, 30, "list", "--format", "json"))) {
            if (i.path("name").asText().equals(BUILDS)) continue;
            var has = new TreeSet<String>();
            for (var d : i.path("expanded_devices").properties()) if (d.getValue().path("type").asText().equals("gpu")) has.add(d.getKey());
            out.put(i.path("name").asText(), new Rooms.There(i.path("status").asText().equals("Running"), has));
        }
        return out;
    }

    @Override
    public void make(String name, int cpus, long megabytes, String address, boolean forCard) throws IOException {
        // Each room is somebody else on the machine, so that one cannot use up what is counted for each user there, and
        // may not start processes without end. That it may not swap cannot be said here: Incus lets nobody say it in a
        // place that is held as closely as the rooms' is.
        var words = new ArrayList<>(List.of("launch", "hermod-room", name, "-c", "limits.cpu=" + cpus, "-c", "limits.memory=" + megabytes + "MiB", "-c", "limits.processes=4096",
            "-c", "security.nesting=true", "-c", "security.idmap.isolated=true", "-d", "eth0,ipv4.address=" + address));
        if (forCard) words.addAll(List.of("-c", "nvidia.runtime=true"));
        run(settings, null, 180, words);
    }

    @Override
    public void key(String name, String key) throws IOException {
        IOException last = null;
        long until = System.nanoTime() + 45_000_000_000L; // a room that has just started needs a moment; one that never answers is its owner's doing
        do {
            try {
                run((key + "\n").getBytes(StandardCharsets.US_ASCII), 15, "exec", name, "--", "sh", "-c", KEYS);
                return;
            } catch (IOException e) {
                last = e;
                try { Thread.sleep(1000); } catch (InterruptedException x) { Thread.currentThread().interrupt(); throw e; }
            }
        } while (System.nanoTime() < until);
        throw last;
    }

    @Override
    public String itsKey(String name) throws IOException { return run(null, 15, "exec", name, "--", "cat", "/etc/ssh/ssh_host_ed25519_key.pub").strip(); }

    /**
     * Where a card is in the machine, which is how Incus is told which one: without that, a room would get every card
     * that the machine has. Only NVIDIA's so far; what is asked of them here is what the rooms were tried with.
     */
    private static String place(String cardId) throws IOException {
        for (var line : cards.run(List.of("nvidia-smi", "--query-gpu=uuid,pci.bus_id", "--format=csv,noheader")).lines().toList()) {
            var p = line.split(", *");
            if (p.length == 2 && p[0].strip().equals(cardId)) return p[1].strip().toLowerCase(java.util.Locale.ROOT).replaceFirst("^0000(?=[0-9a-f]{4}:)", "");
        }
        throw new IOException("where that card is in the machine is not known");
    }

    @Override
    public void cards(String name, Map<String, String> wanted) throws IOException {
        var now = rooms().get(name);
        if (now == null) throw new IOException("there is no such room");
        boolean out = false;
        for (var has : now.cards()) {
            if (wanted.containsKey(has)) continue;
            run(null, 30, "config", "device", "remove", name, has);
            out = true;
        }
        // A program that has a card in its hands keeps it when the card is taken out of the room. So the room is started anew.
        if (out && now.runs()) {
            run(null, 90, "stop", name, "--force");
            run(null, 60, "start", name);
        }
        for (var e : wanted.entrySet()) {
            if (!now.cards().contains(e.getKey())) run(null, 30, "config", "device", "add", name, e.getKey(), "gpu", "pci=" + place(e.getValue()));
        }
    }

    @Override
    public void start(String name) throws IOException { run(null, 60, "start", name); }

    @Override
    public void stop(String name) throws IOException { run(null, 90, "stop", name, "--force"); }

    @Override
    public void drop(String name) throws IOException { run(null, 90, "delete", name, "--force"); }
}
