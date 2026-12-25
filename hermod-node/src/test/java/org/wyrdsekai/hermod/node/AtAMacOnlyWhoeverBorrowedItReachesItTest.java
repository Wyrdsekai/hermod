package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * At a Mac too, the way of a loan is reached by the account that borrowed and by no other: the chmod of a Mac writes that beside
 * the rights of the file. The service runs Homebrew's programs only once root wrote down that it may; and a USB device
 * as such is refused with what there is in its place. What needs a real Mac is passed over elsewhere.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AtAMacOnlyWhoeverBorrowedItReachesItTest {

    @TempDir Path dir;
    private final String system = System.getProperty("os.name");

    @BeforeEach void aMac() { System.setProperty("os.name", "Mac OS X"); }

    @AfterEach void asItWas() { System.setProperty("os.name", system); }

    private void aRealMac() { Assumptions.assumeTrue(system.startsWith("Mac"), "a Mac"); }

    @Test
    void chmod_is_handed_the_one_account_and_two_rights() throws Exception {
        var ran = new java.util.ArrayList<List<String>>();
        var folder = Files.createDirectory(dir.resolve("f"));
        try (var s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            s.bind(UnixDomainSocketAddress.of(folder.resolve("way")));
            Files.setPosixFilePermissions(folder.resolve("way"), PosixFilePermissions.fromString("rw-------"));
            var lets = new LetIn(Path.of("/bin/chmod"), c -> { ran.add(c); return true; }, true);
            lets.to(folder.resolve("way"), "kid");
            assertThat(ran).containsExactly(List.of("/bin/chmod", "+a", "user:kid allow search", folder.toString()), List.of("/bin/chmod", "+a", "user:kid allow read,write", folder.resolve("way").toString()));
            for (var no : List.of("kid allow write,user:lee", "kid,lee", "", "501", "-R")) assertThatThrownBy(() -> lets.to(folder.resolve("way"), no)).as(no).hasMessageStartingWith("the account that asks has a name");
            assertThat(ran).hasSize(2);
        }
    }

    @Test
    void homebrews_programs_are_run_only_where_root_wrote_down_that_they_may() throws Exception {
        var setUp = dir.resolve("set-up");
        assertThat(OnAMac.program(setUp, "socat")).as("nobody set it up").isNull();
        MacRig.folder(setUp);
        var file = setUp.resolve(".homebrew");
        Files.writeString(file, "/tmp/other 501\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(OnAMac.homebrew(setUp)).as("another place than the two").isNull();
        Files.writeString(file, "/opt/homebrew\n");
        assertThat(OnAMac.homebrew(setUp)).as("whose it is, is not said").isNull();
        Files.writeString(file, "/opt/homebrew 501\n");
        assertThat(OnAMac.homebrew(setUp)).isEqualTo(new OnAMac.Homebrew(Path.of("/opt/homebrew"), 501));
        for (var p : List.of(file, setUp)) {
            var was = Files.getPosixFilePermissions(p);
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxrwxrwx"));
            assertThat(OnAMac.homebrew(setUp)).as("anybody could have written it: " + p).isNull();
            Files.setPosixFilePermissions(p, was);
        }
        var here = OnAMac.HOMEBREWS.stream().filter(h -> Files.isExecutable(h.resolve("bin/socat"))).findFirst();
        Assumptions.assumeTrue(here.isPresent(), "a socat of Homebrew's");
        Files.writeString(file, here.get() + " 501\n");
        assertThat(OnAMac.program(setUp, "socat")).isEqualTo(here.get().resolve("bin/socat"));
    }

    @Test
    void the_newest_openssl_of_homebrews_is_taken_and_not_the_one_of_the_system() throws Exception {
        for (var v : List.of("openssl@3", "openssl@4", "openssl@3.6", "openssl@10")) {
            var at = Files.createDirectories(dir.resolve("opt").resolve(v).resolve("bin")).resolve("openssl");
            if (!v.equals("openssl@10")) MacRig.stand(at, "true\n");
        }
        assertThat(OnAMac.openssl(dir)).isEqualTo(dir.resolve("opt/openssl@4/bin/openssl"));
        assertThat(OnAMac.openssl(dir.resolve("none"))).isNull();
        assertThat(OnAMac.openssl(null)).isNull();
    }

    @Test
    void who_could_change_homebrews_programs_is_looked_at_each_time_that_somebody_borrows() throws Exception {
        if (system.startsWith("Mac")) MacRig.ofItsOwnGroup(dir);
        for (var d : List.of("bin", "lib", "Cellar/socat/1.8/bin", "opt/openssl@4/bin")) {
            Files.createDirectories(dir.resolve("brew").resolve(d));
            for (var p = dir.resolve("brew").resolve(d); !p.equals(dir); p = p.getParent()) Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        var brew = dir.resolve("brew").toRealPath();
        MacRig.stand(brew.resolve("Cellar/socat/1.8/bin/socat"), "true\n");
        MacRig.stand(brew.resolve("opt/openssl@4/bin/openssl"), "true\n");
        Files.createSymbolicLink(brew.resolve("bin/socat"), Path.of("../Cellar/socat/1.8/bin/socat"));
        long me = ((Number) Files.getAttribute(brew, "unix:uid")).longValue();
        var at = new OnAMac.Homebrew(brew, me);
        var admins = OnAMac.admins;
        try {
            assertThat(OnAMac.untrusted(at, a -> true)).isNull();
            assertThat(OnAMac.untrusted(at, a -> false)).contains("who is no admin of it any more");
            assertThat(OnAMac.untrusted(new OnAMac.Homebrew(brew, me + 1), a -> true)).contains("belongs to another account than when it was set up");
            for (var one : List.of("", "bin", "lib", "Cellar/socat", "Cellar/socat/1.8/bin/socat", "opt/openssl@4/bin/openssl")) {
                var p = one.isEmpty() ? brew : brew.resolve(one);
                var was = Files.getPosixFilePermissions(p);
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xrwx"));
                assertThat(OnAMac.untrusted(at, a -> true)).as(p.toString()).isEqualTo("others than the admins of this Mac could change " + p + ", so nothing of it is run");
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxrwxr-x"));
                OnAMac.admins = "nobodys-group";
                assertThat(OnAMac.untrusted(at, a -> true)).as("a group that is not the admins': " + p).contains("could change " + p);
                OnAMac.admins = Files.readAttributes(p, java.nio.file.attribute.PosixFileAttributes.class).group().getName();
                assertThat(OnAMac.untrusted(at, a -> true)).isNull();
                Files.setPosixFilePermissions(p, was);
            }
        } finally {
            OnAMac.admins = admins;
        }
    }

    @Test
    void a_usb_device_is_refused_with_what_there_is_in_its_place_and_nothing_is_asked_of_the_machine_that_has_it() throws Exception {
        System.setProperty("os.name", "Linux"); // the machine that lends it is one
        try (var d = new LendingDesk(dir.resolve("desk"))) {
            d.allow("Kim", "desk/reader");
            System.setProperty("os.name", "Mac OS X");
            assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage(OnAMac.NO_USB).hasMessageContaining("cannot be made to believe").hasMessageContaining("hermod files, fetch and put").hasMessageContaining("hermod scan");
            assertThat(d.way.started).isEmpty();
            assertThat(d.desk.program.devices().lent()).isEmpty();
            assertThatThrownBy(() -> d.share("paper", "printer", "22901")).hasMessage(OnAMac.LENDS_ONLY);
        }
    }

    @Test
    void with_the_real_chmod_one_account_reaches_it_and_without_it_not_even_the_owner() throws Exception {
        aRealMac();
        var short_ = Files.createTempDirectory(Path.of(System.getenv().getOrDefault("HERMOD_TEST_PLACE", "/tmp")), "hm");
        var folder = Files.createDirectory(short_.resolve("f"));
        var way = folder.resolve("way");
        var me = System.getProperty("user.name");
        var real = new LetIn(OnAMac.CHMOD, LetIn.HERE.runs(), true);
        // On a Mac the owner of a file has no more right to it than its rights say, but to change them: so this account can play another.
        try (var s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            s.bind(UnixDomainSocketAddress.of(way));
            Files.setPosixFilePermissions(way, PosixFilePermissions.fromString("rw-------"));
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
            real.to(way, "nobody");
            Files.setPosixFilePermissions(way, PosixFilePermissions.fromString("---------"));
            assertThatThrownBy(() -> SocketChannel.open(UnixDomainSocketAddress.of(way)).close()).as("another account was let in").isInstanceOf(java.net.SocketException.class);
            Files.setPosixFilePermissions(way, PosixFilePermissions.fromString("rw-------"));
            real.to(way, me);
            Files.setPosixFilePermissions(way, PosixFilePermissions.fromString("---------"));
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("---------"));
            SocketChannel.open(UnixDomainSocketAddress.of(way)).close(); // and now this one
            assertThat(folder.toFile().list()).as("it comes through the folder, and does not look into it").isNull();
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
            Files.deleteIfExists(way);
            Files.delete(folder);
            Files.delete(short_);
        }
    }

    @Test
    void what_an_end_of_the_way_started_ends_with_it() throws Exception {
        aRealMac();
        var p = Pipes.REAL.start(List.of("/bin/sh", "-c", "sleep 100 & echo $! > '" + dir.resolve("child") + "'; wait"), dir.resolve("log"));
        for (int i = 0; i < 50 && (!Files.exists(dir.resolve("child")) || Files.size(dir.resolve("child")) == 0); i++) Thread.sleep(100);
        long child = Long.parseLong(Files.readString(dir.resolve("child")).strip());
        assertThat(ProcessHandle.of(child)).isPresent();
        Pipes.stop(p);
        for (int i = 0; i < 50 && ProcessHandle.of(child).isPresent(); i++) Thread.sleep(100);
        assertThat(ProcessHandle.of(child)).isEmpty();
    }

    /** In a program of its own, because what writes the log reads this once. */
    @Test
    void each_line_of_the_log_of_a_mac_says_when_it_was_written() throws Exception {
        for (var os : List.of("Mac OS X", "Linux")) {
            var p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Dos.name=" + os, "-cp", System.getProperty("java.class.path"), Says.class.getName()).redirectErrorStream(true).start();
            var said = Ends.said(p, 30);
            if (os.startsWith("Mac")) assertThat(said).matches("20[0-9]{2}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2} [^\\n]*a device begins to be lent\\n");
            else assertThat(said).as("the system writes it there").doesNotStartWith("20").contains("a device begins to be lent");
        }
    }

    static final class Says {
        public static void main(String[] args) {
            Hermod.timesInTheLog();
            org.slf4j.LoggerFactory.getLogger(Says.class).info("a device begins to be lent");
        }
    }
}
