package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The helper as root for devices is asked by the service, which may have been taken over. So it does four things,
 * and whatever else it is asked it does nothing; it reads one line of what it is sent, no longer than a request can be
 * and for no longer than a moment, and nothing that it runs reads what else was sent; and it does one thing at a time.
 * What only root over SSH may do, the socket never does.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheHelperForDevicesReadsOneLineOfNamesAndNumbersAndDoesOneThingAtATimeTest {

    @TempDir Path dir;
    private DevicesRig m;

    @BeforeEach
    void aMachineThatLendsAReader() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.listed("reader", "usb 1234:0204");
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    @Test
    void whatever_else_it_is_asked_it_does_nothing() throws Exception {
        for (var line : List.of("", " ", "USB-LEND reader", "lend reader", "usb-lend", "usb-lend reader reader", "usb-lend Reader", "usb-lend r", "usb-lend rooms", "usb-lend ../reader",
                "usb-lend reader;reboot", "usb-lend $(reboot)", "usb-lend `reboot`", "usb-lend *", "usb-back", "usb-give", "usb-take", "setup", "remove", "serve", "add reader usb 1234:0204",
                "drop reader", "came-with /etc/passwd /etc/passwd /etc/passwd", "rm -rf /", "sh -c reboot", "usb-lend\treader\textra")) {
            assertThat(m.asked(line)).as("'%s'", line).startsWith("hermod: ");
            assertThat(m.ran()).as("after '%s'", line).isEmpty();
        }
        assertThat(m.list.resolve("reader")).as("and root's list is as it was").content().isEqualTo("usb 1234:0204\n");
        assertThat(m.units.resolve("hermod-devices.socket")).doesNotExist();
    }

    @Test
    void words_apart_by_more_than_one_space_or_a_tab_are_still_words_and_nothing_else() throws Exception {
        assertThat(m.asked("usb-lend   reader")).startsWith("3-3.5 ");
        assertThat(m.asked("usb-back\treader")).isEqualTo("ok");
    }

    @Test
    void it_reads_one_line_and_no_more_than_a_request_can_be() throws Exception {
        assertThat(m.sent("usb-back reader\nusb-lend reader\n".getBytes(StandardCharsets.UTF_8))).as("one request, not two").isEqualTo("ok");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("usbip bind"));
        // What was sent after the line, nothing that runs here reads: a program asked as root has nothing of the asker's to read.
        assertThat(m.sent(("usb-lend reader\n" + "yes, and the rest ".repeat(400) + "\n").getBytes(StandardCharsets.UTF_8))).startsWith("3-3.5 ");
        assertThat(m.ran()).contains("usbip bind -b 3-3.5").noneMatch(l -> l.contains("could read"));
        m.asked("usb-back reader");
        assertThat(m.sent("x".repeat(5_000_000).getBytes(StandardCharsets.UTF_8))).isEqualTo("hermod: that is too long");
        assertThat(m.sent(("usb-lend " + "a".repeat(1200)).getBytes(StandardCharsets.UTF_8))).isEqualTo("hermod: that is too long");
        assertThat(m.sent("usb-lend reader".getBytes(StandardCharsets.UTF_8))).as("a line that does not end is still one line").startsWith("3-3.5 ");
        assertThat(m.sent(new byte[0])).startsWith("hermod: ");
        assertThat(m.journalSays()).as("what the helper says of itself goes to the machine's journal, and never to whoever asked").doesNotContain("3-3.5 ");
    }

    @Test
    void it_does_one_thing_at_a_time_whoever_asks() throws Exception {
        m.way("loan1");
        m.arrives(DevicesRig.descriptors(0, 8));
        m.says("slow"); // what starts the units takes its time
        var taking = CompletableFuture.supplyAsync(() -> { try { return m.asked("usb-take " + m.lib.resolve("borrowing/loan1/way") + " 3-3.5 known"); } catch (Exception e) { throw new IllegalStateException(e); } });
        assertThat(DevicesRig.soon(() -> Files.exists(m.ran) && Files.readString(m.ran).contains("systemd-run hermod-usb-take-loan1"))).as("the first is at work").isTrue();
        var lending = CompletableFuture.supplyAsync(() -> { try { return m.asked("usb-lend reader"); } catch (Exception e) { throw new IllegalStateException(e); } });
        Thread.sleep(700);
        assertThat(lending).as("the second waits while the first is at work").isNotDone();
        assertThat(Files.readString(m.ran)).doesNotContain("modprobe usbip-host").doesNotContain("usbip bind");
        m.saysNoMore("slow");
        assertThat(taking.get(30, TimeUnit.SECONDS)).isEqualTo("7-1");
        assertThat(lending.get(30, TimeUnit.SECONDS)).startsWith("3-3.5 ");
        var order = m.ran();
        assertThat(order.indexOf("modprobe usbip-host")).as("and begins only when the first is done").isGreaterThan(order.lastIndexOf("systemd-run hermod-usb-take-loan1"));
    }

    @Test
    void the_programs_it_runs_are_called_by_their_whole_paths_and_every_one_can_be_put_elsewhere() throws Exception {
        var script = Files.readString(DevicesRig.SCRIPT);
        assertThat(script).contains("PATH=/usr/sbin:/usr/bin:/sbin:/bin").doesNotContain("eval ");
        for (var v : List.of("HERMOD_SYS", "HERMOD_PROC", "HERMOD_LIST", "HERMOD_LIB", "HERMOD_RUN", "HERMOD_USBIP", "HERMOD_USBIPD", "HERMOD_MODPROBE", "HERMOD_SYSTEMCTL", "HERMOD_SYSTEMD_RUN",
                "HERMOD_UNSHARE", "HERMOD_SETPRIV", "HERMOD_IP", "HERMOD_SOCAT", "HERMOD_APT", "HERMOD_DPKG_QUERY", "HERMOD_BLKID", "HERMOD_UDEVADM", "HERMOD_MODULES", "HERMOD_RULES",
                "HERMOD_VHCI_STATE", "HERMOD_PATIENCE")) {
            assertThat(script).as(v).contains("${" + v + ":-");
        }
        // Nothing that acts on the machine is called by a bare name, which a PATH could make something else.
        for (var bare : List.of("usbip ", "usbipd ", "modprobe ", "systemctl ", "systemd-run ", "unshare ", "setpriv ", "socat ", "apt-get ", "dpkg-query ", "blkid ", "udevadm ", "ip ")) {
            assertThat(script.lines().filter(l -> !l.strip().startsWith("#")).filter(l -> l.strip().startsWith(bare))).as(bare).isEmpty();
        }
    }
}
