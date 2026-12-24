package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What Incus is told, word for word, with a program in its place that writes it down. That the real one makes of these
 * words what they say was tried on a real machine; this pins that they stay the words that were tried.
 */
class WhatMakesTheRoomsIsToldNoMoreThanARoomMayHaveTest {

    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPretend";

    @TempDir Path dir;
    private PretendIncus pretend;
    private Incus incus;

    @BeforeEach
    void inItsPlace() throws IOException {
        Assumptions.assumeTrue(PretendIncus.can());
        pretend = new PretendIncus(dir.resolve("incus"));
        incus = new Incus(dir.resolve("conf"));
    }

    @AfterEach void back() { if (pretend != null) pretend.close(); }

    @Test
    void a_room_is_made_as_somebody_of_its_own_with_limits_at_its_place_and_no_door_is_asked_of_incus() throws Exception {
        incus.make("r1", 2, 4096, "10.77.80.11", false);
        var said = pretend.said().get(0);
        assertThat(said).startsWith("launch hermod-room r1 ")
            .contains("-c limits.cpu=2", "-c limits.memory=4096MiB", "-c limits.processes=4096", "-c security.idmap.isolated=true", "-d eth0,ipv4.address=10.77.80.11")
            .doesNotContain("nvidia", "privileged", "limits.memory.swap"); // the last is refused by Incus where the rooms are, and no room would be made
        incus.make("r2", 2, 4096, "10.77.80.12", true);
        assertThat(pretend.said().get(1)).contains("-c nvidia.runtime=true");

        incus.key("r1", KEY);
        assertThat(pretend.key("r1")).isEqualTo(KEY);
        assertThat(String.join("\n", pretend.said())).as("the key is typed to it, and is no word of a command").doesNotContain("PretendKey");
        assertThat(Rooms.print(incus.itsKey("r1"))).startsWith("SHA256:");

        incus.stop("r2");
        assertThat(incus.rooms()).containsOnlyKeys("r1", "r2");
        assertThat(incus.rooms().get("r1").runs()).isTrue();
        assertThat(incus.rooms().get("r2").runs()).isFalse();
        incus.drop("r2");
        Files.createDirectories(pretend.dir.resolve("rooms").resolve(Incus.BUILDS)); // what rooms begin as is being made: that is no room
        Files.writeString(pretend.dir.resolve("rooms").resolve(Incus.BUILDS).resolve("status"), "Running");
        assertThat(incus.rooms()).containsOnlyKeys("r1");
        // A door of Incus's making could lead to Incus itself, and whoever has that is root on the machine. None is ever asked for.
        assertThat(String.join("\n", pretend.said())).doesNotContain("proxy", "forward", "profile", "network");
    }

    @Test
    void only_the_card_that_is_named_goes_into_a_room_and_taken_out_the_room_is_started_anew() throws Exception {
        incus.make("r1", 2, 4096, "10.77.80.11", true);
        incus.cards("r1", Map.of("cardaa", "GPU-2"));
        assertThat(pretend.said()).contains("config device add r1 cardaa gpu pci=0000:02:00.0");
        assertThat(incus.rooms().get("r1").cards()).containsExactly("cardaa");
        pretend.forget();
        incus.cards("r1", Map.of("cardaa", "GPU-2"));
        assertThat(pretend.said()).as("asked for what it has, nothing is done").containsExactly("list --format json");

        pretend.forget();
        incus.cards("r1", Map.of("cardbb", "GPU-1"));
        assertThat(pretend.said()).containsSubsequence("config device remove r1 cardaa", "stop r1 --force", "start r1", "config device add r1 cardbb gpu pci=0000:01:00.0");
        assertThat(pretend.cards("r1")).containsExactly("0000:01:00.0");

        incus.stop("r1");
        pretend.forget();
        incus.cards("r1", Map.of());
        assertThat(pretend.said()).as("one that does not run is not started for it").contains("config device remove r1 cardbb").noneMatch(s -> s.startsWith("start"));
        assertThatThrownBy(() -> incus.cards("r1", Map.of("cardcc", "GPU-9"))).hasMessageContaining("where that card is in the machine is not known");
        assertThat(pretend.cards("r1")).isEmpty();
    }

    @Test
    void another_incus_than_the_one_that_was_tried_is_not_used_and_what_it_says_when_it_fails_is_kept() throws Exception {
        incus.ready();
        Files.writeString(pretend.dir.resolve("version"), "6.21");
        assertThatThrownBy(incus::ready).hasMessageContaining("made for Incus 6.0.x and 7.0.x and tried with them, and this machine has 6.21");
        for (var tried : List.of("6.0.5", "7.0.2")) { Files.writeString(pretend.dir.resolve("version"), tried); incus.ready(); }
        for (var not : List.of("7.8", "8.0.0", "16.0.1", "unknown")) {
            Files.writeString(pretend.dir.resolve("version"), not);
            assertThatThrownBy(incus::ready).as(not).hasMessageContaining("and this machine has " + not);
        }
        Files.writeString(pretend.dir.resolve("version"), "6.0.5");
        pretend.fails("launch");
        assertThatThrownBy(() -> incus.make("r1", 2, 4096, "10.77.80.11", false)).isInstanceOf(IOException.class).hasMessage("incus launch ended with 1: Error: it was told to fail");
    }
}
