package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Whoever borrows a camera cannot tell from a refusal whether it is on a Mac, or why it cannot be lent now. Its owner, who alone can
 * do something about it, is told where macOS has to allow it. And a loan ends when the helper on a Mac has ended, although its socket
 * stays where it was.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class OnlyItsOwnerIsToldWhatAMacDoesNotAllowTest {

    @TempDir Path dir;
    private SenseDesk d;
    private Process holds;

    @BeforeEach
    void aDesk() throws Exception { d = new SenseDesk(dir); is(false); }

    @AfterEach
    void close() { if (holds != null) holds.destroyForcibly(); if (d != null) d.close(); }

    @Test
    void where_to_allow_it_is_said_to_its_owner_and_nobody_else_learns_what_machine_it_is() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "1d");
        var no = SenseCarrier.NOT_ALLOWED + "You allow it at that Mac, in System Settings";
        for (var why : new String[]{no, "whoever it belongs to is not at the screen of this machine now", "it is not plugged in now, or not where it was when it was set up"}) {
            d.lends = "hermod: " + why;
            assertThatThrownBy(() -> d.use("lee", "eye", "3333")).as(why).hasMessageContaining("this device cannot be lent now").hasMessageNotContaining("Mac").hasMessageNotContaining("screen").hasMessageNotContaining("plugged");
        }
        d.lends = "hermod: " + no;
        assertThatThrownBy(() -> d.use("kid", "eye", "1111")).hasMessageContaining(no);
        d.lends = "hermod: whoever it belongs to is not at the screen of this machine now";
        assertThatThrownBy(() -> d.use("kid", "eye", "1111")).hasMessageContaining("this device cannot be lent now");
    }

    private void ofAMac() { is(true); }

    private void is(boolean mac) { ((SenseCarrier) d.desk.program.carriers.get("camera")).mac = mac; } // whatever this runs on

    private boolean isThere() { return d.desk.program.carriers.get("camera").isThere(Devices.Carrier.Lent.atSocket(Path.of(d.lends), false, Map.of())); }

    @Test
    void what_is_no_file_keeps_nobody_waiting_and_is_no_helper_that_runs() throws Exception {
        assertThat(isThere()).as("on Linux nothing is looked for").isTrue();
        ofAMac();
        assertThat(isThere()).as("taken away").isFalse();
        var there = dir.resolve("there");
        assertThat(new ProcessBuilder("mkfifo", there.toString()).start().waitFor()).isZero();
        assertThat(java.util.concurrent.CompletableFuture.supplyAsync(this::isThere).get(5, TimeUnit.SECONDS)).as("a pipe that nobody writes to").isFalse();
        d.use("kid", "eye", "1111");
        d.look();
        assertThat(d.desk.program.devices().lent()).as("and the look that ends all loans came back").isEmpty();
        Files.delete(there);
        Files.createSymbolicLink(there, Path.of("/etc/passwd"));
        assertThat(isThere()).isFalse();
    }

    @Test
    void after_a_click_on_the_notice_it_is_lent_to_nobody_for_a_minute_and_that_is_said_as_after_mine() throws Exception {
        MacRig.assumeItCanRun();
        ofAMac();
        var carrier = (SenseCarrier) d.desk.program.carriers.get("camera");
        var time = new java.util.concurrent.atomic.AtomicLong(5);
        carrier.nanos = time::get;
        for (boolean looked : new boolean[]{true, false}) { // whether the service saw it, or they ask again before that
            Files.writeString(dir.resolve("there"), "");
            d.use("kid", "eye", "1111");
            Files.writeString(dir.resolve("there"), "clicked\n");
            if (looked) { d.look(); assertThat(d.desk.program.devices().lent()).isEmpty(); }
            d.helper.clear();
            assertThatThrownBy(() -> d.use("kid", "eye", "1111")).hasMessageContaining("it is not lent now");
            assertThat(d.helper).noneMatch(l -> l.startsWith("sense-lend"));
            Files.writeString(dir.resolve("there"), ""); // here the two share a place
            d.use("kid", "ear", "1111"); // another device is another matter
            d.desk.says("kid", "use", "name", "ear", "machine", "desk", "stop", "yes");
            time.addAndGet(java.time.Duration.ofSeconds(59).toNanos());
            assertThatThrownBy(() -> d.use("kid", "eye", "1111")).hasMessageContaining("it is not lent now");
            time.addAndGet(java.time.Duration.ofSeconds(2).toNanos());
            Files.writeString(dir.resolve("there"), "");
            d.use("kid", "eye", "1111");
            d.desk.says("kid", "use", "name", "eye", "machine", "desk", "stop", "yes");
        }
        d.desk.says("kid", "mine");
        assertThatThrownBy(() -> d.use("kid", "eye", "1111")).as("the same words").hasMessageContaining("it is not lent now");
    }

    @Test
    void how_long_a_loan_lasts_is_told_to_a_mac_and_not_to_linux() throws Exception {
        d.use("kid", "eye", "1111");
        assertThat(d.helper).contains("sense-lend eye " + SenseDesk.CAMERA);
        d.desk.says("kid", "use", "name", "eye", "machine", "desk", "stop", "yes");
        ofAMac();
        d.helper.clear();
        d.desk.says("kid", "use", "name", "eye", "sort", "camera", "machine", "desk", "pin", "1111", "for", "25");
        assertThat(d.helper).contains("sense-lend eye " + SenseDesk.CAMERA + " 25");
    }

    @Test
    void a_loan_is_over_when_the_helper_lets_go_of_what_it_held() throws Exception {
        MacRig.assumeItCanRun();
        var there = dir.resolve("there"); // beside the socket
        Files.writeString(there, "");
        ofAMac();
        assertThat(isThere()).as("nobody holds it").isFalse();
        holds = new ProcessBuilder("/usr/bin/perl", "-e", "use Fcntl; open my $l, '+<', $ARGV[0]; my $a = $^O eq 'darwin' ? pack('q q i s s', 0, 0, 0, F_WRLCK, 0) : pack('s s x4 q q i x4', F_WRLCK, 0, 0, 0, 0); fcntl $l, F_SETLK, $a or exit 1; $| = 1; print 'x'; sleep 60", there.toString()).start();
        assertThat(holds.getInputStream().read()).isEqualTo('x');
        d.use("kid", "eye", "1111");
        d.look();
        assertThat(d.desk.program.devices().lent()).hasSize(1);
        holds.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        d.look();
        assertThat(d.desk.program.devices().lent()).as("they logged out, or somebody else is at the screen").isEmpty();
        assertThat(d.helper).last().isEqualTo("sense-back eye");
    }
}
