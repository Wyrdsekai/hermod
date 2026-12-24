package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Moves a job from one machine to another: a folder with a docker compose file, with what is in the folder and in the
 * volumes that belong to it. It looks at both machines first, says what it will do, and asks. The job is stopped where
 * it was, carried over, and started where it is to be; if it does not come up there, it is taken away there again and
 * started where it was. What is on the first machine is never removed by this: the person does that when they are sure.
 */
final class Moving {

    /** What a job may reach outside its folder without that being carried: things that every machine has of its own. */
    private static final List<String> EVERYWHERE = List.of("/etc/localtime", "/etc/timezone", "/var/run/docker.sock", "/run/docker.sock", "/dev/", "/sys/", "/proc/", "/etc/ssl/certs", "/usr/share/zoneinfo");
    private static final String SAFE = "/[^\\p{Cntrl}'\"\\\\ ]+";

    /** A machine: asked something, and reached for a stream of bytes. */
    record At(String name, Install.Shell shell, List<String> reach) {
        String run(String command) throws IOException { return shell.run(command, new byte[0]); }
    }

    /** Carries what one command writes to what another reads, on another machine or the same. */
    interface Carry { void over(At from, String writes, At to, String reads) throws IOException; }

    private final At from;
    private final At to;
    private final Carry carry;
    private final UnaryOperator<String> type;
    private final Consumer<String> say;
    private final long second;

    Moving(At from, At to, UnaryOperator<String> type, Consumer<String> say) { this(from, to, Moving::pipe, type, say, 1000); }

    Moving(At from, At to, Carry carry, UnaryOperator<String> type, Consumer<String> say, long second) {
        this.from = from;
        this.to = to;
        this.carry = carry;
        this.type = type;
        this.say = say;
        this.second = second;
    }

    private static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    private static JsonNode config(At at, String folder) throws IOException {
        try { return LocalSocket.JSON.readTree(at.run("cd " + q(folder) + " && docker compose config --format json")); }
        catch (IOException e) { throw new IllegalArgumentException("there is no job that docker compose knows in " + folder + " on " + at.name() + ": " + e.getMessage()); }
    }

    /**
     * Move it.
     *
     * @param folder where it is on the first machine
     * @param as     where it is to be on the other; empty for the same place
     */
    void move(String folder, String as) throws IOException {
        var here = folder.replaceFirst("/+$", "");
        var there = as.isEmpty() ? here : as.replaceFirst("/+$", "");
        if (!here.matches(SAFE) || !there.matches(SAFE)) throw new IllegalArgumentException("say the whole path of the folder, without spaces");
        if (from.name().equals(to.name()) && here.equals(there)) throw new IllegalArgumentException("it is there already");

        // ── the job, where it is ──
        var job = config(from, here);
        var outside = new TreeSet<String>();
        var ports = new TreeSet<String>();
        boolean card = false;
        for (var s : job.path("services")) {
            for (var v : s.path("volumes")) {
                var source = v.path("source").asText();
                if (v.path("type").asText().equals("bind") && !source.equals(here) && !source.startsWith(here + "/") && EVERYWHERE.stream().noneMatch(e -> source.equals(e) || e.endsWith("/") && source.startsWith(e))) outside.add(source);
            }
            for (var p : s.path("ports")) if (p.has("published")) ports.add(p.path("published").asText());
            card |= s.path("deploy").path("resources").path("reservations").has("devices") || s.path("runtime").asText().equals("nvidia") || s.has("gpus");
        }
        if (!outside.isEmpty()) throw new IllegalArgumentException("the job uses what lies outside its folder, which this does not carry: " + String.join(", ", outside) + ". Put it into the folder, or move it by hand");
        var volumes = new LinkedHashMap<String, String>(); // by their names in the file
        for (var v : (Iterable<Map.Entry<String, JsonNode>>) job.path("volumes")::fields) {
            if (v.getValue().path("external").asBoolean()) throw new IllegalArgumentException("the job uses the volume '" + v.getKey() + "', which is not its own. Move that by hand");
            volumes.put(v.getKey(), v.getValue().path("name").asText());
        }
        long megabytes = megabytes(from, here);
        var places = new LinkedHashMap<String, String>();
        for (var v : volumes.entrySet()) {
            var place = from.run("docker volume inspect -f '{{.Mountpoint}}' " + q(v.getValue()) + " 2>/dev/null || true").strip();
            if (place.matches(SAFE)) {
                places.put(v.getKey(), place);
                megabytes += megabytes(from, place);
            }
        }

        // ── where it is to be ──
        if (to.run("docker compose version >/dev/null 2>&1 && echo yes || true").isBlank()) throw new IllegalArgumentException(to.name() + " has no docker compose");
        if (!to.run("[ ! -e " + q(there) + " ] || echo there").isBlank()) throw new IllegalArgumentException("there is a " + there + " on " + to.name() + " already");
        var parent = Path.of(there).getParent().toString();
        var room = to.run("df -m " + q(parent) + " 2>/dev/null | awk 'NR==2 {print $4}'").strip();
        if (!room.matches("[0-9]+")) throw new IllegalArgumentException("there is no folder " + parent + " on " + to.name());
        if (Long.parseLong(room) < megabytes * 12 / 10 + 500) throw new IllegalArgumentException("that is " + megabytes + " MB, and " + to.name() + " has " + room + " MB free there");
        boolean same = from.name().equals(to.name());
        var name = job.path("name").asText();
        if (!same) {
            var taken = List.of(to.run("ss -ltnH 2>/dev/null | awk '{print $4}' | sed 's/.*://' | sort -u").split("\\s+"));
            var both = ports.stream().filter(taken::contains).toList();
            if (!both.isEmpty()) throw new IllegalArgumentException("on " + to.name() + " something listens already where the job wants to: port " + String.join(", ", both));
            var a = from.run("uname -m").strip();
            var b = to.run("uname -m").strip();
            if (!a.equals(b)) say.accept("mind: " + from.name() + " has a " + a + " processor and " + to.name() + " a " + b + "; what was built for the one may not run on the other");
        }
        if (card && to.run("command -v nvidia-smi || true").isBlank()) say.accept("mind: the job asks for a graphics card, and " + to.name() + " has no NVIDIA one that this can see");

        say.accept("'" + name + "', " + megabytes + " MB with " + volumes.size() + (volumes.size() == 1 ? " volume" : " volumes") + ", will be stopped on " + from.name() + ", carried to " + to.name() + ":" + there + ", and started there.");
        say.accept("If it does not come up there, it is taken away there again and started on " + from.name() + ". What is on " + from.name() + " stays, stopped, until you remove it.");
        if (!type.apply("Go on? (yes) ").strip().equals("yes")) { say.accept("left as it was"); return; }

        // ── carrying ──
        boolean ran = !from.run("cd " + q(here) + " && docker compose ps -q").isBlank();
        from.run("cd " + q(here) + " && docker compose stop -t 120 2>&1");
        boolean begun = false;
        try {
            carry.over(from, "sudo -n tar -C " + q(here) + " --numeric-owner -cpf - .", to, "sudo -n mkdir -p " + q(there) + " && sudo -n tar -C " + q(there) + " --numeric-owner -xpf -");
            // Only now is it known what the job is called there. One of that name is somebody else's, or the very one that is being moved,
            // and nothing must be done in its name: taking this one away again would take that one's volumes with it.
            var called = config(to, there).path("name").asText();
            if (called.isEmpty() || List.of(to.run("docker compose ls -a -q").split("\\s+")).contains(called)) throw new IOException("there is a job called '" + called + "' on " + to.name() + " already" + (same ? ": the file gives it a fixed name, so it cannot be twice on one machine" : ""));
            begun = true;
            to.run("cd " + q(there) + " && docker compose up --no-start 2>&1"); // fetches or builds what it runs, and makes its volumes
            var theirs = config(to, there).path("volumes");
            for (var v : places.entrySet()) {
                var place = to.run("docker volume inspect -f '{{.Mountpoint}}' " + q(theirs.path(v.getKey()).path("name").asText())).strip();
                if (!place.matches(SAFE)) throw new IOException("the volume '" + v.getKey() + "' was not made on " + to.name());
                carry.over(from, "sudo -n tar -C " + q(v.getValue()) + " --numeric-owner -cpf - .", to, "sudo -n tar -C " + q(place) + " --numeric-owner -xpf -");
            }
            to.run("cd " + q(there) + " && docker compose up -d 2>&1");
            var problem = comesUp(there);
            if (!problem.isEmpty()) throw new IOException(problem);
        } catch (IOException | RuntimeException e) {
            say.accept("it did not come up on " + to.name() + ": " + e.getMessage());
            try { say.accept(to.run("cd " + q(there) + " && docker compose logs --tail 15 2>&1 | tail -n 15 || true").strip()); } catch (IOException gone) { /* then there is nothing to show */ }
            try { // the folder was not there before, so all of it is ours
                if (begun) to.run("cd " + q(there) + " && docker compose down -v --remove-orphans >/dev/null 2>&1 || true");
                to.run("sudo -n rm -rf " + q(there));
            } catch (IOException gone) {
                say.accept("and what was begun there could not be taken away: " + there + " on " + to.name());
            }
            if (ran) from.run("cd " + q(here) + " && docker compose start 2>&1");
            throw new IOException("put back: the job " + (ran ? "runs" : "is") + " on " + from.name() + " as before");
        }
        say.accept("it runs on " + to.name() + " now. On " + from.name() + " it is stopped and still there; when you are sure, there: cd " + here + " && docker compose down -v, and remove the folder");
    }

    private static long megabytes(At at, String folder) throws IOException {
        var said = at.run("sudo -n du -sm " + q(folder) + " | awk '{print $1}'").strip();
        if (!said.matches("[0-9]+")) throw new IOException("the size of " + folder + " on " + at.name() + " could not be told");
        return Long.parseLong(said);
    }

    /** Empty when everything of it runs, or has ended well; otherwise what does not. Asked for a minute. */
    private String comesUp(String there) throws IOException {
        String problem = "";
        for (int i = 0; i < 12; i++) {
            try { Thread.sleep(5 * second); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            var bad = new ArrayList<String>();
            boolean starting = false;
            for (var line : to.run("cd " + q(there) + " && docker compose ps -a --format json").lines().toList()) {
                if (!line.startsWith("{")) continue;
                var c = LocalSocket.JSON.readTree(line);
                var state = c.path("State").asText();
                var health = c.path("Health").asText();
                if (state.equals("running") && !health.equals("unhealthy")) { starting |= health.equals("starting"); continue; }
                if (state.equals("exited") && c.path("ExitCode").asInt() == 0) continue;
                if (state.equals("created") || state.equals("restarting") && i < 3) { starting = true; continue; }
                bad.add(c.path("Service").asText() + " is " + (health.equals("unhealthy") ? "unhealthy" : state));
            }
            problem = String.join(", ", bad);
            if (problem.isEmpty() && !starting && i >= 1) return ""; // twice in a row: one that falls over at once has run for a moment
        }
        return problem.isEmpty() ? "it was still starting after a minute" : problem;
    }

    /** With two programs and a pipe between them: the bytes go through this computer and are kept nowhere. */
    private static void pipe(At from, String writes, At to, String reads) throws IOException {
        var a = new ArrayList<>(from.reach());
        a.add(writes);
        var b = new ArrayList<>(to.reach());
        b.add(reads);
        var both = ProcessBuilder.startPipeline(List.of(new ProcessBuilder(a).redirectError(ProcessBuilder.Redirect.DISCARD), new ProcessBuilder(b).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD)));
        try {
            int wrote = both.get(0).waitFor();
            int read = both.get(1).waitFor();
            if (wrote != 0 || read != 0) throw new IOException("it could not be carried from " + from.name() + " to " + to.name());
        } catch (InterruptedException e) {
            both.forEach(Process::destroy);
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }
}
