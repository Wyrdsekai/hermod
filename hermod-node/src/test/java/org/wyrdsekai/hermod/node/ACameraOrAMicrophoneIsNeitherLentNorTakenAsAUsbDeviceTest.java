package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A camera and a microphone belong to a person, and are lent as that, under rules of their own. So neither is lent as the USB device that it is, at the machine that lends nor at the one that borrows, whatever
 * anybody said: not video (class 0e), not sound and video (10), and not sound that records (01 with a way in for sound:
 * a microphone or a line in among its terminals, or a stream towards the machine). Speakers and headphones that only
 * play are lent, also when they tell the machine how fast to send.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ACameraOrAMicrophoneIsNeitherLentNorTakenAsAUsbDeviceTest {

    @TempDir Path dir;
    private DevicesRig m;

    /** Each that is never lent: the words that say what it is, and what it says of itself. */
    private static final List<Map.Entry<String, byte[]>> NEVER = List.of(
        Map.entry("it is video, such as a camera (class 0e)", DevicesRig.descriptors(0, 0x0e, 0x0e)),
        Map.entry("it is sound and video, such as a camera (class 10)", DevicesRig.descriptors(0, 0x10)),
        Map.entry("it is video, such as a camera (class 0e)", DevicesRig.descriptors(0xef, 0x01, 0x0e)),                  // a camera with a microphone, as one device of more than one kind
        Map.entry("it is sound that records, as a microphone does (class 01)", DevicesRig.sound(0x0201, 0x0101, 0x81, 0x05, 0)), // a microphone, to the machine
        Map.entry("it is sound that records, as a microphone does (class 01)", DevicesRig.sound(0x0603, 0x0101, 0x81, 0x05, 0)), // what comes in at a line in
        Map.entry("it is sound that records, as a microphone does (class 01)", DevicesRig.sound(0x0101, 0x0301, 0x81, 0x05, 0)), // its terminals say it plays, its stream goes to the machine
        Map.entry("it is sound that records, as a microphone does (class 01)", DevicesRig.sound(0x0201, 0x0301, 0x01, 0x05, 0)),  // a microphone that it says goes to its own speaker
        Map.entry("it is sound that records, as a microphone does (class 01)", DevicesRig.sound(0x0101, 0x0101, 0x01, 0x05, 0))); // what it says goes out as a stream to the machine, whatever its endpoint says
    private static final String LATER = "cameras and microphones are not lent as USB devices; they are a person's, and lent as that: hermod lend <machine> camera, or microphone";

    @BeforeEach
    void aMachine() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    @Test
    void at_the_machine_that_lends_neither_is_lent_even_where_whoever_runs_it_said_any_kind() throws Exception {
        int port = 10;
        for (var e : NEVER) {
            var bus = "3-" + port++;
            var id = String.format("abcd:%04x", port);
            m.plug(bus, id, e.getValue());
            var words = "hermod: " + e.getKey() + ": " + LATER;
            assertThat(m.root("add", "cam", "usb", id, "any").last()).as(e.getKey()).isEqualTo(words);
            assertThat(m.root("add", "cam", "usb", id).last()).as(e.getKey()).isEqualTo(words);
            assertThat(m.list.resolve("cam")).doesNotExist();
            m.listed("cam", "usb " + id + " any");
            assertThat(m.asked("usb-lend cam")).as(e.getKey()).isEqualTo(words);
            Files.delete(m.list.resolve("cam"));
        }
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind") || l.startsWith("modprobe") || l.startsWith("systemd-run"));
    }

    @Test
    void at_the_machine_that_borrows_neither_is_taken_whoever_said_any_kind() throws Exception {
        m.setUpFor("borrow", "any");
        var way = m.way("loan1");
        for (var kind : List.of("known", "any")) {
            for (var e : NEVER) {
                m.arrives(e.getValue());
                assertThat(m.asked("usb-take " + way + " 3-3.5 " + kind)).as(kind + " " + e.getKey())
                    .isEqualTo("hermod: what arrived says that " + e.getKey() + ", and was let go: " + LATER);
                assertThat(m.letGo("7-1").resolve("authorized")).as("never listened to").content().isEqualTo("0\n");
            }
        }
    }

    @Test
    void speakers_and_headphones_that_only_play_are_lent_and_taken() throws Exception {
        m.setUpFor("borrow", "known");
        var way = m.way("loan1");
        int port = 10;
        for (var plays : List.of(DevicesRig.sound(0x0101, 0x0301, 0x01, 0x05, 0),   // the stream from the machine to a speaker
                DevicesRig.sound(0x0101, 0x0302, 0x01, 0x05, 0),                       // to headphones
                DevicesRig.sound(0x0101, 0x0301, 0x81, 0x11, 0),                       // and it tells the machine how fast to send
                DevicesRig.sound(0x0101, 0x0301, 0x82, 0x01, 3))) {                    // the same, as the older devices say it
            var bus = "3-" + port++;
            var id = String.format("abcd:%04x", port);
            m.plug(bus, id, plays);
            assertThat(m.root("add", "music", "usb", id).last()).isEqualTo("ok");
            assertThat(m.asked("usb-lend music")).startsWith(bus + " ");
            m.asked("usb-back music");
            Files.delete(m.list.resolve("music"));

            m.arrives(plays);
            assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("7-1");
            m.asked("usb-give " + way);
        }
    }
}
