package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a borrowed device may be at the borrowing machine is said there, by the person who borrows it: {@code hermod
 * use reader --whatever-it-is}. It goes to what carries the device there, and to nothing else: the machine that lends is
 * not asked, and what it answers cannot say it. A program cannot say it. Where what arrived is of a kind that is taken
 * only so, the person is told how to say it, and what it means.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatTheBorrowerAllowsIsTheirsAndNeverTheLendersTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimMayHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void it_is_typed_without_a_value_after_use_and_said_in_the_help() {
        var words = new ArrayList<String>();
        var options = new TreeMap<String, String>();
        Hermod.read(List.of("use", "reader", "--whatever-it-is", "--on", "tank"), words, options);
        assertThat(options).containsEntry("whatever-it-is", "yes").containsEntry("on", "tank");
        assertThat(words).containsExactly("use", "reader");
        assertThat(Hermod.HELP).contains("--whatever-it-is");
    }

    @Test
    void what_the_person_allows_goes_to_what_carries_it_here_and_nowhere_else() throws Exception {
        var asked = new ArrayList<Map<String, String>>();
        d.use("kid", "1111");
        assertThat(d.carrier.allowed).as("unless they say so, the kinds that are known").isEmpty();
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");

        d.use("kid", "1111", "whatever-it-is", "yes");
        assertThat(d.carrier.allowed).isEqualTo(Map.of("any", ""));
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");

        // The machine that lends is asked for the device, and never told what is allowed here.
        d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, Map.of("any", ""), q -> { asked.add(q); return d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q).toString(); });
        assertThat(asked.get(0)).containsOnlyKeys("open", "certificate", "for");
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");

        // And what it answers cannot say it: what its carrier told goes as what it told, and allowed stays what the person said.
        d.carrier.lends = Devices.Carrier.Lent.atPort(PretendCarrier.AT, false, Map.of("any", "", "busid", "3-3"));
        d.use("kid", "1111");
        assertThat(d.carrier.told).containsKey("any");
        assertThat(d.carrier.allowed).isEmpty();
    }

    @Test
    void a_program_cannot_say_it() throws Exception {
        d.desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        d.allow("library", "desk/reader");
        assertThatThrownBy(() -> d.desk.says("library", "use", "name", "reader", "whatever-it-is", "yes")).hasMessage("that a device of any kind is taken here is for a person at this machine to say, and not for a program");
        assertThat(d.carrier.times("borrow")).isZero();
        assertThat(d.desk.says("library", "use", "name", "reader").path("borrowed").asBoolean()).as("what is known it may take").isTrue();
    }

    @Test
    void where_what_arrived_is_taken_only_when_they_say_so_they_are_told_how_and_what_it_means() throws Exception {
        d.desk.program.carriers.put("usb", new Devices.Carrier() {
            @Override public Lent lend(Home.SharedDevice device) throws IOException { return d.carrier.lend(device); }
            @Override public void takeBack(Home.SharedDevice device) { d.carrier.takeBack(device); }
            @Override public void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed) {
                if (!allowed.containsKey("any")) throw new UsbCarrier.OnlyWhenSaid("what arrived says that it is of a kind that only its maker knows (class ff), " + UsbCarrier.ONLY_WHEN_SAID);
            }
            @Override public void giveUp(String what, Path socket) { }
        });
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("what arrived says that it is of a kind that only its maker knows (class ff), which is taken only when whoever borrows it says so."
            + " To take it all the same: hermod use reader --on desk --whatever-it-is. A machine that takes such a device trusts desk as if somebody had plugged it in here by hand");
        assertThat(d.desk.program.devices().lent()).as("and the machine that lends took it back").isEmpty();
        assertThat(d.use("kid", "1111", "whatever-it-is", "yes").path("borrowed").asBoolean()).isTrue();
    }
}
