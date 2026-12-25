package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What sends from a camera or a microphone is started by the helper as root, also with nobody logged in: as a unit of the
 * system under an account of its own, with the one device that root wrote down and nothing else of the machine. The
 * service names it and says nothing more. It is the very device that was set up, whatever number the system gives it.
 * Whoever is at the machine comes first: a device that they use is not lent, and where they cannot be told, neither is
 * it; whoever comes later is told by root itself. And a machine that cannot close such a unit off lends none.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ACameraIsSentByAUnitThatHasThatOneDeviceAndNothingElseTest {

    private static final String PORT3 = "pci-0000:00:14.0-usb-0:3:1.0", PORT4 = "pci-0000:00:14.0-usb-0:4:1.0";

    /** What they are to root's list, and to the service's settings. */
    private static final String EYE = PORT3 + "/046d:0825/ABC123/0", EAR = PORT3.replace("usb-0:", "usbv2-0:") + "/046d:0825/-/0";

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachineWithACameraAndAMicrophone() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.listed("eye", "camera " + EYE);
        m.listed("ear", "microphone " + EAR);
        for (var s : Senses.SORTS) m.tried(s);
        m.camera("video0", 0, DevicesRig.usb("046d:0825", "ABC123", PORT3));
        m.camera("video1", 1, "ID_VENDOR_ID=046d", "ID_MODEL_ID=0825", "ID_SERIAL_SHORT=ABC123", "ID_PATH=" + PORT3, "ID_V4L_CAPABILITIES=:"); // the same one's other video device
        m.soundCard(2, "Webcam", List.of("pcm0c"), DevicesRig.usb("046d:0825", "", PORT3));
        m.plugging(2, 3, 17);
        m.soundCard(0, "PCH", List.of("pcm0p", "pcm0c", "pcm3p"), "ID_VENDOR_ID=0x8086", "ID_MODEL_ID=0x7728", "ID_PATH=pci-0000:00:1f.3");
        m.aSocket();
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private String lend(String name) throws Exception { return m.asked("sense-lend " + name + " " + (name.equals("ear") ? EAR : EYE)); }

    private Path lent(String name) throws Exception {
        var in = lend(name);
        assertThat(in).as("a place that says nothing, because every account sees with what a program was started").matches(java.util.regex.Pattern.quote(m.seats + "/") + "[0-9]{2,20}\\.[A-Za-z0-9]{10}/in");
        return Path.of(in).getParent();
    }

    /** The digits of a loan, by its folder. */
    private static String digits(Path at) { return at.getFileName().toString().replaceFirst("\\..*", ""); }

    private boolean anySends() throws Exception { try (var all = Files.list(dir.resolve("active"))) { return all.anyMatch(f -> f.getFileName().toString().matches("hermod-(see|hear)-.*")); } }

    private void nothingWasStarted() throws Exception {
        assertThat(m.ran()).noneMatch(l -> l.startsWith("systemd-run"));
        assertThat(LendingDesk.empty(m.seats)).isTrue();
        assertThat(m.run.resolve("sensed")).isEmptyDirectory();
    }

    /** All that the unit is started with, word by word: a property more or less is another unit. */
    private List<String> unit(String name, Path at, String group, List<String> devices, String memory, String tasks, String does) {
        var all = new java.util.ArrayList<>(List.of("--quiet", "--collect", "--unit=" + name, "--description=Hermod: what another machine of the house sees or hears of this one",
            "-p", "DynamicUser=yes", "-p", "SupplementaryGroups=" + group, "-p", "DevicePolicy=closed", "-p", "PrivateNetwork=yes", "-p", "ProtectSystem=strict", "-p", "TemporaryFileSystem=/run:ro", "-p", "BindPaths=" + at, "-p", "ReadWritePaths=" + at, "-p", "InaccessiblePaths=-/dev/shm", "-p", "ProtectHome=yes",
            "-p", "PrivateTmp=yes", "-p", "NoNewPrivileges=yes", "-p", "CapabilityBoundingSet=", "-p", "MemoryMax=" + memory, "-p", "TasksMax=" + tasks, "-p", "TimeoutStopSec=3", "-p", "RuntimeMaxSec=12h10min"));
        all.addAll(all.indexOf("MemoryMax=" + memory) - 1, List.of("-p", "ProtectProc=invisible", "-p", "ProtectKernelTunables=yes", "-p", "ProtectKernelModules=yes", "-p", "ProtectControlGroups=yes", "-p", "PrivateIPC=yes", "-p", "RestrictNamespaces=yes",
            "-p", "LockPersonality=yes", "-p", "RestrictAddressFamilies=AF_UNIX", "-p", "InaccessiblePaths=-/run/dbus"));
        // That it is stopped is no failure, and is not written into the system's log as one.
        all.addAll(List.of("-p", "SuccessExitStatus=143 40"));
        // It ends when what looks after it ends, whatever for.
        all.addAll(List.of("-p", "BindsTo=hermod-watch-" + digits(at) + ".service", "-p", "After=hermod-watch-" + digits(at) + ".service"));
        for (var d : devices) all.addAll(List.of("-p", "DeviceAllow=" + d + " rw"));
        // It holds the video device for as long as it lives: what is pulled out then gives its number to no other.
        all.addAll(List.of("/bin/sh", "-c", "exec 3< \"$1\" || exit 1; shift; exec \"$@\"", "sh", does.startsWith("see ") ? devices.get(0) : "/dev/null",
            m.bin.resolve("socat").toString(), "-U", "UNIX-LISTEN:" + at.resolve("in") + ",mode=660,unlink-early,fork,max-children=1", "EXEC:/bin/sh /opt/hermod/carry.sh " + does));
        return all;
    }

    /** The words of a unit, with the small script in them where it stands: the stand-in keeps that apart. */
    private List<String> words(String unit) throws Exception {
        var all = new java.util.ArrayList<>(m.unit(unit));
        if (all.contains("<script>")) all.set(all.indexOf("<script>"), m.script(unit));
        return all;
    }

    @Test
    void a_camera_is_sent_with_nobody_logged_in_by_a_unit_that_has_the_one_device() throws Exception {
        var at = lent("eye");
        var see = "hermod-see-" + digits(at);
        assertThat(words(see)).isEqualTo(unit(see, at, "video", List.of("/dev/video0"), "1G", "256", "see video0"));
        assertThat(m.ran().stream().filter(l -> !l.startsWith("udevadm"))).as("what looks after it first; and that the service reaches it, last").containsExactly("chown 0:video " + at, "systemd-run hermod-watch-" + digits(at), "systemd-run " + see, "the folder is 2770", "chown 0:0 " + at,
            "systemctl show -p UID --value " + see + ".service", "chown -h :root " + at.resolve("in"), "chown 0:root " + at);
        assertThat(m.unit("hermod-watch-" + digits(at))).as("what root itself looks at meanwhile").containsSequence("/bin/sh", "/opt/hermod/devices.sh", "watch", "eye", digits(at)).contains("NoNewPrivileges=yes", "ProtectSystem=strict", "ProtectHome=yes", "PrivateTmp=yes", "RuntimeMaxSec=12h20min");
        assertThat(Files.getPosixFilePermissions(at)).as("and then nobody of that group comes in any more").isEqualTo(PosixFilePermissions.fromString("rwxr-x---"));
        assertThat(m.active(see)).isTrue();
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        assertThat(m.active(see)).isFalse();
        assertThat(at).doesNotExist();
        m.ran();
        assertThat(m.asked("sense-back eye")).as("and again, with nothing there").isEqualTo("ok");
        nothingWasStarted();
        assertThat(digits(lent("eye"))).as("another number each time").isNotEqualTo(digits(at));
    }

    @Test
    void a_microphone_by_one_that_has_what_that_card_records_and_not_what_it_or_another_plays() throws Exception {
        var at = lent("ear");
        var hear = "hermod-hear-" + digits(at);
        assertThat(words(hear)).isEqualTo(unit(hear, at, "audio", List.of("/dev/snd/controlC2", "/dev/snd/pcmC2D0c"), "64M", "16", "hear 2 0 3-17"));
    }

    @Test
    void it_is_the_device_that_was_set_up_in_the_place_where_it_was_and_no_other() throws Exception {
        var gone = "hermod: it is not plugged in now, or not where it was when it was set up";
        // After a restart the two have changed numbers: what was video0 is another person's camera now.
        m.noCamera("video1");
        m.camera("video0", 0, DevicesRig.usb("046d:0825", "XYZ789", PORT4));
        m.camera("video4", 0, DevicesRig.usb("046d:0825", "ABC123", PORT3));
        var at = lent("eye");
        assertThat(m.unit("hermod-see-" + digits(at))).contains("DeviceAllow=/dev/video4 rw").noneMatch(w -> w.contains("video0"));
        m.asked("sense-back eye");
        // Kim takes theirs away. Another of the same make that says the same serial number, as cheap ones do, is in another port: it is not that one.
        m.noCamera("video4");
        m.camera("video0", 0, DevicesRig.usb("046d:0825", "ABC123", PORT4));
        assertThat(lend("eye")).as("the same number elsewhere").isEqualTo(gone);
        // Nor is another make in the same port, nor another serial number.
        for (var other : List.of(DevicesRig.usb("1111:2222", "ABC123", PORT3), DevicesRig.usb("046d:0825", "ABC124", PORT3), DevicesRig.usb("046d:0825", "", PORT3))) {
            m.camera("video4", 0, other);
            assertThat(lend("eye")).as(String.join(" ", other)).isEqualTo(gone);
        }
        // What a camera calls itself makes no line of its own: this one says that it is in Kim's port.
        m.camera("video4", 0, "ID_V4L_PRODUCT=x\\nID_PATH=" + PORT3, "ID_VENDOR_ID=046d", "ID_MODEL_ID=0825", "ID_SERIAL_SHORT=ABC123", "ID_PATH=" + PORT4);
        assertThat(lend("eye")).isEqualTo(gone);
        // Where the system does not say what one of them is, nobody knows whether it is that one.
        m.camera("video4", 0, DevicesRig.usb("046d:0825", "ABC123", PORT3));
        m.camera("video6", 0, DevicesRig.usb("9999:0001", "", PORT4));
        m.unanswered("video6");
        assertThat(lend("eye")).isEqualTo("hermod: what is plugged in here cannot be told now");
        m.noCamera("video6");
        m.asked("sense-back eye");
        lent("eye");
        // And two that are the same in all, which cannot be: it is not guessed.
        m.asked("sense-back eye");
        m.camera("video6", 0, DevicesRig.usb("046d:0825", "ABC123", PORT3));
        assertThat(lend("eye")).startsWith("hermod: two devices here are that one");

        m.soundCard(1, "Webcam", List.of("pcm0c"), DevicesRig.usb("046d:0825", "", PORT3));
        m.plugging(1, 3, 18);
        m.soundCard(2, "Webcam_1", List.of("pcm0c"), DevicesRig.usb("046d:0825", "", PORT4));
        at = lent("ear");
        assertThat(m.unit("hermod-hear-" + digits(at))).contains("DeviceAllow=/dev/snd/controlC1 rw", "DeviceAllow=/dev/snd/pcmC1D0c rw").noneMatch(w -> w.startsWith("DeviceAllow=") && w.contains("C2")).anyMatch(w -> w.endsWith("carry.sh hear 1 0 3-18"));
        m.asked("sense-back ear");
        m.soundCard(1, "Webcam", List.of("pcm0c"), DevicesRig.usb("1111:2222", "", PORT3));
        assertThat(lend("ear")).isEqualTo(gone);
    }

    @Test
    void nothing_is_lent_where_the_service_takes_the_name_for_something_else_than_root_does() throws Exception {
        for (var other : List.of(EAR, PORT4 + "/046d:0825/ABC123/0", PORT3 + "/046d:0825/ABC123/1")) assertThat(m.asked("sense-lend eye " + other)).as(other).isEqualTo("hermod: what the service takes that name for is not what root wrote down: set it up again");
        for (var no : List.of("", " x", " video0", " " + EYE + " x")) assertThat(m.asked("sense-lend eye" + no)).as(no).isEqualTo("hermod: that is not the name of a device, and what it is");
        nothingWasStarted();
    }

    @Test
    void only_what_root_wrote_down_as_one_is_started_and_nothing_that_the_request_says() throws Exception {
        for (var line : List.of("sense-lend", "sense-lend eye video1", "sense-lend /dev/video0 " + EYE, "sense-lend ../eye " + EYE, "sense-lend eye;reboot " + EYE, "sense-lend .lend " + EYE, "sense-lend other " + EYE, "sense-back", "sense-back eye x", "sense-back ../eye", "watch eye 12", "undo eye", "seat-tell eye")) {
            assertThat(m.asked(line)).as(line).startsWith("hermod: ");
            assertThat(m.ran()).as(line).isEmpty();
        }
        for (var no : List.of("camera", "camera video0", "camera " + EYE + " x", "camera pci-1/046d:0825/ABC123", "camera pci-1/046d:0825//0", "camera /046d:0825/ABC/0", "camera pci-1/046d:0825/A;B/0", "camera pci-1/046d/ABC/0", "camera pci-1/046d:0825/ABC123/0/1", "camera pci-1/046d:0825/ABC123/x",
            "microphone", "microphone hw:Webcam,0", "usb 1234:0204", "speakers", "screen", "")) {
            m.listed("eye", no);
            assertThat(lend("eye")).as(no).isEqualTo("hermod: what is written here of that device is not understood");
        }
        nothingWasStarted();
        m.listed("eye", "camera " + EYE);
        assertThat(m.asked("seat-lend eye")).as("and a camera is no screen").isEqualTo("hermod: what is written here of that device is not understood");
        assertThat(m.asked("usb-lend eye")).isEqualTo("hermod: what is written here of that device is not understood");
        Files.setPosixFilePermissions(m.list.resolve("eye"), PosixFilePermissions.fromString("rw-rw-rw-"));
        assertThat(lend("eye")).startsWith("hermod: what this machine lends is not written where root alone writes");
        nothingWasStarted();
    }

    @Test
    void neither_is_lent_where_the_machine_was_not_set_up_to_lend() throws Exception {
        m.setUpFor("lend", null);
        for (var verb : List.of("sense-lend eye " + EYE, "sense-back eye")) assertThat(m.asked(verb)).as(verb).isEqualTo("hermod: this machine was not set up to lend devices");
        nothingWasStarted();
    }

    @Test
    void whoever_is_at_the_machine_comes_first_and_what_is_not_there_is_not_lent() throws Exception {
        m.openIn(4242, "video0");
        assertThat(lend("eye")).isEqualTo("hermod: a program of this machine is using it now");
        m.openIn(4243, "snd/controlC2"); // the desktop's sound has that open all the time
        lent("ear");
        m.asked("sense-back ear");
        m.openIn(4244, "snd/pcmC2D0c");
        assertThat(lend("ear")).isEqualTo("hermod: a program of this machine is using it now");
        m.ran();
        m.noCamera("video0");
        Files.delete(m.proc.resolve("asound/card2/pcm0c"));
        assertThat(lend("eye")).startsWith("hermod: it is not plugged in now");
        assertThat(lend("ear")).startsWith("hermod: it is not plugged in now");
        nothingWasStarted();
    }

    @Test
    void the_service_is_led_nowhere_else_by_what_is_put_in_the_place_of_the_socket() throws Exception {
        m.says("puts-a-link");
        assertThat(lend("eye")).isEqualTo("hermod: what sends from it did not start as it should");
        m.saysNoMore("puts-a-link");
        Files.writeString(dir.resolve("owner"), "1001\n");
        assertThat(lend("eye")).as("a socket of somebody else of that group").isEqualTo("hermod: what sends from it did not start as it should");
        for (var no : List.of("0", "[not set]", "")) {
            Files.writeString(dir.resolve("uid"), no + "\n");
            Files.writeString(dir.resolve("owner"), no + "\n");
            assertThat(lend("eye")).as("a unit that has no account of its own: '" + no + "'").isEqualTo("hermod: what sends from it did not start as it should");
        }
        assertThat(anySends()).as("and what was started is ended").isFalse();
        assertThat(LendingDesk.empty(m.seats)).isTrue();
    }

    @Test
    void what_does_not_start_is_undone_and_what_does_not_end_is_said() throws Exception {
        m.says("run-fails");
        assertThat(lend("eye")).isEqualTo("hermod: what tells whoever comes could not be started");
        m.saysNoMore("run-fails");
        m.says("sender-fails");
        assertThat(lend("eye")).isEqualTo("hermod: what sends from it could not be started");
        assertThat(m.journalSays()).as("what never was lent is not said to be so no more").doesNotContain("is lent no more");
        m.saysNoMore("sender-fails");
        m.says("no-socket");
        assertThat(lend("eye")).isEqualTo("hermod: what sends from it did not start");
        assertThat(anySends()).isFalse();
        assertThat(LendingDesk.empty(m.seats)).isTrue();
        assertThat(m.run.resolve("sensed")).isEmptyDirectory();
        m.saysNoMore("no-socket");
        lent("eye");
        m.says("hangs-is-active"); // no clear answer is no end: somebody could still see
        assertThat(m.asked("sense-back eye")).isEqualTo("hermod: what is sent from it could not be ended");
        assertThat(m.run.resolve("sensed/eye")).as("and it is not forgotten").exists();
        assertThat(lend("eye")).as("nor lent anew meanwhile").isEqualTo("hermod: what was sent from it before could not be ended");
        m.saysNoMore("hangs-is-active");
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
    }

    @Test
    void whatever_hangs_the_helper_answers_before_the_service_stops_waiting() throws Exception {
        m.session("2", "kid", 1000);
        m.patience = 4;
        for (var what : List.of("hangs-run", "hangs-loginctl", "hangs-notice")) {
            m.says(what);
            long began = System.nanoTime();
            assertThat(lend("eye")).as(what).startsWith("hermod: ");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as(what).isLessThan(Duration.ofSeconds(m.patience + 8));
            m.saysNoMore(what);
            m.patience = 20;
            m.asked("sense-back eye");
            assertThat(anySends()).as(what).isFalse();
            m.patience = 4;
        }
    }

    // ── whoever is at the machine ──

    private String notice(String verb, String who, String sort, String digits, String session) {
        return "systemd-run --quiet --wait --user --machine=" + who + "@.host --collect --unit=hermod-" + verb + "-" + digits + " --description=Hermod: tells whoever is here what of this machine is in use -p RuntimeMaxSec=5 /bin/sh /opt/hermod/carry.sh " + verb + " " + sort + " " + digits + " " + session;
    }

    private List<String> notices() throws Exception { return m.ran().stream().filter(l -> l.startsWith("systemd-run") && l.contains("--user")).toList(); }

    @Test
    void whoever_is_at_the_screen_is_told_before_it_is_lent_and_that_it_is_over_when_it_is() throws Exception {
        m.session("2", "kid", 1000);
        var eye = digits(lent("eye"));
        assertThat(notices()).as("waited for, and before the service hears where it is").containsExactly(notice("tell", "kid", "camera", eye, "2"));
        var ear = digits(lent("ear"));
        assertThat(notices()).containsExactly(notice("tell", "kid", "microphone", ear, "2"));
        m.asked("sense-back eye");
        assertThat(notices()).as("the notice does not go on saying it").containsExactly(notice("untell", "kid", "camera", eye, "2"));
        Files.writeString(dir.resolve("manager"), "inactive\n"); // they have logged out meanwhile, and are not logged in again for that
        m.asked("sense-back ear");
        assertThat(notices()).isEmpty();
    }

    @Test
    void where_whoever_is_there_cannot_be_told_it_is_not_lent_and_the_log_says_so() throws Exception {
        m.session("2", "kid", 1000);
        m.says("notice-fails");
        assertThat(lend("eye")).isEqualTo("hermod: whoever is logged in at this machine cannot be told that a camera of it is used");
        assertThat(anySends()).isFalse();
        assertThat(m.journalSays()).contains("hermod: a camera of this machine was not lent: whoever is logged in").doesNotContain("kid").doesNotContain("eye");
        m.saysNoMore("notice-fails");
        Files.delete(m.bin.resolve("notify-send"));
        assertThat(lend("eye")).as("what shows a notice was taken away").startsWith("hermod: whoever is logged in at this machine cannot be told");
        for (var no : List.of("kid@tank", "", "-kid")) {
            m.session("2", no, 1000);
            assertThat(lend("eye")).as(no).isEqualTo("hermod: the name of the account that is logged in at this machine is one that this cannot use");
        }
        Files.delete(dir.resolve("sessions/2"));
        lent("eye"); // where nobody is, nobody is told
        assertThat(m.journalSays()).endsWith("hermod: a camera of this machine begins to be lent\n");
        m.asked("sense-back eye");
        assertThat(m.journalSays()).endsWith("hermod: a camera of this machine is lent no more\n");
    }

    @Test
    void whoever_is_at_a_text_console_is_told_there_and_whoever_came_over_the_network_is_not() throws Exception {
        Files.writeString(dir.resolve("environment"), "HOME=/home/kid\n");
        m.session("2", "kid", 1000, "Type=tty", "TTY=tty3");
        m.session("7", "lee", 1001, "Type=tty", "Seat=", "TTY=pts/1");
        m.session("c1", "gdm", 120, "Class=greeter");
        lent("eye");
        assertThat(dir.resolve("dev/tty3")).content().isEqualTo("\r\nA camera of this machine is being used through Hermod. To end it: hermod mine\r\n");
        assertThat(notices()).isEmpty();
        m.asked("sense-back eye");
        assertThat(dir.resolve("dev/tty3")).content().isEqualTo("\r\nThe camera of this machine is not used through Hermod any more.\r\n");
        for (var no : List.of("pts/1", "../video0", "")) {
            m.session("2", "kid", 1000, "Type=tty", "TTY=" + no);
            assertThat(lend("eye")).as(no).isEqualTo("hermod: the terminal of whoever is logged in at this machine is one that this cannot use");
        }
    }

    @Test
    void a_desktop_that_was_begun_at_a_text_console_or_is_not_in_front_is_told_as_one() throws Exception {
        m.session("2", "kid", 1000, "Type=tty", "TTY=tty3");
        m.drawn("tty3", "1");
        Files.writeString(dir.resolve("environment"), "HOME=/home/kid\nDISPLAY=:0\n");
        var eye = digits(lent("eye"));
        assertThat(notices()).as("where they look").containsExactly(notice("tell", "kid", "camera", eye, "2"));
        assertThat(dir.resolve("dev/tty3")).as("and behind it, for when they leave it").content().contains("A camera of this machine is being used");
        m.asked("sense-back eye");
        m.says("notice-fails");
        assertThat(lend("eye")).as("and it counts only when that worked").startsWith("hermod: whoever is logged in at this machine cannot be told");
        m.saysNoMore("notice-fails");
        var cannot = "hermod: whether whoever is logged in at a text console of this machine sees it, or a desktop, cannot be told";
        m.says("hangs-environment");
        assertThat(lend("eye")).isEqualTo(cannot);
        m.saysNoMore("hangs-environment");
        // A desktop that does not tell that person's manager of itself: the terminal is hidden behind it, and nothing else reaches them.
        Files.writeString(dir.resolve("environment"), "HOME=/home/kid\n");
        assertThat(lend("eye")).isEqualTo("hermod: something is drawn on the text console of whoever is logged in at this machine, and no notice can be shown there");
        // Nor is it guessed where the kernel does not say, or says something else.
        for (var other : List.of("2", "", "x")) {
            m.drawn("tty3", other);
            assertThat(lend("eye")).as(other).isEqualTo(cannot);
        }
        m.drawn("tty3", "0");
        m.says("perl-fails");
        assertThat(lend("eye")).isEqualTo(cannot);
        m.saysNoMore("perl-fails");
        // Two pictures under one account, one of them on a console: their manager knows of one display, and nobody of which.
        m.drawn("tty3", "1");
        Files.writeString(dir.resolve("environment"), "DISPLAY=:0\n");
        m.session("6", "kid", 1000);
        assertThat(lend("eye")).startsWith("hermod: whoever is logged in at this machine has more than one desktop, here or from afar");
        Files.delete(dir.resolve("sessions/6"));
        assertThat(anySends()).isFalse();
        m.ran();
        m.session("2", "kid", 1000, "State=online"); // locked, or somebody else's is in front
        m.session("3", "lee", 1001);
        m.session("4", "sam", 1002, "State=closing");
        eye = digits(lent("eye"));
        assertThat(notices()).containsExactly(notice("tell", "kid", "camera", eye, "2"), notice("tell", "lee", "camera", eye, "3"));
        m.asked("sense-back eye");
        for (var type : List.of("mir", "unspecified", "")) {
            m.session("5", "eve", 1003, "Type=" + type);
            assertThat(lend("eye")).as(type).isEqualTo("hermod: somebody is logged in at this machine in a way that this does not know, and could not be told");
        }
    }

    @Test
    void whoever_has_a_desktop_and_a_text_console_is_told_at_both_and_each_notice_goes_again() throws Exception {
        Files.writeString(dir.resolve("environment"), "DISPLAY=:0\n");
        m.session("2", "kid", 1000);
        m.session("4", "kid", 1000, "Type=tty", "TTY=tty3");
        var eye = digits(lent("eye"));
        assertThat(notices()).containsExactly(notice("tell", "kid", "camera", eye, "2"), notice("tell", "kid", "camera", eye, "4"));
        assertThat(dir.resolve("dev/tty3")).as("they sit here").content().contains("A camera of this machine is being used");
        m.asked("sense-back eye");
        assertThat(notices()).as("none of them stays").containsExactly(notice("untell", "kid", "camera", eye, "2"), notice("untell", "kid", "camera", eye, "4"));
        assertThat(dir.resolve("dev/tty3")).content().contains("is not used through Hermod any more");
    }

    @Test
    void where_an_account_has_another_desktop_too_here_or_from_afar_nobody_knows_where_the_notice_is_seen() throws Exception {
        var two = "hermod: whoever is logged in at this machine has more than one desktop, here or from afar, and it cannot be told on which of them a notice is seen";
        m.session("2", "kid", 1000);
        for (var type : List.of("x11", "wayland")) {
            m.session("7", "kid", 1000, "Seat=", "Type=" + type);
            assertThat(lend("eye")).as("from afar: " + type).isEqualTo(two);
        }
        m.session("7", "kid", 1000);
        assertThat(lend("eye")).as("two here").isEqualTo(two);
        m.session("2", "kid", 1000, "Type=tty", "TTY=tty3");
        m.session("7", "kid", 1000, "Seat=", "Type=x11");
        m.drawn("tty3", "1");
        Files.writeString(dir.resolve("environment"), "DISPLAY=:10\n");
        assertThat(lend("eye")).as("a picture on a console, and a desktop from afar").isEqualTo(two);
        assertThat(anySends()).isFalse();
        // Whoever sits at the text itself sees their line; and somebody else's desktop from afar is no matter.
        m.drawn("tty3", "0");
        m.asked("sense-back eye");
        lent("eye");
        assertThat(dir.resolve("dev/tty3")).content().contains("is being used");
        m.asked("sense-back eye");
        m.session("2", "kid", 1000);
        m.session("7", "lee", 1001, "Seat=", "Type=x11");
        lent("eye");
        m.asked("sense-back eye");
        m.session("7", "kid", 1000, "Seat=", "Type=x11", "State=closing");
        lent("eye");
    }

    @Test
    void a_picture_in_front_that_is_no_sessions_is_somebody_who_cannot_be_told() throws Exception {
        m.session("2", "kid", 1000, "Type=tty", "TTY=tty1", "VTNr=1");
        Files.writeString(dir.resolve("dev/tty1"), "");
        Files.writeString(dir.resolve("environment"), "");
        m.front("tty7"); // startx -- vt7
        m.drawn("tty7", "1");
        var whose = "hermod: something is drawn on the screen of this machine that belongs to nobody who is logged in, so it cannot be told who sits there";
        assertThat(lend("eye")).isEqualTo(whose);
        m.session("3", "gdm", 120, "Class=greeter", "VTNr=7");
        lent("eye"); // the screen that asks for a password
        m.asked("sense-back eye");
        m.session("3", "lee", 1001, "VTNr=7");
        lent("eye");
        m.asked("sense-back eye");
        m.session("3", "lee", 1001, "VTNr=7", "State=closing");
        assertThat(lend("eye")).isEqualTo(whose);
        m.drawn("tty7", "0");
        lent("eye"); // a terminal that shows text, with nobody logged in there
        m.asked("sense-back eye");
        m.drawn("tty7", "x");
        for (var front : List.of("tty7", "", "ttyS0", "tty1;x")) {
            m.front(front);
            assertThat(lend("eye")).as(front).isEqualTo("hermod: what the screen of this machine shows now cannot be told");
        }
    }

    @Test
    void where_it_cannot_be_written_down_who_was_told_the_refusal_says_so() throws Exception {
        m.session("2", "kid", 1000);
        lent("ear"); // makes the folder
        Files.createDirectory(m.run.resolve("sensed/eye.told")); // in the place of a full /run
        assertThat(lend("eye")).isEqualTo("hermod: that whoever is at this machine was told could not be written down");
        assertThat(m.active("hermod-see-" + "x")).isFalse();
    }

    @Test
    void a_session_of_which_the_system_says_nothing_is_not_passed_over_unless_it_has_ended() throws Exception {
        m.session("2", "kid", 1000);
        m.says("show-fails");
        assertThat(lend("eye")).isEqualTo("hermod: who is logged in at this machine cannot be told now");
        assertThat(anySends()).isFalse();
        m.saysNoMore("show-fails");
        Files.writeString(dir.resolve("sessions/2"), "Name=kid\n"); // an answer that does not say whose session it is
        assertThat(lend("eye")).isEqualTo("hermod: who is logged in at this machine cannot be told now");
        m.says("ends-meanwhile");
        lent("eye");
        assertThat(notices()).as("nobody is there any more").isEmpty();
    }

    // ── what root looks at by itself while it lasts ──

    private java.util.concurrent.CompletableFuture<DevicesRig.Said> watches(String name, String digits) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return m.root("watch", name, digits); } catch (Exception e) { throw new IllegalStateException(e); } });
    }

    @Test
    void whoever_comes_while_it_is_lent_is_told_by_root_whether_or_not_the_service_asks() throws Exception {
        var eye = digits(lent("eye"));
        m.ran();
        var watch = watches("eye", eye);
        Thread.sleep(500);
        assertThat(notices()).as("nobody is there").isEmpty();
        m.session("5", "lee", 1001);
        assertThat(DevicesRig.soon(() -> Files.exists(m.run.resolve("sensed/eye.told")))).isTrue();
        Thread.sleep(1500);
        assertThat(notices()).as("once").containsExactly(notice("tell", "lee", "camera", eye, "5"));
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).code()).as("and it ends with the loan").isZero();
    }

    @Test
    void a_notice_that_was_not_shown_is_not_taken_for_one_and_after_three_the_camera_is_taken_back() throws Exception {
        var eye = digits(lent("eye"));
        m.says("notice-fails"); // a desktop that has only just begun
        m.session("5", "lee", 1001);
        m.ran();
        var watch = watches("eye", eye);
        var said = watch.get(30, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(notices().stream().filter(l -> l.contains("carry.sh tell"))).hasSize(3);
        assertThat(anySends()).isFalse();
        assertThat(said.out()).contains("hermod: a camera of this machine is taken back: whoever is logged in at this machine cannot be told that a camera of it is used");

        eye = digits(lentWhile("notice-fails"));
        watch = watches("eye", eye);
        assertThat(DevicesRig.soon(() -> m.ranSoFar().stream().anyMatch(l -> l.contains("carry.sh tell")))).isTrue();
        m.saysNoMore("notice-fails");
        assertThat(DevicesRig.soon(() -> Files.exists(m.run.resolve("sensed/eye.told")))).as("shown the next time, it is lent on").isTrue();
        assertThat(anySends()).isTrue();
        m.asked("sense-back eye");
        watch.get(20, java.util.concurrent.TimeUnit.SECONDS);
    }

    /** Lent with nobody there, and then somebody is there whom nothing reaches yet. */
    private Path lentWhile(String fails) throws Exception {
        Files.delete(dir.resolve("sessions/5"));
        var at = lent("eye");
        m.says(fails);
        m.session("6", "lee", 1001);
        m.ran();
        return at;
    }

    /** Somebody has root's lock, or what was its lock, open for reading only, and holds it. */
    private Process holds(Path lock) throws Exception {
        var p = new ProcessBuilder("flock", lock.toString(), "sleep", "40").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        Thread.sleep(300);
        return p;
    }

    @Test
    void where_root_is_kept_from_its_turn_the_camera_ends_and_nobody_but_root_reaches_what_keeps_it() throws Exception {
        m.whoEvery = "60"; // as it is on a machine: being shut out three times running comes first
        Files.writeString(m.run.resolve("lock"), ""); // where it was, for the service's group to open
        Files.createDirectories(m.run.resolve("own"));
        Files.setPosixFilePermissions(m.run.resolve("own"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var before = holds(m.run.resolve("lock"));
        try {
            m.session("2", "kid", 1000);
            var at = lent("eye");
            var eye = digits(at);
            assertThat(m.run.resolve("lock")).as("nothing waits for the old one").doesNotExist();
            assertThat(Files.getPosixFilePermissions(m.run.resolve("own"))).isEqualTo(PosixFilePermissions.fromString("rwx------"));
            assertThat(m.run.resolve("own/lock")).exists();
            m.ran();
            var held = holds(m.run.resolve("own/lock")); // whoever does it all the same
            try {
                var watch = watches("eye", eye);
                assertThat(DevicesRig.soon(() -> !anySends())).isTrue();
                assertThat(at.resolve("in")).as("what was made for it cannot be put away without its turn").exists();
                assertThat(watch.isDone()).as("so it goes on trying").isFalse();
                Ends.stop(held);
                var said = watch.get(20, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(said.out()).containsOnlyOnce("hermod: a camera or a microphone of this machine is taken back: root's own look at it was kept from its turn");
                assertThat(at).as("the service sees that it lends no more").doesNotExist();
                assertThat(m.run.resolve("sensed")).isEmptyDirectory();
                assertThat(notices()).as("and nobody goes on reading that it is used").containsExactly(notice("untell", "kid", "camera", eye, "2"));
            } finally {
                Ends.stop(held);
            }
        } finally {
            Ends.stop(before);
        }
    }

    /** How many rounds of the watch had their turn: each asks once whether the unit runs. */
    private long rounds() throws Exception { return m.ranSoFar().stream().filter(l -> l.startsWith("systemctl is-active hermod-see-")).count(); }

    private boolean toldOf(String name) { return Files.exists(m.run.resolve("sensed/" + name + ".told")); }

    @Test
    void who_is_in_the_way_only_when_a_look_is_due_does_not_keep_root_from_looking() throws Exception {
        m.looksEvery = "0.5";
        m.whoEvery = "3"; // so at every sixth round, and somewhat before
        var eye = digits(lent("eye"));
        m.ran();
        var watch = watches("eye", eye);
        assertThat(DevicesRig.soon(() -> rounds() >= 1)).isTrue();
        Thread.sleep(200);
        m.session("5", "lee", 1001);
        // The service asks for something slow just before each sixth round, counted from the first, and lets the others be.
        long turns = 6;
        for (int time = 0; time < 2 && !toldOf("eye"); time++, turns += 5) {
            long until = turns;
            assertThat(DevicesRig.soon(() -> toldOf("eye") || rounds() >= until)).isTrue();
            if (toldOf("eye")) break;
            var held = new ProcessBuilder("flock", m.run.resolve("own/lock").toString(), "sleep", "1.7").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try { Ends.code(held, 10); } finally { Ends.stop(held); }
        }
        long now = rounds();
        DevicesRig.soon(() -> toldOf("eye") || rounds() >= now + 2);
        assertThat(toldOf("eye")).as("a look that was missed is made up at the next turn").isTrue();
        assertThat(anySends()).as("and that is no reason to end it").isTrue();
        m.asked("sense-back eye");
        watch.get(20, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    void where_nobody_was_seen_well_for_twice_the_time_the_loan_ends_whatever_the_reason() throws Exception {
        m.looksEvery = "3"; // a round takes longer than the time in which somebody is to be told
        var eye = digits(lent("eye"));
        m.says("notice-fails");
        m.session("5", "lee", 1001);
        m.ran();
        var said = watches("eye", eye).get(30, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(said.out()).contains("hermod: a camera of this machine is taken back: who is at this machine was not seen for too long");
        assertThat(notices().stream().filter(l -> l.contains("carry.sh tell")).count()).as("before the third try").isLessThan(3);
        assertThat(anySends()).isFalse();
    }

    @Test
    void after_the_machine_has_slept_a_desktop_that_still_wakes_has_its_three_tries() throws Exception {
        m.looksEvery = "3"; // each round as after a sleep: longer than twice the time in which somebody is to be seen
        m.wokeAfter = "2";
        var eye = digits(lent("eye"));
        m.says("notice-fails");
        m.session("5", "lee", 1001);
        m.ran();
        var watch = watches("eye", eye);
        assertThat(DevicesRig.soon(() -> m.ranSoFar().stream().filter(l -> l.contains("carry.sh tell")).count() == 2)).isTrue();
        m.saysNoMore("notice-fails");
        assertThat(DevicesRig.soon(() -> toldOf("eye"))).isTrue();
        assertThat(anySends()).isTrue();
        m.asked("sense-back eye");
        watch.get(20, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Test
    void one_late_answer_about_what_is_plugged_in_ends_no_loan_and_three_running_do_and_say_so() throws Exception {
        var watch = watches("eye", digits(lent("eye")));
        assertThat(DevicesRig.soon(() -> rounds() >= 1)).isTrue();
        for (int i = 0; i < 2; i++) {
            Files.writeString(dir.resolve("late-answers"), "2"); // two rounds, and then it answers again
            assertThat(DevicesRig.soon(() -> !Files.exists(dir.resolve("late-answers")))).isTrue();
            long now = rounds();
            assertThat(DevicesRig.soon(() -> rounds() >= now + 3)).isTrue();
            assertThat(anySends()).as("two running, and another two after an answer").isTrue();
        }
        Files.writeString(dir.resolve("late-answers"), "99");
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).contains("hermod: a camera of this machine is taken back: the system did not say, three times running, what is plugged in here").doesNotContain("another is in its place");
        assertThat(anySends()).isFalse();
    }

    @Test
    void another_device_in_its_place_while_it_is_lent_ends_the_loan() throws Exception {
        for (var how : List.of("gone", "another number", "another make")) {
            m.camera("video0", 0, DevicesRig.usb("046d:0825", "ABC123", PORT3));
            var watch = watches("eye", digits(lent("eye")));
            Thread.sleep(400);
            assertThat(anySends()).as("while it is the same").isTrue();
            switch (how) {
                case "gone" -> m.noCamera("video0");
                case "another number" -> { m.noCamera("video0"); m.camera("video9", 0, DevicesRig.usb("046d:0825", "ABC123", PORT3)); }
                default -> m.camera("video0", 0, DevicesRig.usb("1111:2222", "", PORT3));
            }
            assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).as(how).contains("hermod: a camera of this machine is taken back: it is not plugged in any more, or another is in its place");
            assertThat(anySends()).as(how).isFalse();
            m.noCamera("video9");
        }
        // A sound card in the same port, of the same make: another plugging-in is another.
        var watch = watches("ear", digits(lent("ear")));
        Thread.sleep(400);
        m.plugging(2, 3, 18);
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).contains("hermod: a microphone of this machine is taken back");
    }

    @Test
    void what_ended_by_itself_is_tidied_by_root_and_whoever_was_told_hears_of_it() throws Exception {
        m.session("2", "kid", 1000);
        var at = lent("eye");
        var watch = watches("eye", digits(at));
        Files.delete(dir.resolve("active/hermod-see-" + digits(at) + ".service")); // its twelve hours are over
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).contains("hermod: a camera of this machine is lent no more");
        assertThat(at).doesNotExist();
        assertThat(notices()).contains(notice("untell", "kid", "camera", digits(at), "2"));
        assertThat(m.root("watch", "eye", "x").code()).isNotZero();
    }

    // ── for whoever runs the machine ──

    @Test
    void root_writes_down_where_a_device_is_and_what_it_says_and_not_the_number_that_it_has_now() throws Exception {
        m.root("drop", "eye");
        m.root("drop", "ear");
        assertThat(m.root("add", "look", "camera", "video0").last()).isEqualTo("ok " + EYE);
        assertThat(m.list.resolve("look")).content().isEqualTo("camera " + EYE + "\n");
        assertThat(m.root("add", "two", "camera", "video0").last()).isEqualTo("hermod: this machine lends that camera already, under the name look; stop that first");
        assertThat(m.root("add", "two", "camera", "video1").last()).startsWith("hermod: video1 gives no picture");
        assertThat(m.root("add", "two", "camera", "video7").last()).isEqualTo("hermod: there is no video device video7 here now");
        for (var no : List.of("sda", "/dev/video0", "../video0", "video", "")) assertThat(m.root("add", "two", "camera", no).last()).as(no).startsWith("hermod: a camera is found by its video device");
        m.camera("video2", 0, DevicesRig.usb("1111:2222", "", PORT4));
        assertThat(m.root("add", "two", "camera", "video2").last()).isEqualTo("ok " + PORT4 + "/1111:2222/-/0");
        // A serial number in letters that cannot be written down is still one, and another than none.
        m.camera("video2", 0, DevicesRig.usb("1111:2222", "a b/c", PORT4));
        assertThat(m.root("add", "two", "camera", "video2").last()).matches("ok " + java.util.regex.Pattern.quote(PORT4) + "/1111:2222/sum-[0-9]+/0");
        for (var strange : List.of("", "ID_PATH=a b", "ID_PATH=x;reboot", "ID_PATH=a/b")) {
            m.camera("video8", 0, "ID_V4L_CAPABILITIES=:capture:", strange);
            assertThat(m.root("add", "four", "camera", "video8").last()).as(strange).startsWith("hermod: the system does not say what that camera is and where it is plugged in");
        }
        m.noCamera("video8");
        assertThat(m.root("add", "listen", "microphone", "hw:Webcam,0").last()).isEqualTo("ok " + EAR);
        assertThat(m.root("add", "built-in", "microphone", "hw:PCH,0").last()).isEqualTo("ok pci-0000:00:1f.3/8086:7728/-/0");
        for (var no : List.of("hw:Webcam,1", "hw:PCH,3", "hw:Other,0")) assertThat(m.root("add", "five", "microphone", no).last()).as(no).startsWith("hermod: there is no sound card here called so that records");
        for (var no : List.of("hw:2,0", "default", "plughw:Webcam,0", "hw:We;b,0", "hw:Webcam")) assertThat(m.root("add", "five", "microphone", no).last()).as(no).startsWith("hermod: a microphone is found by the id of its sound card");
        assertThat(m.root("add", "Two", "camera", "video0").last()).startsWith("hermod: a device's name is a small word");
        assertThat(m.list.resolve("five")).doesNotExist();
    }

    @Test
    void what_was_there_before_comes_back_when_the_new_one_is_refused_elsewhere() throws Exception {
        m.camera("video2", 0, DevicesRig.usb("1111:2222", "", PORT4));
        m.root("add", "eye", "camera", "video2");
        assertThat(m.root("undo", "eye").last()).isEqualTo("ok");
        assertThat(m.list.resolve("eye")).content().isEqualTo("camera " + EYE + "\n");
        assertThat(m.root("add", "new", "camera", "video2").last()).startsWith("ok ");
        m.root("undo", "new");
        assertThat(m.list.resolve("new")).as("and what was not there goes").doesNotExist();
        m.root("drop", "eye");
        m.root("undo", "eye");
        assertThat(m.list.resolve("eye")).doesNotExist();
        // What it was before it became something else is nothing to go back to.
        m.root("add", "eye", "camera", "video0");
        m.root("add", "eye", "camera", "video2");
        m.root("add", "eye", "speakers");
        m.root("undo", "eye");
        assertThat(m.list.resolve("eye")).doesNotExist();
        // What cannot be ended keeps nothing that was refused in the list.
        m.root("add", "eye", "camera", "video0");
        lent("eye");
        m.root("add", "eye", "camera", "video2");
        m.says("will-not-stop");
        assertThat(m.root("undo", "eye").last()).isEqualTo("hermod: what is sent from it could not be ended");
        assertThat(m.list.resolve("eye")).content().isEqualTo("camera " + EYE + "\n");
        assertThat(m.root("drop", "eye").last()).isEqualTo("hermod: what is sent from it could not be ended");
        assertThat(m.list.resolve("eye")).doesNotExist();
        m.saysNoMore("will-not-stop");
        assertThat(m.root("drop", "eye").last()).isEqualTo("ok");
    }

    @Test
    void what_root_wrote_down_is_for_nobody_else_to_read() throws Exception {
        assertThat(m.root("setup", "lend", "camera").last()).startsWith("ok: ");
        assertThat(Files.getPosixFilePermissions(m.list)).as("also where an earlier setting up left it open").isEqualTo(PosixFilePermissions.fromString("rwx------"));
        m.root("remove");
        m.root("setup", "lend", "speakers");
        assertThat(Files.getPosixFilePermissions(m.list)).isEqualTo(PosixFilePermissions.fromString("rwx------"));
    }

    @Test
    void a_machine_on_which_the_unit_is_not_closed_off_lends_none() throws Exception {
        m.setUpFor("lend", null);
        for (var c : List.of(List.of("41", "open another device"), List.of("42", "reach the network"), List.of("44", "write outside its own folder"), List.of("48", "see what others have in /run"), List.of("52", "write outside its own folder, see what others have in /run"), List.of("55", "open another device, reach the network, write outside its own folder, see what others have in /run"))) {
            m.tried("camera");
            Files.writeString(dir.resolve("could"), c.get(0));
            assertThat(m.root("setup", "lend", "camera").last()).isEqualTo("hermod: what sends from a camera or a microphone cannot be closed off on this machine, so none is lent. It could " + c.get(1));
            assertThat(m.list.resolve(".lend")).as("nothing was set up").doesNotExist();
            assertThat(Files.readString(m.list.resolve(".closed-off-camera"))).as("and what an earlier trial found does not hold any more").startsWith("failed ");
            assertThat(m.ran()).noneMatch(l -> l.contains("install")).anyMatch(l -> l.matches("systemctl stop hermod-try-[0-9]+\\.service"));
        }
        for (var no : List.of("1", "39", "56", "124", "203", "226")) {
            Files.writeString(dir.resolve("could"), no);
            assertThat(m.root("setup", "lend", "microphone").last()).as("any other end is none: " + no).isEqualTo("hermod: whether a camera or a microphone can be closed off here could not be tried, so none is lent");
        }
        Files.delete(dir.resolve("could"));
        Files.delete(m.proc.resolve("1/ns/net"));
        assertThat(m.root("setup", "lend", "microphone").last()).contains("does not say which network it is in");
        Files.createSymbolicLink(m.proc.resolve("1/ns/net"), Path.of("net:[4026531840]"));
        Files.delete(dir.resolve("dev/fuse"));
        assertThat(m.root("setup", "lend", "microphone").last()).startsWith("hermod: whether a camera or a microphone can be closed off here cannot be tried, so none is lent");
        Files.writeString(dir.resolve("dev/fuse"), "");
        Files.setPosixFilePermissions(dir.resolve("dev/fuse"), PosixFilePermissions.fromString("rw-rw-rw-"));
        assertThat(m.root("setup", "lend", "microphone").last()).startsWith("ok: ");
        String tried;
        try (var all = Files.list(dir.resolve("units"))) { tried = all.map(f -> f.getFileName().toString()).filter(n -> n.startsWith("hermod-try-")).reduce((x, y) -> y).orElseThrow(); }
        assertThat(m.unit(tried)).as("with the very words that the unit has which sends").contains("--wait", "DynamicUser=yes", "DevicePolicy=closed", "PrivateNetwork=yes", "ProtectSystem=strict", "ProtectHome=yes", "PrivateTmp=yes", "NoNewPrivileges=yes", "CapabilityBoundingSet=",
            "ProtectProc=invisible", "ProtectKernelTunables=yes", "PrivateIPC=yes", "RestrictNamespaces=yes", "RestrictAddressFamilies=AF_UNIX", "InaccessiblePaths=-/run/dbus", "TemporaryFileSystem=/run:ro", "InaccessiblePaths=-/dev/shm", "RuntimeMaxSec=20",
            "DeviceAllow=" + dir.resolve("dev/hermod-none") + " rw", "closed-off", dir.resolve("dev/fuse").toString(), "net:[4026531840]", "SuccessExitStatus=143 40");
        assertThat(m.unit(tried).get(m.unit(tried).size() - 1)).as("and which folders everybody's /tmp and the like are, for the first program").matches("/tmp=[0-9]+:[0-9]+,/var/tmp=[0-9]+:[0-9]+,/dev/mqueue=[0-9]+:[0-9]+,");
        // An end that counts as a good one is told as 0 by systemd-run, and is the one of a trial that could do nothing.
        Files.writeString(dir.resolve("could"), "0");
        assertThat(m.root("setup", "lend", "microphone").last()).startsWith("ok: ");
        Files.delete(dir.resolve("could"));
        // What it must not write is there, and the group that it has may write it: nobody can put something of theirs in its place first.
        assertThat(Files.readString(dir.resolve("elsewhere")).strip()).as("the file, and the folder that it is in").isEqualTo("660 755");
        assertThat(m.ran()).as("and nobody but that group").anyMatch(l -> l.matches("chown 0:audio .*/x"));
        assertThat(LendingDesk.empty(m.seats)).isTrue();
    }

    /** How many trials of the closing off were begun since this was asked last. */
    private long trials() throws Exception { return m.ran().stream().filter(l -> l.startsWith("systemd-run hermod-try-")).count(); }

    private static final String FAILED = "hermod: what sends from a camera or a microphone cannot be closed off on this machine, so none is lent; to have it tried again there, as root: devices.sh setup lend camera";

    @Test
    void setting_up_says_what_whoever_is_at_the_screen_will_see() throws Exception {
        assertThat(m.root("setup", "lend", "camera").out()).contains("hermod: whoever is at the screen of this machine sees a notice while one is used, and it goes when it is over");
        m.says("old-notices");
        assertThat(m.root("setup", "lend", "camera").out()).as("an older one is no reason to refuse").contains("a second one when it is over").contains("\nok: ");
    }

    @Test
    void where_the_machine_is_another_than_when_it_was_tried_root_tries_it_anew_by_itself_and_then_lends() throws Exception {
        List<ThrowingRunnable> changes = List.of(() -> Files.writeString(dir.resolve("systemd-version"), "257.1-1\n"), () -> m.kernel = "7.0.0-49-generic",
            () -> Files.writeString(dir.resolve("scripts/devices.sh"), "# another\n"), () -> Files.writeString(dir.resolve("scripts/carry.sh"), "# another\n"),
            () -> Files.delete(m.run.resolve("own/closed-off-camera"))); // as after a start of the machine, which may be with other options for the kernel
        for (var change : changes) {
            change.run();
            m.ran();
            lent("eye");
            assertThat(trials()).isEqualTo(1);
            m.asked("sense-back eye");
            lent("eye");
            assertThat(trials()).as("and not again while it is the same").isZero();
            m.asked("sense-back eye");
        }
        var kept = m.run.resolve("own/closed-off-camera");
        assertThat(Files.getPosixFilePermissions(kept)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(Files.getPosixFilePermissions(kept.getParent())).as("where root alone enters").isEqualTo(PosixFilePermissions.fromString("rwx------"));
        // That one passed is good until the next start of the machine: where an earlier version kept it for longer, that counts for nothing.
        m.setUpFor("closed-off-camera", Files.readString(kept).strip());
        Files.delete(kept);
        lent("eye");
        assertThat(trials()).isEqualTo(1);
        m.asked("sense-back eye");
        lent("ear");
        assertThat(trials()).as("for a microphone it is another trial").isEqualTo(1);
        // With the very words with which it is tried at setting up.
        var byItself = lastTrial();
        m.root("setup", "lend", "microphone");
        assertThat(lastTrial()).isEqualTo(byItself);
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    /** What the last trial was started with, without the numbers that are new each time. */
    private List<String> lastTrial() throws Exception {
        try (var all = Files.list(dir.resolve("units"))) {
            var last = all.filter(f -> f.getFileName().toString().startsWith("hermod-try-")).max(java.util.Comparator.comparing(f -> f.toFile().lastModified())).orElseThrow();
            return Files.readAllLines(last).stream().map(w -> w.replaceAll("hermod-try-[0-9]+", "hermod-try").replaceAll("/seats/[0-9]+\\.[A-Za-z0-9]+", "/seats/one")).toList();
        }
    }

    @Test
    void where_it_fails_then_nothing_is_lent_and_asking_again_has_root_do_nothing_more() throws Exception {
        m.kernel = "7.0.0-49-generic";
        Files.writeString(dir.resolve("could"), "42");
        assertThat(lend("eye")).isEqualTo("hermod: what sends from a camera or a microphone cannot be closed off on this machine, so none is lent. It could reach the network");
        assertThat(m.journalSays()).as("whoever runs the machine finds why").contains("hermod: a camera of this machine was not lent: what sends from a camera or a microphone cannot be closed off on this machine, so none is lent. It could reach the network");
        assertThat(trials()).isEqualTo(1);
        Files.delete(dir.resolve("could")); // it would pass now
        for (int i = 0; i < 3; i++) assertThat(lend("eye")).isEqualTo(FAILED);
        assertThat(trials()).as("whoever has the service's account cannot have it tried until it passes").isZero();
        assertThat(anySends()).isFalse();
        // What failed at setting up counts more than what passed for a loan.
        Files.writeString(dir.resolve("could"), "42");
        m.root("setup", "lend", "camera");
        Files.writeString(m.run.resolve("own/closed-off-camera"), Files.readString(m.list.resolve(".closed-off-camera")).substring("failed ".length()));
        Files.setPosixFilePermissions(m.run.resolve("own/closed-off-camera"), PosixFilePermissions.fromString("rw-------")); // as root writes it, or it would not be believed anyway
        m.ran();
        assertThat(lend("eye")).isEqualTo(FAILED);
        assertThat(trials()).isZero();
        // Whoever runs the machine has it tried again, and so has a new start or another kernel.
        Files.delete(dir.resolve("could"));
        m.root("setup", "lend", "camera");
        lent("eye");
    }

    @Test
    void a_trial_that_could_not_be_made_or_of_another_machine_than_this_is_kept_as_nothing() throws Exception {
        m.kernel = "7.0.0-49-generic";
        Files.delete(m.run.resolve("own/closed-off-camera")); // the kernel is another since a start of the machine
        for (var end : List.of("1", "124", "203")) {
            Files.writeString(dir.resolve("could"), end);
            assertThat(lend("eye")).as(end).isEqualTo("hermod: whether a camera or a microphone can be closed off here could not be tried, so none is lent");
            assertThat(m.run.resolve("own/closed-off-camera")).doesNotExist();
        }
        Files.delete(dir.resolve("could"));
        m.says("changes-meanwhile");
        assertThat(lend("eye")).isEqualTo("hermod: this machine was given another Hermod or another system just now; ask again");
        assertThat(m.run.resolve("own/closed-off-camera")).doesNotExist();
        m.saysNoMore("changes-meanwhile");
        Files.writeString(dir.resolve("systemd-version"), "");
        assertThat(lend("eye")).as("a systemd that does not say which it is").isEqualTo("hermod: with what this machine closes a camera or a microphone off cannot be told now, so none is lent");
        Files.delete(dir.resolve("systemd-version"));
        // One that hangs is waited for no longer than the service waits for the answer.
        m.patience = 4;
        m.says("hangs-run");
        long began = System.nanoTime();
        assertThat(lend("eye")).startsWith("hermod: whether a camera or a microphone can be closed off here could not be tried");
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(m.patience + 8));
        m.saysNoMore("hangs-run");
        m.patience = 20;
        assertThat(LendingDesk.empty(m.seats)).as("and nothing of the trials is left").isTrue();
        // What others may write is not believed.
        lent("eye");
        m.asked("sense-back eye");
        Files.setPosixFilePermissions(m.run.resolve("own/closed-off-camera"), PosixFilePermissions.fromString("rw-rw-rw-"));
        m.ran();
        lent("eye");
        assertThat(trials()).isEqualTo(1);
    }

    @Test
    void a_request_that_waited_while_hermod_was_exchanged_vouches_for_nothing_of_the_new_one() throws Exception {
        m.asked("sense-back eye"); // makes the lock
        m.ran();
        Files.delete(m.run.resolve("own/closed-off-camera"));
        var held = holds(m.run.resolve("own/lock"));
        try {
            var asked = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return lend("eye"); } catch (Exception e) { throw new IllegalStateException(e); } });
            Thread.sleep(1200); // it has begun, with the script as it was, and waits for its turn
            Files.writeString(dir.resolve("scripts/carry.sh"), "# another\n");
            Ends.stop(held);
            assertThat(asked.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("hermod: this machine was given another Hermod or another system just now; ask again");
            assertThat(trials()).as("it would have been tried with the earlier words").isZero();
            assertThat(m.run.resolve("own/closed-off-camera")).doesNotExist();
        } finally {
            Ends.stop(held);
        }
        lent("eye"); // and the next one is of the new
        assertThat(trials()).isEqualTo(1);
    }

    @Test
    void whoever_puts_a_newer_hermod_on_the_machine_has_it_tried_at_once_for_what_it_lends() throws Exception {
        m.root("drop", "ear");
        m.ran();
        assertThat(m.root("try").last()).isEqualTo("ok");
        assertThat(trials()).as("it is the same machine").isZero();
        Files.writeString(dir.resolve("scripts/carry.sh"), "# another\n");
        assertThat(m.root("try").out()).isEqualTo("ok\n");
        assertThat(trials()).as("the camera, and no microphone, for none is lent").isEqualTo(1);
        lent("eye");
        assertThat(trials()).as("and the first loan does not wait for it").isZero();
        m.asked("sense-back eye");
        Files.writeString(dir.resolve("scripts/carry.sh"), "# a third\n");
        Files.writeString(dir.resolve("could"), "41");
        assertThat(m.root("try").out()).startsWith("hermod: no camera of this machine is lent now: what sends from a camera or a microphone cannot be closed off on this machine").endsWith("\nok\n");
        m.root("remove");
        m.ran();
        assertThat(m.root("try").out()).as("a machine that lends nothing").isEqualTo("ok\n");
        assertThat(m.ran()).isEmpty();
        assertThat(Files.readString(Path.of("src/main/dist/install.sh"))).contains("if [ -d \"$tree/etc/hermod-devices\" ]; then within $((patience * 3)) sh \"$now/devices.sh\" try ");
    }

    @Test
    void a_loan_ends_where_a_trial_failed_since_or_the_machine_became_another() throws Exception {
        var watch = watches("eye", digits(lent("eye")));
        assertThat(DevicesRig.soon(() -> rounds() >= 3)).isTrue();
        assertThat(anySends()).isTrue();
        var was = Files.readString(m.run.resolve("own/closed-off-camera"));
        m.setUpFor("closed-off-camera", "failed " + was.strip()); // by a setup that did not get its turn to end what is lent
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).contains("hermod: a camera of this machine is taken back: it was seen that what sends cannot be closed off on this machine");
        assertThat(anySends()).isFalse();

        m.setUpFor("closed-off-camera", null); // set up again, and well this time
        m.tried("camera");
        m.ran(); // the rounds of the one before are not counted
        watch = watches("eye", digits(lent("eye")));
        assertThat(DevicesRig.soon(() -> rounds() >= 3)).isTrue();
        m.ran();
        Files.writeString(dir.resolve("scripts/devices.sh"), "# another\n");
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).contains("hermod: a camera of this machine is taken back: Hermod or the system of this machine is another now than when it began");
        assertThat(trials()).as("the earlier script vouches for nothing of the new one").isZero();

        watch = watches("eye", digits(lent("eye"))); // tried anew
        Files.delete(m.run.resolve("own/closed-off-camera"));
        assertThat(watch.get(20, java.util.concurrent.TimeUnit.SECONDS).out()).contains("hermod: a camera of this machine is taken back: it is not known any more whether what sends can be closed off on this machine");
        assertThat(anySends()).isFalse();
    }

    @Test
    void a_trial_that_fails_later_ends_what_is_lent_of_that_sort() throws Exception {
        lent("eye");
        lent("ear");
        Files.writeString(dir.resolve("could"), "42");
        var said = m.root("setup", "lend", "camera");
        assertThat(said.last()).as("and why is said last, for whoever asked from elsewhere").endsWith("so none is lent. It could reach the network");
        assertThat(m.run.resolve("sensed/eye")).doesNotExist();
        assertThat(m.run.resolve("sensed/ear")).as("the other was tried by itself").exists();
        m.asked("sense-back ear");
        assertThat(anySends()).isFalse();
    }

    @Test
    void a_port_for_usb_2_is_another_place_than_the_one_for_usb_3_with_its_number() throws Exception {
        m.root("drop", "eye");
        m.onBus("video0", 3, "2.00");
        var two = PORT3.replace("usb-0:", "usbv2-0:") + "/046d:0825/ABC123/0";
        assertThat(m.root("add", "eye", "camera", "video0").last()).isEqualTo("ok " + two);
        assertThat(m.asked("sense-lend eye " + two)).endsWith("/in");
        m.asked("sense-back eye");
        m.onBus("video0", 4, "3.10"); // the same words of the same camera, and udev calls the place the same
        assertThat(m.asked("sense-lend eye " + two)).startsWith("hermod: it is not plugged in now, or not where it was");
        m.onBus("video0", 5, null); // which it is, is not said
        assertThat(m.asked("sense-lend eye " + two)).isEqualTo("hermod: what is plugged in here cannot be told now");
    }

    @Test
    void where_root_keeps_its_lock_nothing_is_ever_deleted() throws Exception {
        var own = m.run.resolve("own");
        for (var s : Senses.SORTS) Files.delete(own.resolve("closed-off-" + s));
        Files.delete(own);
        // Something else in its place is refused, and stays: another request may be at work with what is there.
        var other = Files.writeString(own, "something");
        assertThat(lend("eye")).isEqualTo("hermod: " + own + " is not root's alone");
        assertThat(other).content().isEqualTo("something");
        assertThat(anySends()).isFalse();
        Files.delete(other);
        lent("eye");
        var folder = Files.readAttributes(own, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        m.asked("sense-back eye");
        assertThat(Files.readAttributes(own, java.nio.file.attribute.BasicFileAttributes.class).fileKey()).isEqualTo(folder);
    }

    @Test
    void setting_up_brings_what_that_sort_needs_and_remove_takes_exactly_that_away() throws Exception {
        for (var s : List.of(List.of("camera", "ffmpeg", "ffmpeg"), List.of("microphone", "arecord", "alsa-utils"))) {
            Files.delete(m.bin.resolve(s.get(1)));
            Files.deleteIfExists(m.bin.resolve("notify-send"));
            Files.deleteIfExists(dir.resolve("purged"));
            m.ran();
            assertThat(m.root("setup", "lend", s.get(0)).last()).startsWith("ok: ").endsWith("; brought from the archive: " + s.get(2) + " libnotify-bin");
            m.root("remove");
            assertThat(dir.resolve("purged")).content().isEqualTo(s.get(2) + "\nlibnotify-bin\n");
            Files.delete(dir.resolve("installed"));
        }
    }

    @Test
    void drop_and_remove_end_what_sends_first() throws Exception {
        m.session("2", "kid", 1000);
        var eye = digits(lent("eye"));
        var ear = digits(lent("ear"));
        assertThat(m.root("drop", "eye").last()).isEqualTo("ok");
        assertThat(m.active("hermod-see-" + eye)).isFalse();
        assertThat(m.active("hermod-hear-" + ear)).isTrue();
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(anySends()).isFalse();
        assertThat(m.ran()).as("and what looks meanwhile").contains("systemctl stop hermod-watch-" + ear + ".service");
        assertThat(m.seats).doesNotExist();
    }

    @Test
    void remove_does_not_say_that_nothing_is_left_where_the_system_did_not_answer() throws Exception {
        lent("eye");
        m.says("list-fails");
        var said = m.root("remove");
        assertThat(said.last()).startsWith("hermod: the system did not answer whether anything still sends from a camera or a microphone here");
        assertThat(said.code()).isNotZero();
        assertThat(m.run).as("what is known of them stays, for the next time").exists();
        m.saysNoMore("list-fails");
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
    }

    @Test
    void remove_does_not_say_that_nothing_is_left_while_something_still_sends() throws Exception {
        var ear = digits(lent("ear"));
        Files.delete(m.run.resolve("sensed/ear")); // written down nowhere any more
        m.says("will-not-stop");
        var said = m.root("remove");
        assertThat(said.last()).startsWith("hermod: what sends from a camera or a microphone here could not be ended, and may still run").contains("hermod-hear-" + ear);
        assertThat(said.code()).isNotZero();
        m.saysNoMore("will-not-stop");
        assertThat(m.root("remove").last()).isEqualTo("ok: nothing of it is left here");
        assertThat(anySends()).isFalse();
    }
}
