package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Where the program on a machine keeps its things. On a real machine that is {@code /etc/hermod}, {@code /var/lib/hermod}
 * and {@code /run/hermod}; with {@code HERMOD_HOME} set it is all under one directory.
 */
record Home(Path config, Path state, Path socket) {

    private static final ObjectMapper JSON = new ObjectMapper();

    static Home here() {
        var one = System.getenv("HERMOD_HOME");
        if (one != null && !one.isBlank()) return under(Path.of(one));
        if (System.getProperty("os.name", "").startsWith("Windows")) { // one place there, which only the service and administrators can open, but for the way in
            var base = Path.of(System.getenv().getOrDefault("ProgramData", "C:\\ProgramData"), "hermod");
            return new Home(base.resolve("etc"), base.resolve("lib"), base.resolve("run").resolve("hermod.sock"));
        }
        boolean mac = System.getProperty("os.name", "").startsWith("Mac"); // it has no /run, and empties /var/run when it starts
        return new Home(Path.of("/etc/hermod"), Path.of("/var/lib/hermod"), Path.of(mac ? "/var/lib/hermod-run/hermod.sock" : "/run/hermod/hermod.sock"));
    }

    static Home under(Path dir) { return new Home(dir.resolve("etc"), dir.resolve("lib"), dir.resolve("hermod.sock")); }

    /**
     * Writable cache for the administrator's command line (signed notices and verified upgrade staging).
     * Never points inside {@code /var/lib/hermod}, which is owned by the service account and unreadable to the admin.
     */
    static Path userCache() {
        var one = System.getenv("HERMOD_HOME");
        if (one != null && !one.isBlank()) return Path.of(one).resolve("cache");
        var xdg = System.getenv("XDG_CACHE_HOME");
        return Path.of(xdg != null && !xdg.isBlank() ? xdg : System.getProperty("user.home") + "/.cache", "hermod");
    }

    MachineDirectory machine() { return new MachineDirectory(state); }

    /**
     * What this machine was told about its cards and its people. It holds no secret.
     *
     * @param ownerId    whose machine this is: the house, or a person
     * @param natsServer the program that a carrier runs
     * @param cards      the cards that are shared, and how to tell that they are in use
     * @param people     whose person each user of this computer is, by user name
     * @param hosts      how the owner reaches the other machines to install something, by the machine's name
     * @param models     the model servers whose models are lent
     * @param page       where this machine serves the page for phones; null if it does not
     * @param space      the space on its disks that it lends; null if it lends none
     * @param wakes      the addresses of the network cards of other machines, to wake them, by name
     * @param rooms      the rooms that it gives people to run programs in; null if it gives none
     * @param upkeep     whether it brings itself up to date and starts again when the house asks, for whoever was given that
     * @param devices    what is plugged into it that it lends, each under a name of its own
     * @param notices    whether the administrator's command line may fetch signed release notices; never the service
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Settings(String ownerId, String natsServer, List<SharedCard> cards, Map<String, String> people, Map<String, String> hosts, List<SharedModels> models, ServedPage page, SharedSpace space, Map<String, String> wakes, SharedRooms rooms, boolean upkeep, List<SharedDevice> devices, Boolean notices) {
        Settings {
            wakes = wakes == null ? Map.of() : Map.copyOf(wakes);
            ownerId = ownerId == null ? "" : ownerId;
            natsServer = natsServer(natsServer, System.getProperty("os.name", "").startsWith("Windows"), System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"));
            cards = cards == null ? List.of() : List.copyOf(cards);
            people = people == null ? Map.of() : Map.copyOf(people);
            hosts = hosts == null ? Map.of() : Map.copyOf(hosts);
            models = models == null ? List.of() : List.copyOf(models);
            devices = devices == null ? List.of() : List.copyOf(devices); // settings that were kept before there were any
            // Older settings.json files lack "notices"; default to enabled rather than silently turning notices off on upgrade.
            notices = notices == null ? Boolean.TRUE : notices;
        }
        /**
         * Where the message server is, unless somebody said. On Windows it lies with the program; and what an older
         * version wrote down there, the place that it has on Linux, counts as nobody having said.
         */
        static String natsServer(String said, boolean windows, String programFiles) {
            boolean nobody = said == null || said.isBlank() || windows && said.equals("/opt/hermod/nats-server");
            return !nobody ? said : windows ? programFiles + "\\hermod\\nats-server.exe" : "/opt/hermod/nats-server";
        }

        Settings(String ownerId, String natsServer, List<SharedCard> cards, Map<String, String> people) { this(ownerId, natsServer, cards, people, Map.of(), List.of(), null, null, Map.of(), null, false, List.of(), true); }
        Settings with(List<SharedCard> c) { return new Settings(ownerId, natsServer, c, people, hosts, models, page, space, wakes, rooms, upkeep, devices, notices); }
        Settings withModels(List<SharedModels> m) { return new Settings(ownerId, natsServer, cards, people, hosts, models, page, space, wakes, rooms, upkeep, devices, notices); }
        Settings withSpace(SharedSpace sp) { return new Settings(ownerId, natsServer, cards, people, hosts, models, page, sp, wakes, rooms, upkeep, devices, notices); }
        /** @param addresses empty to forget them */
        Settings withWaking(String machine, String addresses) {
            var w = new java.util.TreeMap<>(wakes);
            if (addresses.isEmpty()) w.remove(machine); else w.put(machine, addresses);
            return new Settings(ownerId, natsServer, cards, people, hosts, models, page, space, w, rooms, upkeep, devices, notices);
        }
        Settings withNotices(boolean does) { return new Settings(ownerId, natsServer, cards, people, hosts, models, page, space, wakes, rooms, upkeep, devices, does); }
        Settings withUpkeep(boolean does) { return new Settings(ownerId, natsServer, cards, people, hosts, models, page, space, wakes, rooms, does, devices, notices); }
        Settings withRooms(SharedRooms r) { return new Settings(ownerId, natsServer, cards, people, hosts, models, page, space, wakes, r, upkeep, devices, notices); }
        Settings withDevices(List<SharedDevice> d) { return new Settings(ownerId, natsServer, cards, people, hosts, models, page, space, wakes, rooms, upkeep, d, notices); }
        Settings withPage(ServedPage p) { return new Settings(ownerId, natsServer, cards, people, hosts, models, p, space, wakes, rooms, upkeep, devices, notices); }
        /** @param host empty when the machine is gone */
        Settings withHost(String machine, String host) {
            var h = new java.util.TreeMap<>(hosts);
            if (host.isEmpty()) h.remove(machine); else h.put(machine, host);
            return new Settings(ownerId, natsServer, cards, people, h, models, page, space, wakes, rooms, upkeep, devices, notices);
        }
        Settings withPerson(String user, String personId) {
            var p = new java.util.TreeMap<>(people);
            p.put(user, personId);
            return new Settings(ownerId, natsServer, cards, p, hosts, models, page, space, wakes, rooms, upkeep, devices, notices);
        }
        Settings ownedBy(String id) { return new Settings(id, natsServer, cards, people, hosts, models, page, space, wakes, rooms, upkeep, devices, notices); }
    }

    /**
     * The page for phones.
     *
     * @param address     the address of this machine that it is served at; several with commas, and then the last is for whoever
     *                    comes from outside
     * @param port        and the port
     * @param name        the name that phones use, if it has a certificate for one; otherwise the address
     * @param certificate a certificate that its owner has, in PEM; empty for one that this machine makes
     * @param key         its key, in PEM
     * @param outsideName        a name for the last of its addresses alone, such as the one that the machine has in Tailscale
     * @param outsideCertificate the certificate for that name, which the machine has renewed by itself; empty if there is none
     * @param outsideKey         and its key
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ServedPage(String address, int port, String name, String certificate, String key, String outsideName, String outsideCertificate, String outsideKey) {
        ServedPage {
            name = name == null || name.isBlank() ? address : name;
            certificate = certificate == null ? "" : certificate;
            key = key == null ? "" : key;
            outsideName = outsideName == null ? "" : outsideName;
            outsideCertificate = outsideCertificate == null ? "" : outsideCertificate;
            outsideKey = outsideKey == null ? "" : outsideKey;
        }
        ServedPage(String address, int port, String name, String certificate, String key) { this(address, port, name, certificate, key, "", "", ""); }
        List<String> addresses() { return List.of(address.split(",")); }
        /** Whether this address is the one with a name and a certificate of its own. */
        boolean byOutsideName(String at) { return !outsideCertificate.isEmpty() && at.equals(addresses().get(addresses().size() - 1)); }
        String url(String at) {
            var by = byOutsideName(at) ? outsideName : name.equals(address) ? at : name;
            return "https://" + (by.contains(":") ? "[" + by + "]" : by) + (port == 443 ? "" : ":" + port);
        }
        String url() { return url(addresses().get(0)); }
        /** For whoever is not at home. */
        String outside() { return url(addresses().get(addresses().size() - 1)); }
    }

    /**
     * Rooms on this machine: places of their own for people to run programs in.
     *
     * @param most      how many there may be at once
     * @param cpus      the processors of each
     * @param megabytes the memory of each
     * @param gigabytes the disk of each
     * @param address   the address of this machine at which somebody comes into theirs
     * @param firstPort the first of the ports for that, one for each room
     * @param card      whether a room can be lent the machine's graphics card
     * @param bridge    this machine's address on the rooms' own network; the rooms' places follow from it
     * @param outside   a second address of this machine with the same ports, for whoever is not at home, such as the one
     *                  that the machine has in Tailscale; empty if there is none
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SharedRooms(int most, int cpus, long megabytes, long gigabytes, String address, int firstPort, boolean card, String bridge, String outside) {
        SharedRooms { outside = outside == null ? "" : outside; } // settings that were kept before there was one
    }

    /**
     * A device that this machine lends: something plugged into it, or a part of it such as its screen.
     *
     * @param name    the word that it is lent under, which whoever runs the machine chose, such as {@code reader}. The
     *                whole house is told it, so it is never what the device calls itself
     * @param sort    what it is: usb, printer, speakers, screen, camera or microphone
     * @param which   how this machine finds it, such as the maker and the product of a USB device; told to nobody
     * @param address the address of this machine at which the other machine of a loan reaches it
     * @param port    and the port
     * @param owner   whose it is, for a camera and a microphone, which are a person's and not the house's; else empty
     * @param data    for those two, the name of the private data that stands for it in the house's list ({@link Senses#data})
     * @param seed    and the number that this name was worked out with, which this machine and the owner alone know
     * @param quiet   whether the owner is told of nobody who asks for it
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SharedDevice(String name, String sort, String which, String address, int port, String owner, String data, String seed, boolean quiet) {
        SharedDevice { // settings that were kept before there were any of a person's
            which = which == null ? "" : which;
            owner = owner == null ? "" : owner;
            data = data == null ? "" : data;
            seed = seed == null ? "" : seed;
        }
        /** A device of the house. */
        SharedDevice(String name, String sort, String which, String address, int port) { this(name, sort, which, address, port, "", "", "", false); }
        /** Every address at which the device can be reached (home first, then optional outside addresses). */
        List<String> addresses() { return List.of(address.split(",")); }
        /** The first (home) address. */
        String primary() { return addresses().get(0); }
    }

    /**
     * Space on this machine's disks for the house.
     *
     * @param dir     the directory, set aside for it
     * @param bytes   how much of it the house may have in all
     * @param address the address of this machine at which it is reached (comma-separated when also reached outside)
     * @param port    and the port
     * @param folders the port at which people's own devices bring their folders to it; 0 if it carries none
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SharedSpace(String dir, long bytes, String address, int port, int folders) {
        List<String> addresses() { return List.of(address.split(",")); }
        String primary() { return addresses().get(0); }
    }

    /**
     * A model server whose models this machine lends.
     *
     * @param url    where it is, on this machine
     * @param card   the id of the card that its models are on, which must be shared too
     * @param only   the models that are lent; none means all it has
     * @param atOnce how many requests it takes at once from the house
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SharedModels(String url, String card, List<String> only, int atOnce) {
        SharedModels {
            only = only == null ? List.of() : List.copyOf(only);
            atOnce = atOnce < 1 ? 1 : atOnce;
        }
    }

    /**
     * A card that this machine shares.
     *
     * @param id            the card's fixed id
     * @param name          what it is, as others see it
     * @param megabytes     its memory
     * @param runners       names of the model servers that may stay on it
     * @param idleMegabytes what the drawing processes hold when nobody uses the machine
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SharedCard(String id, String name, long megabytes, List<String> runners, long idleMegabytes) {
        SharedCard { runners = runners == null ? List.of() : List.copyOf(runners); }
        /** As the others see it: what it is and how large. */
        String what() { return name + " " + Math.round(megabytes / 1024.0) + " GB"; }
    }

    Settings settings() throws IOException {
        var file = config.resolve("settings.json");
        return Files.exists(file) ? JSON.readValue(Files.readAllBytes(file), Settings.class) : new Settings("", "", List.of(), Map.of());
    }

    void keep(Settings s) throws IOException { replace(config.resolve("settings.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(s)); }

    /** Which cards somebody said are theirs now, and until when. The key is a card's id, or "all". */
    Map<String, Instant> mine() throws IOException {
        var file = state.resolve("mine.json");
        var all = new java.util.TreeMap<String, Instant>();
        if (Files.exists(file)) JSON.readTree(Files.readAllBytes(file)).fields().forEachRemaining(e -> all.put(e.getKey(), Instant.parse(e.getValue().asText())));
        return all;
    }

    /**
     * Which models are in memory only because a loan asked for them, by the address of their server. Kept, so that
     * a service which is started anew still knows which of what is on a card it put there itself: those it takes off
     * again when the card is wanted, and no others.
     */
    Map<String, java.util.Set<String>> forLoans() throws IOException {
        var file = state.resolve("loans.json");
        var all = new java.util.TreeMap<String, java.util.Set<String>>();
        if (Files.exists(file)) JSON.readTree(Files.readAllBytes(file)).fields().forEachRemaining(e -> {
            var names = new java.util.TreeSet<String>();
            e.getValue().forEach(n -> names.add(n.asText()));
            all.put(e.getKey(), names);
        });
        return all;
    }

    void keepForLoans(Map<String, java.util.Set<String>> m) throws IOException {
        replace(state.resolve("loans.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(new java.util.TreeMap<>(m)));
    }

    void keepMine(Map<String, Instant> m) throws IOException {
        var text = new java.util.TreeMap<String, String>();
        m.forEach((k, v) -> text.put(k, v.toString()));
        replace(state.resolve("mine.json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(text));
    }

    /** Whole or not at all: the power may go while it is written. */
    static void replace(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.getParent());
        var fresh = file.resolveSibling(file.getFileName() + ".new");
        try (var out = java.nio.channels.FileChannel.open(fresh, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING)) {
            var b = java.nio.ByteBuffer.wrap(content);
            while (b.hasRemaining()) out.write(b);
            out.force(true);
        }
        Files.move(fresh, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
