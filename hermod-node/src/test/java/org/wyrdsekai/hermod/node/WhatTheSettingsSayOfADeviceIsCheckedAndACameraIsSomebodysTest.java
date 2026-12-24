package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a machine lends is checked by one rule, when somebody says it and when the program reads its settings, which
 * may have been written by hand: a name and a sort by their rules, how the device is found by its sort, an address of
 * version 4 of another machine's reach, a port of those for devices, and none of it twice. What does not hold is not
 * offered, and the log says only that something in the settings was not understood. A camera and a microphone are
 * somebody's: without whose they are neither is lent, each person has one of each on a machine, and one is one person's.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatTheSettingsSayOfADeviceIsCheckedAndACameraIsSomebodysTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void aMachineThatLendsAReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.desk.change("sam", Trial.PASSPHRASE, "confirm", "person", "Kim"); // or no camera could be theirs
        if (d.desk.says("sam", "people").toString().contains("Lee")) d.desk.change("sam", Trial.PASSPHRASE, "confirm", "person", "Lee");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private String share(String... more) throws Exception {
        var a = new java.util.ArrayList<>(List.of(more));
        boolean persons = a.contains("whose") || a.contains("camera") || a.contains("microphone") || a.contains("port"); // which root alone sets up, or says
        if (!persons) a.addAll(List.of("pin", "2468"));
        return d.desk.says(persons ? "root" : "sam", "share-device", a.toArray(String[]::new)).path("text").asText();
    }

    private Home.SharedDevice shared(String name) { return d.desk.program.devices().settings().stream().filter(x -> x.name().equals(name)).findFirst().orElseThrow(); }

    @Test
    void a_camera_or_a_microphone_is_lent_only_as_one_persons_own() throws Exception {
        for (var s : List.of(List.of("camera", SenseDesk.CAMERA), List.of("microphone", SenseDesk.MICROPHONE))) {
            assertThatThrownBy(() -> share("name", "eye", "sort", s.get(0), "which", s.get(1), "at", "10.0.0.5")).as(s.get(0)).hasMessage("a camera or a microphone is somebody's own: say whose, with --whose");
            assertThatThrownBy(() -> share("name", "eye", "sort", s.get(0), "which", s.get(1), "at", "10.0.0.5", "whose", "Nobody")).as(s.get(0)).hasMessageStartingWith("there is no person 'Nobody'");
        }
        d.desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        assertThatThrownBy(() -> share("name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "at", "10.0.0.5", "whose", "library")).hasMessage("a camera or a microphone is a person's, and library is a program");
        for (var no : List.of("", "video0", "hw:Webcam,0", "pci-1/046d:0825/ABC123", "pci-1/046d:0825//0", "pci-1/-/a b/0", "pci-1/046d:0825/$(x)/0", "/046d:0825/ABC123/0", SenseDesk.CAMERA + ";x")) {
            for (var sort : List.of("camera", "microphone")) assertThatThrownBy(() -> share("name", "eye", "sort", sort, "which", no, "at", "10.0.0.5", "whose", "Kim")).as(no).hasMessageStartingWith("a " + sort + " is known by what it is");
        }
        assertThatThrownBy(() -> share("name", "paper", "sort", "printer", "which", "queue_1", "at", "10.0.0.5", "whose", "Kim")).hasMessage("only a camera or a microphone is one person's own");
        assertThat(d.desk.program.devices().settings()).extracting(Home.SharedDevice::name).containsExactly("reader");
        assertThat(share("name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "at", "10.0.0.5", "whose", "Kim")).isEqualTo("eye is Kim's camera from now on, and given by nobody else: hermod allow <who> desk/eye");
        assertThatThrownBy(() -> share("name", "door", "sort", "camera", "which", SenseDesk.OTHER_CAMERA, "at", "10.0.0.5", "whose", "Kim")).hasMessage("one camera for each person on a machine: theirs is eye here; stop that first");
        assertThatThrownBy(() -> share("name", "door", "sort", "camera", "which", SenseDesk.CAMERA, "at", "10.0.0.5", "whose", "Lee")).as("nor is one camera two people's").hasMessage("that camera is lent already, under the name eye; stop that first");
        share("name", "door", "sort", "camera", "which", SenseDesk.OTHER_CAMERA, "at", "10.0.0.5", "whose", "Lee");
        share("name", "ear", "sort", "microphone", "which", SenseDesk.MICROPHONE, "at", "10.0.0.5", "whose", "Kim");
        assertThat(d.desk.program.devices().settings()).extracting(Home.SharedDevice::name).containsExactly("reader", "eye", "door", "ear");
    }

    @Test
    void what_stands_for_a_camera_says_nothing_and_stays_until_it_is_another_camera_or_anothers() throws Exception {
        share("name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "at", "10.0.0.5", "whose", "Kim");
        var first = shared("eye");
        assertThat(first.data()).matches("thing-[0-9a-f]{26}");
        assertThat(first.owner()).isEqualTo(d.kim);
        share("name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "at", "10.0.0.6", "whose", "Kim", "no-asking", "yes");
        assertThat(shared("eye").data()).as("the same one, said anew").isEqualTo(first.data());
        assertThat(shared("eye").quiet()).isTrue();
        d.desk.restart();
        d.standIns();
        assertThat(shared("eye")).as("and it is read again as it was").isEqualTo(new Home.SharedDevice("eye", "camera", SenseDesk.CAMERA, "10.0.0.6", first.port(), d.kim, first.data(), first.seed(), true));
        share("name", "eye", "sort", "camera", "which", SenseDesk.OTHER_CAMERA, "at", "10.0.0.6", "whose", "Kim");
        var other = shared("eye").data();
        assertThat(other).as("what was given of one camera opens no other").isNotEqualTo(first.data());
        share("name", "eye", "sort", "camera", "which", SenseDesk.OTHER_CAMERA, "at", "10.0.0.6", "whose", "Lee");
        assertThat(shared("eye").data()).isNotEqualTo(other);
    }

    @Test
    void what_is_said_of_a_device_is_checked_by_its_sort_and_against_the_others() {
        for (var no : List.of(List.of("which", "1d6b:0002; reboot"), List.of("which", "Card reader"), List.of("which", ""), List.of("which", "1D6B:0002"))) {
            assertThatThrownBy(() -> share("name", "stick", "sort", "usb", "which", no.get(1), "at", "10.0.0.5", "port", "22901")).as(no.get(1)).hasMessageStartingWith("a USB device is found by its maker and product");
        }
        assertThatThrownBy(() -> share("name", "paper", "sort", "printer", "which", "queue;rm", "at", "10.0.0.5", "port", "22901")).hasMessageStartingWith("say how the device is found");
        for (var at : List.of("tank.local", "0.0.0.0", "127.0.0.1", "999.1.1.1", "10.0.0")) {
            assertThatThrownBy(() -> share("name", "paper", "sort", "printer", "at", at, "port", "22901")).as(at).hasMessageStartingWith("say at which of its addresses the other machine reaches it");
        }
        for (var port : List.of("80", "22899", "22916", "x")) {
            assertThatThrownBy(() -> share("name", "paper", "sort", "printer", "at", "10.0.0.5", "port", port)).as(port).hasMessage("a device is reached at a port from 22900 to 22915");
        }
        assertThatThrownBy(() -> share("name", "paper", "sort", "printer", "at", "10.0.0.5", "port", "22900")).hasMessage("another device of this machine is reached at port 22900");
        assertThat(d.desk.program.devices().settings()).extracting(Home.SharedDevice::name).containsExactly("reader");
    }

    @Test
    void what_the_settings_say_by_hand_is_offered_only_where_it_holds() throws Exception {
        var settings = d.desk.program.home.settings();
        var hand = new java.util.ArrayList<>(settings.devices());
        hand.add(new Home.SharedDevice("Kims-key", "keyboard", "", "10.0.0.5", 22902)); // what is plugged in, told to the house
        hand.add(new Home.SharedDevice(null, "usb", "1d6b:0002", "10.0.0.5", 22903));   // would be usb:null
        hand.add(new Home.SharedDevice("tv", null, "", "10.0.0.5", 22904));
        hand.add(new Home.SharedDevice("pad", "usb", "1d6b:0003", null, 22905));
        hand.add(new Home.SharedDevice("reader", "usb", "1d6b:0004", "10.0.0.5", 22906)); // its name twice
        hand.add(new Home.SharedDevice("stick", "usb", "1d6b:0005", "10.0.0.5", 22900)); // its port twice
        hand.add(new Home.SharedDevice("eye", "camera", "", "10.0.0.5", 22907));
        hand.add(new Home.SharedDevice("paper", "printer", "queue_1", "0.0.0.0", 22908));
        hand.add(new Home.SharedDevice("sound", "speakers", "", "10.0.0.5", 22909)); // and one that holds
        d.desk.program.home.keep(settings.withDevices(hand));

        var logged = new ByteArrayOutputStream();
        var before = System.err;
        System.setErr(new PrintStream(logged, true, StandardCharsets.UTF_8));
        try { d.desk.program.reopen(); } finally { System.setErr(before); }

        assertThat(d.desk.program.devices().settings()).extracting(Home.SharedDevice::name).containsExactly("reader", "sound");
        assertThat(d.desk.program.deviceThing("usb:reader").orElseThrow()).isNotNull();
        assertThat(d.desk.program.deviceThing("speakers:sound")).isPresent();
        var offered = d.desk.program.house().service().table().snapshot(d.clock.instant()).stream().map(l -> l.offer().what()).toList();
        assertThat(offered).contains("usb:reader", "speakers:sound").doesNotContain("usb:null", "keyboard:Kims-key", "camera:eye", "printer:paper", "usb:stick")
            .noneMatch(w -> w.startsWith("usb:") && !w.equals("usb:reader"));
        var log = logged.toString(StandardCharsets.UTF_8);
        assertThat(log.lines().filter(l -> l.contains("a device in the settings was not understood, and is not lent")).count()).isEqualTo(1);
        assertThat(log).doesNotContain("Kims-key").doesNotContain("keyboard").doesNotContain("eye");
        // And somebody who manages the machine can still say what it lends.
        assertThat(share("name", "paper", "sort", "printer", "which", "queue_1", "at", "10.0.0.5", "port", "22910")).startsWith("paper is lent from now on");
    }

    @Test
    void a_machine_lends_its_speakers_and_its_screen_under_one_name_each() throws Exception {
        for (var sort : java.util.List.of("speakers", "screen")) {
            int port = sort.equals("screen") ? 22903 : 22901;
            share("name", "one-" + sort, "sort", sort, "at", "10.0.0.5", "port", Integer.toString(port));
            assertThatThrownBy(() -> share("name", "two", "sort", sort, "at", "10.0.0.5", "port", "22909")).hasMessage("this machine lends its " + sort + " already, under the name one-" + sort + "; stop that first");
            assertThat(share("name", "one-" + sort, "sort", sort, "at", "10.0.0.6", "port", Integer.toString(port))).as("the same one, said anew").contains("is lent from now on");
        }
        share("name", "paper", "sort", "printer", "which", "queue_1", "at", "10.0.0.5", "port", "22904");
        assertThat(share("name", "labels", "sort", "printer", "which", "queue_2", "at", "10.0.0.5", "port", "22905")).as("of printers it may have more").contains("is lent from now on");
    }
}
