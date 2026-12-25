package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The helper as root of a Mac has Hermod's helper started for a loan of a camera or a microphone: in the session of the person whose
 * it is, while they are the one at the screen, and with nothing between launchd and it, because macOS counts what it allows by what
 * launchd started. For any other account, for a name that is another device by now, and where the helper says no, nothing is lent and
 * nothing is left.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AMacLendsACameraOnlyWhileItsOwnerIsAtTheScreenTest {

    private static final String LEND = "sense-lend eye " + MacRig.EYE + " 10";
    private MacRig m;

    @BeforeEach
    void aMacThatLendsACamera() throws Exception {
        MacRig.assumeItCanRun();
        m = new MacRig().lendsACamera();
    }

    @AfterEach
    void close() throws Exception { if (m != null) m.close(); }

    private void nothingWasStarted() throws Exception {
        assertThat(m.ran()).noneMatch(l -> l.startsWith("launchctl bootstrap"));
        assertThat(m.places()).isEmpty();
    }

    /** As root would have written it: the camera of another account of this Mac. */
    private void isAnothers() throws Exception { Files.writeString(m.list.resolve(".persons/eye"), "camera " + MacRig.EYE + " " + (Integer.parseInt(m.uid) + 1) + "\n"); }

    @Test
    void launchd_starts_the_helper_itself_for_its_owner_and_the_service_reaches_only_the_socket() throws Exception {
        var in = m.asked(LEND);
        assertThat(in).matches(Pattern.quote(m.seats.toString()) + "/[A-Za-z0-9]{20}/in");
        var at = Path.of(in).getParent();
        var plist = Files.readString(m.dir.resolve("plist-org.wyrdsekai.hermod.loan." + at.getFileName()));
        assertThat(plist).as("no perl, no socat and no shell, which macOS would ask for in its place")
            .contains("<array><string>" + m.tree + "/opt/hermod/Hermod.app/Contents/MacOS/Hermod</string><string>lend</string><string>" + at + "</string></array>")
            .as("every account sees with what words a program was started").doesNotContain("eye").doesNotContain("camera").doesNotContain("built-in").doesNotContain("0123456789")
            .contains("<string>Aqua</string>").doesNotContain("KeepAlive").doesNotContain("UserName");
        assertThat(m.ran()).contains("launchctl bootstrap gui/" + m.uid + " " + at + ".plist", "chmod -N " + at, "helper lend camera " + MacRig.EYE);
        assertThat(m.mode(at.resolve("what"))).as("root's, for its person to read; and the place keeps everybody else out").isEqualTo("rw-r--r--");
        assertThat(m.mode(at.resolveSibling(at.getFileName() + ".plist"))).isEqualTo("rw-------");
        assertThat(Long.parseLong(Files.readString(m.dir.resolve("until"))) - System.currentTimeMillis() / 1000).as("and it ends by itself a little after its ten minutes").isBetween(600L, 620L);
        assertThat(m.mode(at)).as("root's, and the service comes in").isEqualTo("rwxr-x---");
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        assertThat(m.anyRuns()).isFalse();
        assertThat(m.places()).isEmpty();
        assertThat(m.asked("sense-back eye")).as("and again, with nothing there").isEqualTo("ok");
    }

    @Test
    void a_helper_that_does_not_end_is_ended_by_force_before_it_is_said_that_the_camera_is_free() throws Exception {
        m.says("helper-hangs");
        m.asked(LEND);
        var its = Files.readString(m.list.resolveSibling("../var/lib/hermod-seats/.root/eye")).strip().split(" ");
        long group = Long.parseLong(its[3]);
        assertThat(ProcessHandle.of(group)).isPresent();
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        assertThat(ProcessHandle.of(group).filter(ProcessHandle::isAlive)).as("nothing holds the camera").isEmpty();
        assertThat(m.places()).isEmpty();
    }

    @Test
    void with_nobody_or_another_account_at_the_screen_it_is_not_lent() throws Exception {
        isAnothers();
        assertThat(m.asked(LEND)).isEqualTo("hermod: whoever it belongs to is not at the screen of this machine now");
        nothingWasStarted();
        m.env.put("HERMOD_CONSOLE", "/");
        assertThat(m.asked(LEND)).startsWith("hermod: nobody is logged in at this machine");
        nothingWasStarted();
    }

    @Test
    void what_the_helper_says_is_one_of_a_few_words_and_then_nothing_is_left() throws Exception {
        for (var why : List.of("elsewhere=whoever it belongs to is not at the screen of this machine now", "not-known=macOS does not say now whether another program uses it", "in-use=a program of this machine is using it now", "absent=it is not plugged in now, or not where it was when it was set up", "no-notice=whoever is logged in at this machine cannot be told that it is used",
            "not-allowed=" + SenseCarrier.NOT_ALLOWED, "rm -rf=what sends from it did not start as it should", "failed=what sends from it did not start as it should")) {
            Files.writeString(m.dir.resolve("helper-says"), why.substring(0, why.indexOf('=')) + "\n");
            var said = m.asked(LEND);
            assertThat(said).as(why).startsWith("hermod: " + why.substring(why.indexOf('=') + 1)).as("and it is short enough for the service").hasSizeLessThan(308);
            assertThat(m.places()).as(why).isEmpty();
            assertThat(m.anyRuns()).as(why).isFalse();
        }
        assertThat(Files.readString(Path.of("src/main/dist/devices.sh"))).as("the same words as on Linux").contains("it is not plugged in now, or not where it was when it was set up");
        m.saysNoMore("helper-says");
        m.says("helper-links"); // whoever is at the screen has root read another file
        m.env.put("HERMOD_PATIENCE", "2");
        assertThat(m.asked(LEND)).isEqualTo("hermod: what sends from it did not start in the session of whoever is logged in");
        assertThat(m.places()).isEmpty();
    }

    @Test
    void what_the_service_will_open_is_a_file_of_the_helpers_own_or_nothing_is_lent() throws Exception {
        for (var in_its_place : List.of("there-pipe", "there-link", "there-twice", "there-none")) {
            m.says(in_its_place);
            assertThat(m.asked(LEND)).as(in_its_place).isEqualTo("hermod: what sends from it did not start as it should");
            assertThat(m.anyRuns()).as(in_its_place).isFalse();
            m.saysNoMore(in_its_place);
        }
        assertThat(m.asked(LEND)).endsWith("/in");
    }

    /** Each of these was, or could be, a way to have root give the person a file of its own: by a link in the place of what lies there. */
    @Test
    void root_changes_nothing_by_a_name_inside_a_place_that_is_the_persons() throws Exception {
        assertThat(m.asked(LEND)).endsWith("/in");
        assertThat(m.ran()).filteredOn(l -> l.startsWith("chown ")).as("the place, and nothing in it").hasSize(2).allMatch(l -> l.matches("chown \\S+ " + Pattern.quote(m.seats.toString()) + "/[A-Za-z0-9]{20}"));
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        var was = Files.readString(MacRig.SCRIPT);
        for (var wrong : List.of(List.of("$chown, \"$uid:$gid\", $place);", "$chown, \"$uid:$gid\", $place, \"$place/what\");", "chown"), List.of("my @s = lstat \"$place/in\";\n    refused", "chmod 0600, \"$place/there\"; my @s = lstat \"$place/in\";\n    refused", "chmod"),
            List.of("my @s = lstat \"$place/in\";\n    refused", "written(\"$place/x\", \"\"); my @s = lstat \"$place/in\";\n    refused", "open"))) {
            assertThat(was).contains(wrong.get(0));
            m.script = Files.writeString(m.dir.resolve("wrong.pl"), was.replace(wrong.get(0), wrong.get(1)));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> m.asked(LEND)).as(wrong.get(2)).isInstanceOf(AssertionError.class).hasMessageContaining("root changes nothing by a name inside a place");
            assertThat(m.led()).anyMatch(l -> l.startsWith(wrong.get(2) + " "));
            Files.delete(m.dir.resolve("led"));
            m.script = MacRig.SCRIPT;
            assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        }
    }

    @Test
    void only_the_very_device_that_root_wrote_down_is_lent_under_that_name() throws Exception {
        assertThat(m.asked("sense-lend eye " + MacRig.WEBCAM + " 10")).isEqualTo("hermod: what the service takes that name for is not what root wrote down: set it up again");
        assertThat(m.asked("sense-lend ear " + MacRig.EYE + " 10")).isEqualTo("hermod: it is not lent from this machine");
        for (var line : List.of("sense-lend eye", LEND + " lee", LEND + "0000", LEND.replace(" 10", ""), LEND.replace(" 10", " 721"), LEND.replace(" 10", " 0"), LEND.replace("eye", "../eye"), LEND.replace("eye", ".eye"), "sense-lend eye ../../x/-/0123456789abcdef0123456789abcdef/0 10", "seat-lend eye", "sense-back eye lee", "allow eye", "undo eye", "add eye camera " + MacRig.EYE + " root")) assertThat(m.asked(line)).as(line).startsWith("hermod: ");
        nothingWasStarted();
        Files.setPosixFilePermissions(m.list.resolve(".persons/eye"), PosixFilePermissions.fromString("rw-rw-rw-"));
        assertThat(m.asked(LEND)).startsWith("hermod: ");
        Files.setPosixFilePermissions(m.list.resolve(".persons/eye"), PosixFilePermissions.fromString("rw-------"));
        Files.setPosixFilePermissions(m.tree.resolve("opt/hermod/Hermod.app/Contents/MacOS"), PosixFilePermissions.fromString("rwxrwxrwx"));
        assertThat(m.asked(LEND)).as("what macOS allows is what root put there, and nobody else could have").startsWith("hermod: Hermod's helper for a Mac is not on this one");
        nothingWasStarted();
    }

    @Test
    void what_a_person_has_here_is_written_where_nobody_else_reads_it() throws Exception {
        assertThat(m.mode(m.list.resolve(".persons"))).isEqualTo("rwx------");
        assertThat(m.mode(m.list.resolve(".persons/eye"))).isEqualTo("rw-------");
        assertThat(Files.readString(m.list.resolve(".persons/eye"))).isEqualTo("camera " + MacRig.EYE + " " + m.uid + "\n");
        assertThat(m.root("add", "lens", "camera", MacRig.EYE, m.account).last()).as("not under two names").isEqualTo("hermod: this machine lends that camera already, under the name eye; stop that first");
        assertThat(m.root("add", "eye", "screen").last()).startsWith("hermod: another device of this machine is lent under that name");
        assertThat(m.root("add", "lens", "camera", MacRig.WEBCAM, "nobody-of-that-name").last()).startsWith("hermod: there is no account");
        assertThat(m.root("add", "eye", "camera", MacRig.WEBCAM, m.account).last()).isEqualTo("ok " + MacRig.WEBCAM);
        assertThat(m.root("undo", "eye").last()).isEqualTo("ok");
        assertThat(m.asked(LEND)).as("as it was before").endsWith("/in");
        assertThat(m.root("drop", "eye").last()).isEqualTo("ok");
        assertThat(m.anyRuns()).isFalse();
        assertThat(m.asked(LEND)).isEqualTo("hermod: it is not lent from this machine");
        assertThat(m.root("undo", "eye").last()).isEqualTo("ok");
        assertThat(m.root("remove").last()).startsWith("ok");
        assertThat(m.list).doesNotExist();
    }

    @Test
    void without_the_helper_nothing_is_set_up_and_nothing_is_brought() throws Exception {
        var fresh = new MacRig();
        try (fresh) {
            assertThat(fresh.root("setup", "lend", "microphone").last()).startsWith("hermod: Hermod's helper for a Mac is not on this one");
            assertThat(fresh.list).doesNotExist();
            assertThat(fresh.ran()).isEmpty();
        }
    }

    @Test
    void macos_is_had_to_ask_only_its_owner_and_mine_waits_for_nobodys_click() throws Exception {
        for (var click : List.of("yes", "no")) {
            Files.writeString(m.dir.resolve("click"), click + "\n");
            assertThat(m.root("allow", "eye").last()).isEqualTo("ok " + click);
            assertThat(m.ran()).contains("helper ask camera ");
            assertThat(m.places()).isEmpty();
        }
        m.saysNoMore("click");
        m.env.put("HERMOD_CLICK", "1");
        assertThat(m.root("allow", "eye").last()).as("nobody clicked").isEqualTo("ok later");
        assertThat(m.places()).isEmpty();
        m.env.put("HERMOD_CLICK", "30");
        var waits = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return m.root("allow", "eye").last(); } catch (Exception e) { throw new IllegalStateException(e); } });
        while (!m.anyRuns()) Thread.sleep(50);
        long began = System.nanoTime();
        assertThat(m.asked("sense-back eye")).isEqualTo("ok");
        assertThat(System.nanoTime() - began).isLessThan(10_000_000_000L);
        assertThat(waits.get(20, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("ok later");
        isAnothers();
        m.ran();
        assertThat(m.root("allow", "eye").last()).as("somebody else is at the screen").isEqualTo("ok later");
        nothingWasStarted();
    }
}
