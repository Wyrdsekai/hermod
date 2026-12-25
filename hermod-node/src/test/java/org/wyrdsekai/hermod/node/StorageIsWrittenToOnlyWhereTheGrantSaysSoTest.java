package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Storage that a machine lends is for reading, unless the grant that names it says that it may be written to: a loan that
 * writes is refused at the door to anybody else, and ends when that is taken back. It is given by name like every device,
 * lent to one at a time, and not lent as a USB device besides.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class StorageIsWrittenToOnlyWhereTheGrantSaysSoTest {

    static final String WHICH = "0000:00:14.0-usbv2-3.5/0781:5581/ABC123/0";
    private static final String FOR_READING = "it was given to you for reading only: whoever gives it can say that it may be written to, with --write";

    /** What works with it at the machine that lends, as far as this machine sees it: what it was asked for, and what it answered. */
    private final List<String> helped = Collections.synchronizedList(new ArrayList<>());
    private volatile Path socket;
    /** What was written is still on its way to the stick. */
    private volatile boolean stillWriting;
    /** What the helper finds when it looks who has the stick, or a refusal; and what it says when it is asked to lend it. */
    private volatile String whoHasIt = "free", lends = "";
    /** What happens before the helper answers a request that begins so. */
    private final Map<String, Runnable> meanwhile = new java.util.concurrent.ConcurrentHashMap<>();

    @TempDir Path dir;
    private LendingDesk d;
    private Path usb, sys;

    @BeforeEach
    void aDeskThatLendsAStick() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.way.makesSockets = true;
        sys = dir.resolve("sys");
        usb = Files.createDirectories(sys.resolve("bus/usb/devices"));
        plugged(7);
        card("41", "2048");
        socket = Files.writeString(dir.resolve("in"), "");
        d.desk.program.letIn = new LetIn(Path.of("/bin/true"), command -> true);
        var work = new WorkCarrier(this::helps, () -> d.desk.program.letIn, sys);
        WorkCarrier.SORTS.forEach(s -> d.desk.program.carriers.put(s, work));
        share("stick", "storage", WHICH, "22901");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    /** As root's helper answers. */
    private String helps(String line) {
        helped.add(line);
        var verb = line.split(" ")[0];
        var first = meanwhile.remove(verb);
        if (first != null) first.run();
        return switch (verb) {
            case "work-back" -> stillWriting ? "hermod: it could not be given back yet" : "ok";
            case "work-lend" -> lends.isEmpty() ? socket + " 3-3.5 3-7 sda 41" : lends;
            case "work-free", "work-show" -> whoHasIt;
            case "work-hide" -> whoHasIt.equals("used") ? "used" : "ok";
            default -> "ok";
        };
    }

    private void plugged(int number) throws IOException {
        var at = Files.createDirectories(usb.resolve("3-3.5"));
        Files.writeString(at.resolve("busnum"), "3\n");
        Files.writeString(at.resolve("devnum"), number + "\n");
    }

    /** What is in the disk of the stick: its number, and its size. */
    private void card(String number, String size) throws IOException {
        var d = Files.createDirectories(sys.resolve("class/block/sda"));
        Files.writeString(d.resolve("diskseq"), number + "\n");
        Files.writeString(d.resolve("size"), size + "\n");
    }

    private void share(String name, String sort, String which, String port) throws Exception {
        d.desk.says("root", "share-device", "name", name, "sort", sort, "which", which, "at", "10.0.0.5", "port", port);
        d.pass(Duration.ofSeconds(40));
    }

    private void borrows(String user, String pin, String... more) throws Exception {
        var a = new ArrayList<>(List.of("name", "stick", "pin", pin));
        a.addAll(List.of(more));
        d.desk.says(user, "use", a.toArray(String[]::new));
    }

    /** What was asked last for a loan. */
    private String asked() { return helped.stream().filter(l -> l.startsWith("work-lend") || l.startsWith("work-back")).reduce((a, b) -> b).orElseThrow(); }

    /** The same of whose it is meanwhile, the house's or whoever's is at the machine; none where that was not asked. */
    private List<String> whose() { synchronized (helped) { return helped.stream().filter(l -> l.startsWith("work-show") || l.startsWith("work-hide")).toList(); } }

    private String mine() throws Exception { return d.desk.says("sam", "mine").path("text").asText(); }

    private boolean isLent() { return d.desk.program.devices().lent().containsKey("storage:stick"); }

    @Test
    void a_grant_that_does_not_say_so_is_for_reading() throws Exception {
        assertThat(d.desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/stick").get(0)).startsWith("Kim may read what is on desk's stick, storage, until ");
        assertThatThrownBy(() -> borrows("kid", "1111", "write", "yes")).hasMessage(FOR_READING);
        assertThat(helped).as("root is not even asked").noneMatch(l -> l.startsWith("work-lend"));
        borrows("kid", "1111");
        assertThat(asked()).isEqualTo("work-lend stick " + WHICH + " ro");
    }

    @Test
    void one_that_says_so_is_for_writing_too_and_only_when_that_is_asked_for() throws Exception {
        assertThat(d.desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/stick", "write", "yes").get(0)).startsWith("Kim may read what is on, and copy to, desk's stick, storage, until ");
        borrows("kid", "1111");
        assertThat(asked()).as("whoever only reads has a loan that cannot write").endsWith(" ro");
        borrows("kid", "1111", "write", "yes");
        assertThat(asked()).endsWith(" rw");
        assertThat(isLent()).isTrue();
    }

    @Test
    void a_loan_that_writes_ends_with_the_grant_that_said_so() throws Exception {
        d.allow("Kim", "desk/stick");
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        d.look();
        assertThat(isLent()).isTrue();
        d.desk.change("sam", "2468", "stop", "id", d.grant("write"));
        d.look();
        assertThat(isLent()).as("they may read it still, and borrow it anew for that").isFalse();
        assertThatThrownBy(() -> borrows("kid", "1111", "write", "yes")).hasMessage(FOR_READING);
        borrows("kid", "1111");
        assertThat(asked()).endsWith(" ro");
    }

    @Test
    void to_write_and_to_use_are_said_by_one_grant_that_names_the_device() throws Exception {
        // A grant to use and to write all that desk offers, which no command here makes, and another machine could sign: it names no device.
        var list = d.desk.program.house().list();
        var all = Grant.of(list.houseId(), new Who.Person(d.kim, "Kim"), Target.Offers.of(d.machineId()), d.clock.instant(), Grant.USE, Grant.WRITE);
        assertThat(list.add(list.next(all, d.houseKey, Duration.ofDays(30), d.clock.instant()), d.clock.instant()).reason()).isEmpty();
        assertThat(d.desk.can("kid")).as("it is in the list, and counts").anyMatch(l -> l.contains("use and write all that desk lends"));
        assertThatThrownBy(() -> borrows("kid", "1111")).as("a device is given by name");
        // And beside one that names the stick, and is for reading, it does not make that one for writing.
        d.allow("Kim", "desk/stick");
        borrows("kid", "1111");
        assertThatThrownBy(() -> borrows("kid", "1111", "write", "yes")).hasMessage(FOR_READING);
        assertThat(helped).noneMatch(l -> l.endsWith(" rw"));
        // And the words by which it is given fit nothing else.
        for (var no : List.of("desk", "desk/reader", "models", "everything", "desk/storage")) {
            assertThatThrownBy(() -> d.allow("Kim", no, "write", "yes")).as(no).hasMessage("only storage that a machine lends is given to be written to, by its name: hermod allow Kim tank/stick --write");
        }
        for (var with : List.of("manage", "tokens", "up-to")) assertThatThrownBy(() -> d.allow("Kim", "desk/stick", "write", "yes", with, "5")).as(with).hasMessage("--write goes with --when, --from and --for, and not with --" + with);
        d.allow("Kim", "desk/reader");
        assertThatThrownBy(() -> d.use("kid", "1111", "write", "yes")).hasMessage("reader of desk is a usb device, and only storage can be lent to be written to");
    }

    @Test
    void the_machine_that_lends_decides_it_whatever_the_one_that_borrows_says() throws Exception {
        d.allow("Kim", "desk/stick");
        var keys = LoanKeys.make(dir.resolve("keys"), "");
        // As a machine would ask that passes over what stands in the list: with the word at the door itself.
        assertThatThrownBy(() -> d.desk.program.devices().asked("storage:stick", d.kim, d.machineId(), Map.of("open", "", "certificate", keys.shown(), "for", "5", "write", ""))).hasMessage(FOR_READING);
        assertThatThrownBy(() -> d.desk.program.devices().asked("storage:stick", d.lee, d.machineId(), Map.of("open", "", "certificate", keys.shown(), "for", "5"))).hasMessage("you may not use that device");
        assertThat(helped).noneMatch(l -> l.startsWith("work-lend"));
    }

    @Test
    void a_program_proposes_that_it_is_read_and_cannot_propose_that_it_is_written_to() throws Exception {
        d.desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        d.pass(Duration.ofMinutes(1));
        d.desk.says("library", "propose", "change", "allow", "who", "library", "what", "desk/stick", "write", "yes");
        var waits = d.desk.says("sam", "proposals").path("proposals").get(0);
        assertThat(waits.path("says").asText()).as("the word is not one of a program's: it is passed over, and what is read is what is signed").contains("may read what is on desk's stick").doesNotContain("copy to");
        assertThat(d.desk.change("sam", "2468", "proposal", "number", waits.path("number").asText()).get(0)).startsWith("Library may read what is on desk's stick");
        assertThatThrownBy(() -> d.desk.says("library", "use", "name", "stick", "write", "yes")).hasMessage(FOR_READING);
        d.desk.says("library", "use", "name", "stick");
        assertThat(asked()).endsWith(" ro");
    }

    @Test
    void one_has_it_at_a_time_and_whoever_is_at_the_machine_has_it_back_at_once() throws Exception {
        d.allow("Kim", "desk/stick");
        d.allow("Lee", "desk/stick");
        borrows("kid", "1111");
        assertThatThrownBy(() -> borrows("lee", "3333")).hasMessage("it is in use");
        d.desk.says("sam", "mine");
        d.look();
        assertThat(isLent()).isFalse();
        assertThat(asked()).isEqualTo("work-back stick");
        d.pass(Borrowed.ASKS_EVERY.plusSeconds(1));
        d.look();
        assertThat(d.desk.program.borrowed().of(null)).as("and the machine that has it hears of it").isEmpty();
        d.pass(Duration.ofSeconds(40));
        assertThatThrownBy(() -> borrows("lee", "3333")).hasMessageContaining("not lent now");
    }

    @Test
    void pulled_out_in_the_middle_the_loan_ends_also_where_something_else_is_plugged_in_there() throws Exception {
        d.allow("Kim", "desk/stick");
        borrows("kid", "1111");
        d.look();
        assertThat(isLent()).isTrue();
        plugged(8); // another plugging-in, at the same port
        d.look();
        assertThat(isLent()).isFalse();
        assertThat(asked()).isEqualTo("work-back stick");
        plugged(7);
        borrows("kid", "1111");
        Files.delete(usb.resolve("3-3.5/devnum"));
        d.look();
        assertThat(isLent()).isFalse();
    }

    @Test
    void a_card_that_is_exchanged_in_its_reader_ends_the_loan_and_so_does_one_that_is_taken_out() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        d.look();
        assertThat(isLent()).isTrue();
        card("42", "4096"); // the reader is where it was, and has the same number on its bus
        d.look();
        assertThat(isLent()).isFalse();
        assertThat(asked()).isEqualTo("work-back stick");
        card("41", "2048");
        borrows("kid", "1111");
        card("41", "0");
        d.look();
        assertThat(isLent()).as("and one without a card in it").isFalse();
    }

    @Test
    void mine_takes_the_stick_back_at_once_and_says_whether_it_can_be_pulled_out() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        stillWriting = true;
        assertThat(d.desk.says("sam", "mine").path("text").asText()).contains(NOT_YET);
        assertThat(asked()).as("asked for in that very moment, and not at the next look").isEqualTo("work-back stick");
        stillWriting = false;
        assertThat(d.desk.says("sam", "mine").path("text").asText()).contains(CAN_BE_PULLED_OUT);
        assertThat(isLent()).isFalse();
        assertThat(d.desk.says("sam", "mine", "release", "yes").path("text").asText()).contains("stick is the house's to borrow again, and hidden from the desktop of this machine as soon as nobody here has it open");
    }

    @Test
    void whoever_gives_it_back_is_told_when_not_all_is_on_it_yet() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        stillWriting = true;
        var said = d.desk.says("kid", "use", "name", "stick", "stop", "yes");
        assertThat(said.path("back").asBoolean(true)).isFalse();
        assertThat(Hermod.use(said)).isEqualTo("given back to desk, which has not let go of it yet: leave stick plugged in there for a while. hermod mine, typed there, says when it can be pulled out\n");
        assertThatThrownBy(() -> borrows("kid", "1111")).as("until then it counts as lent").hasMessage("it is in use");
        stillWriting = false;
        d.look();
        borrows("kid", "1111");
        said = d.desk.says("kid", "use", "name", "stick", "stop", "yes");
        assertThat(Hermod.use(said)).isEqualTo("given back to desk. It can be pulled out there now\n");
        borrows("kid", "1111");
        whoHasIt = "used"; // somebody there opened it since
        assertThat(Hermod.use(d.desk.says("kid", "use", "name", "stick", "stop", "yes"))).isEqualTo("given back to desk\n");
    }

    private static final String NOT_YET = "stick: not yet. Whoever borrowed it is not done with it, or the last of what they copied is still on its way to it: leave it plugged in, and say this again in a moment";
    private static final String CAN_BE_PULLED_OUT = "stick is yours now, and this machine's desktop shows it like any other stick. Nothing is being written to it any more, and what was copied to it as a whole is on it: it can be pulled out, unless you or the desktop open it now";

    @Test
    void mine_promises_nothing_of_a_stick_that_somebody_at_the_machine_has_open_or_that_nobody_could_look_at() throws Exception {
        for (var found : Map.of("used", "stick is not lent, but it is open at this machine", "gone", "stick is not lent now. It is not plugged in where it was", "hermod: it is busy with what it was asked before", "stick is not lent now. Whether it is open at this machine could not be looked at: unmount it before", "something else", "could not be looked at").entrySet()) {
            whoHasIt = found.getKey();
            assertThat(mine()).as(found.getKey()).contains(found.getValue()).doesNotContain("it can be pulled out");
            d.desk.says("sam", "mine", "release", "yes");
        }
        whoHasIt = "free";
        assertThat(mine()).contains(CAN_BE_PULLED_OUT);
    }

    @Test
    void a_loan_that_is_just_beginning_when_somebody_says_mine_does_not_begin_and_mine_says_not_yet() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        var said = new java.util.concurrent.atomic.AtomicReference<String>();
        // The helper is at it, which takes seconds: it is mounted already, and no loan is on the books yet.
        meanwhile.put("work-lend", () -> { try { said.set(java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return mine(); } catch (Exception e) { throw new RuntimeException(e); } }).get(20, java.util.concurrent.TimeUnit.SECONDS)); } catch (Exception e) { throw new RuntimeException(e); } });
        assertThatThrownBy(() -> borrows("kid", "1111", "write", "yes")).hasMessage("it is not lent now");
        assertThat(said.get()).contains(NOT_YET).doesNotContain("it can be pulled out");
        assertThat(asked()).as("and what had begun is ended at once, not at the next look").isEqualTo("work-back stick");
        assertThat(isLent()).isFalse();
        assertThat(mine()).contains(CAN_BE_PULLED_OUT);
    }

    @Test
    void whoever_gives_it_back_while_it_is_being_taken_from_them_is_not_told_that_it_is_back() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        var said = new java.util.concurrent.atomic.AtomicReference<String>();
        meanwhile.put("work-back", () -> {
            // By another hand than the one that is at it.
            try { said.set(java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return d.desk.program.devices().asked("storage:stick", d.kim, d.machineId(), Map.of("close", "")).toString(); } catch (IOException e) { throw new RuntimeException(e); } }).get(5, java.util.concurrent.TimeUnit.SECONDS)); } catch (Exception e) { said.set("nothing: " + e); }
        });
        mine();
        assertThat(said.get()).isEqualTo("{\"lent\":false,\"back\":false}");
        // And of an answer that is none, nothing is made up.
        assertThat(Hermod.use(LocalSocket.JSON.createObjectNode().put("borrowed", false).put("name", "stick").put("machine", "desk").put("told", true).put("unknown", true))).startsWith("given back; whether desk has let go of it is not known: leave stick plugged in there");
        d.desk.says("sam", "mine", "release", "yes");
        borrows("kid", "1111", "write", "yes");
        d.desk.program.devices().close(); // whatever it is asked now, it does not lend, and may not answer
        d.desk.program.carriers.remove("storage");
    }

    @Test
    void where_the_loan_was_over_before_they_gave_it_back_they_hear_whether_it_is_let_go_and_nobody_else_does() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        stillWriting = true;
        mine();
        var devices = d.desk.program.devices();
        assertThat(devices.asked("storage:stick", d.kim, d.machineId(), Map.of("close", "")).toString()).isEqualTo("{\"lent\":false,\"back\":false}");
        assertThat(devices.asked("storage:stick", d.lee, d.machineId(), Map.of("close", "")).toString()).as("who never had it").isEqualTo("{\"lent\":false}");
        assertThat(Hermod.use(d.desk.says("kid", "use", "name", "stick", "stop", "yes"))).startsWith("given back to desk, which has not let go of it yet");
        stillWriting = false;
        d.look();
        assertThat(devices.asked("storage:stick", d.kim, d.machineId(), Map.of("close", "")).toString()).isEqualTo("{\"lent\":false,\"unplug\":true}");
        assertThat(devices.asked("storage:stick", d.lee, d.machineId(), Map.of("close", "")).toString()).isEqualTo("{\"lent\":false}");
    }

    @Test
    void what_the_machine_that_borrows_does_not_hear_it_does_not_make_up() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        // The door refuses whoever may no more; what became of the stick is not said by that.
        d.desk.change("sam", "2468", "stop", "id", d.grant("write"));
        var said = d.desk.says("kid", "use", "name", "stick", "stop", "yes");
        assertThat(said.path("unknown").asBoolean()).isTrue();
        assertThat(Hermod.use(said)).doesNotContain("can be pulled out there now");
    }

    @Test
    void while_it_is_theirs_the_desktop_of_the_machine_has_it_and_the_house_has_it_again_when_it_is_closed() throws Exception {
        d.allow("Kim", "desk/stick");
        d.look();
        assertThat(whose()).as("once after a start: what was theirs before it may be so still").endsWith("work-hide stick");
        int before = whose().size();
        d.look();
        d.look();
        assertThat(whose()).as("and then nothing more").hasSize(before);
        mine();
        assertThat(whose()).endsWith("work-show stick");
        d.look();
        assertThat(whose()).hasSize(before + 1);
        // The service began anew meanwhile, or the settings were read again: it is still theirs, and the helper is told so once more.
        d.desk.program.devices().settings(d.desk.program.devices().settings());
        d.look();
        assertThat(whose()).endsWith("work-show stick").hasSize(before + 2);
        before++;
        whoHasIt = "used"; // they have opened it, and release the machine meanwhile
        d.desk.says("sam", "mine", "release", "yes");
        assertThat(whose()).endsWith("work-hide stick").hasSize(before + 2);
        d.look();
        assertThat(whose()).as("not asked at every look").hasSize(before + 2);
        whoHasIt = "free";
        d.pass(Devices.ASKS_WHETHER_OPEN.plusSeconds(1));
        d.look();
        d.look();
        assertThat(whose()).as("closed: it is the house's, and hidden").hasSize(before + 3);
        // And when the time of "mine" is over, without a word from anybody.
        mine();
        d.pass(Lending.MINE_LASTS.plusMinutes(1));
        d.look();
        assertThat(whose()).endsWith("work-show stick", "work-hide stick");
    }

    @Test
    void whoever_asks_is_told_the_kind_of_reason_and_nothing_of_what_the_machine_found() throws Exception {
        d.allow("Kim", "desk/stick");
        var kinds = Map.of("hermod: a disk in it is in use here: something on it is mounted or swapped to, or something is built on it. Unmount it first", Devices.NotNow.IN_USE,
            "hermod: somebody at this machine has opened it just now", Devices.NotNow.IN_USE, "hermod: a disk in it is open in a program here, such as a virtual machine. Close it first", Devices.NotNow.IN_USE,
            "hermod: it is not plugged in now, or not where it was when it was set up", Devices.NotNow.NOTHING, "hermod: nothing is on it now that can be read here: no card is in it, or it holds no files", Devices.NotNow.NOTHING,
            "hermod: slot 2 is not on it now, or holds no files that can be read here", Devices.NotNow.NOTHING,
            "hermod: its file system (ext4) is not one that is read here without more (vfat, exfat), which is lent only when whoever runs this machine says so", Devices.NotNow.KIND,
            "hermod: a disk in it holds what this machine may use without mounting it there (a pool, an array or a volume of disks, an encrypted disk, or swap), and that is not lent", Devices.NotNow.KIND);
        for (var k : kinds.entrySet()) {
            lends = k.getKey();
            assertThatThrownBy(() -> borrows("kid", "1111")).as(k.getKey()).hasMessage("this device cannot be lent now: " + k.getValue());
        }
        for (var other : List.of("hermod: /media/kim/STICK is not known", "hermod: it took too long to look at it", "something else")) {
            lends = other;
            assertThatThrownBy(() -> borrows("kid", "1111")).as(other).hasMessage("this device cannot be lent now");
        }
        // Each of the words is still one that the helper says, and it says no other of a device in use.
        var script = Files.readString(DevicesRig.SCRIPT);
        for (var word : List.of("a disk in it is in use here", "a disk in it is read through a loop device", "a disk in it is open in a program", "a program of this machine is using it", "somebody at this machine has opened it", "it is lent another way now", "it is lent under another name now",
            "it is not plugged in now", "there is no disk in it now", "nothing is on it now", "it was pulled out", " is not on it now", "and that is not lent", "is lent only when ")) assertThat(script).contains(word);
    }

    @Test
    void one_device_is_not_set_up_two_ways() throws Exception {
        assertThatThrownBy(() -> share("whole", "usb", "0781:5581", "22902")).hasMessageContaining("a device is lent as the USB device that it is or by what is done with it, and not both; this machine lends that one already, as storage, under the name stick; stop that first");
        assertThatThrownBy(() -> share("again", "storage", WHICH, "22902")).hasMessageContaining("this machine lends that already, under the name stick; stop that first");
        share("other", "usb", "0781:5580", "22902");
        assertThatThrownBy(() -> share("one", "storage", "0000:00:14.0-usbv2-4/0781:5580/-/0", "22903")).hasMessageContaining("as a usb device, under the name other");
        for (var no : List.of("", "0781:5581", "../x/0781:5581/-/0", "a b/0781:5581/-/0", WHICH + "/x")) assertThatThrownBy(() -> share("bad", "scanner", no, "22903")).as(no).hasMessageContaining("is found by where it is plugged in");
    }

    @Test
    void what_is_counted_is_the_sort_and_how_long() throws Exception {
        d.allow("Kim", "desk/stick", "write", "yes");
        borrows("kid", "1111", "write", "yes");
        d.pass(Duration.ofMinutes(30));
        d.look();
        d.desk.says("kid", "use", "name", "stick", "stop", "yes");
        var used = d.desk.says("sam", "used").toString();
        assertThat(used).contains("\"sort\":\"storage\"").contains("\"seconds\":1800").doesNotContain("stick").doesNotContain("0781");
    }

    @Test
    void a_loan_of_less_than_a_second_is_counted_too() throws Exception {
        d.allow("Kim", "desk/stick");
        for (int i = 0; i < 3; i++) {
            borrows("kid", "1111");
            d.desk.says("kid", "use", "name", "stick", "stop", "yes");
        }
        assertThat(d.desk.says("sam", "used").toString()).contains("\"sort\":\"storage\"").contains("\"seconds\":3");
    }

    // ── all of it, with real tools: the grant, the loan, the protected way, and what reads and writes at its end ──

    private static String anAddress() throws Exception {
        for (var n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!n.isUp() || n.isLoopback()) continue;
            for (var a : Collections.list(n.getInetAddresses())) if (a instanceof Inet4Address && Pipes.isReachable(a.getHostAddress())) return a.getHostAddress();
        }
        return null;
    }

    /** Of a folder with thousands of files, some have come when the loan ends in one of the three ways; and nothing of it stays. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"Ctrl-C", "mine", "the grant"})
    void of_a_large_folder_that_was_cut_short_nothing_stays_on_the_stick_however_it_ended(String how) throws Exception {
        assumeTrue(System.getenv("HERMOD_TEST_SOCAT") != null, "HERMOD_TEST_SOCAT");
        StickRig.assumeItCanRun();
        var address = anAddress();
        assumeTrue(address != null, "an address that another machine could reach");
        var many = Files.createDirectories(dir.resolve("many"));
        for (int i = 0; i < 5000; i++) Files.createFile(many.resolve("picture-" + i));
        try (var rig = StickRig.files(Files.createDirectories(dir.resolve("writes")), "rw")) {
            d.desk.program.pipes = new Pipes(Path.of(System.getenv("HERMOD_TEST_SOCAT")), Pipes.REAL);
            // As root's helper does it: whatever works with it is told to end, and waited for.
            var real = new WorkCarrier(line -> {
                if (line.startsWith("work-lend")) return rig.socket + " 3-3.5 3-7 sda 41";
                if (line.startsWith("work-show") || line.startsWith("work-free")) return "free";
                if (line.startsWith("work-hide")) return "ok";
                try { rig.ends(); } catch (Exception e) { throw new IOException(e); }
                return "ok";
            }, () -> d.desk.program.letIn, sys);
            WorkCarrier.SORTS.forEach(s -> d.desk.program.carriers.put(s, real));
            d.desk.says("root", "share-device", "name", "stick", "sort", "storage", "which", WHICH, "at", address, "port", "22914");
            d.pass(Duration.ofSeconds(40));
            d.allow("Kim", "desk/stick");
            d.allow("Kim", "desk/stick", "write", "yes");
            var kims = kims(Collections.synchronizedList(new ArrayList<>()));
            var copies = java.util.concurrent.CompletableFuture.runAsync(() -> { try { kims.put(List.of(many.toString()), Map.of("to", "stick")); } catch (IOException e) { throw new RuntimeException(e); } }, r -> Thread.ofVirtual().start(r));
            // Each is flushed by itself, and how long that takes is the disk's to say.
            var has = 0L;
            for (int i = 0; i < 600 && has < 2000; i++) { Thread.sleep(50); try (var all = Files.walk(rig.stick)) { has = all.count(); } catch (java.io.UncheckedIOException changing) { /* once more */ } }
            assertThat(has).as("thousands of them have come").isGreaterThan(2000 - 1);
            assertThat(copies.isDone()).isFalse();
            switch (how) {
                case "Ctrl-C" -> kims.over();
                case "mine" -> assertThat(d.desk.says("sam", "mine").path("text").asText()).contains("it can be pulled out");
                default -> { d.desk.change("sam", "2468", "stop", "id", d.grant("write")); d.look(); }
            }
            assertThatThrownBy(() -> copies.get(30, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(rig.runs.isAlive()).isFalse();
            assertThat(rig.stick).isEmptyDirectory();
        }
    }

    private Sending kims(List<String> said) {
        return new Sending((what, args) -> {
            try { return d.desk.says("kid", what, args.entrySet().stream().flatMap(e -> java.util.stream.Stream.of(e.getKey(), e.getValue())).toArray(String[]::new)); }
            catch (IOException | RuntimeException e) { throw e; } catch (Exception e) { throw new IOException(e); }
        }, q -> "1111", said::add, Map.of("XDG_RUNTIME_DIR", dir.toString()));
    }

    @Test
    void somebody_sees_what_is_on_it_copies_from_it_and_to_it_through_the_protected_way() throws Exception {
        assumeTrue(System.getenv("HERMOD_TEST_SOCAT") != null, "HERMOD_TEST_SOCAT");
        StickRig.assumeItCanRun();
        var address = anAddress();
        assumeTrue(address != null, "an address that another machine could reach");
        try (var read = StickRig.files(Files.createDirectories(dir.resolve("reads")), "ro"); var write = StickRig.files(Files.createDirectories(dir.resolve("writes")), "rw")) {
            for (var r : List.of(read, write)) {
                Files.createDirectories(r.stick.resolve("photos"));
                Files.write(r.stick.resolve("photos/north.jpg"), new byte[300_000]);
                Files.writeString(r.stick.resolve("letter größe.txt"), "Dear Lee");
            }
            d.desk.program.pipes = new Pipes(Path.of(System.getenv("HERMOD_TEST_SOCAT")), Pipes.REAL);
            var real = new WorkCarrier(line -> line.startsWith("work-lend") ? (line.endsWith("rw") ? write : read).socket + " 3-3.5 3-7 sda 41" : line.startsWith("work-free") ? "free" : "ok", () -> d.desk.program.letIn, sys);
            WorkCarrier.SORTS.forEach(s -> d.desk.program.carriers.put(s, real));
            d.desk.says("root", "share-device", "name", "stick", "sort", "storage", "which", WHICH, "at", address, "port", "22915");
            d.clock.pass(Duration.ofSeconds(40));
            d.allow("Kim", "desk/stick", "write", "yes");
            var said = Collections.synchronizedList(new ArrayList<String>());
            var kims = kims(said);

            kims.files("", Map.of("from", "stick"));
            assertThat(said).hasSize(3).anyMatch(l -> l.endsWith("photos/")).anyMatch(l -> l.endsWith("letter größe.txt"));
            var here = Files.createDirectories(dir.resolve("here"));
            kims.fetch(List.of("photos", "letter größe.txt"), Map.of("from", "stick", "on", "desk", "into", here.toString()));
            assertThat(here.resolve("photos/north.jpg")).hasSize(300_000);
            assertThat(here.resolve("letter größe.txt")).content().isEqualTo("Dear Lee");
            kims.put(List.of(here.toString()), Map.of("to", "stick", "into", "photos"));
            assertThat(write.stick.resolve("photos/here/photos/north.jpg")).hasSize(300_000);
            assertThat(read.stick.resolve("photos/here")).doesNotExist();
            assertThat(isLent()).as("each gave back what it borrowed").isFalse();
            assertThat(Files.exists(d.desk.home.socket().resolveSibling("borrowed"), LinkOption.NOFOLLOW_LINKS) ? LendingDesk.empty(d.desk.home.socket().resolveSibling("borrowed")) : true).isTrue();
        }
    }
}
