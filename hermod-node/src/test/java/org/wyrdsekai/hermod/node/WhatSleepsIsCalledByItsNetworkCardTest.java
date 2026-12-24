package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WhatSleepsIsCalledByItsNetworkCardTest {

    @Test
    void the_message_is_the_one_that_network_cards_listen_for() throws Exception {
        try (var s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            s.setSoTimeout(5_000);
            Waking.wake(List.of("02:00:5e:10:00:01"), List.of(InetAddress.getLoopbackAddress()), s.getLocalPort());
            var p = new DatagramPacket(new byte[200], 200);
            s.receive(p);
            assertThat(HexFormat.of().formatHex(p.getData(), 0, p.getLength())).isEqualTo("ff".repeat(6) + "02005e100001".repeat(16));
        }
    }

    @Test
    void only_addresses_of_network_cards_are_called_and_they_are_remembered(@TempDir Path dir) throws Exception {
        for (var bad : List.of("", "10.0.0.1", "ff:ff:ff:ff:ff:ff", "02:00:5e:10:00", "02:00:5e:10:00:01,", "$(reboot)")) assertThatThrownBy(() -> Waking.addresses(bad)).as(bad).hasMessageContaining("written like");
        try (var desk = new Trial(dir, new Trial.Shifting())) {
            desk.makeHouse();
            assertThatThrownBy(() -> desk.says("sam", "wake", "machine", "nas")).hasMessageContaining("--card");
            assertThat(desk.says("sam", "wake", "machine", "nas", "card", "02-00-5E-10-00-01").path("text").asText()).startsWith("called from desk");
            assertThat(desk.program.home.settings().wakes()).containsEntry("nas", "02:00:5e:10:00:01");
            assertThat(desk.says("sam", "wake", "machine", "NAS").path("text").asText()).startsWith("called from desk");
        }
    }
}
