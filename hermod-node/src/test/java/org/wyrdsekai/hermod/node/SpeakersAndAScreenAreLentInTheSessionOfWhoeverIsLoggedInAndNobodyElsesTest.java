package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Speakers and a screen belong to whoever is logged in at the machine. The helper as root starts what plays or shows in
 * that person's session, as them: whose it is the system says, and never the service that asks. The service names a
 * device that root wrote down, and nothing else. What comes back is a socket that the service reaches, in a place that
 * is root's from the moment that the socket is there.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class SpeakersAndAScreenAreLentInTheSessionOfWhoeverIsLoggedInAndNobodyElsesTest {

    private static final String NOBODY = "hermod: nobody is logged in at this machine, and its screen and its sound are theirs";

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachineWithSpeakersAndAScreen() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.listed("sound", "speakers");
        m.listed("tv", "screen");
        m.aSocket();
        m.session("2", "kid", 1000);
        Files.writeString(dir.resolve("environment"), "HOME=/home/kid\nWAYLAND_DISPLAY=wayland-0\n");
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private boolean noPlaceIsLeft() throws Exception { return LendingDesk.empty(m.seats); }

    /** Lend it, and where it waits: in a folder of this loan alone. */
    private Path lent(String name) throws Exception {
        var in = m.asked("seat-lend " + name);
        assertThat(in).matches(java.util.regex.Pattern.quote(m.seats + "/" + name) + "\\.[A-Za-z0-9]{10}/in");
        return Path.of(in).getParent();
    }

    private void nothingWasStarted() throws Exception {
        assertThat(m.ran()).noneMatch(l -> l.startsWith("systemd-run"));
        assertThat(noPlaceIsLeft()).isTrue();
        assertThat(m.run.resolve("seated")).isEmptyDirectory();
    }

    @Test
    void what_plays_is_started_as_the_person_who_is_logged_in_and_waits_where_the_service_reaches_it() throws Exception {
        var at = lent("sound");
        assertThat(m.ran()).containsExactly(
            "chown 1000:root " + at,
            "systemd-run --quiet --user --machine=kid@.host --collect --unit=hermod-play-sound --description=Hermod: what another machine of the house plays or shows here"
                + " -p MemoryMax=64M -p TasksMax=16 -p NoNewPrivileges=yes -p TimeoutStopSec=3 -p RuntimeMaxSec=12h10min -p SuccessExitStatus=143 " + m.bin.resolve("socat") + " -t 600 UNIX-LISTEN:" + at.resolve("in")
                + ",mode=660,unlink-early,unlink-close=0,fork,max-children=1 EXEC:/bin/sh /opt/hermod/carry.sh play",
            "the folder is 2750",
            "chown 0:root " + at);
        assertThat(Files.getPosixFilePermissions(at)).as("and then it is root's, and theirs no more").isEqualTo(PosixFilePermissions.fromString("rwxr-x---"));
        assertThat(Files.getPosixFilePermissions(m.seats)).as("whoever is logged in comes through, and sees no names").isEqualTo(PosixFilePermissions.fromString("rwx--x--x"));
        assertThat(m.active("kid-hermod-play-sound")).isTrue();

        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(m.ran()).contains("systemctl --user --machine=kid@.host stop hermod-play-sound.service");
        assertThat(m.active("kid-hermod-play-sound")).isFalse();
        nothingWasStarted();
        assertThat(m.asked("seat-back sound")).as("and again, with nothing there").isEqualTo("ok");
        assertThat(m.ran()).isEmpty();
    }

    @Test
    void what_shows_is_the_same_with_the_room_that_a_player_needs() throws Exception {
        lent("tv");
        assertThat(m.ran()).anyMatch(l -> l.contains("--machine=kid@.host") && l.contains("--unit=hermod-show-tv") && l.contains("-p MemoryMax=1G -p TasksMax=256") && l.endsWith("EXEC:/bin/sh /opt/hermod/carry.sh show"));
    }

    @Test
    void only_a_persons_own_desktop_at_the_machine_itself_counts_and_it_is_the_one_in_front() throws Exception {
        for (var other : List.of("Class=greeter", "State=online", "State=closing", "Type=tty", "Type=unspecified", "Seat=", "Seat=seat1", "User=999", "User=0", "User=", "User=1000x")) {
            m.session("2", "kid", 1000, other);
            assertThat(m.asked("seat-lend sound")).as(other).isEqualTo(NOBODY);
            nothingWasStarted();
        }
        Files.delete(dir.resolve("sessions/2"));
        assertThat(m.asked("seat-lend sound")).isEqualTo(NOBODY);
        nothingWasStarted();

        // Two are logged in, and one of them is in front.
        m.session("2", "kid", 1000, "State=online");
        m.session("c5", "lee", 1001, "Type=x11");
        m.session("7", "sam", 1002, "Seat=", "Type=tty");
        Files.writeString(dir.resolve("owner"), "1001\n");
        assertThat(m.asked("seat-lend sound")).matches(".*/sound\\.[A-Za-z0-9]+/in");
        assertThat(m.ran()).anyMatch(l -> l.contains("--machine=lee@.host")).noneMatch(l -> l.contains("kid") || l.contains("sam"));
        m.asked("seat-back sound");

        // Two in front cannot be; if the system says so, this does not choose.
        m.session("2", "kid", 1000);
        m.ran();
        assertThat(m.asked("seat-lend sound")).startsWith("hermod: more than one person is logged in at the front");
        nothingWasStarted();
    }

    @Test
    void whose_session_it_is_the_system_says_and_no_word_of_the_request() throws Exception {
        for (var line : List.of("seat-lend sound lee", "seat-lend lee@.host", "seat-lend", "seat-lend ../sound", "seat-lend sound;reboot", "seat-lend .lend", "seat-back sound lee", "seat-back ../sound", "seat-back")) {
            assertThat(m.asked(line)).as(line).startsWith("hermod: ");
            assertThat(m.ran()).as(line).isEmpty();
        }
        // An account whose name could be read as something else than one is not handed on either.
        for (var no : List.of("kid@tank", "-kid", "kid x", ".kid", "kid.", "k/d", "k".repeat(33), "")) {
            m.session("2", no, 1000);
            assertThat(m.asked("seat-lend sound")).as(no).isEqualTo("hermod: the name of the account that is logged in at this machine is one that this cannot use");
            nothingWasStarted();
        }
    }

    @Test
    void an_account_may_have_a_dot_and_capital_letters_in_its_name() throws Exception {
        m.session("2", "Kim.Park", 1000);
        lent("sound");
        assertThat(m.ran()).anyMatch(l -> l.contains("--machine=Kim.Park@.host"));
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(m.active("Kim.Park-hermod-play-sound")).isFalse();
    }

    @Test
    void a_screen_is_lent_only_where_the_session_shows_one_and_sound_also_without() throws Exception {
        for (var none : List.of("HOME=/home/kid\n", "DISPLAY=\nWAYLAND_DISPLAY=\n", "MY_DISPLAY=:0\n")) {
            Files.writeString(dir.resolve("environment"), none);
            assertThat(m.asked("seat-lend tv")).as(none).isEqualTo("hermod: the session of whoever is logged in at this machine shows no screen that a program of its own reaches");
            nothingWasStarted();
        }
        assertThat(m.asked("seat-lend sound")).matches(".*/sound\\.[A-Za-z0-9]+/in");
        Files.writeString(dir.resolve("environment"), "DISPLAY=:0\n");
        assertThat(m.asked("seat-lend tv")).matches(".*/tv\\.[A-Za-z0-9]+/in");
    }

    @Test
    void only_what_root_wrote_down_as_speakers_or_a_screen_is_started() throws Exception {
        assertThat(m.asked("seat-lend other")).isEqualTo("hermod: it is not lent from this machine");
        for (var no : List.of("usb 1234:0204", "speakers x", "printer", "show", "")) {
            m.listed("sound", no);
            assertThat(m.asked("seat-lend sound")).as(no).isEqualTo("hermod: what is written here of that device is not understood");
        }
        m.listed("sound", "speakers");
        Files.setPosixFilePermissions(m.list.resolve("sound"), PosixFilePermissions.fromString("rw-rw-rw-"));
        assertThat(m.asked("seat-lend sound")).startsWith("hermod: what this machine lends is not written where root alone writes");
        assertThat(m.asked("usb-lend tv")).as("and a screen is no USB device").isEqualTo("hermod: what is written here of that device is not understood");
        nothingWasStarted();
    }

    @Test
    void both_are_refused_where_the_machine_was_not_set_up_to_lend() throws Exception {
        m.setUpFor("lend", null);
        assertThat(m.asked("seat-lend sound")).isEqualTo("hermod: this machine was not set up to lend devices");
        assertThat(m.asked("seat-back sound")).isEqualTo("hermod: this machine was not set up to lend devices");
        nothingWasStarted();
    }

    @Test
    void whoever_is_logged_in_cannot_lead_the_service_elsewhere_by_what_they_put_in_the_place_of_the_socket() throws Exception {
        m.says("puts-a-link"); // in the last moment before the folder is taken from them
        assertThat(m.asked("seat-lend sound")).isEqualTo("hermod: what plays or shows did not start as it should");
        assertThat(m.active("kid-hermod-play-sound")).as("and what was started is ended").isFalse();
        assertThat(noPlaceIsLeft()).isTrue();
        assertThat(dir.resolve("a-socket")).as("what the link led to is not touched").exists();
        m.saysNoMore("puts-a-link");

        Files.writeString(dir.resolve("owner"), "1001\n");
        assertThat(m.asked("seat-lend sound")).as("nor by a socket of somebody else's").isEqualTo("hermod: what plays or shows did not start as it should");
        assertThat(noPlaceIsLeft()).isTrue();
    }

    @Test
    void what_does_not_start_is_undone_and_what_does_not_end_is_said() throws Exception {
        m.says("run-fails");
        assertThat(m.asked("seat-lend sound")).isEqualTo("hermod: what plays or shows could not be started in the session of whoever is logged in");
        m.saysNoMore("run-fails");
        m.says("no-socket");
        assertThat(m.asked("seat-lend sound")).isEqualTo("hermod: what plays or shows did not start in the session of whoever is logged in");
        assertThat(m.active("kid-hermod-play-sound")).isFalse();
        m.ran();
        nothingWasStarted();
        m.saysNoMore("no-socket");

        assertThat(m.asked("seat-lend sound")).matches(".*/sound\\.[A-Za-z0-9]+/in");
        m.says("plays-on");
        assertThat(m.asked("seat-back sound")).isEqualTo("hermod: what plays or shows here could not be ended");
        assertThat(m.asked("seat-lend sound")).as("and it is not lent anew while it goes on").isEqualTo("hermod: what played or showed here before could not be ended");
        m.saysNoMore("plays-on");
        // Somebody else is logged in by now: it is ended in the session in which it was started.
        m.session("2", "lee", 1001);
        m.ran();
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(m.ran()).contains("systemctl --user --machine=kid@.host stop hermod-play-sound.service").noneMatch(l -> l.contains("lee"));
        assertThat(m.active("kid-hermod-play-sound")).isFalse();
    }

    @Test
    void drop_and_remove_end_what_plays_and_shows_first() throws Exception {
        m.asked("seat-lend sound");
        m.asked("seat-lend tv");
        assertThat(m.root("drop", "sound").last()).isEqualTo("ok");
        assertThat(m.active("kid-hermod-play-sound")).isFalse();
        assertThat(m.list.resolve("sound")).doesNotExist();
        assertThat(m.active("kid-hermod-show-tv")).isTrue();
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(m.active("kid-hermod-show-tv")).isFalse();
        assertThat(m.seats).doesNotExist();
        assertThat(m.run).doesNotExist();
    }

    @Test
    void root_writes_down_a_name_for_them_and_nothing_more() throws Exception {
        assertThat(m.root("add", "box", "speakers").last()).as("a machine has one of each: under two names two people could have it").isEqualTo("hermod: this machine lends its speakers already, under the name sound; stop that first");
        assertThat(m.root("add", "wall", "screen").last()).isEqualTo("hermod: this machine lends its screen already, under the name tv; stop that first");
        assertThat(m.root("add", "sound", "speakers").last()).as("the same one again").isEqualTo("ok");
        m.root("drop", "sound");
        m.root("drop", "tv");
        assertThat(m.root("add", "box", "speakers").last()).isEqualTo("ok");
        assertThat(m.root("add", "wall", "screen").last()).isEqualTo("ok");
        assertThat(m.list.resolve("box")).content().isEqualTo("speakers\n");
        assertThat(m.list.resolve("wall")).content().isEqualTo("screen\n");
        assertThat(m.root("add", "Box", "speakers").last()).startsWith("hermod: a device's name is a small word");
        assertThat(m.root("add", "../x", "screen").last()).startsWith("hermod: a device's name is a small word");
        assertThat(m.root("add", "box", "speakers", "loud").last()).startsWith("hermod: root lends USB devices, speakers, a screen, a camera, a microphone, storage and a scanner here");
    }

    @Test
    void setting_up_brings_what_that_sort_needs_and_remove_takes_exactly_that_away() throws Exception {
        for (var s : List.of(List.of("speakers", "pw-cat", "pipewire-bin"), List.of("screen", "mpv", "mpv"), List.of("printer", "lp", "cups-client"))) {
            Files.delete(m.bin.resolve(s.get(1)));
            Files.deleteIfExists(dir.resolve("purged"));
            m.ran();
            var said = m.root("setup", "lend", s.get(0));
            assertThat(said.last()).as(said.out()).startsWith("ok: ").endsWith("; brought from the archive: " + s.get(2));
            assertThat(m.ran()).contains("apt-get -o DPkg::Lock::Timeout=300 install -y -q --no-install-recommends " + s.get(2)).as("nothing of USB").noneMatch(l -> l.startsWith("usbip") || l.startsWith("modprobe"));
            m.root("remove");
            assertThat(dir.resolve("purged")).content().isEqualTo(s.get(2) + "\n");
            Files.delete(dir.resolve("installed"));
        }
        assertThat(m.root("setup", "lend", "fridge").last()).startsWith("hermod: ");
    }

    @Test
    void for_a_printer_no_way_in_to_root_is_made() throws Exception {
        m.setUpFor("lend", null);
        m.setUpFor("borrow", null);
        assertThat(m.root("setup", "lend", "printer").last()).isEqualTo("ok: what printing needs is there");
        assertThat(m.units.resolve("hermod-devices.socket")).doesNotExist();
        assertThat(m.list.resolve(".lend")).as("nor may the service ask for anything as root").doesNotExist();
        assertThat(m.list.resolve(".printer")).exists();
        assertThat(m.root("setup", "lend", "speakers").last()).isEqualTo("ok: the way in is there");
        assertThat(m.units.resolve("hermod-devices.socket")).exists();
        assertThat(m.list.resolve(".lend")).content().isEqualTo("yes\n");
    }

    @Test
    void what_somebody_left_in_the_place_of_one_loan_is_not_in_the_way_of_the_next() throws Exception {
        var first = lent("sound");
        Files.writeString(first.resolve("something"), "left here while it was theirs");
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(first.resolve("in")).doesNotExist();
        var second = lent("sound");
        assertThat(second).isNotEqualTo(first);
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(second).doesNotExist();
    }

    @Test
    void whoever_has_logged_out_is_not_logged_in_again_to_end_what_ended_with_their_session() throws Exception {
        for (var state : List.of("inactive", "failed", "unknown")) {
            lent("sound");
            Files.writeString(dir.resolve("manager"), state + "\n");
            m.ran();
            assertThat(m.asked("seat-back sound")).as(state).isEqualTo("ok");
            assertThat(m.ran()).as("the system is asked, and nobody's own manager").containsExactly("systemctl is-active user@1000.service");
            assertThat(m.run.resolve("seated")).isEmptyDirectory();
            Files.delete(dir.resolve("manager"));
        }
    }

    @Test
    void only_a_clear_answer_is_taken_for_an_end() throws Exception {
        lent("sound");
        for (var unclear : List.of("", "deactivating", "Failed to connect to bus")) {
            Files.writeString(dir.resolve("manager"), unclear + "\n");
            assertThat(m.asked("seat-back sound")).as(unclear).isEqualTo("hermod: what plays or shows here could not be ended");
            assertThat(m.run.resolve("seated/sound")).as("and it is not forgotten").exists();
        }
        Files.delete(dir.resolve("manager"));
        for (var unclear : List.of("", "deactivating", "Failed to connect to bus")) { // the manager runs, and does not say clearly what became of the player
            Files.writeString(dir.resolve("unit-says"), unclear + "\n");
            assertThat(m.asked("seat-back sound")).as(unclear).isEqualTo("hermod: what plays or shows here could not be ended");
            assertThat(m.run.resolve("seated/sound")).exists();
        }
        Files.delete(dir.resolve("unit-says"));
        m.says("hangs-is-active");
        assertThat(m.asked("seat-back sound")).as("nor is no answer one").isEqualTo("hermod: what plays or shows here could not be ended");
        m.saysNoMore("hangs-is-active");
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
    }

    @Test
    void whatever_hangs_the_helper_answers_before_the_service_stops_waiting() throws Exception {
        m.patience = 4;
        for (var what : List.of("hangs-loginctl", "hangs-environment", "hangs-run", "hangs-is-active")) {
            boolean ending = what.equals("hangs-is-active");
            if (ending) { m.patience = 20; lent("tv"); m.patience = 4; }
            m.says(what);
            if (what.equals("hangs-run")) m.says("hangs-stop"); // and what was begun cannot be undone either
            long began = System.nanoTime();
            assertThat(m.asked("seat-lend tv")).as(what).startsWith("hermod: ");
            // The service waits eight seconds longer than the helper is at work (28 and 20): what it undoes ends within that.
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).as(what).isLessThan(java.time.Duration.ofSeconds(m.patience + 8));
            m.saysNoMore(what);
            m.saysNoMore("hangs-stop");
            m.patience = 20;
            m.asked("seat-back tv");
            m.patience = 4;
        }
    }

    @Test
    void as_the_machines_own_root_it_takes_no_word_of_its_environment() throws Exception {
        // Only the beginning of it, which finds its programs and places, and never the rest.
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.readString(Path.of("/proc/self/uid_map")).strip().split("\\s+")[2].equals("4294967295"), "the tests do not run in a space of their own themselves");
        var script = Files.readString(DevicesRig.SCRIPT);
        var head = script.substring(script.indexOf("set -eu"), script.indexOf("[ \"$(id -u)\" = 0 ]"));
        var p = new ProcessBuilder("/bin/sh", "-c", head + "echo $sys $list $run $seats $carry $systemd_run $loginctl $account $patience; env | grep -c ^HERMOD_ || true").redirectErrorStream(true);
        p.environment().putAll(m.environment());
        var said = Ends.said(p.start(), 30);
        assertThat(said).isEqualTo("/sys /etc/hermod-devices /run/hermod-devices /run/hermod-seats /opt/hermod/carry.sh /usr/bin/systemd-run /usr/bin/loginctl hermod 20\n0\n");
    }
}
