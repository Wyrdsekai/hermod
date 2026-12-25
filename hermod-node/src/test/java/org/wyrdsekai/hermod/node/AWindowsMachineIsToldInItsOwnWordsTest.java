package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A Windows machine serves the page, lends space and carries messages as a Linux one does, and is told so in the words
 * of Windows: its own scripts for its own firewall and its own folders, and never a command that only Linux has. What
 * those scripts do there was tried on a real machine; this pins what they are asked.
 */
class AWindowsMachineIsToldInItsOwnWordsTest {

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private boolean syncthingThere = true;

    /** So often this computer has not heard yet that the other one serves the page, before it has. */
    private int hearsAfter;

    private Install at(boolean windows) {
        return new Install((command, in) -> {
            ran.add(command);
            if (windows && (command.equals("uname -s") || command.equals("sh -s"))) throw new IOException("The term is not recognized");
            if (command.equals("uname -s")) return "Linux\n";
            if (command.endsWith("-Command -") && new String(in, java.nio.charset.StandardCharsets.UTF_8).contains("syncthing.exe")) return syncthingThere ? "yes\r\n" : "no\r\n";
            if (command.endsWith("-Command -")) return "windows\r\n";
            if (command.startsWith("test -x /opt/hermod/syncthing")) return "yes\n";
            if (command.contains("space.ps1")) return "D:\\pool\\hermod-space\r\n";
            if (command.contains("space.sh")) return "/mnt/pool/hermod-space\n";
            if (command.contains("share-space") && command.contains("--not")) return "nothing is lent here any more";
            if (command.contains("share-space")) return "10.0.0.9 4244 lent from now on";
            if (command.contains("serve-page") && command.contains("--not")) return "";
            if (command.contains("serve-page")) return "10.0.0.9 4243 the page for phones is at https://10.0.0.9:4243";
            if (command.contains("firewall.")) return "hermod: 1 rule";
            if (command.contains("page-cert.sh")) return "";
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            if (what.equals("page-heard")) return LocalSocket.JSON.createObjectNode().put("since", 7).put("heard", args.get("since").equals("7") && --hearsAfter < 0);
            if (!what.equals("carriers")) throw new IOException("nobody to ask for " + what);
            var o = LocalSocket.JSON.createObjectNode();
            o.putArray("carriers").addObject().put("name", "box").put("here", false).put("at", "10.0.0.9:4222").put("host", "box");
            return o;
        }, q -> { said.add(q); return "yes"; }, said::add, Map.of());
    }

    private static final String FIREWALL = "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"$env:ProgramFiles\\hermod\\firewall.ps1\" ";

    @Test
    void space_is_set_aside_by_its_own_script_and_opened_in_its_own_firewall() throws Exception {
        at(true).space("box", new HashMap<>(Map.of("in", "D:\\pool\\", "up-to", "2G")));
        assertThat(ran).containsSubsequence(
            "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"$env:ProgramFiles\\hermod\\space.ps1\" 'D:\\pool'",
            "& \"$env:ProgramFiles\\hermod\\hermod.cmd\" share-space --in 'D:\\pool\\hermod-space' --up-to '2G' --at 10.0.0.9",
            FIREWALL + "space 4244 10.0.0.9");
        assertThat(ran).as("nothing that only Linux has").noneMatch(c -> c.contains("sudo") || c.contains("/opt/hermod") || c.contains("--folders"));
        assertThat(said).contains("lent from now on");

        ran.clear();
        at(true).space("box", new HashMap<>(Map.of("not", "yes")));
        assertThat(ran).contains(FIREWALL + "no-space").noneMatch(c -> c.contains("sudo"));

        for (var no : List.of("pool", "\\\\server\\share", "D:pool", "D:\\po\"ol", "/mnt/pool")) {
            assertThatThrownBy(() -> at(true).space("box", new HashMap<>(Map.of("in", no, "up-to", "2G")))).as(no).hasMessage("say the whole path of the folder, such as D:\\pool");
        }
    }

    @Test
    void it_carries_folders_of_peoples_devices_with_the_syncthing_that_was_brought_and_its_own_firewall() throws Exception {
        at(true).space("box", new HashMap<>(Map.of("in", "D:\\pool", "up-to", "2G", "folders", "")));
        assertThat(ran).containsSubsequence(
            "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"$env:ProgramFiles\\hermod\\space.ps1\" 'D:\\pool'",
            "& \"$env:ProgramFiles\\hermod\\hermod.cmd\" share-space --in 'D:\\pool\\hermod-space' --up-to '2G' --at 10.0.0.9 --folders " + Syncthing.PORT,
            FIREWALL + "space 4244 10.0.0.9",
            FIREWALL + "folders " + Syncthing.PORT + " 10.0.0.9");
        assertThat(ran).as("nothing that only Linux has").noneMatch(c -> c.contains("sudo") || c.contains("/opt/hermod") || c.contains("space.sh"));
        assertThat(said).as("nothing holds the service to an amount of memory there").noneMatch(l -> l.contains("1 GB of memory"));

        ran.clear();
        at(true).space("box", new HashMap<>(Map.of("in", "D:\\pool", "up-to", "2G", "folders", "22123")));
        assertThat(ran).contains(FIREWALL + "folders 22123 10.0.0.9");

        // Lent without folders again, or no more at all: the door for devices is closed.
        ran.clear();
        at(true).space("box", new HashMap<>(Map.of("in", "D:\\pool", "up-to", "2G")));
        assertThat(ran).contains(FIREWALL + "no-folders");
        ran.clear();
        at(true).space("box", new HashMap<>(Map.of("not", "yes")));
        assertThat(ran).contains(FIREWALL + "no-space", FIREWALL + "no-folders");

        ran.clear();
        syncthingThere = false;
        assertThatThrownBy(() -> at(true).space("box", new HashMap<>(Map.of("in", "D:\\pool", "up-to", "2G", "folders", ""))))
            .hasMessage("there is no Syncthing on that machine to carry folders. Fetch it here, and install once more: ./scripts/fetch-syncthing.sh windows-amd64, then hermod install box");
        assertThat(ran).as("and nothing was set aside or opened for it").noneMatch(c -> c.contains("space.ps1") || c.contains("firewall"));
    }

    @Test
    void the_page_is_served_and_opened_and_closed_in_its_own_firewall() throws Exception {
        at(true).page("box", new HashMap<>());
        assertThat(ran).containsSubsequence("& \"$env:ProgramFiles\\hermod\\hermod.cmd\" serve-page --at 10.0.0.9", FIREWALL + "page 4243 10.0.0.9");
        assertThat(said).contains("the page for phones is at https://10.0.0.9:4243. Now: hermod phone add");
        ran.clear();
        at(true).page("box", new HashMap<>(Map.of("not", "yes")));
        assertThat(ran).contains(FIREWALL + "no-page").noneMatch(c -> c.contains("sudo") || c.contains("page-cert"));
        assertThatThrownBy(() -> at(true).page("box", new HashMap<>(Map.of("tailscale", "yes")))).hasMessageContaining("--tailscale is for a Linux machine");
    }

    /** The machine with the page begins anew for it. Where it carries the messages, this computer lost its connection, and 'hermod phone add' would find no page. */
    @Test
    void phone_add_is_named_only_once_this_computer_has_heard_of_the_page() throws Exception {
        Install.pageSteps = 1;
        try {
            hearsAfter = 5;
            at(false).page("box", new HashMap<>());
            assertThat(hearsAfter).as("it was asked until it had").isEqualTo(-1);
            assertThat(said).last().isEqualTo("the page for phones is at https://10.0.0.9:4243. Now: hermod phone add");
            hearsAfter = 1000;
            at(false).page("box", new HashMap<>());
            assertThat(said).last().isEqualTo("the page for phones is at https://10.0.0.9:4243. This computer has not heard of it from there yet. In a minute: hermod phone add");
        } finally { Install.pageSteps = 300; }
    }

    @Test
    void a_linux_machine_is_told_as_before() throws Exception {
        at(false).space("box", new HashMap<>(Map.of("in", "/mnt/pool", "up-to", "2G")));
        assertThat(ran).containsSubsequence("sudo -n sh /opt/hermod/space.sh '/mnt/pool'", "sudo -n sh /opt/hermod/firewall.sh space 4244 10.0.0.9", "sudo -n sh /opt/hermod/firewall.sh no-folders");
        assertThat(ran).noneMatch(c -> c.contains("powershell"));
        ran.clear();
        at(false).page("box", new HashMap<>());
        assertThat(ran).contains("sudo -n sh /opt/hermod/firewall.sh page 4243 10.0.0.9");
    }

    /** The PowerShell that every Windows has, 5.1, reads such a file in the code page of the machine and not as UTF-8: a letter of another kind is something else there, a quotation mark for example. */
    @Test
    void its_scripts_are_written_in_plain_letters() throws Exception {
        for (var part : Install.FOR_WINDOWS) for (var line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("src/main/dist", part))) assertThat(line).as(part).matches("\\p{ASCII}*");
    }

    /** One that an earlier run left behind would go on with what it was last told, and hold the port for devices. */
    @Test
    void a_syncthing_that_was_left_over_is_known_there_by_which_program_it_is() {
        var program = java.nio.file.Path.of("C:", "Program Files", "hermod", "syncthing.exe");
        var keys = java.nio.file.Path.of("C:", "ProgramData", "hermod", "lib", "folders");
        record Told(java.util.Optional<String> command, java.util.Optional<String> commandLine) implements ProcessHandle.Info {
            @Override public java.util.Optional<String[]> arguments() { return java.util.Optional.empty(); }
            @Override public java.util.Optional<java.time.Instant> startInstant() { return java.util.Optional.empty(); }
            @Override public java.util.Optional<java.time.Duration> totalCpuDuration() { return java.util.Optional.empty(); }
            @Override public java.util.Optional<String> user() { return java.util.Optional.empty(); }
        }
        // Linux says the words it was started with: the program and the place of its keys are both in them.
        assertThat(Syncthing.isOurs(new Told(java.util.Optional.of(program.toString()), java.util.Optional.of(program + " serve --config " + keys + " --data D")), program, keys)).isTrue();
        assertThat(Syncthing.isOurs(new Told(java.util.Optional.of(program.toString()), java.util.Optional.of(program + " serve --config somewhere-else")), program, keys)).isFalse();
        // Windows says only which program it is.
        assertThat(Syncthing.isOurs(new Told(java.util.Optional.of(program.toString()), java.util.Optional.empty()), program, keys)).isTrue();
        assertThat(Syncthing.isOurs(new Told(java.util.Optional.of(java.nio.file.Path.of("C:", "Users", "kim", "syncthing.exe").toString()), java.util.Optional.empty()), program, keys)).as("somebody's own Syncthing is left alone").isFalse();
        assertThat(Syncthing.isOurs(new Told(java.util.Optional.empty(), java.util.Optional.empty()), program, keys)).isFalse();
    }
}
