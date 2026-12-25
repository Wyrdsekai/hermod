package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod lend tank usb "Card reader" --as reader} sets a machine up from another one, over SSH, as {@code hermod
 * rooms} does: it looks first and changes nothing, says what it will make and asks; then the helper as root is put
 * there and told which device the name is, the ports of the protected way are opened in its firewall, and the service
 * there offers it. {@code --not} stops lending one, {@code --not --remove} takes all of it away again, and {@code hermod
 * borrows tank} sets a machine up to borrow and nothing else. A Windows machine and a Mac are told in a sentence that
 * they do neither in this version.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMachineIsSetUpToLendOrBorrowADeviceOnlyAfterItWasLookedAtAndAskedTest {

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private String answer = "yes";
    private String system = "Linux";
    private boolean helper = true;
    /** What the machine says that it is called, where these commands are typed; empty where it does not say. */
    private String itself = "";
    /** What of what lending needs is on the machine already, as the look says it. */
    private String there = "socat=yes\nopenssl=yes\n";
    private String plugged = "usb=1234:0204 Generic   Card Reader\nusb=046d:c52b Logitech USB Receiver\nusb=abcd:0001 Generic Card Reader 2\n";
    /** What the helper there answers to each of its verbs, by the verb. */
    private final Map<String, String> helperSays = new HashMap<>(Map.of("setup", "ok: the way in is there", "add", "ok", "drop", "ok", "remove", "ok: nothing of it is left here"));
    private String shareSays = "reader is lent from now on, to whoever is given it by name: hermod allow <who> tank/reader";
    private IOException shareFails;

    private Install at() {
        return new Install((command, in) -> {
            ran.add(command);
            if (command.equals("uname -s")) { if (system.equals("Windows")) throw new IOException("The term is not recognized"); return system + "\n"; }
            if (command.equals("sh -s")) {
                var script = new String(in, StandardCharsets.UTF_8);
                assertThat(script).as("the look changes nothing").doesNotContain("sudo").doesNotContain("sh /opt/hermod/devices.sh").doesNotContain("apt-get install");
                return "system=" + system + "\napt=yes\nsystemd=yes\n" + (helper ? "helper=yes\n" : "") + there + plugged;
            }
            if (command.endsWith("-Command -")) return "windows\r\n";
            if (command.startsWith("sudo -n sh /opt/hermod/devices.sh ")) return helperSays.get(command.split(" ")[4]) + "\n";
            if (command.startsWith("sudo -n sh /opt/hermod/firewall.sh devices")) return "22900:22915/tcp on 10.0.0.9  ALLOW  Anywhere  # hermod-devices";
            if (command.startsWith("sudo -n sh /opt/hermod/firewall.sh no-devices")) return "";
            if (command.contains("share-device")) {
                if (shareFails != null) throw shareFails;
                return command.contains("--not") ? (command.contains("--all") ? "this machine lends no device any more" : "reader is not lent any more") : shareSays;
            }
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            var o = LocalSocket.JSON.createObjectNode();
            if (what.equals("status") && !itself.isEmpty()) { o.putArray("machines").addObject().put("name", "north").put("here", false); o.withArray("machines").addObject().put("name", itself).put("here", true); return o; }
            if (!what.equals("carriers")) throw new IOException("nobody to ask for " + what);
            o.putArray("carriers").addObject().put("name", "tank").put("here", false).put("at", "10.0.0.9:4222").put("host", "tank");
            return o;
        }, q -> { said.add(q); return answer; }, said::add, Map.of());
    }

    private static Map<String, String> as(String name, String... more) {
        var o = new HashMap<String, String>(Map.of("as", name));
        for (int i = 0; i + 1 < more.length; i += 2) o.put(more[i], more[i + 1]);
        return o;
    }

    @Test
    void it_looks_says_what_it_will_make_asks_and_then_sets_up_names_opens_and_offers_in_that_order() throws Exception {
        at().lend("tank", "usb", "generic card reader", as("reader"));
        assertThat(ran).containsExactly(
            "uname -s",
            "sh -s",
            "sudo -n sh /opt/hermod/devices.sh setup lend 2>&1 || true",
            "sudo -n sh /opt/hermod/devices.sh add reader usb 1234:0204 2>&1 || true",
            "uname -s", // which firewall it has: that of ufw, or that of Windows
            "sudo -n sh /opt/hermod/firewall.sh devices 10.0.0.9 22900 22915",
            "sudo -n /usr/local/bin/hermod share-device --name reader --sort usb --which 1234:0204 --at 10.0.0.9");
        assertThat(said).contains("Go on? (yes) ").anyMatch(l -> l.contains("Never a keyboard, a mouse, a hub, Bluetooth, a reader for smart cards, a camera or a microphone")).anyMatch(l -> l.contains("22900 to 22915 at 10.0.0.9"))
            .anyMatch(l -> l.contains("reader (1234:0204)")).contains("To let somebody borrow it: hermod allow <person> tank/reader. They borrow it with: hermod use reader --on tank");
        assertThat(said.indexOf("Go on? (yes) ")).as("asked before anything is done").isLessThan(said.indexOf(shareSays));
        assertThat(said).as("and it says what it brings").contains("  the usbip tools for its kernel from its own package archive, and a small helper beside the service.");

        said.clear();
        there = "openssl=yes\nusbip=yes\n";
        at().lend("tank", "usb", "1234:0204", as("reader"));
        assertThat(said).contains("  socat from its own package archive, and a small helper beside the service.");
        said.clear();
        there = "socat=yes\nopenssl=yes\nusbip=yes\n";
        at().lend("tank", "usb", "1234:0204", as("reader"));
        assertThat(said).contains("  a small helper beside the service; socat, openssl and usbip are there already.");
        said.clear();
        there = "";
        at().borrows("north", new HashMap<>());
        assertThat(said).as("and what lets somebody at a printer that they borrow").contains("  socat, openssl, the usbip tools for its kernel and acl from its own package archive, and a small helper beside the service,");
    }

    @Test
    void by_its_maker_and_product_at_an_address_that_was_said_and_what_is_not_plugged_in_is_lent_when_it_is() throws Exception {
        at().lend("tank", "usb", "ABCD:0001", as("slots", "at", "10.0.0.7"));
        assertThat(ran).contains("sudo -n sh /opt/hermod/devices.sh add slots usb abcd:0001 2>&1 || true", "sudo -n /usr/local/bin/hermod share-device --name slots --sort usb --which abcd:0001 --at 10.0.0.7");
        ran.clear();
        at().lend("tank", "usb", "0781:5581", as("stick"));
        assertThat(said).contains("It is not plugged into tank now. It is lent whenever it is, and what it is, is looked at then.");
        assertThat(ran).contains("sudo -n sh /opt/hermod/devices.sh add stick usb 0781:5581 2>&1 || true");
    }

    @Test
    void left_as_it_was_when_the_answer_is_not_yes() throws Exception {
        answer = "no";
        at().lend("tank", "usb", "1234:0204", as("reader"));
        assertThat(ran).containsExactly("uname -s", "sh -s");
        assertThat(said).contains("left as it was");
        at().borrows("tank", new HashMap<>());
        assertThat(ran).noneMatch(c -> c.contains("devices.sh"));
    }

    @Test
    void what_cannot_be_meant_or_cannot_be_done_is_refused_in_words_before_anything_is_changed() {
        assertThatThrownBy(() -> at().lend("tank", "usb", "Mouse", as("reader"))).hasMessageStartingWith("nothing that is plugged into tank is called 'Mouse'. What is: Generic Card Reader (1234:0204), Logitech USB Receiver (046d:c52b)");
        plugged += "usb=1234:0204 Generic Card Reader\n";
        assertThatThrownBy(() -> at().lend("tank", "usb", "Generic Card Reader", as("reader"))).hasMessage("two devices on tank have that maker and product, and this does not guess which of them is meant");
        assertThatThrownBy(() -> at().lend("tank", "usb", "1234:0204", as("reader"))).hasMessage("two devices on tank have that maker and product, and this does not guess which of them is meant");
        plugged += "usb=9999:0001 Logitech USB Receiver\n";
        assertThatThrownBy(() -> at().lend("tank", "usb", "logitech usb receiver", as("pad"))).hasMessage("more than one device on tank is called so; say which by its maker and product: 046d:c52b or 9999:0001");
        for (var no : List.of("Reader", "r", "rooms", "a b", "../x")) assertThatThrownBy(() -> at().lend("tank", "usb", "0781:5581", as(no))).as(no).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> at().lend("tank", "fridge", "", as("cold"))).hasMessageStartingWith("a machine lends storage, a scanner, a usb device, a printer, its speakers, its screen, a camera or a microphone");
        assertThatThrownBy(() -> at().lend("tank", "usb", "0781:5581", as("stick", "at", "127.0.0.1"))).hasMessageStartingWith("say at which of its addresses the other machines reach it");
        helper = false;
        assertThatThrownBy(() -> at().lend("tank", "usb", "0781:5581", as("stick"))).hasMessage("the hermod on tank is older than this one and cannot lend or borrow devices: hermod install tank first");
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void a_windows_machine_and_any_other_are_told_in_a_sentence_which_machines_lend_and_borrow_devices() {
        for (var s : List.of("Windows", "FreeBSD")) {
            system = s;
            assertThatThrownBy(() -> at().lend("box", "usb", "0781:5581", as("stick"))).as(s).hasMessage(Install.LINUX_ONLY);
            assertThatThrownBy(() -> at().borrows("box", new HashMap<>())).as(s).hasMessage(Install.LINUX_ONLY);
        }
        system = "Windows";
        assertThatThrownBy(() -> at().lendNoMore("box", "stick", new HashMap<>())).hasMessage(Install.LINUX_ONLY);
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void what_the_helper_refuses_is_said_in_its_words_and_a_name_that_the_service_would_not_lend_is_dropped_again() throws Exception {
        helperSays.put("add", "hermod: it is a keyboard, a mouse or the like (class 03), and that is never lent");
        assertThatThrownBy(() -> at().lend("tank", "usb", "046d:c52b", as("pad"))).isInstanceOf(IllegalArgumentException.class).hasMessage("it is a keyboard, a mouse or the like (class 03), and that is never lent");
        assertThat(ran).noneMatch(c -> c.contains("firewall.sh") || c.contains("share-device"));

        helperSays.put("add", "hermod: it is not plugged in now; what it is, is looked at when it is lent\nok");
        ran.clear();
        at().lend("tank", "usb", "0781:5581", as("stick"));
        assertThat(said).contains("it is not plugged in now; what it is, is looked at when it is lent");

        helperSays.put("setup", "something else");
        assertThatThrownBy(() -> at().lend("tank", "usb", "0781:5581", as("stick"))).isInstanceOf(IOException.class).hasMessageStartingWith("that did not go through");
        helperSays.put("setup", "ok: the way in is there");

        ran.clear();
        shareFails = new IOException("this machine lends 16 devices already, and that is the most");
        assertThatThrownBy(() -> at().lend("tank", "usb", "0781:5581", as("stick"))).hasMessage("this machine lends 16 devices already, and that is the most");
        assertThat(ran).as("what the service will not lend, the helper does not keep either").contains("sudo -n sh /opt/hermod/devices.sh drop stick 2>&1 || true");
    }

    @Test
    void with_whatever_it_is_it_asks_in_words_that_say_what_such_a_device_may_be_and_root_writes_it_beside_the_name() throws Exception {
        at().lend("tank", "usb", "1234:0204", as("scan", "whatever-it-is", "yes"));
        assertThat(said).anyMatch(l -> l.contains("It may be a scanner, and it may be a fingerprint")).anyMatch(l -> l.contains("something else that guards tank: lend it only if you know what it is"));
        assertThat(said.indexOf("Go on? (yes) ")).isGreaterThan(said.stream().filter(l -> l.contains("It may be a scanner")).map(said::indexOf).findFirst().orElseThrow());
        assertThat(ran).contains("sudo -n sh /opt/hermod/devices.sh add scan usb 1234:0204 any 2>&1 || true");
        ran.clear();
        at().lend("tank", "usb", "1234:0204", as("scan"));
        assertThat(ran).as("without it, nothing of it is said to root").contains("sudo -n sh /opt/hermod/devices.sh add scan usb 1234:0204 2>&1 || true");
    }

    @Test
    void a_device_that_is_lent_only_where_it_was_said_is_refused_with_how_to_say_it() throws Exception {
        helperSays.put("add", "hermod: it is of a kind that only its maker knows (class ff), " + Install.LENT_ONLY_WHEN_SAID);
        assertThatThrownBy(() -> at().lend("tank", "usb", "1234:0204", as("scan"))).hasMessage("it is of a kind that only its maker knows (class ff), " + Install.LENT_ONLY_WHEN_SAID
            + ". If you know what it is: hermod lend tank usb 1234:0204 --as scan --whatever-it-is");
    }

    @Test
    void where_the_device_is_refused_after_setting_up_what_that_made_goes_again_unless_the_machine_was_set_up_before() throws Exception {
        helperSays.put("add", "hermod: it is a keyboard, a mouse or the like (class 03), and that is never lent");
        assertThatThrownBy(() -> at().lend("tank", "usb", "046d:c52b", as("pad"))).hasMessage("it is a keyboard, a mouse or the like (class 03), and that is never lent");
        assertThat(ran).containsSubsequence("sudo -n sh /opt/hermod/devices.sh setup lend 2>&1 || true", "sudo -n sh /opt/hermod/devices.sh add pad usb 046d:c52b 2>&1 || true",
            "sudo -n sh /opt/hermod/devices.sh remove 2>&1 || true").noneMatch(c -> c.contains("firewall.sh") || c.contains("share-device"));
        assertThat(said).contains("What was put on it for that was taken away again.");

        // Where it lends or borrows already, what is there stays.
        ran.clear();
        said.clear();
        there = "socat=yes\nopenssl=yes\nborrows=yes\n";
        assertThatThrownBy(() -> at().lend("tank", "usb", "046d:c52b", as("pad"))).hasMessage("it is a keyboard, a mouse or the like (class 03), and that is never lent");
        assertThat(ran).noneMatch(c -> c.contains("devices.sh remove"));
        assertThat(said).contains("What was put on it for devices before stays. To take it away: hermod lend tank --not --remove");
    }

    @Test
    void a_machine_set_up_to_borrow_whatever_it_is_is_told_first_what_that_trusts() throws Exception {
        at().borrows("north", new HashMap<>(Map.of("whatever-it-is", "yes")));
        assertThat(ran).containsExactly("uname -s", "sh -s", "sudo -n sh /opt/hermod/devices.sh setup borrow any 2>&1 || true");
        assertThat(said).anyMatch(l -> l.contains("trusts the machines of the house that lend to it, and its own service, as if they"));
        assertThat(said.indexOf("Go on? (yes) ")).isGreaterThan(said.stream().filter(l -> l.contains("trusts the machines of the house")).map(said::indexOf).findFirst().orElseThrow());
    }

    @Test
    void what_a_device_calls_itself_adds_no_line_and_moves_nothing_on_the_screen() throws Exception {
        plugged = "usb=1234:0204 Generic\u001b[2J Card\u0007 Reader\nusb=abcd:0001 Pad\u001b]0;x\u0007\n";
        assertThatThrownBy(() -> at().lend("tank", "usb", "Mouse", as("reader"))).satisfies(e -> assertThat(e.getMessage()).doesNotContainPattern("\\p{Cntrl}")
            .contains("Generic[2J Card Reader (1234:0204)"));
        assertThat(Install.class.getDeclaredField("LOOK_AT_DEVICES")).satisfies(f -> {
            f.setAccessible(true);
            assertThat((String) f.get(null)).as("and the look there strips each word of the device's").contains("$(cat \"$d/product\" 2>/dev/null | tr -d '\\000-\\037\\177')")
                .contains("$(cat \"$d/manufacturer\" 2>/dev/null | tr -d '\\000-\\037\\177')");
        });
    }

    @Test
    void not_stops_one_and_not_remove_takes_all_of_it_away_after_asking() throws Exception {
        at().lendNoMore("tank", "reader", new HashMap<>());
        assertThat(ran).containsExactly("uname -s", "sudo -n /usr/local/bin/hermod share-device --name reader --not", "sudo -n sh /opt/hermod/devices.sh drop reader 2>&1 || true");
        assertThat(said).contains("reader is not lent any more");

        // One that the service lends no more, but the helper still knows: it forgets it all the same.
        ran.clear();
        shareFails = new IOException("this machine lends no device called 'reader'");
        at().lendNoMore("tank", "reader", new HashMap<>());
        assertThat(ran).contains("sudo -n sh /opt/hermod/devices.sh drop reader 2>&1 || true");
        shareFails = null;

        ran.clear();
        answer = "no";
        at().lendNoMore("tank", "", new HashMap<>());
        assertThat(ran).containsExactly("uname -s");
        answer = "yes";
        helperSays.put("remove", "hermod: what came for devices stays on this machine: taking it away would take others with it (socat somebody-elses )\nok: nothing of it is left here");
        at().lendNoMore("tank", "", new HashMap<>());
        assertThat(ran).containsSubsequence("sudo -n /usr/local/bin/hermod share-device --not --all", "sudo -n sh /opt/hermod/devices.sh remove 2>&1 || true", "sudo -n sh /opt/hermod/firewall.sh no-devices");
        assertThat(said).contains("what came for devices stays on this machine: taking it away would take others with it (socat somebody-elses )", "what was put there for devices is gone, but for that");
    }

    @Test
    void a_machine_that_only_borrows_gets_the_helper_and_nothing_else() throws Exception {
        at().borrows("north", new HashMap<>());
        assertThat(ran).as("set up to borrow, and for nothing else").containsExactly("uname -s", "sh -s", "sudo -n sh /opt/hermod/devices.sh setup borrow 2>&1 || true");
        assertThat(said).anyMatch(l -> l.contains("only once the helper has read what it says that it is")).contains("From now on people at north borrow a device with: hermod use <its name> --on <the machine that lends it>");

        ran.clear();
        at().borrows("north", new HashMap<>(Map.of("not", "yes")));
        assertThat(ran).containsExactly("uname -s");
        assertThat(said).contains("To take what was put there for devices off the machine: hermod borrows north --not --remove");
        at().borrows("north", new HashMap<>(Map.of("not", "yes", "remove", "yes")));
        assertThat(ran).contains("sudo -n sh /opt/hermod/devices.sh remove 2>&1 || true");
    }

    @Test
    void the_commands_are_read_as_typed() {
        var words = new ArrayList<String>();
        var options = new TreeMap<String, String>();
        Hermod.read(List.of("lend", "tank", "--not", "--remove"), words, options);
        assertThat(options).containsEntry("not", "yes").containsEntry("remove", "yes");
        words.clear(); options.clear();
        Hermod.read(List.of("lend", "tank", "usb", "Card reader", "--as", "reader", "--at", "10.0.0.9"), words, options);
        assertThat(words).containsExactly("lend", "tank", "usb", "Card reader");
        assertThat(options).containsEntry("as", "reader").containsEntry("at", "10.0.0.9");
        words.clear(); options.clear();
        Hermod.read(List.of("borrows", "north", "--not", "--remove"), words, options);
        assertThat(options).containsEntry("remove", "yes");
        words.clear(); options.clear();
        Hermod.read(List.of("borrows", "north", "--whatever-it-is"), words, options);
        assertThat(options).containsEntry("whatever-it-is", "yes");
        assertThat(words).containsExactly("borrows", "north");
        words.clear(); options.clear();
        Hermod.read(List.of("lend", "tank", "usb", "04b8:0142", "--as", "scan", "--whatever-it-is"), words, options);
        assertThat(options).containsEntry("whatever-it-is", "yes").containsEntry("as", "scan");
        assertThat(Hermod.HELP).contains("hermod borrows <machine> [--whatever-it-is]");
        assertThat(Hermod.HELP).contains("hermod lend <machine> usb").contains("hermod borrows <machine>");
    }

    // ── the firewall ──

    @Test
    void the_firewall_opens_the_ports_of_the_ways_at_one_address_and_closes_them_again(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        var bin = Files.createDirectories(dir.resolve("bin"));
        var log = dir.resolve("ufw-ran");
        // ufw, as far as this needs it: it writes down what it is told, and lists the rules that it has.
        Files.writeString(bin.resolve("ufw"), "#!/bin/sh\necho \"ufw $*\" >> " + log + "\ncase \"$1\" in status) [ -f " + dir.resolve("rules") + " ] && cat " + dir.resolve("rules") + " ;; allow) echo \"[ 1] $* # hermod-devices\" > " + dir.resolve("rules") + " ;; --force) rm -f " + dir.resolve("rules") + " ;; esac\nexit 0\n");
        Files.setPosixFilePermissions(bin.resolve("ufw"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var script = Path.of("src/main/dist/firewall.sh").toAbsolutePath();
        for (var words : List.of(List.of("devices", "10.0.0.9", "22900", "22915"), List.of("no-devices"), List.of("devices", "10.0.0.9;reboot", "22900", "22915"), List.of("remove"))) {
            var command = new ArrayList<>(List.of("/bin/sh", script.toString()));
            command.addAll(words);
            var b = new ProcessBuilder(command).redirectErrorStream(true);
            b.environment().put("PATH", bin + ":/usr/bin:/bin");
            var p = b.start();
            Ends.said(p, 30);
            assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
        }
        var all = Files.readAllLines(log);
        assertThat(all).contains("ufw allow proto tcp to 10.0.0.9 port 22900:22915 comment hermod-devices");
        assertThat(all).as("an address that is not one is refused").noneMatch(l -> l.contains("reboot"));
        assertThat(all.stream().filter(l -> l.startsWith("ufw --force delete")).count()).as("no-devices and remove each take it away").isGreaterThanOrEqualTo(1);
        assertThat(Files.readString(Path.of("src/main/dist/firewall.sh"))).contains("remove) remove hermod; remove hermod-page; remove hermod-space; remove hermod-folders; remove hermod-devices ;;");
        assertThat(Files.readString(Path.of("src/main/dist/uninstall.sh"))).as("and taking hermod off a machine takes this off it first").contains("sh \"$tree/opt/hermod/devices.sh\" remove")
            .as("and the rule that a borrowed disk is not mounted by itself, also where the helper is gone").contains("away \"$tree/etc/udev/rules.d/90-hermod-borrowed.rules\"");
    }

    @Test
    void where_it_is_typed_at_the_machine_itself_it_is_called_by_its_name() throws Exception {
        itself = "tank";
        at().lend("", "usb", "1234:0204", as("reader", "at", "10.0.0.9"));
        assertThat(said).contains("To let somebody borrow it: hermod allow <person> tank/reader. They borrow it with: hermod use reader --on tank").noneMatch(l -> l.contains("this machine>"));
        said.clear();
        at().borrows("", new HashMap<>(Map.of("not", "yes")));
        assertThat(said).contains("To take what was put there for devices off the machine: hermod borrows tank --not --remove");
        said.clear();
        itself = "";
        at().borrows("", new HashMap<>(Map.of("not", "yes")));
        assertThat(said).as("where it does not say").contains("To take what was put there for devices off the machine: hermod borrows this machine --not --remove");
    }

    @Test
    void what_it_is_told_before_the_yes_is_what_the_helper_does_for_that_device() throws Exception {
        at().lend("tank", "usb", "1234:0204", as("reader"));
        assertThat(said).anyMatch(l -> l.contains("For this device it does two things")).noneMatch(l -> l.contains("no others"));
    }
}
