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

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();

    private void install(String found, String answer, String... options) throws IOException {
        var o = new HashMap<String, String>();
        for (int i = 0; i < options.length; i += 2) o.put(options[i], options[i + 1]);
        new Install((command, in) -> {
            ran.add(command);
            if (command.equals("sh -s")) return found;
            throw new IOException("stopped here");
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> { said.add(q); return answer; }, said::add, Map.of()).install(Path.of("/nowhere"), o, "box", false);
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
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> { said.add(q); return "no"; }, said::add, Map.of());
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(), "box", false)).hasMessageContaining("it needs Java 21 or later; one can be brought along: --runtime");
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", "/no/such.zip")), "box", false)).hasMessageContaining("as the zip that its makers give out");
        // It carries messages too, with the message server that its makers build for Windows, which has to have been fetched.
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", "/x.zip", "carry", "10.0.0.9", "server", "/no/such.exe")), "box", false))
            .hasMessage("a machine that carries needs nats-server, and there is none at /no/such.exe: ./scripts/fetch-nats-server.sh windows-amd64");
        assertThatThrownBy(() -> install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", "/x.zip", "carry", "10.0.0.7", "server", "/no/such.exe")), "box", false)).hasMessageContaining("box has no address 10.0.0.7");
        var zip = java.nio.file.Files.createTempFile("runtime", ".zip");
        var server = java.nio.file.Files.createTempFile("nats-server", ".exe");
        try {
            install.install(Path.of("/nowhere"), new HashMap<>(Map.of("runtime", zip.toString())), "box", false);
            assertThat(said.toString()).doesNotContain("a message server");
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
