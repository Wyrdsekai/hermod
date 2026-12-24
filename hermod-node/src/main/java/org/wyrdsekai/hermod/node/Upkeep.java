package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Bringing a machine up to date and starting it again, from the computer that it was installed from, over SSH like the
 * installing. Fixed commands; it looks first, says what it will do, and asks. Before it begins the machine's cards are
 * kept for the house, so that nobody's work is cut off in the middle.
 */
final class Upkeep {

    private static final long RESTART_SECONDS = 600;

    private final Install.Shell there;
    private final Install.Ask here;
    private final UnaryOperator<String> type;
    private final Consumer<String> say;
    private final long second;

    Upkeep(Install.Shell there, Install.Ask here, UnaryOperator<String> type, Consumer<String> say) { this(there, here, type, say, 1000); }

    /** @param second how long a second is, in milliseconds: a test does not wait */
    Upkeep(Install.Shell there, Install.Ask here, UnaryOperator<String> type, Consumer<String> say, long second) {
        this.there = there;
        this.here = here;
        this.type = type;
        this.say = say;
        this.second = second;
    }

    private String run(String command) throws IOException { return there.run(command, new byte[0]); }

    private Updates look(String packages) throws IOException {
        return Updates.read(run("sudo -n env LC_ALL=C apt-get -s -y " + (packages.isEmpty() ? "upgrade --with-new-pkgs" : "install --only-upgrade " + packages)));
    }

    /**
     * Bring it up to date.
     *
     * @param machine its name
     * @param serious also the kernel, drivers and the like
     */
    void update(String machine, boolean serious) throws IOException {
        if (run("command -v apt-get || true").isBlank()) throw new IllegalArgumentException(machine + " has no apt-get, and this knows no other way");
        say.accept("asking for news of " + machine + "...");
        run("sudo -n env DEBIAN_FRONTEND=noninteractive apt-get -q update");
        var all = look("");
        var now = new ArrayList<>(all.usual());
        if (serious) now.addAll(all.serious());
        if (!serious && !all.serious().isEmpty()) say.accept("left out, because somebody should be there for them: " + String.join(", ", all.serious()) + ". With them: --all");
        if (now.isEmpty()) { say.accept(all.none() ? machine + " is up to date" : "and nothing else waits"); return; }
        if (!serious && !look(String.join(" ", now)).serious().isEmpty()) { // what is asked for may want something that was left out
            var want = wanting(now);
            now.removeAll(want);
            say.accept("left out too, because they want one of those: " + String.join(", ", want));
            if (now.isEmpty() || !look(String.join(" ", now)).serious().isEmpty()) throw new IOException("the rest cannot be told from what was left out, so nothing was done. All of it: --all");
        }
        var names = String.join(" ", now);
        say.accept(now.size() + " to bring up to date on " + machine + ": " + names);
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        quiet(machine);
        try {
            run("sudo -n env DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=l apt-get -y -q --no-remove -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold install --only-upgrade " + names + " >/dev/null");
        } finally {
            released(machine);
        }
        var left = look("");
        say.accept(left.usual().isEmpty() ? machine + " is up to date" + (left.serious().isEmpty() ? "" : ", but for what was left out") : "done, and these are still to come: " + String.join(", ", left.usual()));
        if (!run("[ ! -e /run/reboot-required ] || echo due").isBlank()) say.accept("a restart is due: hermod restart " + machine);
    }

    /** Those of them that would bring something along for which somebody should be there. */
    private List<String> wanting(List<String> names) throws IOException {
        var out = new ArrayList<String>();
        for (var part : run("for p in " + String.join(" ", names) + "; do echo \"== $p\"; sudo -n env LC_ALL=C apt-get -s -y install --only-upgrade $p | grep '^Inst '; done; true").split("(?m)^== ")) {
            var name = part.lines().findFirst().orElse("").strip();
            if (names.contains(name) && !Updates.read(part).serious().isEmpty()) out.add(name);
        }
        return out;
    }

    /** Start it again, and wait until it is back. */
    void restart(String machine) throws IOException {
        if (!type.apply("This ends whatever runs on " + machine + ", also what the house does there. (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }
        quiet(machine);
        released(machine); // "mine" would outlive the restart
        var before = run(BOOT);
        try { run("sudo -n systemctl reboot"); } catch (IOException gone) { /* it goes before it can say so */ }
        say.accept(machine + " goes down");
        long asked = 0;
        for (; asked < RESTART_SECONDS; asked += 5) {
            pause(5);
            try { if (!run(BOOT).equals(before)) break; } catch (IOException notYet) { /* again */ }
        }
        if (asked >= RESTART_SECONDS) throw new IOException(machine + " did not come back in " + RESTART_SECONDS / 60 + " minutes. Somebody has to look at it");
        for (int i = 0; i < 24; i++) {
            for (var m : here.ask("status", Map.of()).path("machines")) if (m.path("name").asText().equalsIgnoreCase(machine) && m.path("there").asBoolean()) { say.accept(machine + " is back"); return; }
            pause(5);
        }
        throw new IOException(machine + " runs again, but hermod on it is not heard: there, journalctl -u hermod");
    }

    /** Another after a restart. The first alone would be the same in a container. */
    private static final String BOOT = "cat /proc/sys/kernel/random/boot_id; stat -c %Y /proc/1";

    /** Nothing new begins on its cards, and what runs gets its time. */
    private void quiet(String machine) throws IOException {
        try {
            var said = here.ask("mine", new HashMap<>(Map.of("machine", machine, "minutes", "120"))).path("text").asText();
            var m = java.util.regex.Pattern.compile("up to ([0-9]+) seconds").matcher(said);
            if (!m.find()) return;
            say.accept("somebody's work there has " + m.group(1) + " seconds to finish");
            pause(Long.parseLong(m.group(1)) + 5);
        } catch (IllegalArgumentException e) {
            say.accept("its cards could not be kept free: " + e.getMessage());
        }
    }

    private void released(String machine) throws IOException {
        try { here.ask("mine", new HashMap<>(Map.of("machine", machine, "release", "yes"))); } catch (IllegalArgumentException e) { /* it was said above */ }
    }

    private void pause(long seconds) {
        try { Thread.sleep(seconds * second); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
