package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What carries a USB device hands the helper as root a verb and names and numbers, and nothing that came from another
 * machine but a bus id that is one. Which kinds are taken at the borrowing machine is what the person who borrows
 * allowed there. What the helper answers is taken only as it may be; anything else is a refusal, and nothing that it
 * said is passed on as something else.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatCarriesAUsbDeviceHandsTheHelperOnlyNamesAndPassesNothingOnTest {

    private final List<String> asked = new ArrayList<>();
    private String answer = "ok";
    private static final Home.SharedDevice READER = new Home.SharedDevice("reader", "usb", "1234:0204", "10.0.0.5", 22900);
    private static final Path WAY = Path.of("/var/lib/hermod/borrowing/loan4242/way");

    private UsbCarrier carrier() { return new UsbCarrier(line -> { asked.add(line); return answer; }); }

    @Test
    void it_lends_by_the_name_and_the_device_is_handed_over_at_the_helpers_socket_for_one_connection() throws Exception {
        answer = "3-3.5 /run/hermod-devices/usbipd.sock";
        var lent = carrier().lend(READER);
        assertThat(asked).containsExactly("usb-lend reader");
        assertThat(lent.socket()).isEqualTo(Path.of("/run/hermod-devices/usbipd.sock"));
        assertThat(lent.port()).as("at no port of the machine").isZero();
        assertThat(lent.once()).as("usbip speaks over one connection, which the kernel takes over").isTrue();
        assertThat(lent.told()).isEqualTo(Map.of("busid", "3-3.5"));

        answer = "ok";
        carrier().takeBack(READER);
        carrier().leftOver(READER);
        assertThat(asked).containsExactly("usb-lend reader", "usb-back reader", "usb-back reader");
    }

    @Test
    void at_the_borrowing_machine_it_takes_known_kinds_unless_the_person_allowed_any_and_lets_go_by_the_way_of_the_loan() throws Exception {
        answer = "7-1";
        carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of());
        carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of("any", ""));
        answer = "ok";
        carrier().giveUp("usb:reader", WAY);
        assertThat(asked).containsExactly("usb-take " + WAY + " 3-3.5 known", "usb-take " + WAY + " 3-3.5 any", "usb-give " + WAY);
    }

    @Test
    void what_the_other_machine_said_goes_to_the_helper_only_as_a_bus_id_that_is_one() {
        answer = "7-1";
        for (var no : List.of("3-3.5 known", "3-3.5;reboot", "../x", "", "3", "3-3.5\nusb-lend reader", "$(reboot)")) {
            assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("busid", no), Map.of("any", ""))).as(no).hasMessage("the machine that lends it did not say which device it is");
        }
        assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("bus", "3-3.5"), Map.of())).hasMessage("the machine that lends it did not say which device it is");
        // What the other machine said of what is taken is not heard: only what the person allowed here.
        asked.clear();
        try { carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5", "any", ""), Map.of()); } catch (IOException e) { throw new AssertionError(e); }
        assertThat(asked).containsExactly("usb-take " + WAY + " 3-3.5 known");
        for (var no : List.of(Path.of("/var/lib/hermod/borrowing/loan 1/way"), Path.of("relative/way"), Path.of("/var/lib/hermod/borrowing/loan;1/way"))) {
            assertThatThrownBy(() -> carrier().borrow("usb:reader", no, Map.of("busid", "3-3.5"), Map.of())).as(no.toString()).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void a_refusal_of_the_helper_is_one_in_its_own_words_and_one_that_only_wants_the_borrowers_word_is_known_as_such() {
        answer = "hermod: what arrived says that it is a keyboard, a mouse or the like (class 03): it was let go at once, and is not what was lent";
        assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of())).isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("what arrived says that it is a keyboard, a mouse or the like (class 03): it was let go at once, and is not what was lent");
        answer = "hermod: what arrived says that it is of a kind that only its maker knows (class ff), " + UsbCarrier.ONLY_WHEN_SAID;
        assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of())).isInstanceOf(UsbCarrier.OnlyWhenSaid.class);
        answer = "hermod: a device of any kind " + UsbCarrier.ONLY_WHERE_SET_UP;
        assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of("any", ""))).isInstanceOf(UsbCarrier.NotSetUpForIt.class)
            .hasMessage("a device of any kind " + UsbCarrier.ONLY_WHERE_SET_UP);
        answer = "hermod: what arrived says that it is a modem or a network card (class 02), which " + UsbCarrier.ONLY_WHERE_SET_UP;
        assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of())).isInstanceOf(UsbCarrier.NotSetUpForIt.class);
        answer = "hermod: it is a keyboard, a mouse or the like (class 03), and that is never lent";
        assertThatThrownBy(() -> carrier().lend(READER)).hasMessage("it is a keyboard, a mouse or the like (class 03), and that is never lent");
        assertThatThrownBy(() -> carrier().takeBack(READER)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> carrier().giveUp("usb:reader", WAY)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void a_strange_answer_is_a_refusal_and_nothing_of_it_is_passed_on() {
        var strange = "the helper for devices answered something else than it was asked";
        for (var said : List.of("", "3-3.5", "3-3.5 run/usbipd.sock", "3-3.5 /run/x;reboot", "3-3.5 /run/x extra", "x-y /run/hermod-devices/usbipd.sock", "ok")) {
            answer = said;
            assertThatThrownBy(() -> carrier().lend(READER)).as("'%s'", said).isInstanceOf(IOException.class).hasMessage(strange);
        }
        for (var said : List.of("", "ok", "7-1 extra", "yes", "7-1;reboot")) {
            answer = said;
            assertThatThrownBy(() -> carrier().borrow("usb:reader", WAY, Map.of("busid", "3-3.5"), Map.of())).as("'%s'", said).isInstanceOf(IOException.class).hasMessage(strange);
        }
        for (var said : List.of("", "7-1", "OK", "ok please")) {
            answer = said;
            assertThatThrownBy(() -> carrier().giveUp("usb:reader", WAY)).as("'%s'", said).hasMessage(strange);
            assertThatThrownBy(() -> carrier().takeBack(READER)).as("'%s'", said).hasMessage(strange);
        }
        // Words that are no sentence are not handed on as one.
        for (var said : List.of("hermod: ", "hermod: " + "x".repeat(301), "hermod: a\u001b[2Jb", "hermod: ä")) {
            answer = said;
            assertThatThrownBy(() -> carrier().lend(READER)).isInstanceOf(IOException.class).hasMessage(strange);
        }
    }

    @Test
    void a_name_that_is_not_one_never_reaches_the_helper() {
        for (var no : List.of("Reader", "a b", "../x", "rooms", "r")) {
            assertThatThrownBy(() -> carrier().lend(new Home.SharedDevice(no, "usb", "1234:0204", "10.0.0.5", 22900))).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(asked).isEmpty();
    }

    @Test
    void the_service_waits_for_the_helper_longer_than_the_helper_can_take_and_no_longer_than_a_carrier_may() throws Exception {
        // Were it shorter, a loan would be counted as failed here while the helper still lets the device in.
        var script = java.nio.file.Files.readString(DevicesRig.SCRIPT);
        var at = java.util.regex.Pattern.compile("patience=\\$\\{HERMOD_PATIENCE:-([0-9]+)}").matcher(script);
        assertThat(at.find()).isTrue();
        int atWork = Integer.parseInt(at.group(1));
        assertThat(script).as("and what it lets go of after that is waited for no longer than this").contains("timeout 5 \"$systemctl\" stop \"$unit.service\"");
        assertThat(DevicesHelper.PATIENCE.toSeconds()).isGreaterThanOrEqualTo(atWork + 5 + 2).isLessThan(30);
    }

    @Test
    void the_helper_on_a_machine_that_was_not_set_up_says_so_and_takes_only_what_could_be_meant_for_it(@org.junit.jupiter.api.io.TempDir Path dir) {
        var none = DevicesHelper.bySocket(dir.resolve("hermod-devices.sock"));
        assertThatThrownBy(() -> none.ask("usb-back reader")).hasMessage(DevicesHelper.NOT_SET_UP);
        for (var no : List.of("usb-back reader\nusb-lend pad", "usb-back $(reboot)", "usb-back reader;x", "x".repeat(1001))) {
            assertThatThrownBy(() -> none.ask(no)).hasMessage("that is not for the helper");
        }
    }
}
