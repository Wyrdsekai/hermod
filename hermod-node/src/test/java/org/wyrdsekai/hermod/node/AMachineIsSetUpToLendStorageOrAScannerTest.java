package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod lend tank storage 0781:5581 --as stick}, and the same for a scanner: it looks first, says what it brings and
 * what lending such a thing means, and asks. What the thing is, root's helper there says, and the service is told that.
 */
class AMachineIsSetUpToLendStorageOrAScannerTest {

    private static final String WHICH = "0000:00:14.0-usbv2-3.5/0781:5581/ABC123/0", FIREWALL = "sudo -n sh /opt/hermod/firewall.sh devices 10.0.0.9 22900 22915";

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private String answer = "yes", adds = "ok " + WHICH;
    private String there = "helper=yes\ncarry=yes\nworks=yes\nsocat=yes\nopenssl=yes\nperl=yes\n";
    private String plugged = "usb=0781:5581 SanDisk Ultra\nusb=04a9:190e Canon LiDE\n";
    private IOException shareFails;

    private Install at() {
        return new Install((command, in) -> {
            ran.add(command);
            if (command.equals("uname -s")) return "Linux\n";
            if (command.equals("sh -s")) {
                assertThat(new String(in, StandardCharsets.UTF_8)).contains("[ -f /opt/hermod/lent.pl ] && echo works=yes").doesNotContain("sudo");
                return "system=Linux\napt=yes\nsystemd=yes\n" + there + plugged;
            }
            if (command.contains("devices.sh add")) return adds + "\n";
            if (command.startsWith("sudo -n sh /opt/hermod/devices.sh ")) return "ok\n";
            if (command.equals(FIREWALL)) return "";
            if (command.contains("share-device")) { if (shareFails != null) throw shareFails; return "it is lent from now on"; }
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            var o = LocalSocket.JSON.createObjectNode();
            o.putArray("carriers").addObject().put("name", "tank").put("here", false).put("at", "10.0.0.9:4222").put("host", "tank");
            return o;
        }, q -> { said.add(q); return answer; }, said::add, Map.of());
    }

    private static Map<String, String> as(String name, String... more) {
        var all = new HashMap<>(Map.of("as", name));
        for (var m : more) all.put(m, "yes");
        return all;
    }

    private static String helper(String words) { return "sudo -n sh /opt/hermod/devices.sh " + words + " 2>&1 || true"; }

    @Test
    void storage_by_what_it_calls_itself_and_the_service_is_told_what_root_wrote_down() throws Exception {
        at().lend("tank", "storage", "SanDisk Ultra", as("stick"));
        assertThat(ran).containsExactly("uname -s", "sh -s", helper("setup lend storage"), helper("add stick storage 0781:5581"), "uname -s", FIREWALL,
            "sudo -n /usr/local/bin/hermod share-device --name stick --sort storage --which " + WHICH + " --at 10.0.0.9");
        assertThat(String.join("\n", said)).contains("sees all that is on it and can copy all of it", "only where you say so when you give it, with\n  --write", "They cannot delete or change what is there")
            .contains("To let somebody read what is on it: hermod allow <person> tank/stick").contains("hermod files --from stick --on tank").doesNotContain("package archive");
    }

    @Test
    void a_scanner_brings_the_programs_for_scanners() throws Exception {
        adds = "ok 0000:00:14.0-usbv2-4/04a9:190e/-/0";
        at().lend("tank", "scanner", "04a9:190e", as("glass"));
        assertThat(ran).contains(helper("setup lend scanner"), helper("add glass scanner 04a9:190e"));
        assertThat(said).contains("  sane-utils from its own package archive.").anyMatch(l -> l.contains("hermod scan <file.png> --from glass --on tank"));
        assertThatThrownBy(() -> at().lend("tank", "scanner", "04a9:190e", as("glass", "whatever-it-is"))).hasMessageStartingWith("--whatever-it-is says of storage");
    }

    @Test
    void nothing_is_done_before_the_yes_nor_where_it_is_not_plugged_in_or_the_hermod_there_is_older() {
        answer = "no";
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> at().lend("tank", "storage", "0781:5581", as("stick")))).isNull();
        assertThat(said).endsWith("left as it was");
        assertThatThrownBy(() -> at().lend("tank", "storage", "1111:2222", as("stick"))).hasMessageStartingWith("plug it into tank first");
        there = there.replace("works=yes\n", "");
        assertThatThrownBy(() -> at().lend("tank", "storage", "0781:5581", as("stick"))).hasMessageContaining("is older than this one");
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void what_root_refuses_is_said_and_what_was_put_there_for_it_goes_again() {
        adds = "hermod: its file system (ext4) is not one that is read here without more (vfat, exfat), which is lent only when whoever runs this machine says so";
        assertThatThrownBy(() -> at().lend("tank", "storage", "0781:5581", as("stick"))).hasMessageEndingWith("If the disk is yours: hermod lend tank storage 0781:5581 --as stick --whatever-it-is");
        assertThat(ran).contains(helper("remove")).noneMatch(c -> c.contains("share-device"));
        adds = "ok something else";
        assertThatThrownBy(() -> at().lend("tank", "storage", "0781:5581", as("stick"))).hasMessage("the hermod on tank did not say what that is");
        adds = "ok " + WHICH;
        shareFails = new IOException("it cannot be lent: no");
        assertThatThrownBy(() -> at().lend("tank", "storage", "0781:5581", as("stick"))).isSameAs(shareFails);
        assertThat(ran.get(ran.size() - 1)).isEqualTo(helper("drop stick"));
    }

    @Test
    void which_part_of_a_disk_is_meant_is_said_by_its_number() throws Exception {
        adds = "hermod: more than one part of it holds files, and which is meant was not said: slot 1 part 1 (63 MB), slot 2 part 1 (30.7 GB). Say it like this: --slot 2";
        assertThatThrownBy(() -> at().lend("tank", "storage", "0781:5581", as("stick"))).hasMessage(adds.substring(8, adds.length() - 9) + " hermod lend tank storage 0781:5581 --as stick --slot 2");
        adds = "ok " + WHICH.replaceFirst("0$", "0.2");
        var said2 = as("stick");
        said2.put("part", "2");
        at().lend("tank", "storage", "0781:5581", said2);
        assertThat(ran).contains(helper("add stick storage 0781:5581 part 2")).anyMatch(c -> c.contains("--which " + WHICH.replaceFirst("0$", "0.2") + " "));
        adds = "ok " + WHICH.replaceFirst("0$", "2.1");
        said2.put("part", "1");
        said2.put("slot", "2");
        at().lend("tank", "storage", "0781:5581", said2);
        assertThat(ran).contains(helper("add stick storage 0781:5581 slot 2 part 1")).anyMatch(c -> c.contains("--which " + WHICH.replaceFirst("0$", "2.1") + " "));
        for (var no : List.of("0", "100", "2; reboot", "sda2")) {
            said2.put("part", no);
            assertThatThrownBy(() -> at().lend("tank", "storage", "0781:5581", said2)).as(no).hasMessageStartingWith("--slot says which slot");
        }
    }

    @Test
    void one_that_is_open_there_now_is_set_up_and_said_to_be_lent_once_it_is_closed() throws Exception {
        adds = "ok " + WHICH + " used";
        at().lend("tank", "storage", "0781:5581", as("stick"));
        assertThat(ran).anyMatch(c -> c.contains("--which " + WHICH + " "));
        assertThat(said).contains("It is open at tank now, by somebody there or by its desktop: once it is closed and unmounted there, it is lent.");
        said.clear();
        adds = "ok " + WHICH;
        at().lend("tank", "storage", "0781:5581", as("stick"));
        assertThat(String.join("\n", said)).doesNotContain("It is open at tank now").contains("the desktop of tank does not show what is plugged in there. Whoever is at tank says 'hermod mine' to");
    }

    @Test
    void what_works_with_it_is_brought_to_every_machine() { assertThat(Install.PARTS).contains("lent.pl"); }

    @Test
    void the_words_are_read_as_typed() {
        var words = new ArrayList<String>();
        var options = new java.util.TreeMap<String, String>();
        Hermod.read(List.of("allow", "Kim", "tank/stick", "--write", "--for", "3d"), words, options);
        assertThat(words).containsExactly("allow", "Kim", "tank/stick");
        assertThat(options).containsEntry("write", "yes").containsEntry("for", "3d");
        words.clear();
        options.clear();
        Hermod.read(List.of("scan", "a.png", "--grey", "--dpi", "150", "--from", "glass"), words, options);
        assertThat(words).containsExactly("scan", "a.png");
        assertThat(options).containsOnly(Map.entry("grey", "yes"), Map.entry("dpi", "150"), Map.entry("from", "glass"));
        for (var command : List.of("files", "fetch", "put", "scan")) assertThat(Hermod.HELP).containsPattern("(?m)^ *hermod " + command + " ");
    }
}
