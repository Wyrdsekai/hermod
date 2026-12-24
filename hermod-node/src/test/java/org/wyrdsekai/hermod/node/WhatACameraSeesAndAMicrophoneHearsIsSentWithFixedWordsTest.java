package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What sends from a camera or a microphone, {@code carry.sh see} and {@code hear}: one program with fixed words, in which
 * the device is a name and nothing else, and nothing that arrives is read. With a real socat ({@code HERMOD_TEST_SOCAT}),
 * started with the words that the helper hands to the unit, what is sent arrives at the borrower, and it ends soon after
 * they have gone. No camera and no microphone is opened: the programs are stand-ins.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatACameraSeesAndAMicrophoneHearsIsSentWithFixedWordsTest {

    private static final Path SCRIPT = Path.of("src/main/dist/carry.sh").toAbsolutePath();

    @TempDir Path dir;
    private Path ran, read;

    @BeforeEach
    void standIns() throws Exception {
        DevicesRig.assumeItCanRun();
        ran = dir.resolve("ran");
        read = dir.resolve("read");
        for (var p : List.of("ffmpeg", "arecord")) stand(p, "{ echo " + p + "; for a; do echo \"$a\"; done; } > '" + ran + "'\ncat > '" + read + "'\nprintf 'seen or heard'\necho 'about tank' >&2\n");
    }

    private void stand(String name, String body) throws IOException {
        Files.writeString(dir.resolve(name), "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(dir.resolve(name), PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private String said(String... words) throws Exception {
        var all = new ArrayList<>(List.of("unshare", "-r", "/bin/sh", SCRIPT.toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).directory(dir.toFile()).redirectErrorStream(true);
        b.environment().put("HERMOD_SYS", dir.resolve("sys").toString());
        for (var p : List.of("ffmpeg", "arecord")) b.environment().put("HERMOD_" + p.toUpperCase(java.util.Locale.ROOT), dir.resolve(p).toString());
        var p = b.start();
        Ends.fed(p, "an order; q\n".getBytes(StandardCharsets.UTF_8));
        return Ends.said(p, 30);
    }

    @Test
    void a_camera_and_a_microphone_are_read_by_one_program_each_with_fixed_words() throws Exception {
        assertThat(said("see", "video0")).as("what it sees, and nothing that the program says of itself").isEqualTo("seen or heard");
        assertThat(Files.readAllLines(ran)).containsExactly("ffmpeg", "-loglevel", "error", "-f", "v4l2", "-framerate", "25", "-video_size", "1280x720", "-i", "/dev/video0", "-an", "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
            "-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency", "-pix_fmt", "yuv420p", "-g", "50", "-f", "mpegts", "-");
        assertThat(read).as("nothing that arrives is an order").isEmptyFile();
        // The card by its number, and only while it is the plugging-in that was meant: its number goes to the next that is plugged in.
        var usb = Files.createDirectories(dir.resolve("sys/devices/usb/part"));
        Files.writeString(usb.resolveSibling("busnum"), "3\n");
        Files.writeString(usb.resolveSibling("devnum"), "18\n");
        Files.createSymbolicLink(Files.createDirectories(dir.resolve("sys/class/sound/card2")).resolve("device"), usb);
        Files.delete(ran);
        assertThat(said("hear", "2", "0", "3-17")).startsWith("hermod: what sends from here has ended");
        assertThat(ran).as("another is there now, and is not listened to").doesNotExist();
        assertThat(said("hear", "2", "0", "3-18")).isEqualTo("seen or heard");
        assertThat(said("hear", "2", "0", "0")).as("one that is built in").isEqualTo("seen or heard");
        assertThat(Files.readAllLines(ran)).containsExactly("arecord", "-q", "-D", "plughw:2,0", "-f", "S16_LE", "-r", "48000", "-c", "2", "-t", "raw");
        assertThat(read).isEmptyFile();
    }

    @Test
    void the_device_is_a_name_and_nothing_else() throws Exception {
        for (var no : List.of("", "video", "video0 ", "video1234", "/dev/video0", "../sda", "sda", "video0;reboot", "$(reboot)", "video0\n", "-i")) assertThat(said("see", no)).as("'%s'", no).isEqualTo("hermod: that is not a video device\n");
        for (var no : List.of(List.of("", "0", "0"), List.of("Webcam", "0", "0"), List.of("100", "0", "0"), List.of("2", "", "0"), List.of("2", "x", "0"), List.of("2", "0,1", "0"), List.of("2", "0", ""), List.of("2", "0", "x"), List.of("2", "0", "3-"), List.of("2", "0", "-3"), List.of("2", "0", "3-1-2"), List.of("2", "0", "3-1;x"), List.of("-D", "0", "0"))) {
            assertThat(said("hear", no.get(0), no.get(1), no.get(2))).as(no.toString()).isEqualTo("hermod: that is not a sound card\n");
        }
        for (var no : List.of(List.of("see"), List.of("see", "video0", "x"), List.of("hear", "2"), List.of("hear", "2", "0"), List.of("hear", "2", "0", "0", "x"))) assertThat(said(no.toArray(String[]::new))).as(no.toString()).startsWith("hermod: carry.sh print");
        assertThat(ran).doesNotExist();
    }

    private Process started(Map<String, String> more, List<String> before, String... words) throws IOException {
        var all = new ArrayList<>(before);
        all.addAll(List.of("/bin/sh", SCRIPT.toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).directory(dir.toFile()).redirectErrorStream(true);
        b.environment().put("HERMOD_NOTIFY_SEND", dir.resolve("notify-send").toString());
        b.environment().put("XDG_RUNTIME_DIR", dir.toString());
        b.environment().putAll(more);
        var p = b.start();
        p.getOutputStream().close();
        return p;
    }

    private int told(String... words) throws Exception { return Ends.code(started(Map.of(), List.of("unshare", "-r"), words), 30); }

    @Test
    void a_notice_says_fixed_words_and_is_replaced_when_it_is_over() throws Exception {
        stand("notify-send", "[ \"$1\" != --help ] || { echo '  -p, --print-id  Print the notification ID.'; exit 0; }\nfor a; do echo \"$a\"; done > '" + ran + "'\necho 42\n[ ! -e '" + dir.resolve("fails") + "' ]\n");
        assertThat(told("tell", "camera", "123", "2")).isZero();
        assertThat(Files.readAllLines(ran)).containsExactly("--print-id", "--urgency=critical", "--app-name=Hermod", "A camera of this machine is being used through Hermod. To end it: hermod mine");
        assertThat(told("untell", "camera", "123", "2")).isZero();
        assertThat(Files.readAllLines(ran)).containsExactly("--replace-id=42", "--urgency=low", "--expire-time=5000", "--app-name=Hermod", "The camera of this machine is not used through Hermod any more.");
        assertThat(dir.resolve("hermod-notice-123-2")).doesNotExist();
        Files.delete(ran);
        assertThat(told("untell", "camera", "123", "2")).as("of one that is not there").isNotZero();
        for (var no : List.of(List.of("tell", "screen", "1", "2"), List.of("tell", "camera", "x", "2"), List.of("tell", "camera", "1;reboot", "2"), List.of("tell", "camera"), List.of("tell", "camera", "1"), List.of("untell", "camera", "../1", "2"), List.of("tell", "camera", "1", ""), List.of("tell", "camera", "1", "../2"))) assertThat(told(no.toArray(String[]::new))).as(no.toString()).isNotZero();
        assertThat(ran).doesNotExist();
        Files.writeString(dir.resolve("fails"), "");
        assertThat(told("tell", "camera", "123", "2")).as("one that was not shown is said to be none").isNotZero();
        Files.delete(dir.resolve("fails"));
        stand("notify-send", "[ \"$1\" != --help ] || echo '  -p, --print-id'\necho not a number\n");
        assertThat(told("tell", "microphone", "123", "2")).isNotZero();
        // An older one that knows no numbers: it is shown all the same, and a second one says when it is over.
        stand("notify-send", "for a; do echo \"$a\"; done > '" + ran + "'\n[ ! -e '" + dir.resolve("fails") + "' ]\n");
        assertThat(told("tell", "camera", "123", "2")).isZero();
        assertThat(Files.readAllLines(ran)).containsExactly("--urgency=critical", "--app-name=Hermod", "A camera of this machine is being used through Hermod. To end it: hermod mine");
        assertThat(told("untell", "camera", "123", "2")).isZero();
        assertThat(Files.readAllLines(ran)).containsExactly("--urgency=normal", "--app-name=Hermod", "The camera of this machine is not used through Hermod any more.");
        Files.writeString(dir.resolve("fails"), "");
        assertThat(told("tell", "camera", "123", "2")).as("and one that was not shown is still none").isNotZero();
    }

    @Test
    void two_sessions_of_one_account_have_a_notice_each_and_each_is_replaced() throws Exception {
        // Each notice that is shown has the next number, as on a desktop.
        stand("notify-send", "[ \"$1\" != --help ] || { echo '  -p, --print-id'; exit 0; }\ncase \"$1\" in --print-id) echo x >> '" + dir.resolve("shown") + "'; wc -l < '" + dir.resolve("shown") + "' | tr -d ' ' ;; *) echo \"$1\" >> '" + ran + "' ;; esac\n");
        for (var session : List.of("2", "c4")) assertThat(told("tell", "camera", "123", session)).isZero();
        for (var session : List.of("2", "c4")) assertThat(told("untell", "camera", "123", session)).isZero();
        assertThat(Files.readAllLines(ran)).containsExactly("--replace-id=1", "--replace-id=2");
    }

    @Test
    void what_tries_whether_it_is_closed_off_says_what_it_could() throws Exception {
        // Its /run as it is to be: the way to its own folder, and nothing else.
        run = Files.createDirectory(dir.resolve("run"));
        var at = Files.createDirectories(run.resolve("seats/one"));
        var beside = Files.writeString(Files.createDirectory(dir.resolve("beside")).resolve("x"), "").toString();
        var device = Files.writeString(dir.resolve("device"), "").toString();
        var none = dir.resolve("none").toString() + "/x";
        var here = Files.readSymbolicLink(Path.of("/proc/self/ns/net")).toString();
        mounts = Files.writeString(dir.resolve("mounts"), READ_ONLY);
        List<String> apart = List.of("unshare", "-rn"), as = List.of("unshare", "-r");
        // In a network of its own, with nothing that it may open or write but its folder: as the unit is to be.
        assertThat(ends(apart, at.toString(), none, none, here)).isEqualTo(40);
        assertThat(ends(apart, at.toString(), device, none, here)).isEqualTo(41);
        assertThat(ends(as, at.toString(), none, none, here)).as("in the same network").isEqualTo(42);
        assertThat(ends(apart, at.toString(), none, beside, here)).isEqualTo(44);
        // Where every account may make a file, such as /dev/shm and /run/lock: nothing stays there of it.
        forAll = Files.createDirectory(dir.resolve("shm")).toString();
        assertThat(ends(apart, at.toString(), none, none, here)).isEqualTo(44);
        assertThat(dir.resolve("shm")).isEmptyDirectory();
        forAll = none + " " + dir.resolve("shm");
        assertThat(ends(apart, at.toString(), none, none, here)).as("one of them is enough").isEqualTo(44);
        forAll = none;
        // The disk is there to be read only, and /tmp and the like are its own.
        Files.writeString(mounts, "30 1 8:2 / / rw,relatime shared:1 - ext4 /dev/sda2 rw\n");
        assertThat(ends(apart, at.toString(), none, none, here)).as("a disk that could be written").isEqualTo(44);
        Files.writeString(mounts, "31 30 0:5 / /dev ro - devtmpfs d ro\n");
        assertThat(ends(apart, at.toString(), none, none, here)).as("nothing said of it").isEqualTo(44);
        Files.writeString(mounts, READ_ONLY);
        var everybodys = Files.createDirectory(dir.resolve("everybodys"));
        folders = everybodys + "=" + Files.getAttribute(everybodys, "unix:dev") + ":" + Files.getAttribute(everybodys, "unix:ino") + ",";
        assertThat(ends(apart, at.toString(), none, none, here)).as("the folder that everybody has").isEqualTo(44);
        folders = "/tmp=1:1," + everybodys + "=1:2,/nowhere=1:3,";
        assertThat(ends(apart, at.toString(), none, none, here)).as("others, or none").isEqualTo(40);
        // Anything of somebody else's in its /run, at the top or beside its folder, a hidden one or a link that leads nowhere.
        for (var other : List.of("dbus", ".hidden", "..odd", "seats/two", "seats/.three")) {
            Files.createDirectory(run.resolve(other));
            assertThat(ends(apart, at.toString(), none, none, here)).as(other).isEqualTo(48);
            Files.delete(run.resolve(other));
        }
        Files.createSymbolicLink(run.resolve("lock"), Path.of("nowhere"));
        assertThat(ends(as, at.toString(), device, beside, here)).isEqualTo(55);
        Files.delete(run.resolve("lock"));
        // The empty folder that some versions of systemd put there is nobody's; with anything in it, or beside it, it is.
        Files.createDirectories(run.resolve("systemd/incoming"));
        assertThat(ends(apart, at.toString(), none, none, here)).isEqualTo(40);
        Files.writeString(run.resolve("systemd/incoming/x"), "");
        assertThat(ends(apart, at.toString(), none, none, here)).isEqualTo(48);
        Files.delete(run.resolve("systemd/incoming/x"));
        Files.createDirectory(run.resolve("systemd/private"));
        assertThat(ends(apart, at.toString(), none, none, here)).isEqualTo(48);
        Files.delete(run.resolve("systemd/private"));
        assertThat(ends(apart, Files.createDirectory(dir.resolve("at")).toString(), none, none, here)).as("a folder that is not in it").isEqualTo(48);
        assertThat(ends(apart, none, none, none, here)).as("one that cannot write at all has tried nothing").isEqualTo(1);
    }

    @Test
    void what_it_tries_on_a_machine_are_the_places_where_every_account_may_write() throws Exception {
        assertThat(Files.readString(SCRIPT)).contains("whole_run=${HERMOD_WHOLE_RUN:-/run}\n", "for_all=${HERMOD_FOR_ALL:-/dev/shm /run/lock /var/lock}\n");
    }

    private static final String READ_ONLY = "30 1 8:2 / / rw,relatime shared:1 - ext4 /dev/sda2 rw\n90 80 8:2 / / ro,nosuid,relatime master:1 - ext4 /dev/sda2 rw\n91 90 0:22 / /proc rw - proc proc rw\n";
    private Path run, mounts;
    private String folders = "/tmp=1:1,";
    private String forAll = "/nowhere/x";

    private int ends(List<String> before, String... words) throws Exception {
        var all = new ArrayList<>(List.of("closed-off"));
        all.addAll(List.of(words));
        all.add(folders);
        return Ends.code(started(Map.of("HERMOD_WHOLE_RUN", run.toString(), "HERMOD_MOUNTS", mounts.toString(), "HERMOD_FOR_ALL", forAll), before, all.toArray(String[]::new)), 30);
    }

    @Test
    void on_a_machine_as_it_is_no_word_of_the_environment_puts_another_program_in_the_place_of_one() throws Exception {
        Assumptions.assumeTrue(Files.readString(Path.of("/proc/self/uid_map")).strip().split("\\s+")[2].equals("4294967295"), "the tests do not run in a space of their own themselves");
        var script = Files.readString(SCRIPT);
        var p = new ProcessBuilder("/bin/sh", "-c", script.substring(0, script.indexOf("no() {")) + "echo $ffmpeg $arecord $whole_run").redirectErrorStream(true);
        for (var v : List.of("HERMOD_FFMPEG", "HERMOD_ARECORD", "HERMOD_WHOLE_RUN")) p.environment().put(v, "/tmp/other");
        assertThat(Ends.said(p.start(), 30)).isEqualTo("/usr/bin/ffmpeg /usr/bin/arecord /run\n");
    }

    @Test
    void the_helper_is_asked_for_them_by_their_name_alone() throws Exception {
        var asked = java.util.Collections.synchronizedList(new ArrayList<String>());
        var answer = new String[]{"/run/hermod-seats/eye.0123456789/in"};
        var carrier = new SenseCarrier(line -> { asked.add(line); return answer[0]; }, () -> LetIn.HERE);
        var eye = new Home.SharedDevice("eye", "camera", SenseDesk.CAMERA, "10.0.0.5", 22900);
        var lent = carrier.lend(eye);
        assertThat(lent.socket()).isEqualTo(Path.of("/run/hermod-seats/eye.0123456789/in"));
        assertThat(lent.told()).as("what it gives, and not which device it is").isEqualTo(Map.of("gives", "mpegts"));
        assertThat(lent.takes()).isNull();
        assertThat(carrier.lend(new Home.SharedDevice("ear", "microphone", SenseDesk.MICROPHONE, "10.0.0.5", 22901)).told()).isEqualTo(Map.of("gives", "pcm"));
        assertThatThrownBy(() -> carrier.lend(new Home.SharedDevice("eye", "camera", "video0 x", "10.0.0.5", 22900))).as("what the settings say is looked at before it goes there").isInstanceOf(IllegalArgumentException.class);
        assertThat(carrier.isThere(lent)).as("where its socket is gone, root has ended it").isFalse();
        assertThat(carrier.isThere(Devices.Carrier.Lent.atSocket(Files.writeString(dir.resolve("in"), ""), false, Map.of()))).isTrue();
        answer[0] = "ok";
        carrier.takeBack(eye);
        carrier.leftOver(eye);
        assertThat(asked).containsExactly("sense-lend eye " + SenseDesk.CAMERA, "sense-lend ear " + SenseDesk.MICROPHONE, "sense-back eye", "sense-back eye");
        answer[0] = "hermod: what is sent from it could not be ended";
        assertThatThrownBy(() -> carrier.takeBack(eye)).as("what was not ended counts as lent").isInstanceOf(IllegalStateException.class);
        for (var strange : List.of("", "ok", "run/in", "/run/x;reboot", "/run/x,fork")) {
            answer[0] = strange;
            assertThatThrownBy(() -> carrier.lend(eye)).as(strange).isInstanceOf(IOException.class).hasMessage(UsbCarrier.STRANGE);
        }
    }

    // ── with a real socat ──

    private static int free() throws IOException { try (var s = new java.net.ServerSocket(0)) { return s.getLocalPort(); } }

    /** Whatever runs on this machine with this test's folder in its words. */
    private List<String> ofThisTest() { return ProcessHandle.allProcesses().map(h -> h.info().commandLine().orElse("")).filter(l -> l.contains(dir.toString())).toList(); }

    @Test
    void through_a_real_one_it_arrives_each_time_that_they_look_and_ends_soon_after_they_have_gone() throws Exception {
        var where = System.getenv("HERMOD_TEST_SOCAT");
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set");
        // A camera that goes on until nobody takes what it gives; it counts how often it was begun, and says what it was sent.
        stand("ffmpeg", "echo begun >> '" + dir.resolve("begun") + "'\nn=0\nwhile [ $n -lt 1000 ]; do echo \"picture $n\" || exit 1; n=$((n + 1)); sleep 0.02; done\n");
        var carry = Files.writeString(dir.resolve("carry.sh"), "HERMOD_FFMPEG='" + dir.resolve("ffmpeg") + "' exec unshare -r /bin/sh '" + SCRIPT + "' \"$@\"\n");
        // The words of the unit, as the helper has them.
        var helper = Files.readString(DevicesRig.SCRIPT);
        assertThat(helper).contains("/bin/sh -c 'exec 3< \"$1\" || exit 1; shift; exec \"$@\"' sh \"$holds\" \"$socat\" -U \"UNIX-LISTEN:$at/in,mode=660,unlink-early,fork,max-children=1\" \"EXEC:/bin/sh $carry $does\"");
        var in = dir.resolve("in");
        var held = Files.writeString(dir.resolve("the-device"), "");
        var unit = Pipes.REAL.start(List.of("/bin/sh", "-c", "exec 3< \"$1\" || exit 1; shift; exec \"$@\"", "sh", held.toString(), where, "-U", "UNIX-LISTEN:" + in + ",mode=660,unlink-early,fork,max-children=1", "EXEC:/bin/sh " + carry + " see video0"), dir.resolve("log"));
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        var lender = LoanKeys.make(dir.resolve("lender"), "127.0.0.1");
        var borrower = LoanKeys.make(dir.resolve("borrower"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        int port = free();
        var at = Files.createDirectory(dir.resolve("reached")).resolve("way");
        Process a = null, b = null;
        try {
            assertThat(DevicesRig.soon(() -> Files.exists(in))).isTrue();
            assertThat(Files.readSymbolicLink(Path.of("/proc/" + unit.pid() + "/fd/3"))).as("what listens holds the device for as long as it lives").isEqualTo(held.toRealPath());
            assertThat(Files.exists(dir.resolve("begun"))).as("until somebody looks, the camera is not opened").isFalse();
            a = pipes.lend(lender, "127.0.0.1", port, Devices.Carrier.Lent.atSocket(in, false, Map.of("gives", "mpegts")));
            b = pipes.receive(borrower, "127.0.0.1", port, at);
            assertThat(LetIn.listens(at, b)).isTrue();
            for (int time = 1; time <= 2; time++) {
                var got = "";
                for (int i = 0; i < 100 && got.isEmpty(); i++) { got = some(at); if (got.isEmpty()) Thread.sleep(50); }
                assertThat(got).as("from its beginning").startsWith("picture 0\npicture 1\n");
                assertThat(DevicesRig.soon(() -> ofThisTest().stream().noneMatch(l -> l.contains("see video0") && !l.contains("UNIX-LISTEN")))).as("and it goes on for nobody").isTrue();
            }
            assertThat(Files.readAllLines(dir.resolve("begun"))).hasSizeGreaterThanOrEqualTo(2);
        } finally {
            Pipes.stop(a);
            Pipes.stop(b);
            Pipes.stop(unit);
        }
        assertThat(DevicesRig.soon(() -> ofThisTest().isEmpty())).as("nothing of it is left").isTrue();
    }

    /** What comes in the first moment, to somebody who sends something too; then they are gone. */
    private static String some(Path at) {
        try (var c = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            c.connect(UnixDomainSocketAddress.of(at));
            c.write(ByteBuffer.wrap("q\nan order\n".getBytes(StandardCharsets.UTF_8)));
            var got = ByteBuffer.allocate(25);
            while (got.hasRemaining() && c.read(got) >= 0) { }
            return new String(got.array(), 0, got.position(), StandardCharsets.UTF_8);
        } catch (IOException notYet) { return ""; }
    }
}
