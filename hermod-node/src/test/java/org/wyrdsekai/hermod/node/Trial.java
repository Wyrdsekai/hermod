package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A machine for tests, with a card that does as it is told and a clock that can be put forward. */
final class Trial implements AutoCloseable {

    static final String PASSPHRASE = "correct horse battery";

    /** Runs by itself, and can be put forward. All machines of a test have the same. */
    static final class Shifting extends Clock {
        volatile Duration by = Duration.ZERO;
        @Override public Instant instant() { return Instant.now().plus(by); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return this; }
        void pass(Duration d) { by = by.plus(d); }
    }

    /** A place that no machine has: what a trial would ask of root's helpers finds none there. */
    static final Path NOWHERE = Path.of("/nonexistent/hermod-trial");
    final Home home;
    final Clock clock;
    Program program;
    Operations ask;
    /** What computes on the card, as "name megabytes"; nothing when empty. */
    volatile String computing = "";
    volatile boolean card = true;
    /** The model server of this machine, whose model takes 20 GB of the card while it is loaded. */
    volatile PretendSwap swap;
    /** What the house's own programs take of it besides. */
    volatile int otherMegabytes;
    /** Cards of another maker in the place of that one. */
    volatile Cards instead;

    Trial(Path dir, Clock clock) throws Exception {
        this.home = Home.under(dir);
        this.clock = clock;
        start();
    }

    void start() throws Exception {
        var nvidia = new Nvidia(c -> {
            if (!card) return "";
            boolean model = swap != null && !swap.loaded.isEmpty();
            if (!c.contains("pmon")) return "0, GPU-1, NVIDIA Test Card, 49152, " + (500 + otherMegabytes + (model ? 20_000 : 0)) + ", " + (model && swap.working.get() + swap.ofTheHouse > 0 ? 95 : 0) + ", 610.10\n";
            var p = computing.split(" ");
            return "# gpu pid type sm mem fb command\n# Idx # C/G % % MB name\n 0 11 G - - 400 Xorg\n" + (model ? " 0 13 C - - 20000 llama-server\n" : "") + (p.length == 2 ? " 0 12 C - - " + p[1] + " " + p[0] + "\n" : "");
        });
        program = new Program(home, clock, () -> instead == null ? nvidia.look() : instead.look());
        // Never root's helpers of the machine that this runs on: where Hermod is installed they are there and real.
        program.devicesSocket = NOWHERE.resolve("devices.sock");
        program.upkeepHelper = UpkeepWork.bySocket(NOWHERE.resolve("upkeep.sock"));
        program.start();
        ask = program.operations;
    }

    void restart() throws Exception {
        program.close();
        start();
    }

    /** What the program says to a user of this computer. */
    JsonNode says(String user, String what, String... args) throws Exception {
        var a = args(args);
        var said = ask.answer(user, what, a);
        if (what.equals("hello")) { pins.put(user, a.get("pin")); if (a.containsKey("name")) saidHello.put(user, a.get("name")); }
        return said;
    }

    /** What each account of this computer has for a PIN: whom the house confirms by a key that was made here types it. */
    final Map<String, String> pins = new HashMap<>();
    private final Map<String, String> saidHello = new HashMap<>();

    /** Everybody knows their own account: the one in which they are called so in the house, or asked under that name. */
    private String accountOf(String name) throws Exception {
        for (var e : program.home.settings().people().entrySet()) {
            var known = program.house().list().person(e.getValue(), clock.instant());
            if (known.good() && known.body().name().equals(name)) return e.getKey();
        }
        return saidHello.entrySet().stream().filter(e -> e.getValue().equals(name)).map(Map.Entry::getKey).findFirst().orElse("");
    }

    static Map<String, String> args(String... a) {
        var m = new HashMap<String, String>();
        for (int i = 0; i < a.length; i += 2) m.put(a[i], a[i + 1]);
        return m;
    }

    /** Say a change and sign it, with the PIN or the passphrase. What was said before it was signed. */
    List<String> change(String user, String pinOrPassphrase, String change, String... args) throws Exception {
        var a = args(args);
        a.put("change", change);
        var p = ask.answer(user, "plan", a);
        var said = new ArrayList<String>();
        p.path("says").forEach(s -> said.add(s.asText()));
        var with = args("plan", p.path("plan").asText(), p.path("needs").asText(), pinOrPassphrase);
        if (p.has("theirs")) {
            with.put("account", accountOf(p.path("theirs").asText()));
            with.put("their-pin", pins.get(with.get("account")));
        }
        if (!p.path("needs").asText().equals("nothing")) ask.answer(user, "sign", with);
        return said;
    }

    /**
     * The house confirms somebody by a code that the key of theirs answers, as at the computer that has it. What was said before
     * it was signed; and where no code was needed, what was said then.
     */
    List<String> confirmedBy(org.wyrdsekai.hermod.SigningKey key, String passphrase, String what, String... args) throws Exception {
        var shown = says("sam", what, args);
        if (!shown.has("pairing")) throw new IllegalStateException("no code was shown");
        var code = Pairings.fromTyped(shown.path("typed").asText());
        program.pairings.answer(Pairings.idToType(code), Pairings.toBeConfirmed(code, program.house().list().houseId(), key, Pairings.HERE));
        var p = says("sam", "confirmed", "pairing", shown.path("pairing").asText());
        var said = new ArrayList<String>();
        p.path("says").forEach(s -> said.add(s.asText()));
        says("sam", "sign", "plan", p.path("plan").asText(), "passphrase", passphrase);
        return said;
    }

    /** A house with this machine and sam in it. The 24 words. */
    String makeHouse() throws Exception {
        var words = new ArrayList<String>();
        says("sam", "house-create", "house", "home", "name", "sam", "machine", "desk", "zone", "UTC", "passphrase", PASSPHRASE, "pin", "2468").path("words").forEach(w -> words.add(w.asText()));
        return String.join(" ", words);
    }

    List<String> can(String user, String... args) throws Exception {
        var all = new ArrayList<String>();
        says(user, "can", args).path("lines").forEach(l -> all.add(l.path("text").asText()));
        return all;
    }

    /** What the status says of one card, or "" when it is not shown. */
    String cardOf(String user, String machine) throws Exception {
        for (var m : says(user, "status").path("machines")) {
            if (m.path("name").asText().equals(machine)) for (var o : m.path("offers")) if (o.path("kind").asText().equals("card")) return o.path("state").asText();
        }
        return "";
    }

    @Override public void close() { program.close(); }
}
