package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What is done on a real machine is rehearsed with whole ones in containers. Here: nothing is, before somebody says yes. */
class InstallingLooksFirstAndAsksTest {

    private static final String GOOD = """
        system=Linux
        processor=x86_64
        name=box
        user=sam
        service=systemd
        java=25
        root=yes
        firewall=active
        addresses=eth0:10.0.0.7/24 wlan0:10.0.1.7/24
        free=9000
        card=0, NVIDIA RTX A6000, 49140 MiB
        computes=0 llama-server
        """;

    /** What was fetched on the computer that runs the tests has no say in them. */
    private static final Path NOTHING_FETCHED = Path.of("/no/such/cache");

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    private void install(String found, String answer, String... options) throws IOException {
        var o = new HashMap<String, String>();
        for (int i = 0; i < options.length; i += 2) o.put(options[i], options[i + 1]);
        new Install((command, in) -> {
            ran.add(command);
            if (command.equals("sh -s")) return found;
            throw new IOException("stopped here");
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> { said.add(q); return answer; }, said::add, Map.of(), NOTHING_FETCHED).install(Path.of("/nowhere"), o, "box", false);
    }

    @Test
    void whoever_does_not_say_yes_has_changed_nothing() throws Exception {
        for (var answer : List.of("", "no", "y", "Yes please")) {
            ran.clear();
            install(GOOD, answer);
            assertThat(ran).as(answer).containsExactly("sh -s");
        }
        assertThat(said.toString()).contains("'llama-server' computes on card 0", "/opt/hermod, /etc/hermod, /var/lib/hermod", "'hermod uninstall box' takes all of it away", "left as it was");
        ran.clear();
        assertThatThrownBy(() -> install(GOOD, "yes")).hasMessage("stopped here");
        assertThat(ran).containsExactly("sh -s", "mktemp -d");
    }

    /** The machine goes on without whoever asked: that is said whatever SSH ended with, and only where the script did not end itself. */
    @Test
    void where_the_connection_is_lost_in_the_middle_it_is_said_that_the_machine_goes_on_by_itself() throws Exception {
        for (var lost : List.of("client_loop: send disconnect: Broken pipe", "Timeout, server box not responding.", "ssh ended with 255", "ssh ended with 137", "ssh ended with 1", "something that nobody foresaw")) {
            var after = new ArrayList<String>();
            assertThatThrownBy(() -> ends(null, lost, after)).as(lost).hasMessageStartingWith("the connection to box was lost (" + lost.replaceFirst("[.]$", "") + "). What was begun there goes on by itself")
                .hasMessageContaining("say the same command again in a minute or two: it first says how this one ended");
            assertThat(after).as("what the machine still reads is not taken away under it").isEmpty();
        }
        // It went before the script began: then nothing goes on there.
        assertThatThrownBy(() -> new Install((command, in) -> { if (command.startsWith("tar ")) throw new IOException("ssh ended with 137"); return command.equals("sh -s") ? GOOD : command.equals("mktemp -d") ? "/tmp/came" : ""; },
            (what, args) -> { throw new IOException("nobody to ask"); }, q -> "yes", l -> {}, Map.of(), NOTHING_FETCHED).install(emptyDist(), new HashMap<>(), "box", true)).hasMessage("hermod could not be copied to box, and nothing was changed there: ssh ended with 137");
        // The script ended by itself, well or not: its own words, whatever they are, and no more is said than they say.
        for (var its : List.of("the service does not start", "Connection to box closed by remote host.")) {
            var after = new ArrayList<String>();
            assertThatThrownBy(() -> endsWith("a line of the log\nhermod: " + its + "\nended=1\n", null, after)).hasMessage(its);
            assertThat(after).contains("says a line of the log", Install.HEARD.replace("@", "/tmp/came"));
        }
        var after = new ArrayList<String>();
        endsWith("hermod: runs on box\nended=0\n", null, after);
        assertThat(after).contains("says hermod: runs on box", Install.HEARD.replace("@", "/tmp/came")).noneMatch(l -> l.contains("ended="));
    }

    private static void ends(String says, String how, List<String> after) throws IOException { endsWith(says, new IOException(how), after); }

    private static void endsWith(String says, IOException how, List<String> after) throws IOException {
        var began = new boolean[1];
        new Install((command, in) -> {
            if (command.equals("sh -s")) return GOOD;
            if (command.equals("mktemp -d")) return "/tmp/came";
            if (began[0]) after.add(command);
            if (!command.startsWith("sudo -n sh /tmp/came/install.sh")) return "";
            began[0] = true;
            if (how != null) throw how;
            return says;
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> "yes", l -> { if (began[0]) after.add("says " + l); }, Map.of(), NOTHING_FETCHED).install(emptyDist(), new HashMap<>(), "box", true);
    }

    /** What is there now answers 'status'; whatever else it does when it is asked something, the install ends by the clock. */
    @Test
    void a_hermod_that_hangs_afterwards_is_not_waited_for() throws Exception {
        for (var hangs : List.of("share 0", "keys ", "nothing")) {
            var lines = new ArrayList<String>();
            var waited = new ArrayList<Integer>();
            Install.Shell there = new Install.Shell() {
                @Override public String run(String command, byte[] in) { return command.equals("sh -s") ? GOOD : command.equals("mktemp -d") ? "/tmp/came" : command.contains("/install.sh ") ? "hermod: runs on box\nended=0\n" : ""; }
                @Override public String run(String command, byte[] in, int seconds) throws IOException {
                    waited.add(seconds);
                    if (command.contains("/hermod " + hangs)) throw new Install.NoAnswer("no answer");
                    return command.contains("/hermod keys ") ? "{\"house\":\"another\",\"key\":\"k\"}" : run(command, in);
                }
            };
            Install.Ask here = (what, args) -> LocalSocket.JSON.readTree("{\"house\":\"ours\"}");
            assertThatThrownBy(() -> new Install(there, here, q -> "yes", lines::add, Map.of(), NOTHING_FETCHED).install(emptyDist(), new HashMap<>(Map.of("share", "0")), "box", false)).as(hangs)
                .hasMessage(hangs.equals("keys ") ? "hermod is on box, and it did not answer within 120 seconds when it was asked about the house. The same command again goes on from here" : "box belongs to another house");
            assertThat(waited).as("the look, the card, the keys").hasSize(3).allMatch(s -> s > 0 && s <= 180);
            if (hangs.equals("share 0")) assertThat(lines).contains("the hermod there did not answer to 'hermod share 0' within 120 seconds, and the install goes on without that. Say it there again");
        }
    }

    @Test
    void what_is_asked_for_so_many_seconds_ends_then_also_where_something_of_it_is_left() {
        long began = System.nanoTime();
        assertThatThrownBy(() -> Install.local().run("sleep 30 & sleep 30", new byte[0], 1)).isInstanceOf(Install.NoAnswer.class).hasMessage("no answer within 1 seconds");
        assertThat((System.nanoTime() - began) / 1_000_000_000).isLessThan(10);
        assertThatThrownBy(() -> Install.local().run("echo why >&2; exit 3", new byte[0], 5)).hasMessage("why");
        // What SSH writes of itself on every connection is not why, and a lost connection is said by its number alone.
        var wrote = "** WARNING: connection is not using a post-quantum key exchange algorithm.\r\n** The server may need to be upgraded.\r\n";
        assertThat(new Install.WentWrong("ssh", 137, wrote)).hasMessage("ssh ended with 137");
        assertThat(new Install.WentWrong("ssh", 1, wrote + "hermod: no room\n")).hasMessage("no room");
        for (var how : List.of(wrote, wrote + "client_loop: send disconnect: Broken pipe", "")) {
            assertThatThrownBy(() -> endsWith(null, new Install.WentWrong("ssh", 255, how), new ArrayList<>())).hasMessageStartingWith("the connection to box was lost (ssh ended with 255). What was begun there goes on by itself: ").message().doesNotContain("WARNING", "client_loop");
        }
    }

    private static Path emptyDist() throws IOException {
        var dist = java.nio.file.Files.createTempDirectory("dist");
        dist.toFile().deleteOnExit();
        for (var p : Install.PARTS) java.nio.file.Files.writeString(dist.resolve(p), "").toFile().deleteOnExit();
        for (var d : List.of("bin", "lib")) java.nio.file.Files.createDirectory(dist.resolve(d)).toFile().deleteOnExit();
        return dist;
    }

    @Test
    void a_machine_that_will_not_do_is_told_why_and_not_asked_about() {
        var why = Map.of("system=FreeBSD", "not a Linux machine, a Mac or Windows", "processor=riscv64", "processor", "service=", "no systemd", "java=17", "Java 21", "java=", "Java 21", "root=", "asks for a password", "free=50", "200 MB");
        why.forEach((line, says) -> {
            var changed = GOOD.lines().map(l -> l.startsWith(line.substring(0, line.indexOf('=') + 1)) ? line : l).reduce("", (a, b) -> a + b + "\n");
            assertThatThrownBy(() -> install(changed, "yes")).as(line).hasMessageContaining(says).hasMessageContaining("not on box");
        });
        assertThat(ran).allMatch("sh -s"::equals);
        assertThat(said).noneMatch(s -> s.startsWith("Go on?"));
    }

    @Test
    void a_mac_is_a_machine_like_another_but_carries_nothing() throws Exception {
        var mac = "system=Darwin\nprocessor=arm64\nname=Sams-Mac-mini\nuser=sam\nservice=launchd\njava=25\nroot=yes\naddresses=en0:10.0.0.9/\nfree=9000\ncard=0, Apple M4, 16384 MiB of the machine's\n";
        install(mac, "no");
        assertThat(said.toString()).contains("/var/lib/hermod-run", "a user _hermod", "'hermod uninstall box' takes all of it away");
        assertThat(ran).containsExactly("sh -s");
        assertThatThrownBy(() -> install(mac, "yes", "carry", "10.0.0.9")).hasMessageContaining("a Mac does not carry messages");
    }

    @Test
    void a_windows_machine_is_asked_in_its_own_way_and_may_bring_its_java_along() throws Exception {
        var windows = "system=Windows\nprocessor=x86_64\nname=box\nuser=sam\nservice=tasks\nroot=yes\naddresses=Ethernet:10.0.0.9/\nfree=9000\n";
        var asked = new ArrayList<String>();
        var install = new Install((command, in) -> {
            asked.add(command);
            if (command.equals("sh -s")) throw new IOException("sh: The term 'sh' is not recognized");
            if (command.startsWith("powershell") && new String(in).contains("line system Windows")) return windows;
            throw new IOException("stopped here");
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> { said.add(q); return "no"; }, said::add, Map.of(), NOTHING_FETCHED);
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(), "box", false)).hasMessageContaining("it needs Java 21 or later, and hermod can bring its own: ./scripts/fetch-java.sh windows-amd64, then this once more");
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", "/no/such.zip")), "box", false)).hasMessageContaining("as the zip that its makers give out; or say none, for the Java that the machine has. /no/such.zip is neither");
        var zip = java.nio.file.Files.createTempFile("runtime", ".zip");
        try (var in = new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(zip))) {
            in.putNextEntry(new java.util.zip.ZipEntry("jdk/bin/java.exe"));
            in.write(new byte[3_000_000]);
        }
        // It carries messages too, with the message server that its makers build for Windows, which has to have been fetched.
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", zip.toString(), "carry", "10.0.0.9", "server", "/no/such.exe")), "box", false))
            .hasMessage("a machine that carries needs nats-server, and there is none at /no/such.exe: ./scripts/fetch-nats-server.sh windows-amd64");
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", zip.toString(), "carry", "10.0.0.7", "server", "/no/such.exe")), "box", false)).hasMessageContaining("box has no address 10.0.0.7");
        var server = java.nio.file.Files.createTempFile("nats-server", ".exe");
        try {
            install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", zip.toString())), "box", false);
            assertThat(said.toString()).doesNotContain("a message server").contains("with a Java of its own in Program Files\\hermod\\runtime, for hermod alone, about 3 MB");
            install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", zip.toString(), "carry", "10.0.0.9", "server", server.toString())), "box", false);
            assertThat(said.toString()).contains("a message server for the house at 10.0.0.9:4222, with a rule for it in the firewall of Windows, and one for each other carrier");
        } finally {
            java.nio.file.Files.delete(zip);
            java.nio.file.Files.delete(server);
        }
        assertThat(said.toString()).contains("Program Files\\hermod, ProgramData\\hermod, a task named hermod that runs as the local service", "left as it was");
        assertThat(asked).as("nothing but looking").allMatch(c -> c.equals("sh -s") || c.startsWith("powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command -"));
    }

    @Test
    void a_carrier_carries_at_an_address_that_it_has_and_that_is_free() {
        assertThatThrownBy(() -> install(GOOD, "yes", "carry", "10.0.0.8")).hasMessage("box has no address 10.0.0.8");
        assertThatThrownBy(() -> install(GOOD, "yes", "carry", "box.home")).hasMessageContaining("say at which of its addresses");
        assertThatThrownBy(() -> install(GOOD + "taken=0.0.0.0:4222\n", "yes", "carry", "10.0.0.7")).hasMessageContaining("somebody listens on 0.0.0.0:4222");
        assertThatThrownBy(() -> install(GOOD, "yes", "carry", "10.0.0.7", "server", "/no/such/server")).hasMessageContaining("fetch-nats-server.sh");
    }

    @Test
    void what_is_typed_never_becomes_a_command_there() {
        assertThatThrownBy(() -> install(GOOD, "yes", "cores", "0; reboot")).hasMessageContaining("processors are written like");
        assertThatThrownBy(() -> install(GOOD, "yes", "share", "0 --not")).hasMessageContaining("by their number");
        for (var host : List.of("-oProxyCommand=x", "a b", "$(reboot)", "a;b", "")) assertThatThrownBy(() -> Install.ssh(host)).as(host).hasMessageContaining("not a name for ssh");
    }
}
