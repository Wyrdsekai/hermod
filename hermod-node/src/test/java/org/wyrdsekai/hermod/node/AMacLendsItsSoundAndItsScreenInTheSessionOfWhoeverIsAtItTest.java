package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The helper as root of a Mac ({@code devices-mac.pl}) starts what plays or shows as whoever is at the screen, in their own part
 * of launchd: whose that is the system says, and never the service that asks. The service names what root wrote down, and nothing
 * else. What comes back is a socket in a folder that is root's from the moment that the socket is there. And it does no more
 * than that: what cannot be told, or is not as it was set up, is refused, and nothing of it is left.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AMacLendsItsSoundAndItsScreenInTheSessionOfWhoeverIsAtItTest {

    private static final String NOBODY = "hermod: nobody is logged in at this machine, and its screen and its sound are theirs";

    private MacRig m;

    @BeforeEach
    void aMacThatLendsBoth() throws Exception {
        MacRig.assumeItCanRun();
        m = new MacRig().lends();
    }

    @AfterEach
    void close() throws Exception { if (m != null) m.close(); }

    private void nothingWasStarted() throws Exception {
        assertThat(m.ran()).noneMatch(l -> l.startsWith("launchctl bootstrap"));
        assertThat(m.places()).isEmpty();
    }

    @Test
    void it_is_started_as_whoever_the_screen_belongs_to_and_waits_where_the_service_reaches_it() throws Exception {
        var in = m.asked("seat-lend sound");
        assertThat(in).matches(java.util.regex.Pattern.quote(m.seats.toString()) + "/[A-Za-z0-9]{20}/in");
        var at = Path.of(in).getParent();
        assertThat(m.ran()).filteredOn(l -> !l.startsWith("firewall")).containsExactly(
            "launchctl print gui/" + m.uid,
            "chown " + m.uid + ":" + m.gid + " " + at,
            "launchctl bootstrap gui/" + m.uid + " " + at + ".plist",
            "chown " + m.uid + ":" + m.gid + " " + at, // here whoever runs the test is root too
            "chmod -N " + at, "chmod 0700 " + at, "chmod 0750 " + at);
        assertThat(Files.readString(m.dir.resolve("seen"))).as("while it is theirs, not even the service comes in").isEqualTo("700\n");
        assertThat(m.mode(at)).as("and then nobody makes anything in it but root").isEqualTo("rwxr-x---");
        assertThat(m.mode(m.seats)).as("everybody comes through, and sees no names").isEqualTo("rwx--x--x");
        assertThat(m.mode(m.seats.resolve(".root"))).isEqualTo("rwx------");
        var plist = m.plist("sound");
        assertThat(plist).as("every account sees with what words a program was started").doesNotContain("sound");
        assertThat(m.mode(Path.of(at + ".plist"))).isEqualTo("rw-------");
        assertThat(plist).contains("<string>/usr/bin/perl</string><string>-e</string><string>alarm 43800; exec @ARGV or exit 1</string><string>" + m.brew + "/bin/socat</string><string>-t</string><string>600</string>"
                + "<string>UNIX-LISTEN:" + in + ",mode=660,unlink-early,unlink-close=0,fork,max-children=1</string><string>EXEC:/bin/sh /opt/hermod/carry-mac.sh play " + m.brew + "/bin/mpv</string></array>")
            .contains("<key>LimitLoadToSessionType</key><string>Aqua</string>").contains("<key>ExitTimeOut</key><integer>3</integer>").doesNotContain("KeepAlive").doesNotContain("AbandonProcessGroup").doesNotContain("UserName");
        assertThat(m.runs("sound")).isTrue();

        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(m.ran()).contains("launchctl bootout gui/" + m.uid + "/" + m.label("sound"));
        assertThat(m.runs("sound")).isFalse();
        assertThat(m.places()).isEmpty();
        assertThat(m.asked("seat-back sound")).as("and again, with nothing there").isEqualTo("ok");
        assertThat(m.ran()).isEmpty();
    }

    @Test
    void a_screen_is_the_same_with_the_other_word_and_a_second_loan_ends_the_first() throws Exception {
        var one = m.asked("seat-lend tv");
        assertThat(m.plist("tv")).contains("carry-mac.sh show " + m.brew + "/bin/mpv<");
        var two = m.asked("seat-lend tv");
        assertThat(two).isNotEqualTo(one).endsWith("/in");
        assertThat(Path.of(one).getParent()).doesNotExist();
        assertThat(m.places()).hasSize(4); // the folder, its socket, its file for launchd, and what root keeps of it
    }

    @Test
    void with_nobody_at_the_screen_it_is_refused_in_the_words_of_linux() throws Exception {
        m.env.put("HERMOD_CONSOLE", "/"); // root's, as /dev/console is while the screen asks for a password
        assertThat(m.asked("seat-lend tv")).isEqualTo(NOBODY);
        nothingWasStarted();
        m.env.put("HERMOD_CONSOLE", m.dir.resolve("nowhere").toString());
        assertThat(m.asked("seat-lend tv")).isEqualTo(NOBODY);
        m.env.put("HERMOD_CONSOLE", m.dir.resolve("console").toString());
        m.says("no-session");
        assertThat(m.asked("seat-lend tv")).isEqualTo(NOBODY);
        nothingWasStarted();
        m.saysNoMore("no-session");
        m.says("unclear");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: who is logged in at this machine cannot be told now");
        nothingWasStarted();
        assertThat(Files.readString(Path.of("src/main/dist/devices.sh"))).contains("nobody_there=\"" + NOBODY.substring(8) + "\"");
    }

    @Test
    void whose_session_it_is_and_what_is_started_no_word_of_a_request_says() throws Exception {
        for (var line : List.of("seat-lend sound lee", "seat-lend", "seat-lend ../sound", "seat-lend sound;reboot", "seat-lend .lend", "seat-lend .homebrew", "seat-lend $(id)", "seat-lend Sound", "seat-back sound lee", "seat-back ../sound", "seat-back",
            "usb-lend sound", "sense-lend sound", "work-lend sound", "setup lend screen", "remove", "add x screen", "", "seat-lend " + "a".repeat(2000))) {
            assertThat(m.asked(line)).as(line).startsWith("hermod: ");
            assertThat(m.ran()).as(line).isEmpty();
        }
        assertThat(m.asked("seat-lend other")).isEqualTo("hermod: it is not lent from this machine");
        assertThat(m.places()).isEmpty();
    }

    @Test
    void only_what_root_alone_could_write_down_is_believed() throws Exception {
        Files.setPosixFilePermissions(m.list.resolve("tv"), PosixFilePermissions.fromString("rw-rw-rw-"));
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: what this machine lends is not written where root alone writes");
        Files.setPosixFilePermissions(m.list.resolve("tv"), PosixFilePermissions.fromString("rw-r--r--"));
        Files.setPosixFilePermissions(m.list, PosixFilePermissions.fromString("rwxrwxrwx"));
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: what this machine lends is not written where root alone writes");
        MacRig.folder(m.list);
        Files.move(m.list.resolve("tv"), m.dir.resolve("tv"));
        Files.createSymbolicLink(m.list.resolve("tv"), m.dir.resolve("tv"));
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: what this machine lends is not written where root alone writes");
        Files.writeString(m.list.resolve("sound"), "camera\n");
        assertThat(m.asked("seat-lend sound")).isEqualTo("hermod: what is written here of that device is not understood");
        Files.writeString(m.list.resolve("sound"), "speakers\n");
        Files.delete(m.list.resolve(".lend"));
        assertThat(m.asked("seat-lend sound")).isEqualTo("hermod: this machine was not set up to lend devices");
        nothingWasStarted();
    }

    @Test
    void a_link_in_the_place_of_the_socket_or_no_socket_is_refused_and_nothing_is_left() throws Exception {
        m.env.put("HERMOD_PATIENCE", "2");
        for (var no : List.of("socat-links", "socat-fails")) {
            m.says(no);
            assertThat(m.asked("seat-lend tv")).as(no).isEqualTo("hermod: what plays or shows did not start in the session of whoever is logged in");
            assertThat(m.runs("tv")).as(no).isFalse();
            assertThat(m.places()).as(no).isEmpty();
            m.saysNoMore(no);
        }
        m.says("swaps");
        assertThat(m.asked("seat-lend tv")).as("what is there is looked at once the folder is root's").isEqualTo("hermod: what plays or shows did not start as it should");
        assertThat(m.places()).isEmpty();
        m.saysNoMore("swaps");
        m.says("starts-nothing");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: what plays or shows could not be started in the session of whoever is logged in");
        assertThat(m.places()).isEmpty();
        m.saysNoMore("starts-nothing");
        m.ran();
        m.says("chown-fails");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: the place for it could not be made");
        nothingWasStarted();
    }

    @Test
    void what_was_not_ended_for_certain_counts_as_lent_and_is_not_lent_again() throws Exception {
        var place = Path.of(m.asked("seat-lend tv")).getParent();
        m.env.put("HERMOD_PATIENCE", "5");
        // Something of it goes on, whatever is done.
        Files.writeString(m.dir.resolve("ps-more"), "99999999 1 99999999 " + m.uid + " S socat UNIX-LISTEN:" + place + "/in,mode=660\n");
        assertThat(m.asked("seat-back tv")).isEqualTo("hermod: what plays or shows here could not be ended");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: what played or showed here before could not be ended");
        assertThat(m.places()).as("it is known still").hasSize(4);
        m.saysNoMore("ps-more");
        // launchd knows it still.
        Files.writeString(m.job("tv"), "0");
        m.says("does-not-end");
        assertThat(m.asked("seat-back tv")).isEqualTo("hermod: what plays or shows here could not be ended");
        m.saysNoMore("does-not-end");
        // It answers neither yes nor no, and nothing was seen of its processes.
        Files.writeString(m.dir.resolve("strange"), "7");
        m.says("says-7");
        assertThat(m.asked("seat-back tv")).isEqualTo("hermod: what plays or shows here could not be ended");
        m.saysNoMore("says-7");
        // They logged out, and it went with them.
        m.says("no-session");
        assertThat(m.asked("seat-back tv")).isEqualTo("ok");
        assertThat(m.places()).isEmpty();
    }

    @Test
    void whatever_number_launchd_ends_with_a_loan_whose_processes_are_gone_is_over() throws Exception {
        m.asked("seat-lend tv");
        Files.writeString(m.dir.resolve("strange"), "7");
        m.says("says-7"); // as it may answer after somebody logged out
        assertThat(m.asked("seat-back tv")).isEqualTo("ok");
        assertThat(m.places()).isEmpty();
    }

    @Test
    void a_player_that_does_not_end_is_ended_by_force_before_it_is_said_to_be_over() throws Exception {
        for (var kind : List.of("plays", "hangs")) {
            m.says(kind);
            Files.deleteIfExists(m.dir.resolve("player"));
            m.asked("seat-lend tv");
            long player = Long.parseLong(Files.readString(m.dir.resolve("player")).strip());
            assertThat(ProcessHandle.of(player)).as(kind).isPresent();
            assertThat(m.asked("seat-back tv")).as(kind).isEqualTo("ok");
            assertThat(ProcessHandle.of(player).filter(ProcessHandle::isAlive)).as(kind + ": launchd knows nothing of it, and it goes all the same").isEmpty();
            m.saysNoMore(kind);
        }
    }

    @Test
    void a_player_whose_listener_went_before_it_is_ended_too() throws Exception {
        m.says("hangs");
        m.asked("seat-lend tv");
        long player = Long.parseLong(Files.readString(m.dir.resolve("player")).strip());
        var job = m.job("tv");
        ProcessHandle.of(Long.parseLong(Files.readString(job).strip())).orElseThrow().destroyForcibly();
        Files.delete(job);
        assertThat(m.asked("seat-back tv")).isEqualTo("ok");
        assertThat(ProcessHandle.of(player).filter(ProcessHandle::isAlive)).isEmpty();
    }

    /** While it is theirs they may give it whatever rights they like; and may go on putting a link in the place of the socket for as long as those last. */
    @Test
    void the_folder_is_closed_before_it_is_looked_at_and_opened_for_the_service_only_after() throws Exception {
        m.says("opens");
        assertThat(m.asked("seat-lend tv")).endsWith("/in");
        assertThat(Files.readString(m.dir.resolve("before-it-opens"))).as("nobody but root, at the moment of the look").isEqualTo("700\n");
        m.says("swaps-late");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: what plays or shows did not start as it should");
        assertThat(m.places()).isEmpty();
    }

    /** The player of one loan ignores being told to end, so force is used on what is that loan's: and on nothing of the other, which runs in the same account, by the same programs. */
    @Test
    void ending_one_loan_by_force_reaches_nothing_of_another_that_goes_on() throws Exception {
        m.says("hangs");
        m.asked("seat-lend sound");
        long sounds = Long.parseLong(Files.readString(m.dir.resolve("player")).strip()), soundsFirst = first("sound");
        Files.delete(m.dir.resolve("player"));
        m.asked("seat-lend tv");
        long tvs = Long.parseLong(Files.readString(m.dir.resolve("player")).strip()), tvsFirst = first("tv");
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        for (long gone : List.of(sounds, soundsFirst)) assertThat(runs(gone)).isFalse();
        for (long stays : List.of(tvs, tvsFirst)) assertThat(runs(stays)).as("what shows goes on").isTrue();
        assertThat(m.runs("tv")).isTrue();
        // And where the number that is written down for a loan is another loan's by now, because its own processes went long ago.
        var place = m.seats.resolve("sound.AAAAAAAAAA");
        Files.setPosixFilePermissions(Files.writeString(m.seats.resolve(".root/sound"), m.uid + " play " + place + " " + tvsFirst + "\n"), PosixFilePermissions.fromString("rw-------"));
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        for (long stays : List.of(tvs, tvsFirst)) assertThat(runs(stays)).as("its number is not enough").isTrue();
        assertThat(m.asked("seat-lend sound")).as("a new loan of the one while the other goes on").endsWith("/in");
        for (long stays : List.of(tvs, tvsFirst)) assertThat(runs(stays)).isTrue();
        // And where what listened for the other has gone, and only its player goes on: nothing in its group says any more whose it is.
        ProcessHandle.of(tvsFirst).orElseThrow().destroyForcibly();
        assertThat(m.asked("seat-back sound")).isEqualTo("ok");
        assertThat(runs(tvs)).as("that is for whoever ends the other").isTrue();
        assertThat(m.asked("seat-back tv")).isEqualTo("ok");
        for (long gone : List.of(tvs, tvsFirst)) assertThat(runs(gone)).isFalse();
    }

    private long first(String name) throws Exception { return Long.parseLong(Files.readString(m.job(name)).strip()); }

    private static boolean runs(long pid) { return ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isPresent(); }

    @Test
    void what_an_older_hermod_began_under_the_loans_name_is_ended_too() throws Exception {
        var place = m.seats.resolve("tv.AAAAAAAAAA");
        MacRig.folder(place);
        MacRig.folder(m.seats.resolve(".root"));
        var old = m.dir.resolve("job-gui_" + m.uid + "_org.wyrdsekai.hermod.show.tv");
        Files.writeString(old, "0");
        Files.setPosixFilePermissions(Files.writeString(m.seats.resolve(".root/tv"), m.uid + " show " + place + "\n"), PosixFilePermissions.fromString("rw-------"));
        assertThat(m.asked("seat-back tv")).isEqualTo("ok");
        assertThat(old).doesNotExist();
        assertThat(place).doesNotExist();
    }

    @Test
    void where_the_folder_cannot_be_closed_nothing_is_lent() throws Exception {
        m.says("chmod-fails");
        assertThat(m.asked("seat-lend tv")).isEqualTo("hermod: the place for it could not be closed");
        assertThat(m.places()).isEmpty();
        assertThat(m.runs("tv")).isFalse();
    }

    /** On a Mac alone, with its real chmod: there a rule of the person's own on the folder counts before its rights, and outlives a change of both. */
    @Test
    void a_rule_that_the_person_set_on_the_folder_does_not_outlive_its_closing() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(OnAMac.here(), "a Mac");
        m.says("rules");
        var in = Path.of(m.asked("seat-lend tv"));
        assertThat(Ends.said(new ProcessBuilder("/bin/ls", "-lde", in.getParent().toString()).start(), 10).strip().lines()).as("one line, and no rule under it").hasSize(1);
        // The folder is root's by now, so its owner's rights are not theirs: here they are taken off, because one account plays both.
        Files.setPosixFilePermissions(in.getParent(), PosixFilePermissions.fromString("r-xr-x---"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Files.delete(in)).as("the socket is not exchanged for a link").isInstanceOf(java.nio.file.AccessDeniedException.class);
        Files.setPosixFilePermissions(in.getParent(), PosixFilePermissions.fromString("rwxr-x---"));
    }

    @Test
    void a_firewall_that_blocks_socat_or_that_says_nothing_is_no_firewall_that_is_off() throws Exception {
        m.asked("seat-back tv");
        for (var state : List.of("0", "1")) {
            Files.writeString(m.dir.resolve("let-in"), "2 : /opt/homebrew/Cellar/socat/1.7/bin/socat \n             (Block incoming connections)\n");
            Files.writeString(m.dir.resolve("firewall"), state + "\n");
            assertThat(m.asked("seat-lend tv")).as(state).startsWith("hermod: somebody has told the firewall of this Mac to keep out what comes to socat, and Hermod leaves that as it is");
        }
        m.saysNoMore("let-in");
        for (var question : List.of("--getglobalstate", "--getblockall", "--listapps")) {
            m.says("says-nothing-of-" + question);
            assertThat(m.asked("seat-lend tv")).as(question).startsWith("hermod: whether the firewall of this Mac lets in what comes to socat is not known, so nothing is lent: asked ").endsWith("it answered nothing");
            m.saysNoMore("says-nothing-of-" + question);
        }
        nothingWasStarted();
    }

    @Test
    void where_others_than_the_admins_could_exchange_what_is_run_it_is_not_run() throws Exception {
        Files.setPosixFilePermissions(m.brew.resolve("bin/mpv"), PosixFilePermissions.fromString("rwxr-xrwx"));
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: others than the admins of this Mac could change " + m.brew + "/bin/mpv");
        Files.setPosixFilePermissions(m.brew.resolve("bin/mpv"), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(m.brew.resolve("bin"), PosixFilePermissions.fromString("rwxr-xrwx"));
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: others than the admins of this Mac could change ");
        MacRig.folder(m.brew.resolve("bin"));
        Files.move(m.brew.resolve("bin/socat"), m.dir.resolve("socat"));
        Files.createSymbolicLink(m.brew.resolve("bin/socat"), m.dir.resolve("socat"));
        assertThat(m.asked("seat-lend tv")).endsWith("leads out of Homebrew's own folder");
        Files.delete(m.brew.resolve("bin/socat"));
        // A group that is not that of the admins may write; and the openssl that the service runs is looked at like the rest.
        for (var one : List.of("bin/mpv", "opt/openssl@4/bin/openssl", "lib")) {
            var was = Files.getPosixFilePermissions(m.brew.resolve(one));
            Files.move(m.dir.resolve("socat"), m.brew.resolve("bin/socat"));
            Files.setPosixFilePermissions(m.brew.resolve(one), PosixFilePermissions.fromString("rwxrwxr-x"));
            m.env.put("HERMOD_ADMINS", "4294967");
            assertThat(m.asked("seat-lend tv")).as(one).startsWith("hermod: others than the admins of this Mac could change " + m.brew.resolve(one));
            m.env.put("HERMOD_ADMINS", m.gid);
            assertThat(m.asked("seat-lend tv")).as("the admins may: " + one).endsWith("/in");
            m.asked("seat-back tv");
            Files.setPosixFilePermissions(m.brew.resolve(one), was);
            Files.move(m.brew.resolve("bin/socat"), m.dir.resolve("socat"));
        }
        m.ran();
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: what lending needs is not here any more");
        Files.move(m.dir.resolve("socat"), m.brew.resolve("bin/socat"));
        Files.writeString(m.dir.resolve("groups"), m.account + " staff\n");
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: Homebrew on this Mac belongs to " + m.account + ", who is no admin of it");
        nothingWasStarted();
    }

    @Test
    void where_the_firewall_would_keep_the_other_machine_out_it_is_refused_with_what_to_do() throws Exception {
        Files.writeString(m.dir.resolve("firewall"), "1\n");
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: the firewall of this Mac does not let in what comes to socat").contains("say hermod lend once more");
        assertThat(m.ran()).as("a request changes nothing of the firewall").noneMatch(l -> l.contains("--add") || l.contains("--unblockapp"));
        Files.writeString(m.dir.resolve("firewall"), "2\n");
        assertThat(m.asked("seat-lend tv")).startsWith("hermod: the firewall of this Mac keeps out everything that comes in");
        nothingWasStarted();
        Files.writeString(m.dir.resolve("firewall"), "1\n");
        assertThat(m.root("setup", "lend", "screen").out()).contains("lets in what comes to " + m.brew + "/bin/socat from now on");
        assertThat(m.asked("seat-lend tv")).endsWith("/in");
    }

    @Test
    void who_is_not_root_and_no_test_is_refused() throws Exception {
        m.env.remove("HERMOD_TREE");
        for (var words : List.of("serve", "remove")) assertThat(m.root(words)).isEqualTo(new MacRig.Said("hermod: this needs root\n", 1));
    }

    /** With HERMOD_TEST_SOCAT: the socket that a loan waits at is a real one, and the service asks the helper as it does on a Mac, over a socket that starts it for each request. */
    @Test
    void with_the_real_socat_the_service_asks_and_reaches_what_waits() throws Exception {
        var socat = System.getenv("HERMOD_TEST_SOCAT");
        org.junit.jupiter.api.Assumptions.assumeTrue(socat != null && Files.isExecutable(Path.of(socat)), "HERMOD_TEST_SOCAT is not set");
        MacRig.stand(m.brew.resolve("bin/socat"), "exec '" + socat + "' \"$@\"\n");
        var way = m.dir.resolve("w");
        var b = new ProcessBuilder(socat, "-t", "30", "UNIX-LISTEN:" + way + ",mode=600,fork", "EXEC:/usr/bin/perl " + MacRig.SCRIPT + " serve").redirectErrorStream(true).redirectOutput(m.dir.resolve("log").toFile());
        b.environment().clear();
        b.environment().putAll(m.env);
        var launchd = b.start();
        try {
            assertThat(LetIn.listens(way, launchd)).isTrue();
            var carrier = new SeatCarrier(DevicesHelper.bySocket(way), () -> LetIn.HERE);
            var device = new Home.SharedDevice("sound", "speakers", "", "10.0.0.7", 22900); // not the screen: on a Mac that has hermod, that would wake it
            var lent = carrier.lend(device);
            assertThat(m.mode(lent.socket())).isEqualTo("rw-rw----");
            assertThat(lent.takes()).isEqualTo("pcm");
            java.nio.channels.SocketChannel.open(java.net.UnixDomainSocketAddress.of(lent.socket())).close();
            carrier.takeBack(device);
            assertThat(m.places()).isEmpty();
            m.env.put("HERMOD_CONSOLE", "/");
            m.says("no-session");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> carrier.lend(device)).hasMessage(NOBODY.substring(8));
        } finally {
            launchd.destroyForcibly();
        }
    }

    @Test
    void the_firewall_is_understood_in_the_words_of_older_and_newer_systems_and_others_are_said_not_to_be() throws Exception {
        var socat = m.brew.resolve("bin/socat");
        for (var form : List.of("Total number of apps = %d \n1 : %s \n             (%s incoming connections)\n", "ALF: total number of apps = %d \n\n1 :  %s \n \t ( %s incoming connections ) \n\n")) {
            for (var all : List.of(List.of("Firewall has block all state set to disabled.", "Firewall is blocking all non-essential incoming connections"), List.of("Block all DISABLED! ", "Block all ENABLED! "))) {
                for (var state : List.of("Firewall is enabled. (State = 1)", "Firewall is enabled")) {
                    answers(form.formatted(1, socat, "Allow"), state, all.get(0));
                    assertThat(m.asked("seat-lend tv")).as(form + all + state).endsWith("/in");
                    answers(form.formatted(1, socat, "Block"), state, all.get(0));
                    assertThat(m.asked("seat-lend tv")).startsWith("hermod: somebody has told the firewall of this Mac to keep out");
                    answers(form.formatted(1, socat, "Allow"), state, all.get(1));
                    assertThat(m.asked("seat-lend tv")).startsWith("hermod: the firewall of this Mac keeps out everything");
                }
            }
            answers(form.formatted(2, socat, "Allow"), "Firewall is disabled. (State = 0)", "");
            assertThat(m.asked("seat-lend tv")).as("it says two and shows one").endsWith("asked which programs it knows, its answer is in words that this version of Hermod does not know");
        }
        var good = "Total number of apps = 0 \n";
        answers(good, "Firewall disabled for this computer", "");
        assertThat(m.asked("seat-lend tv")).as("off, in whatever words").endsWith("/in");
        answers(good, "Etat du pare-feu : actif", "");
        assertThat(m.asked("seat-lend tv")).endsWith("asked whether it is on, its answer is in words that this version of Hermod does not know");
        for (var other : List.of("Firewall has unknown block all state", "Firewall is in undefined block all state", "something else")) {
            answers(good, "Firewall is enabled. (State = 1)", other);
            assertThat(m.asked("seat-lend tv")).as(other).endsWith("asked whether it keeps out everything, its answer is in words that this version of Hermod does not know");
        }
    }

    private void answers(String apps, String state, String all) throws Exception {
        MacRig.stand(m.bin.resolve("firewall"), "case \"$1\" in --listapps) cat <<'E'\n" + apps + "E\n;; --getglobalstate) echo '" + state + "' ;; --getblockall) echo '" + all + "' ;; esac\n");
    }
}
