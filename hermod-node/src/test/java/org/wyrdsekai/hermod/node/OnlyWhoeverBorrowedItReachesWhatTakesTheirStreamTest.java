package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Whoever borrows a printer, speakers or a screen sends into the way of the loan themselves, at a socket on their
 * machine. That socket is reached by the one account that borrowed, which is what the system told the service of who
 * asked and never a word of the request; and it is gone when the loan is. For a USB device nothing of this is done.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class OnlyWhoeverBorrowedItReachesWhatTakesTheirStreamTest {

    @TempDir Path dir;
    private LendingDesk d;
    private final List<List<String>> ran = Collections.synchronizedList(new ArrayList<>());
    /** The rights of the way and of its folder at the moment when somebody was let in. */
    private final List<String> rights = Collections.synchronizedList(new ArrayList<>());
    private volatile String fails = "";

    @BeforeEach
    void kimMayPrintAndHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.way.makesSockets = true;
        d.share("paper", "printer", "22901");
        d.allow("Kim", "desk/paper");
        d.allow("Kim", "desk/reader");
        d.desk.program.letIn = new LetIn(Path.of("/bin/sh"), command -> {
            ran.add(command);
            var at = Path.of(command.get(3));
            rights.add(PosixFilePermissions.toString(Files.getPosixFilePermissions(at)));
            return fails.isEmpty() || !command.get(2).endsWith(fails);
        });
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private Path reached() { return d.desk.home.socket().resolveSibling("borrowed"); }

    private void nothingIsLeft() throws Exception {
        assertThat(d.desk.program.borrowed().of(null)).isEmpty();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.way.anyRuns()).isFalse();
        for (var p : List.of(d.borrowing(), d.lending(), reached(), d.desk.home.state().resolve("printing"))) assertThat(LendingDesk.empty(p)).as(p.toString()).isTrue();
    }

    @Test
    void the_account_that_the_system_said_asks_is_let_in_and_whatever_the_request_says_is_not_heard() throws Exception {
        var o = d.desk.says("kid", "use", "name", "paper", "pin", "1111", "account", "lee", "user", "lee", "as-user", "root", "way", "/tmp/x", "takes", "x");
        var way = Path.of(o.path("way").asText());
        assertThat(way.getFileName()).hasToString("way");
        assertThat(way.getParent().getParent()).as("beside the service's own socket, and not among the keys").isEqualTo(reached());
        assertThat(o.path("takes").asText()).isEqualTo("document");
        assertThat(ran).containsExactly(List.of("/bin/sh", "-m", "u:kid:x", way.getParent().toString()), List.of("/bin/sh", "-m", "u:kid:rw", way.toString()));
        assertThat(rights).as("until then they are the service's alone").containsExactly("rwx------", "rw-------");
        assertThat(Files.getPosixFilePermissions(reached())).as("everybody passes and nobody looks").isEqualTo(PosixFilePermissions.fromString("rwx--x--x"));
        var end = d.way.last(false);
        assertThat(end.words()).contains("UNIX-LISTEN:" + way + ",mode=600,unlink-early,fork,max-children=16").containsSubsequence("-t", "600");
        assertThat(end.file("key").startsWith(d.borrowing())).as("the keys stay where they are").isTrue();

        var mine = d.desk.says("kid", "devices").path("borrowed").get(0);
        assertThat(mine.path("way").asText()).isEqualTo(way.toString());
        assertThat(mine.path("takes").asText()).isEqualTo("document");
        assertThat(d.desk.says("lee", "devices").path("borrowed")).as("nobody else is told").isEmpty();
        assertThat(d.desk.says("root", "devices").toString()).doesNotContain(way.toString());
        assertThat(Hermod.use(o)).as("nor does the command show the path").doesNotContain("/way").contains("hermod print <file> --to paper --on desk");

        d.desk.says("kid", "use", "name", "paper", "stop", "yes");
        nothingIsLeft();
    }

    @Test
    void an_account_that_is_no_name_is_refused_before_anything_is_asked() throws Exception {
        var asked = new ArrayList<Map<String, String>>();
        for (var no : List.of("", "1000", "kid,g:adm", "kid:rwx,u:lee", "-R", "kid x", ".kid", "kid.", "k/d", "k".repeat(33), "kid:prog")) {
            assertThatThrownBy(() -> d.desk.program.borrowed().use(d.kim, no, d.machineId(), "printer:paper", 60, Map.of(), q -> { asked.add(q); return "{}"; })).as("'%s'", no)
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("the account that asks has a name with which it cannot be let at");
        }
        assertThat(asked).isEmpty();
        assertThat(ran).isEmpty();
        assertThatThrownBy(() -> d.desk.program.letIn.to(dir.resolve("way"), "kid:rwx")).as("and it is looked at once more where it is handed on").hasMessageStartingWith("the account that asks");
        nothingIsLeft();
    }

    @Test
    void an_account_may_have_a_dot_and_capital_letters_in_its_name() {
        for (var yes : List.of("kid", "Kim.Park", "_svc", "kim-2", "K", "k".repeat(32))) assertThat(LetIn.isAccount(yes)).as(yes).isTrue();
    }

    @Test
    void a_machine_that_is_neither_linux_nor_a_mac_is_told_so_before_anything_is_asked() throws Exception {
        var before = System.getProperty("os.name");
        try {
            for (var other : List.of("FreeBSD", "Windows 11")) {
                System.setProperty("os.name", other);
                assertThatThrownBy(() -> d.desk.program.letIn.ready("kid")).as(other).hasMessage("in this version people at a Linux machine or a Mac borrow devices, and this one is neither");
            }
        } finally {
            System.setProperty("os.name", before);
        }
    }

    @Test
    void where_what_lets_one_account_in_is_not_there_it_says_so_and_asks_for_nothing() throws Exception {
        d.desk.program.letIn = new LetIn(dir.resolve("setfacl"), c -> true);
        assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "paper", "pin", "1111")).hasMessageContaining("setfacl, is not here").hasMessageContaining("sudo apt install acl");
        assertThat(d.way.started).isEmpty();
        assertThat(d.use("kid", "1111").path("borrowed").asBoolean()).as("a USB device needs none of it").isTrue();
    }

    @Test
    void when_letting_in_fails_at_either_step_or_the_way_does_not_begin_nothing_stays_borrowed_or_lent() throws Exception {
        for (var step : List.of(":x", ":rw")) {
            fails = step;
            assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "paper", "pin", "1111")).as(step).hasMessage("you could not be let at what you borrow on this machine");
            nothingIsLeft();
        }
        fails = "";
        d.way.fails = "UNIX-LISTEN";
        assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "paper", "pin", "1111")).isInstanceOf(IOException.class.getSuperclass());
        d.way.fails = "";
        nothingIsLeft();
    }

    @Test
    void whoever_is_let_in_is_let_in_only_once_socat_has_set_the_rights_of_the_socket() throws Exception {
        var at = Files.createDirectories(dir.resolve("some")).resolve("way");
        try (var s = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
            s.bind(java.net.UnixDomainSocketAddress.of(at));
            Files.setPosixFilePermissions(at, PosixFilePermissions.fromString("rwx------")); // there, and its rights still to come
            assertThatThrownBy(() -> d.desk.program.letIn.to(at, "kid")).hasMessage("the protected way did not begin at this machine");
            assertThat(ran).isEmpty();
            Files.setPosixFilePermissions(at, PosixFilePermissions.fromString("rw-------"));
            d.desk.program.letIn.to(at, "kid");
            assertThat(ran).hasSize(2);
        }
    }

    @Test
    void for_a_usb_device_nothing_is_changed() throws Exception {
        var o = d.use("kid", "1111");
        assertThat(o.has("way") || o.has("takes")).isFalse();
        assertThat(d.carrier.socket.startsWith(d.borrowing())).as("its way waits among the keys, for the service alone").isTrue();
        assertThat(d.way.last(false).words()).doesNotContain("-t").contains("UNIX-LISTEN:" + d.carrier.socket + ",mode=600,unlink-early,fork,max-children=16");
        assertThat(d.way.last(true).words()).doesNotContain("-t");
        assertThat(d.desk.says("kid", "devices").path("borrowed").get(0).has("way")).isFalse();
        assertThat(ran).isEmpty();
        assertThat(LendingDesk.empty(reached())).isTrue();
    }

    @Test
    void another_account_of_the_same_person_sees_the_loan_and_not_where_it_is_reached() throws Exception {
        try (var all = Files.walk(d.desk.home.state().getParent())) { // her key, as 'hermod hello --paper' would put it there for another account
            for (var key : all.filter(f -> f.getFileName().toString().equals("kid-key.json")).toList()) Files.copy(key, key.resolveSibling("kid2-key.json"));
        }
        d.desk.program.home.keep(d.desk.program.home.settings().withPerson("kid2", d.kim));
        d.desk.program.reopen();
        d.pass(java.time.Duration.ofSeconds(40));
        d.desk.says("kid", "use", "name", "paper", "pin", "1111");
        assertThat(d.desk.says("kid", "devices").path("borrowed").get(0).has("way")).isTrue();
        var other = d.desk.says("kid2", "devices").path("borrowed").get(0);
        assertThat(other.path("name").asText()).isEqualTo("paper");
        assertThat(other.has("way")).isFalse();
    }

    @Test
    void with_the_real_program_one_more_account_and_no_other_is_written_beside_the_rights() throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/setfacl")) && Files.isExecutable(Path.of("/usr/bin/getfacl")), "setfacl");
        var folder = Files.createDirectory(dir.resolve("acl"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        try (var s = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
            s.bind(java.net.UnixDomainSocketAddress.of(folder.resolve("way")));
            Files.setPosixFilePermissions(folder.resolve("way"), PosixFilePermissions.fromString("rw-------"));
            Assumptions.assumeTrue(LetIn.HERE.runs().run(List.of("/usr/bin/setfacl", "-m", "u:nobody:x", folder.toString())), "this place knows such rules");
            LetIn.HERE.to(folder.resolve("way"), "nobody");
            assertThat(acl(folder)).contains("user::rwx", "user:nobody:--x", "group::---", "other::---").filteredOn(l -> l.startsWith("user:")).hasSize(2);
            assertThat(acl(folder.resolve("way"))).contains("user::rw-", "user:nobody:rw-", "group::---", "other::---").filteredOn(l -> l.startsWith("user:")).hasSize(2);
        }
    }

    private static List<String> acl(Path of) throws Exception {
        var p = new ProcessBuilder("/usr/bin/getfacl", "-cp", of.toString()).start();
        var said = Ends.said(p, 30).lines().toList();
        assertThat(p.waitFor(10, TimeUnit.SECONDS)).isTrue();
        return said;
    }
}
