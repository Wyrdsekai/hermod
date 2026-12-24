package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * At the machine that lends: some devices are never lent, whatever anybody says; some are lent without more; and
 * anything else only where whoever runs the machine said so for that device when they named it, because it may be a
 * scanner, and it may be a fingerprint reader or something else that guards the machine. Never: a keyboard or the like
 * (class 03), a hub (09), wireless such as Bluetooth (e0), through which the machine's own keyboard may go, a reader for
 * smart cards (0b), in which somebody's card may be. Without more: storage, printers, pictures, sound that only plays.
 * A machine that borrows takes none of the first either, whoever says what.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsNeverLentAndWhatOnlyWhenWhoeverRunsTheMachineSaysSoTest {

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachine() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    @Test
    void bluetooth_and_a_reader_for_smart_cards_are_never_lent_nor_taken_whatever_was_said() throws Exception {
        m.plug("3-5", "8087:0026", 0xe0, 0xe0, 0xe0); // the machine's Bluetooth
        m.plug("3-6", "058f:9540", 0, 0x0b);          // a reader for smart cards
        m.plug("3-7", "abcd:0007", 0xef, 0x08, 0xe0); // storage, and wireless in it
        for (var one : List.of(List.of("8087:0026", "wireless, such as Bluetooth (class e0)"), List.of("058f:9540", "a reader for smart cards (class 0b)"), List.of("abcd:0007", "wireless, such as Bluetooth (class e0)"))) {
            var never = "hermod: it is " + one.get(1) + ", and that is never lent";
            assertThat(m.root("add", "thing", "usb", one.get(0), "any").last()).as(one.get(0)).isEqualTo(never);
            assertThat(m.list.resolve("thing")).doesNotExist();
            m.listed("thing", "usb " + one.get(0) + " any");
            assertThat(m.asked("usb-lend thing")).as(one.get(0)).isEqualTo(never);
            Files.delete(m.list.resolve("thing"));
        }
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind") || l.startsWith("modprobe"));

        m.setUpFor("borrow", "any");
        var way = m.way("loan1");
        for (var one : List.of(List.of(0xe0, "wireless, such as Bluetooth (class e0)"), List.of(0x0b, "a reader for smart cards (class 0b)"))) {
            m.arrives(DevicesRig.descriptors(0, 0x08, (Integer) one.get(0)));
            assertThat(m.asked("usb-take " + way + " 3-3.5 any")).isEqualTo("hermod: what arrived says that it is " + one.get(1) + ": it was let go at once, and is not what was lent");
            assertThat(m.letGo("7-1").resolve("authorized")).content().isEqualTo("0\n");
        }
    }

    @Test
    void what_is_of_another_kind_is_lent_only_where_whoever_runs_the_machine_said_so_for_that_device() throws Exception {
        m.plug("3-5", "04b8:0142", 0, 0xff);   // a scanner, as many are: of a kind that only its maker knows
        m.plug("3-6", "0bda:8153", 0, 2, 10);  // a network card that nothing uses here
        for (var one : List.of(List.of("04b8:0142", "of a kind that only its maker knows (class ff)", "3-5"), List.of("0bda:8153", "a modem or a network card (class 02)", "3-6"))) {
            m.ran();
            var only = "hermod: it is " + one.get(1) + ", " + Install.LENT_ONLY_WHEN_SAID;
            assertThat(m.root("add", "thing", "usb", one.get(0)).last()).as(one.get(0)).isEqualTo(only);
            assertThat(m.list.resolve("thing")).doesNotExist();
            m.listed("thing", "usb " + one.get(0));
            assertThat(m.asked("usb-lend thing")).as("written down without it, by hand").isEqualTo(only);
            assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind"));

            assertThat(m.root("add", "thing", "usb", one.get(0), "any").last()).isEqualTo("ok");
            assertThat(m.list.resolve("thing")).as("and what was said is written down beside it").content().isEqualTo("usb " + one.get(0) + " any\n");
            assertThat(m.asked("usb-lend thing")).startsWith(one.get(2) + " ");
            m.asked("usb-back thing");
            Files.delete(m.list.resolve("thing"));
        }
        assertThat(m.root("add", "later", "usb", "abcd:0001", "any").last()).as("one that is not plugged in yet").isEqualTo("ok");
        assertThat(m.list.resolve("later")).content().isEqualTo("usb abcd:0001 any\n");
        for (var no : List.of(List.of("add", "x2", "usb", "abcd:0001", "all"), List.of("add", "x2", "usb", "abcd:0001", "any", "more"))) {
            assertThat(m.root(no.toArray(String[]::new)).last()).isEqualTo("hermod: devices.sh add <name> usb <maker:product> [any]");
        }
        for (var bad : List.of("usb abcd:0001 all", "usb abcd:0001 any more", "usb abcd:0001 ANY")) {
            m.listed("later", bad);
            assertThat(m.asked("usb-lend later")).as(bad).isEqualTo("hermod: what is written here of that device is not understood");
        }
    }

    @Test
    void storage_printers_pictures_and_sound_that_only_plays_are_lent_without_more() throws Exception {
        int port = 10;
        for (int known : new int[]{0x08, 0x07, 0x06, 0x01}) {
            var bus = "3-" + port++;
            var id = String.format("abcd:%04x", port);
            m.plug(bus, id, 0, known);
            assertThat(m.root("add", "thing", "usb", id).last()).as("class %02x", known).isEqualTo("ok");
            assertThat(m.list.resolve("thing")).content().isEqualTo("usb " + id + "\n");
            assertThat(m.asked("usb-lend thing")).startsWith(bus + " ");
            m.asked("usb-back thing");
            Files.delete(m.list.resolve("thing"));
        }
    }
}
