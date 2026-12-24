package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AMachineIsBroughtUpToDateWithCareTest {

    private static final String WAITING = """
        Reading package lists...
        Inst curl [8.5.0-2ubuntu10.5] (8.5.0-2ubuntu10.6 Ubuntu:24.04/noble-updates [amd64])
        Inst libssl3t64:amd64 [3.0] (3.1 Ubuntu [amd64])
        Inst nvidia-driver-580 [580.1] (580.2 Ubuntu [amd64])
        Inst linux-image-generic [6.8] (6.9 Ubuntu [amd64])
        Inst docker-ce [1] (2 Docker [amd64])
        Conf curl (8.5.0-2ubuntu10.6 Ubuntu:24.04/noble-updates [amd64])
        """;

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private final List<String> asked = new ArrayList<>();
    private String wants = "Inst curl [1] (2)\nInst libssl3t64 [1] (2)\n";
    private int restarts;
    private boolean stubborn;

    private Upkeep upkeep(String answer) {
        return new Upkeep((command, in) -> {
            ran.add(command);
            if (command.startsWith("command -v")) return "/usr/bin/apt-get";
            if (command.contains(" upgrade --with-new-pkgs")) return ran.stream().anyMatch(c -> c.contains("force-confold")) ? "Inst docker-ce [1] (2)\n" : WAITING;
            if (command.startsWith("for p in")) return "== curl\nInst curl [1] (2)\nInst linux-modules-6.9 [1] (2)\n== libssl3t64\nInst libssl3t64 [1] (2)\n";
            if (command.contains("-s -y install --only-upgrade")) return stubborn || command.contains("curl") ? wants : "Inst libssl3t64 [1] (2)\n";
            if (command.contains("systemctl reboot")) { restarts++; throw new IOException("the connection was closed"); }
            if (command.contains("boot_id")) return "boot " + restarts;
            return command.contains("reboot-required") ? "due\n" : "";
        }, (what, args) -> {
            asked.add(what + " " + new java.util.TreeMap<>(args));
            var o = LocalSocket.JSON.createObjectNode();
            if (what.equals("status")) o.putArray("machines").addObject().put("name", "tv").put("there", true);
            return o.put("text", args.containsKey("release") ? "released" : "yours for 2 hours; somebody's work on it has up to 60 seconds to finish, and nothing new begins");
        }, q -> answer, said::add, 0);
    }

    @Test
    void the_kernel_and_drivers_wait_for_somebody() throws Exception {
        upkeep("yes").update("tv", false);
        assertThat(said.toString()).contains("left out, because somebody should be there for them: nvidia-driver-580, linux-image-generic, docker-ce", "2 to bring up to date on tv: curl libssl3t64", "60 seconds to finish", "a restart is due");
        assertThat(ran).filteredOn(c -> c.contains("force-confold")).singleElement().asString().endsWith("install --only-upgrade curl libssl3t64 >/dev/null");
        assertThat(asked).as("its cards are kept free meanwhile, and given back").containsExactly("mine {machine=tv, minutes=120}", "mine {machine=tv, release=yes}");
    }

    @Test
    void what_the_others_want_is_looked_at_too() throws Exception {
        wants += "Inst linux-modules-6.9 [1] (2)\n";
        stubborn = true;
        assertThatThrownBy(() -> upkeep("yes").update("tv", false)).hasMessageContaining("nothing was done");
        assertThat(ran).noneMatch(c -> c.contains("force-confold"));
        stubborn = false;
        upkeep("yes").update("tv", false);
        assertThat(said).contains("left out too, because they want one of those: curl");
        assertThat(ran).filteredOn(c -> c.contains("force-confold")).singleElement().asString().endsWith("install --only-upgrade libssl3t64 >/dev/null");
    }

    @Test
    void nothing_is_done_before_a_yes() throws Exception {
        for (var answer : List.of("", "y", "no")) {
            upkeep(answer).update("tv", true);
            upkeep(answer).restart("tv");
        }
        assertThat(ran).noneMatch(c -> c.contains("force-confold") || c.contains("reboot\"") || c.contains("systemctl reboot"));
        assertThat(asked).isEmpty();
    }

    @Test
    void it_waits_until_a_machine_is_back() throws Exception {
        upkeep("yes").restart("tv");
        assertThat(said).contains("tv goes down", "tv is back");
        assertThat(restarts).isEqualTo(1);
        assertThat(asked).as("'mine' would outlive the restart").contains("mine {machine=tv, release=yes}");
    }

    @Test
    void a_machine_says_what_waits_for_it(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("run"));
        Files.createDirectories(root.resolve("var/lib/apt/lists"));
        assertThat(Updates.here(c -> WAITING, root, Instant.now())).isEqualTo("2 updates, and 3 for which you should be there: nvidia-driver-580, linux-image-generic, docker-ce");
        Files.createFile(root.resolve("run/reboot-required"));
        Files.setLastModifiedTime(root.resolve("var/lib/apt/lists"), FileTime.from(Instant.now().minus(Duration.ofDays(30))));
        assertThat(Updates.here(c -> "Reading package lists...\n", root, Instant.now())).isEqualTo("up to date; a restart is due; it last asked for news 30 days ago");
        assertThat(Updates.here(c -> "", root, Instant.now())).contains("not known");
        assertThat(Updates.here(c -> { throw new IOException(); }, root, Instant.now())).contains("cannot be looked at");
        assertThat(Updates.read("Inst $(reboot) [1]\nInst ../x [1]\nInst a;b [1]\n").none()).as("nothing that comes from there becomes a command").isTrue();
        for (var serious : List.of("nvidia-driver-580", "libnvidia-gl-580", "linux-image-6.8.0-50-generic", "linux-generic", "grub-efi-amd64", "systemd", "libsystemd0", "systemd-sysv", "docker.io", "containerd.io", "zfs-dkms", "openssh-server", "xserver-xorg-video-nvidia-580",
            // what a machine starts from, what its rooms and services run in, and what it is reached by
            "firmware-amd-graphics", "intel-microcode", "amd64-microcode", "initramfs-tools", "initramfs-tools-core", "dracut-core", "cryptsetup-initramfs", "zfsutils-linux", "runc", "podman", "incus", "incus-client",
            "libcudnn8", "tailscale", "network-manager", "netplan.io", "wpasupplicant")) assertThat(Updates.read("Inst " + serious + " [1] (2)").serious()).as(serious).hasSize(1);
        for (var usual : List.of("curl", "firefox", "libc6", "libc-bin", "openssh-client", "util-linux", "linux-tools-common", "python3")) assertThat(Updates.read("Inst " + usual + " [1] (2)").usual()).as(usual).hasSize(1);
        // What is there and would be newer is told from what is not there yet and would come with it, and from what would be taken away.
        var u = Updates.read("Inst curl [8.5] (8.6 Ubuntu:24.04/noble-updates [amd64])\nInst libnew1 (1.0 Ubuntu:24.04/noble-updates [amd64])\nInst linux-image-generic [6.8.0-50.51] (6.8.0-51.52 Ubuntu [amd64])\n"
            + "Inst linux-image-6.8.0-51-generic (6.8.0-51.52 Ubuntu:24.04/noble-updates [amd64])\nInst libc6:i386 [2.39] (2.40 Ubuntu [i386])\nRemv libold1 [1.0]\nConf curl (8.6 Ubuntu:24.04/noble-updates [amd64])\n");
        assertThat(u.usual()).containsExactly("curl", "libnew1", "libc6");
        assertThat(u.serious()).containsExactly("linux-image-generic", "linux-image-6.8.0-51-generic");
        assertThat(u.fresh()).containsExactly("libnew1", "linux-image-6.8.0-51-generic");
        assertThat(u.goes()).containsExactly("libold1");
        assertThat(u.there(false)).as("named are those that are on the machine").containsExactly("curl", "libc6");
        assertThat(u.there(true)).as("a kernel that is not there yet is never named: it comes with the one that is").containsExactly("curl", "libc6", "linux-image-generic");
        assertThat(Updates.read("Inst " + "x".repeat(121) + " [1] (2)").none()).as("a name longer than the helper takes is no name").isTrue();
    }
}
