package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The real helper as the machine's own root, the real systemd, a real mount of a file system made by the programs that make
 * them, and the real unit around what reads it; and SANE's own pretend scanner in such a unit. Skipped unless
 * {@code HERMOD_TEST_STORAGE} is set, and only where this account becomes root without a password.
 *
 * <p>Three things are not as on a machine that lends. The stick is an image behind a loop device, so {@code /sys} is a made-up
 * one that says of it that it is plugged in; the scanner is the first USB hub of this machine by its number, which is never
 * opened. The system's own udev is not told of it, because it knows no such device. And the helper drops, as the machine's own root, every word that would put such a place in that of the real one: so
 * the line that does that is taken out of the copy that runs here, and nothing else. The helper runs in the space that its own
 * unit gives it. All of it lies in one folder under {@code /run}, and is taken away again.</p>
 */
@EnabledIfEnvironmentVariable(named = "HERMOD_TEST_STORAGE", matches = ".+")
@Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ARealStickAndSanesOwnScannerAreLentByTheRealHelperTest {

    private static final Path AT = Path.of("/run/hermod-storage-test");
    private static final String STICK = "0000:00:14.0-usbv2-2/0781:5581/ABC/0", GLASS = "0000:00:14.0-usbv2-3/04a9:190e/-/0";
    private static final String DROPS = "{ read -r a b c < /proc/self/uid_map; }";

    @TempDir Path dir;
    /** In the place of the service's account: the group of this one, which bears its name. */
    private final String group = System.getProperty("user.name");
    private String loop = "", mapped = "";

    private static String root(String script) throws Exception {
        var p = new ProcessBuilder("sudo", "-n", "sh", "-c", "set -e\n" + script).redirectErrorStream(true).start();
        p.getOutputStream().close();
        var said = Ends.said(p, 90).strip();
        assertThat(p.exitValue()).as(script + "\n" + said).isZero();
        return said;
    }

    @BeforeEach
    void theHelper() throws Exception {
        assertThat(AT).as("left by an earlier run").doesNotExist();
        var script = Files.readString(DevicesRig.SCRIPT);
        assertThat(script.lines().filter(l -> l.startsWith(DROPS)).count()).as("the one line that is taken out").isEqualTo(1);
        Files.writeString(dir.resolve("devices.sh"), script.lines().filter(l -> !l.startsWith(DROPS)).collect(java.util.stream.Collectors.joining("\n", "", "\n")));
        var pci = AT + "/sys/devices/pci0000:00/0000:00:14.0/usb1";
        root("""
            umask 022
            mkdir AT; cd AT
            mkdir -p scripts lib units sane.d sys/bus/usb/devices sys/bus/usb/drivers sys/class/block sys/class/net PCI/1-2/block PCI/1-3
            mkdir -m 700 list
            cp DIR/devices.sh DIST/carry.sh DIST/lent.pl scripts/
            echo 2.00 > PCI/version
            for d in '1-2 0781 5581 7' '1-3 04a9 190e 1'; do set -- $d
              echo $2 > PCI/$1/idVendor; echo $3 > PCI/$1/idProduct; echo 1 > PCI/$1/busnum; echo $4 > PCI/$1/devnum; ln -s PCI/$1 sys/bus/usb/devices/$1
            done
            echo ABC > PCI/1-2/serial
            echo test > sane.d/dll.conf
            echo yes > list/.lend
            """.replace("AT", AT.toString()).replace("DIR", dir.toString()).replace("DIST", DevicesRig.SCRIPT.getParent().toString()).replace("PCI", pci));
    }

    @AfterEach
    void nothingIsLeft() throws Exception {
        try {
            if (!Files.exists(AT)) return;
            // As whoever runs a machine takes it off; the units that the helper started are asked for by its own folder.
            for (var name : List.of("stick", "glass")) helper("", "drop", name);
            assertThat(Files.readString(Path.of("/proc/self/mountinfo"))).as("nothing is mounted there any more").doesNotContain(AT.toString());
        } finally {
            if (!mapped.isEmpty()) root("dmsetup remove " + mapped);
            if (!loop.isEmpty()) root("losetup -d " + loop);
            root("! grep -q ' " + AT + "/' /proc/self/mountinfo && rm -rf --one-file-system " + AT);
        }
    }

    /** The helper, in the space that its unit gives it: what it said, both of its outputs. */
    private String helper(String line, String... words) throws Exception {
        var all = new ArrayList<>(List.of("sudo", "-n", "systemd-run", "--quiet", "--wait", "--collect", "--pipe"));
        for (var e : java.util.stream.Stream.concat(Map.of("RULES", AT + "/rules", "RULES_NOW", AT + "/rules-now", "UDEV_HEARS", AT + "/no-udev").entrySet().stream(), Map.of("SYS", AT + "/sys", "LIST", AT + "/list", "LIB", AT + "/lib", "RUN", AT + "/devices", "SEATS", AT + "/seats", "CARRY", AT + "/scripts/carry.sh", "LENT", AT + "/scripts/lent.pl", "SCRIPTS", AT + "/scripts",
            "ACCOUNT", group, "SANE", AT + "/sane.d").entrySet().stream()).toList()) all.add("--setenv=HERMOD_" + e.getKey() + "=" + e.getValue());
        for (var p : List.of("NoNewPrivileges=yes", "ProtectSystem=strict", "ReadWritePaths=/run", "ProtectHome=yes", "PrivateTmp=yes", "ProtectControlGroups=yes")) all.addAll(List.of("-p", p)); // as setup writes it
        all.addAll(List.of("/bin/sh", AT + "/scripts/devices.sh"));
        all.addAll(List.of(words));
        var p = new ProcessBuilder(all).redirectErrorStream(true).start();
        Ends.fed(p, (line + "\n").getBytes(StandardCharsets.UTF_8));
        return Ends.said(p, 60).strip().lines().reduce((a, b) -> b).orElse("");
    }

    private String asked(String line) throws Exception { return helper(line, "serve"); }

    /** An image with a file system on it, plugged in; through the mapper where it is to be pulled out later. */
    private void plugIn(String makes, boolean toBePulled) throws Exception {
        var image = dir.resolve("image");
        try (var f = new java.io.RandomAccessFile(image.toFile(), "rw")) { f.setLength(64L << 20); }
        var p = new ProcessBuilder("sh", "-c", "PATH=$PATH:/usr/sbin; " + makes + " " + image).redirectErrorStream(true).start();
        assertThat(Ends.code(p, 60)).as(makes).isZero();
        loop = root("losetup -f --show " + image);
        var name = loop.substring(5);
        if (toBePulled) {
            mapped = "hermod-storage-test";
            root("dmsetup create " + mapped + " --table \"0 $(blockdev --getsz " + loop + ") linear " + loop + " 0\"");
            name = root("basename $(readlink -f /dev/mapper/" + mapped + ")");
        }
        root("d=AT/sys/devices/pci0000:00/0000:00:14.0/usb1/1-2/block/N; mkdir -p $d/holders; cat /sys/block/N/size > $d/size; cat /sys/block/N/dev > $d/dev; cat /sys/block/N/diskseq > $d/diskseq; ln -sfn $d AT/sys/class/block/N".replace("AT", AT.toString()).replace("N", name));
    }

    private Path lent(String how) throws Exception {
        var said = asked("work-lend stick " + STICK + " " + how);
        assertThat(said).matches(AT + "/seats/[0-9]+\\.[A-Za-z0-9]{10}/in 1-2 1-7 [a-z0-9-]+ [0-9]+");
        return Path.of(said.split(" ")[0]);
    }

    private static List<String> on(Path in) throws Exception { try (var a = new Answering(in)) { return new Copying(a).look("").stream().map(Copying.Thing::shown).toList(); } }

    private Copying.Copied put(Path in, Path from, String to) throws Exception { try (var a = new Answering(in)) { return new Copying(a).put(from, to); } }

    private Copying.Copied fetched(Path in, String what, Path into) throws Exception { try (var a = new Answering(in)) { return new Copying(a).fetch(what, into, what); } }

    @Test
    void fat_and_exfat_are_read_and_written_and_whole_when_they_are_let_go() throws Exception {
        var mine = Files.createDirectories(dir.resolve("mine/trip"));
        var film = new byte[20_000_000];
        new java.util.Random(7).nextBytes(film);
        Files.write(mine.resolve("film ü.mkv"), film);
        Files.writeString(mine.resolve("日本.txt"), "north");
        for (var makes : List.of("mkfs.vfat", "mkfs.exfat")) {
            plugIn(makes, false);
            assertThat(helper("", "add", "stick", "storage", "0781:5581")).as(makes).isEqualTo("ok " + STICK);
            var in = lent("rw");
            assertThat(put(in, mine, "trip").files).as(makes).isEqualTo(2);
            assertThat(asked("work-back stick")).isEqualTo("ok");
            assertThat(in.getParent()).doesNotExist();
            // It was let go: so it can be pulled out, and all of it is there. That the system for checking such disks finds it whole, too.
            var fsck = new ProcessBuilder("sh", "-c", "PATH=$PATH:/usr/sbin; " + makes.replace("mkfs", "fsck") + " -n " + dir.resolve("image")).redirectErrorStream(true).start();
            assertThat(Ends.code(fsck, 60)).as("fsck after %s", makes).isZero();
            in = lent("ro");
            var here = Files.createDirectories(dir.resolve("here-" + makes));
            assertThat(fetched(in, "trip", here).files).isEqualTo(2);
            assertThat(Files.readAllBytes(here.resolve("trip/film ü.mkv"))).isEqualTo(film);
            assertThat(here.resolve("trip/日本.txt")).content().isEqualTo("north");
            assertThat(asked("work-back stick")).isEqualTo("ok");
            root("losetup -d " + loop + "; rm -rf AT/sys/class/block/* AT/sys/devices/pci0000:00/0000:00:14.0/usb1/1-2/block/*".replace("AT", AT.toString()));
            loop = "";
        }
    }

    @Test
    void a_loan_for_reading_writes_nothing_and_no_account_of_the_machine_sees_the_stick() throws Exception {
        plugIn("mkfs.vfat", false);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
        var before = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(dir.resolve("image")));
        var in = lent("ro");
        var letter = Files.writeString(dir.resolve("letter.txt"), "Dear Lee");
        assertThatThrownBy(() -> put(in, letter, "letter.txt")).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("reading"));
        assertThat(on(in)).isEmpty();
        var mounted = Files.readAllLines(Path.of("/proc/self/mountinfo")).stream().filter(l -> l.contains(AT.toString())).toList();
        assertThat(mounted).hasSize(1).first().asString().contains(" ro,nosuid,nodev,noexec,");
        // Where it is mounted this account may not even look, though it reaches the socket as the service does.
        assertThat(Files.isReadable(in.resolveSibling("box"))).isFalse();
        assertThatThrownBy(() -> Files.list(in.resolveSibling("box/files"))).isInstanceOf(java.nio.file.AccessDeniedException.class);
        assertThat(asked("work-back stick")).isEqualTo("ok");
        assertThat(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(dir.resolve("image")))).as("not one byte of it is another").isEqualTo(before);
    }

    @Test
    void one_that_is_mounted_here_is_not_lent_and_one_that_is_lent_is_in_use() throws Exception {
        plugIn("mkfs.vfat", false);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
        root("mkdir AT/media; mount LOOP AT/media".replace("AT", AT.toString()).replace("LOOP", loop));
        try {
            assertThat(asked("work-lend stick " + STICK + " ro")).startsWith("hermod: a disk in it is in use here");
            assertThat(asked("work-free stick")).isEqualTo("used");
        } finally { root("umount " + AT + "/media"); }
        assertThat(asked("work-free stick")).isEqualTo("free");
        // Mounted in the space of one program, and seen from nowhere else on the machine.
        var hides = new ProcessBuilder("sudo", "-n", "unshare", "-m", "--propagation", "private", "sh", "-c", "mkdir -p " + AT + "/media && mount " + loop + " " + AT + "/media && echo mounted && read end; umount " + AT + "/media").redirectErrorStream(true).start();
        try (var says = hides.inputReader()) {
            assertThat(says.readLine()).isEqualTo("mounted");
            assertThat(asked("work-free stick")).isEqualTo("used");
        } finally {
            hides.getOutputStream().close();
            assertThat(hides.waitFor(20, TimeUnit.SECONDS)).isTrue();
        }
        root("echo 'usb 0781:5581' > " + AT + "/list/whole");
        lent("ro");
        assertThat(asked("usb-lend whole")).isEqualTo("hermod: it is lent another way now: by what is done with it");
    }

    @Test
    void pulled_out_in_the_middle_both_ways_end_with_a_word_and_it_is_let_go() throws Exception {
        plugIn("mkfs.vfat", true);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
        var film = Files.write(dir.resolve("film.mkv"), new byte[30_000_000]);
        var in = lent("rw");
        put(in, film, "film.mkv");
        assertThat(asked("work-back stick")).isEqualTo("ok"); // so that nothing of it is in memory any more
        var again = lent("rw");
        assertThat(on(again)).containsExactly("film.mkv");
        // Every sector of it fails from now on, which is what the kernel says of a disk that is gone.
        root("dmsetup suspend M; dmsetup load M --table \"0 $(blockdev --getsz LOOP) error\"; dmsetup resume M".replace("M", mapped).replace("LOOP", loop));
        var here = Files.createDirectories(dir.resolve("here"));
        long began = System.nanoTime();
        assertThatThrownBy(() -> fetched(again, "film.mkv", here)).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("gone"));
        assertThat(here).isEmptyDirectory();
        assertThatThrownBy(() -> put(again, film, "second.mkv")).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).as("what it was copied to is gone, and it did not fail for a reason that nobody knows").isEqualTo("gone"));
        assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began)).as("and nothing hangs").isLessThan(30);
        assertThat(asked("work-back stick")).isEqualTo("ok");
        assertThat(Files.readString(Path.of("/proc/self/mountinfo"))).doesNotContain(AT.toString());
    }

    @Test
    void pulled_out_while_a_file_comes_what_it_was_copied_to_is_said_to_be_gone() throws Exception {
        plugIn("mkfs.vfat", true);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
        try (var a = new Answering(lent("rw"))) {
            a.say("put", "film.mkv");
            a.hear("ok");
            a.say("file", "30000000 0 ");
            a.hear("go");
            for (int i = 0; i < 10; i++) a.say("data", new byte[60_000], 60_000); // less than is waited for: none of it has been flushed yet
            Thread.sleep(500);
            root("dmsetup suspend --nolockfs --noflush M; dmsetup load M --table \"0 $(blockdev --getsz LOOP) error\"; dmsetup resume M".replace("M", mapped).replace("LOOP", loop));
            assertThatThrownBy(() -> { for (int i = 0; i < 100 && !a.hasSaid(); i++) { a.say("data", new byte[60_000], 60_000); Thread.sleep(20); } a.hear("ok"); })
                .isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).as("and not that it failed, for a reason that nobody knows").isEqualTo("gone"));
        }
        assertThat(asked("work-back stick")).isEqualTo("ok");
    }

    /**
     * The same on a real SCSI disk, which the kernel makes of memory (its module scsi_debug): with its own word for the state, its own
     * event, the real udev, and what the kernel remembers of a disk. A second disk has the same memory, so what is in the first is
     * changed behind its back, as a hand does it with a card. It is loaded for this and taken out again: only where HERMOD_TEST_SCSI is set.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_SCSI", matches = ".+")
    void of_two_cards_in_a_real_disk_the_second_is_not_written_to_and_is_lent_next() throws Exception {
        assertThat(Path.of("/sys/module/scsi_debug")).as("it is somebody else's").doesNotExist();
        var trial = "/run/udev/rules.d/00-hermod-trial.rules";
        try {
            root("mkdir -p /run/udev/rules.d; modprobe scsi_debug removable=1 dev_size_mb=64 max_luns=2; udevadm settle -t 5");
            var both = root("for b in /sys/block/sd*; do [ \"$(tr -d ' ' < $b/device/model)\" != scsi_debug ] || echo ${b##*/}; done").split("\\s+");
            assertThat(both).hasSize(2);
            String disk = both[0], behind = both[1];
            // Two cards with a file system each, of one size, as two of one make are.
            for (var card : List.of("first", "second")) {
                var made = new ProcessBuilder("sh", "-c", "PATH=$PATH:/usr/sbin; truncate -s 64M CARD && mkfs.vfat CARD".replace("CARD", dir.resolve(card).toString())).redirectErrorStream(true).start();
                assertThat(Ends.code(made, 60)).isZero();
                root("mkdir -p AT/media; mount -o loop CARD AT/media; echo NAME > AT/media/NAME.txt; umount AT/media".replace("AT", AT.toString()).replace("CARD", dir.resolve(card).toString()).replace("NAME", card));
            }
            var puts = "dd if=CARD of=/dev/BEHIND bs=1M oflag=sync status=none; ".replace("BEHIND", behind);
            root(puts.replace("CARD", dir.resolve("first").toString()) + "blockdev --flushbufs /dev/" + disk);
            // It hangs at the pretend reader; what the kernel says of it is its own.
            root("d=AT/sys/devices/pci0000:00/0000:00:14.0/usb1/1-2/block/N; mkdir -p $d/holders; for f in size dev diskseq removable events_poll_msecs device; do ln -s /sys/block/N/$f $d/$f; done; ln -s $d AT/sys/class/block/N".replace("AT", AT.toString()).replace("N", disk));
            assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
            var in = lent("rw");
            assertThat(on(in)).containsExactly("first.txt");
            put(in, Files.writeString(dir.resolve("letter.txt"), "Dear Lee"), "letter.txt");
            // The rule of the loan, for the place where the disk really is.
            var place = root("readlink -f /sys/block/" + disk).replaceFirst("^/sys", "");
            root("sed 's#DEVPATH==\"[^\"]*\"#DEVPATH==\"" + place + "\"#' AT/rules-now/00-hermod-lent-*.rules > RULE; udevadm control --reload".replace("AT", AT.toString()).replace("RULE", trial));
            // Another card, and the kernel is told by the disk that it has changed; and then nobody asks this helper for a while.
            var stopped = root(puts.replace("CARD", dir.resolve("second").toString()) + "echo 1 > /sys/bus/pseudo/drivers/scsi_debug/virtual_gb; i=0; while [ \"$(cat /sys/block/N/device/state)\" != offline ] && [ $i -lt 200 ]; do i=$((i + 1)); sleep 0.01; done; cat /sys/block/N/device/state".replace("N", disk));
            assertThat(stopped).as("the kernel took the word from the rule").isEqualTo("offline");
            assertThatThrownBy(() -> put(in, dir.resolve("letter.txt"), "second.txt")).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("gone"));
            root("rm -f " + trial + "; udevadm control --reload; udevadm settle -t 5"); // as the helper takes away its own
            assertThat(asked("work-back stick")).isEqualTo("ok");
            root("blockdev --flushbufs /dev/BEHIND; dd if=/dev/BEHIND of=NOW bs=1M count=64 status=none; chmod 644 NOW".replace("BEHIND", behind).replace("NOW", dir.resolve("now").toString()));
            assertThat(Files.mismatch(dir.resolve("now"), dir.resolve("second"))).as("not one byte of the second card is another").isEqualTo(-1);
            assertThat(root("cat /sys/block/N/device/state /sys/block/N/size /sys/block/N/events_poll_msecs".replace("N", disk)).split("\\s+")).as("it works, and is not taken for empty").satisfies(s -> { assertThat(s[0]).isEqualTo("running"); assertThat(s[1]).isNotEqualTo("0"); assertThat(s[2]).isEqualTo("-1"); });
            // The next loan sees the second card, also where a program kept the disk open and the kernel so remembers the first.
            assertThat(on(lent("ro"))).containsExactly("second.txt");
            assertThat(asked("work-back stick")).isEqualTo("ok");
            var opens = new ProcessBuilder("sudo", "-n", "sh", "-c", "exec 7<>/dev/" + disk + "; cat /dev/" + disk + " | cksum; echo open; read end").redirectErrorStream(true).start();
            try (var says = opens.inputReader()) {
                while (!"open".equals(says.readLine())) { /* it reads all of it, and holds it */ }
                var reads = "dd if=/dev/N bs=1M count=8 status=none | cksum".replace("N", disk);
                var ofFirst = root("dd if=CARD bs=1M count=8 status=none | cksum".replace("CARD", dir.resolve("first").toString()));
                var remembered = false;
                // A machine that is short of memory may forget by itself what it read; so it is read right before, and a few times.
                for (int i = 0; i < 10 && !remembered; i++) {
                    root(puts.replace("CARD", dir.resolve("second").toString()) + "blockdev --flushbufs /dev/" + disk);
                    remembered = !root(reads + " >/dev/null; " + puts.replace("CARD", dir.resolve("first").toString()) + reads).equals(ofFirst);
                }
                assertThat(remembered).as("without a word to the kernel it gives out the card before").isTrue();
                // What the helper has it do before each mount; to lend it while a program has it open is refused.
                assertThat(helperSays("blockdev=/usr/sbin/blockdev; perl=/usr/bin/perl; dev=/dev; as_it_is N && echo same; forgets N; as_it_is N && echo same now".replace("N", disk))).isEqualTo("same now");
                assertThat(root(reads)).isEqualTo(ofFirst);
            } finally {
                opens.getOutputStream().close();
                assertThat(opens.waitFor(20, TimeUnit.SECONDS)).isTrue();
            }
        } finally {
            helper("", "drop", "stick");
            root("rm -f " + trial + "; udevadm control --reload; udevadm settle -t 5; for i in 1 2 3 4 5 6 7 8 9 10; do modprobe -r scsi_debug 2>/dev/null && break; sleep 0.5; done; [ ! -d /sys/module/scsi_debug ]");
        }
    }

    /** Two of the helper's own functions, by themselves, as root. */
    private static String helperSays(String script) throws Exception {
        var all = Files.readString(DevicesRig.SCRIPT);
        var both = new StringBuilder("spare() { t=$1; }\n");
        for (var f : List.of("\nforgets() {", "\nas_it_is() {")) { int i = all.indexOf(f); both.append(all, i, all.indexOf("\n}\n", i) + 3); }
        return root("set +e\n" + both + script + "\ntrue");
    }

    @Test
    void another_card_without_an_empty_reader_in_between_is_not_written_to() throws Exception {
        plugIn("mkfs.vfat", false);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
        var in = lent("rw");
        var letter = Files.writeString(dir.resolve("letter.txt"), "Dear Lee");
        put(in, letter, "first.txt");
        root("for d in AT/sys/class/block/loop*; do echo $(($(cat $d/diskseq) + 1)) > $d/diskseq; echo 250081280 > $d/size; done".replace("AT", AT.toString()));
        var before = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(dir.resolve("image")));
        for (int i = 0; i < 2; i++) assertThatThrownBy(() -> put(in, letter, "second.txt")).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("gone"));
        assertThat(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(dir.resolve("image")))).as("not one byte").isEqualTo(before);
        // The disk is made of files here, and cannot be stopped: so it is not unmounted either, until the reader is pulled out.
        assertThat(asked("work-back stick")).startsWith("hermod: it could not be given back yet");
        root("echo 8 > AT/sys/bus/usb/devices/1-2/devnum".replace("AT", AT.toString()));
        assertThat(asked("work-back stick")).isEqualTo("ok");
    }

    @Test
    void mine_in_the_middle_of_a_copy_leaves_nothing_of_it_on_the_stick() throws Exception {
        plugIn("mkfs.vfat", false);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).startsWith("ok ");
        var in = lent("rw");
        try (var a = new Answering(in)) {
            a.say("put", "film.mkv");
            a.hear("ok");
            a.say("file", "30000000 0 ");
            a.hear("go");
            for (int i = 0; i < 100; i++) a.say("data", new byte[60_000], 60_000);
            assertThat(asked("work-back stick")).isEqualTo("ok");
            assertThatThrownBy(a::hear).isInstanceOf(Answering.CutShort.class);
        }
        assertThat(on(lent("ro"))).isEmpty();
    }

    @Test
    void another_file_system_only_on_roots_word_and_of_what_it_keeps_to_its_owner_nothing() throws Exception {
        plugIn("mkfs.ext4 -q -F -E root_owner=0:0", false);
        assertThat(helper("", "add", "stick", "storage", "0781:5581")).isEqualTo("hermod: its file system (ext4) is not one that is read here without more (vfat, exfat), which is lent only when whoever runs this machine says so");
        root("mkdir AT/media; mount LOOP AT/media; echo open > AT/media/open; echo closed > AT/media/closed; chmod 600 AT/media/closed; ln -s /etc AT/media/etc; umount AT/media".replace("AT", AT.toString()).replace("LOOP", loop));
        assertThat(helper("", "add", "stick", "storage", "0781:5581", "any")).startsWith("ok ");
        var in = lent("ro");
        assertThat(on(in)).containsExactly("lost+found", "closed", "etc", "open");
        var here = Files.createDirectories(dir.resolve("here"));
        assertThat(fetched(in, "open", here).files).isEqualTo(1);
        assertThatThrownBy(() -> fetched(in, "closed", here)).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("closed"));
        assertThatThrownBy(() -> fetched(in, "etc", here)).isInstanceOfSatisfying(Answering.Refused.class, no -> assertThat(no.code).isEqualTo("kind"));
    }

    @Test
    void a_page_is_scanned_in_a_unit_that_sees_one_usb_device_and_no_other() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/scanimage")) && Files.exists(Path.of("/dev/bus/usb/001/001")), "scanimage, and a USB bus");
        // A hub is no scanner, and the system's rules let nobody at it: that is said when it is set up.
        assertThat(helper("", "add", "glass", "scanner", "04a9:190e")).startsWith("hermod: the system lets the programs for scanners here not open it");
        // So it is written down by hand; SANE's own pretend scanner is asked in its place, in the same unit.
        root("echo 'scanner " + GLASS + "' > " + AT + "/list/glass");
        var said = asked("work-lend glass " + GLASS + " ro");
        assertThat(said).endsWith("/in 1-3 1-1 - -");
        var page = dir.resolve("page.png");
        try (var a = new Answering(Path.of(said.split(" ")[0]))) { assertThat(new Copying(a).scan(false, 100, Sending.PAGES.get("a4"), page)).isEqualTo(new Copying.Page(2000, 2000)); }
        assertThat(javax.imageio.ImageIO.read(page.toFile()).getWidth()).isEqualTo(787);
        assertThat(asked("work-back glass")).isEqualTo("ok");
    }
}
