package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Once nothing is lent or borrowed any more, the machine is as it was: the parts of the kernel that the helper loaded
 * for a loan go again, and the hubs of the controller for borrowed devices listen as they did. But not while somebody
 * else's device is on them, nor while something else is bound to what hands devices over: taking a part of the kernel
 * out tears off what is on it. And taking all of it away ({@code remove}) first closes the way in, then waits for a
 * request that is at work, so that nothing is taken from under it; one that comes after finds the machine set up for
 * nothing.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AfterALoanAndAfterRemoveTheMachineIsAsItWasAndWhatOthersUseStaysTest {

    @TempDir Path dir;
    private DevicesRig m;
    private Path way;

    @BeforeEach
    void aMachineThatBorrows() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        way = m.way("loan1");
        m.arrives(DevicesRig.descriptors(0, 8));
    }

    @AfterEach
    void close() { if (m != null) m.close(); }

    private Path hub(String name, String what) { return m.sys.resolve(DevicesRig.VHCI).resolve(name).resolve(what); }

    @Test
    void after_a_loan_the_controller_that_it_loaded_goes_again() throws Exception {
        assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("7-1");
        m.ran();
        assertThat(m.asked("usb-give " + way)).isEqualTo("ok");
        assertThat(m.ran()).containsSubsequence("usbip detach -p 1", "systemctl stop hermod-usb-take-loan1.service", "modprobe -r vhci-hcd");
        assertThat(m.sys.resolve("module/vhci_hcd")).doesNotExist();

        // And after one that was refused.
        m.arrives(DevicesRig.descriptors(0, 3));
        m.asked("usb-take " + way + " 3-3.5 known");
        assertThat(m.ran()).contains("modprobe vhci-hcd", "modprobe -r vhci-hcd");
        assertThat(m.sys.resolve("module/vhci_hcd")).doesNotExist();
    }

    /**
     * Seen between two real machines: the kernel takes a device that was let go off its controller a moment later, so
     * what had just been given back still stood there when the helper looked, and the controller stayed loaded.
     */
    @Test
    void the_controller_goes_also_when_the_kernel_takes_a_moment_to_let_the_device_go() throws Exception {
        assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("7-1");
        m.ran();
        m.says("lingers");

        assertThat(m.asked("usb-give " + way)).isEqualTo("ok");

        assertThat(m.ran()).containsSubsequence("usbip detach -p 1", "modprobe -r vhci-hcd");
        assertThat(m.sys.resolve("module/vhci_hcd")).doesNotExist();
    }

    @Test
    void after_a_loan_a_controller_that_somebody_else_loaded_stays_and_listens_as_it_did_but_not_while_their_device_is_on_it() throws Exception {
        m.standIn("modprobe", "vhci-hcd");
        assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("7-1");
        assertThat(hub("usb7", "authorized_default")).content().isEqualTo("0\n");
        m.asked("usb-give " + way);
        for (var h : new String[]{"usb7", "usb8"}) {
            assertThat(hub(h, "authorized_default")).content().isEqualTo("1\n");
            assertThat(hub(h, "interface_authorized_default")).content().isEqualTo("1\n");
        }
        assertThat(m.ran()).noneMatch(l -> l.startsWith("modprobe -r"));

        // Their own device, attached by hand while a loan here was at work: the hubs go on holding back what comes next.
        assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("7-1");
        Files.createDirectories(m.sys.resolve(DevicesRig.VHCI).resolve("usb8/8-1"));
        m.asked("usb-give " + way);
        assertThat(hub("usb7", "authorized_default")).content().isEqualTo("0\n");
        assertThat(hub("usb8", "interface_authorized_default")).content().isEqualTo("0\n");
        assertThat(m.root("remove").out()).as("nor does remove put them back while it is there")
            .contains("hermod: the controller for borrowed devices has a device on it that this did not attach");
        assertThat(hub("usb7", "authorized_default")).content().isEqualTo("0\n");
    }

    @Test
    void remove_leaves_the_parts_of_the_kernel_that_it_loaded_while_somebody_elses_device_uses_them() throws Exception {
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.listed("reader", "usb 1234:0204");
        assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("7-1");
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        Files.createDirectories(m.sys.resolve(DevicesRig.VHCI).resolve("usb8/8-1")); // attached by somebody else, by hand
        m.plug("3-9", "abcd:0009", 0, 8);
        m.standIn("usbip", "bind", "-b", "3-9");                                     // and bound by them
        m.ran();
        var said = m.root("remove");
        assertThat(said.out()).contains("hermod: the part of the kernel vhci-hcd is still in use here, and stays until the machine starts again")
            .contains("hermod: the part of the kernel usbip-host is still in use here, and stays until the machine starts again");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("modprobe -r")).contains("usbip unbind -b 3-3.5").doesNotContain("usbip unbind -b 3-9");
        assertThat(m.sys.resolve(DevicesRig.VHCI).resolve("usb8/8-1")).exists();
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-9")).exists();
        assertThat(said.last()).startsWith("ok");
    }

    @Test
    void remove_closes_the_way_in_first_and_waits_for_a_request_at_work_and_one_after_it_finds_nothing_set_up() throws Exception {
        m.says("slow"); // the request is at work, starting what carries the device
        var taking = CompletableFuture.supplyAsync(() -> { try { return m.asked("usb-take " + way + " 3-3.5 known"); } catch (Exception e) { throw new IllegalStateException(e); } });
        assertThat(DevicesRig.soon(() -> Files.exists(m.ran) && Files.readString(m.ran).contains("systemd-run hermod-usb-take-loan1"))).isTrue();
        var removing = CompletableFuture.supplyAsync(() -> { try { return m.root("remove"); } catch (Exception e) { throw new IllegalStateException(e); } });
        assertThat(DevicesRig.soon(() -> Files.readString(m.ran).contains("systemctl stop hermod-devices.socket"))).as("the way in is closed first").isTrue();
        Thread.sleep(700);
        assertThat(removing).as("and it waits for the request").isNotDone();
        assertThat(m.list).exists();
        m.saysNoMore("slow");
        assertThat(taking.get(30, TimeUnit.SECONDS)).as("which ends whole, and is not broken off").isEqualTo("7-1");
        assertThat(removing.get(30, TimeUnit.SECONDS).last()).isEqualTo("ok: nothing of it is left here");
        var order = m.ran();
        assertThat(order.indexOf("systemctl stop hermod-devices.socket")).isLessThan(order.indexOf("usbip detach -p 1"));
        assertThat(m.letGo("7-1")).as("what it took was let go by remove").exists();
        assertThat(m.sys.resolve("module/vhci_hcd")).doesNotExist();

        // A request that waited behind remove: the machine is set up for nothing now, and nothing is done.
        m.arrives(DevicesRig.descriptors(0, 8));
        assertThat(m.asked("usb-take " + way + " 3-3.5 known")).isEqualTo("hermod: this machine was not set up to borrow devices");
        assertThat(m.ran()).noneMatch(l -> l.startsWith("modprobe") || l.startsWith("systemd-run"));
    }

    @Test
    void drop_waits_for_a_request_at_work_on_the_same_device() throws Exception {
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.listed("reader", "usb 1234:0204");
        m.says("slow"); // what hands devices over takes its time to start
        var lending = CompletableFuture.supplyAsync(() -> { try { return m.asked("usb-lend reader"); } catch (Exception e) { throw new IllegalStateException(e); } });
        assertThat(DevicesRig.soon(() -> Files.exists(m.ran) && Files.readString(m.ran).contains("systemd-run hermod-usbipd"))).isTrue();
        var dropping = CompletableFuture.supplyAsync(() -> { try { return m.root("drop", "reader"); } catch (Exception e) { throw new IllegalStateException(e); } });
        Thread.sleep(700);
        assertThat(dropping).isNotDone();
        m.saysNoMore("slow");
        assertThat(lending.get(30, TimeUnit.SECONDS)).startsWith("3-3.5 ");
        assertThat(dropping.get(30, TimeUnit.SECONDS).last()).isEqualTo("ok");
        assertThat(m.sys.resolve("bus/usb/drivers/usbip-host/3-3.5")).as("what was lent as it was dropped is back").doesNotExist();
        assertThat(m.list.resolve("reader")).doesNotExist();
    }
}
