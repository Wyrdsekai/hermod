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
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * At the machine that lends, two programs hand a device over: usbipd, in a network of its own, and the socat by which
 * it is reached from the socket beside it. If one of them ended and the unit went on, every loan would fail at the
 * other machine as a device that did not come. So when either ends, the other is ended with it and the unit ends; a
 * unit that runs but has no socket is stopped; and the next loan starts it anew. It reaches no more of the machine than
 * it needs.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatHandsOverTheDevicesThatAreLentEndsWholeAndIsStartedAnewTest {

    @TempDir Path dir;
    private DevicesRig m;
    private final List<Long> started = new java.util.ArrayList<>();

    @BeforeEach
    void aMachineThatLendsAReader() throws Exception {
        DevicesRig.assumeItCanRun();
        m = new DevicesRig(dir);
        m.plug("3-3.5", "1234:0204", 0, 8);
        m.listed("reader", "usb 1234:0204");
    }

    @AfterEach
    void close() {
        for (var pid : started) ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly); // what a failing test left
        if (m != null) m.close();
    }

    private Path program(String name, String body) throws Exception {
        var f = dir.resolve("programs").resolve(name);
        Files.createDirectories(f.getParent());
        Files.writeString(f, "#!/bin/sh\n" + body);
        Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rwxr-xr-x"));
        return f;
    }

    /** The script of the unit, run with stand-ins that live for so many seconds each; and whether both are gone once it ended. */
    private void endsWhole(int usbipd, int socat) throws Exception {
        var script = m.script("hermod-usbipd");
        var p = new ProcessBuilder("/bin/sh", "-c", script, "sh", "/bin/true",
            program("usbipd", "echo $$ > " + dir.resolve("usbipd.pid") + "\nexec sleep " + usbipd + "\n").toString(),
            program("socat", "echo $$ > " + dir.resolve("socat.pid") + "\nexec sleep " + socat + "\n").toString(),
            dir.resolve("usbipd.sock").toString(), "root").redirectErrorStream(true).start();
        assertThat(DevicesRig.soon(() -> Files.exists(dir.resolve("usbipd.pid")) && Files.exists(dir.resolve("socat.pid")))).isTrue();
        for (var f : List.of("usbipd.pid", "socat.pid")) started.add(Long.parseLong(Files.readString(dir.resolve(f)).strip()));
        p.getOutputStream().close();
        assertThat(p.waitFor(15, TimeUnit.SECONDS)).as("the unit ends when one of the two ended").isTrue();
        assertThat(p.exitValue()).as("and says that it did not end well").isNotZero();
        for (var pid : started) assertThat(DevicesRig.soon(() -> ProcessHandle.of(pid).map(h -> !h.isAlive()).orElse(true))).as("and the other went with it").isTrue();
        Files.delete(dir.resolve("usbipd.pid"));
        Files.delete(dir.resolve("socat.pid"));
        started.clear();
    }

    @Test
    void when_usbipd_or_its_socat_ends_the_other_is_ended_and_the_unit_with_them() throws Exception {
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        endsWhole(1, 60);
        endsWhole(60, 1);
    }

    @Test
    void a_unit_that_runs_and_hands_nothing_over_is_started_anew() throws Exception {
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        Files.delete(m.run.resolve("handing/usbipd.sock")); // its socat ended in a way that left the unit running
        m.ran();
        assertThat(m.asked("usb-lend reader")).startsWith("3-3.5 ");
        assertThat(m.ran()).containsSubsequence("systemctl is-active --quiet hermod-usbipd.service", "systemctl stop hermod-usbipd.service", "systemd-run hermod-usbipd", "usbip bind -b 3-3.5");
    }

    @Test
    void it_reaches_no_more_of_the_machine_than_it_needs() throws Exception {
        m.asked("usb-lend reader");
        assertThat(m.unit("hermod-usbipd")).contains("NoNewPrivileges=yes", "ProtectSystem=strict", "ReadWritePaths=" + m.run.resolve("handing"), "ProtectHome=yes", "PrivateTmp=yes", "ProtectKernelModules=yes",
            "ProtectControlGroups=yes", "RestrictSUIDSGID=yes", "RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK");
    }
}
