package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The real {@code from-mac.sh}, by which a person at a Mac allows Hermod's helper what macOS guards, tries it by hand from one folder,
 * and sends their own screen or what plays there. launchd starts the helper, macOS is asked once and nothing is used before it was
 * allowed; and when the script has ended, however it ended, the helper has too, and nothing is left in the folder. The helper and
 * launchd are stand-ins: it runs on Linux and on a Mac alike.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class WhatAPersonAtAMacSendsComesFromAHelperThatEndsWithItTest {

    private MacRig m;
    private Path folder, tools, ran;

    @BeforeEach
    void aFolderWithTheScriptAndAHelper() throws Exception {
        MacRig.assumeItCanRun();
        m = new MacRig(); // for its launchd
        folder = MacRig.folder(m.dir.resolve("one"));
        tools = MacRig.folder(m.dir.resolve("tools"));
        ran = m.ran;
        Files.copy(Path.of("src/main/dist/from-mac.sh"), folder.resolve("from-mac.sh"));
        MacRig.stand(tools.resolve("uname"), "echo Darwin\n");
        Files.copy(m.bin.resolve("launchctl"), tools.resolve("launchctl"));
        Files.setPosixFilePermissions(tools.resolve("launchctl"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var app = folder.resolve("Hermod.app/Contents/MacOS/Hermod");
        MacRig.folder(app.getParent());
        Files.writeString(app, """
            #!/usr/bin/perl
            use strict; use Socket;
            my ($does, $place, @more) = @ARGV; my $dir = $ENV{DIR}; exit 9 if @more;
            my ($what, $which) = ("", ""); if (open my $w, "<", ($place // "") . "/what") { ($what, $which) = split " ", <$w>, 2; chomp $which if defined $which }
            open my $r, ">>", $ENV{RAN}; print $r "helper $does " . ($what // "") . " " . ($which // "") . "\\n"; close $r;
            sub says { open my $o, ">", "$place/said.new"; print $o "$_[0]\\n"; close $o; rename "$place/said.new", "$place/said" }
            sub one { open my $c, "<", "$dir/$_[0]" or return $_[1]; my $l = <$c>; chomp $l; return $l }
            if ($does eq "devices") { print "camera=built-in-0123ab built-in/-/0123456789abcdef0123456789abcdef/0 FaceTime HD Camera\\ncamera=phone-4567cd phone/-/fedcba9876543210fedcba9876543210/0 of a phone near this Mac\\n"; exit }
            if ($does eq "allowed") { says("camera=" . one("camera", "unasked") . " microphone=no screen=" . one("screen", "no")); exit }
            if ($does eq "ask") { if (-e "$dir/clicks") { open my $o, ">", "$dir/$what"; print $o "yes\\n"; close $o; says("yes") } else { says("no") } exit }
            if (my $no = one("refuses", "")) { says($no); exit 1 }
            says(one("displays", "display 1 1 1920 1080")) if $does eq "send";
            socket my $s, PF_UNIX, SOCK_STREAM, 0; bind $s, sockaddr_un("$place/in") or exit 2; listen $s, 1; chmod 0660, "$place/in";
            accept my $c, $s; $SIG{PIPE} = "IGNORE" if -e "$dir/stays";
            if (my $why = one("ends", "")) { syswrite $c, "some"; open my $o, ">", "$place/ended"; print $o "$why\\n"; close $o; exit 1 }
            if (-e "$dir/pictures") { syswrite $c, ("\\x47\\x41\\x01" . "x" x 185) . ("\\x47\\x01\\x01" . "x" x 185) for 1 .. 7; exit }
            if (-e "$dir/goes-on") { while (1) { syswrite $c, "x" x 1000 or select undef, undef, undef, 0.1; select undef, undef, undef, 0.01 } }
            syswrite $c, "what it gives"; close $c;
            """);
        Files.setPosixFilePermissions(app, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    @AfterEach
    void close() throws Exception { if (m != null) m.close(); }

    private Process start(String... words) throws Exception {
        var all = new ArrayList<>(List.of("/bin/sh", folder.resolve("from-mac.sh").toString()));
        all.addAll(List.of(words));
        var b = new ProcessBuilder(all).redirectErrorStream(true);
        b.environment().putAll(java.util.Map.of("HERMOD_TOOLS", tools.toString(), "HERMOD_PATIENCE", "3", "DIR", m.dir.toString(), "RAN", ran.toString()));
        return b.start();
    }

    private String says(int code, String... words) throws Exception {
        var p = start(words);
        p.getOutputStream().close();
        var said = Ends.said(p, 45);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as(said).isEqualTo(code);
        return said;
    }

    private void nothingIsLeft() throws Exception {
        try (var all = Files.list(folder)) { assertThat(all.map(p -> p.getFileName().toString()).toList()).containsExactlyInAnyOrder("from-mac.sh", "Hermod.app"); }
        assertThat(ProcessHandle.allProcesses().filter(p -> p.info().arguments().map(a -> String.join(" ", a)).orElse("").contains(folder.toString()))).as("nothing of it runs").isEmpty();
        try (var all = Files.list(m.dir)) { assertThat(all.filter(p -> p.getFileName().toString().startsWith("job-gui"))).isEmpty(); }
    }

    private void is(String what, String how) throws Exception { Files.writeString(m.dir.resolve(what), how + "\n"); }

    private List<String> helper() throws Exception { return m.ran().stream().filter(l -> l.startsWith("helper ")).map(l -> l.substring(7).strip()).toList(); }

    @Test
    void it_says_what_macos_allows_and_asks_only_when_it_is_told_to() throws Exception {
        assertThat(says(0, "allowed")).isEqualTo("camera: not asked yet\nmicrophone: not allowed\nscreen: not allowed\n");
        assertThat(helper()).containsExactly("allowed");
        nothingIsLeft();
        assertThat(says(1, "allow", "microphone")).as("macOS asks once and never again").contains("macOS does not allow Hermod the microphone now. You allow it at this Mac, in System Settings, Privacy & Security, Microphone: switch Hermod on there");
        assertThat(helper()).containsExactly("allowed");
        m.says("clicks");
        assertThat(says(0, "allow", "camera")).contains("\"Hermod\" would like to access the camera. Click Allow").endsWith("macOS allows Hermod the camera\n");
        assertThat(helper()).containsExactly("allowed", "ask camera");
        nothingIsLeft();
    }

    @Test
    void nothing_is_used_before_it_was_allowed_and_nothing_that_nobody_would_receive() throws Exception {
        assertThat(says(1, "try", "camera", "127.0.0.1", "9")).contains("Click Allow").contains("macOS does not allow Hermod the camera now");
        assertThat(helper()).noneMatch(l -> l.startsWith("once"));
        assertThat(says(1, "ready", "screen")).contains("switch Hermod on in the list").contains("Screen & System Audio Recording");
        is("camera", "yes");
        int free;
        try (var s = new ServerSocket(0)) { free = s.getLocalPort(); }
        assertThat(says(1, "try", "camera", "127.0.0.1", Integer.toString(free))).contains("nobody listens at 127.0.0.1, port " + free);
        nothingIsLeft();
    }

    @Test
    void a_trial_by_hand_sends_it_to_the_address_that_was_named_and_ends() throws Exception {
        is("camera", "yes");
        m.says("goes-on");
        try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var got = CompletableFuture.supplyAsync(() -> { try (var c = s.accept()) { return c.getInputStream().readAllBytes().length; } catch (java.io.IOException e) { return -1; } });
            var said = says(0, "try", "camera", "127.0.0.1", Integer.toString(s.getLocalPort()), "2", "phone");
            assertThat(got.get(10, TimeUnit.SECONDS)).isGreaterThan(1000);
            assertThat(said).contains("the camera goes to 127.0.0.1").contains("unprotected: anybody on the way can see it").contains(got.get() + " bytes were sent").endsWith("it has ended, and nothing of Hermod holds it any more\n");
        }
        assertThat(helper()).contains("once camera phone/-/fedcba9876543210fedcba9876543210/0 2");
        nothingIsLeft();
        for (var no : List.of(List.of("try", "camera", "-e", "9"), List.of("try", "camera", "127.0.0.1;id", "9"), List.of("try", "camera", "127.0.0.1", "x"), List.of("try", "camera", "127.0.0.1:6000", "9"), List.of("try", "camera", "301"), List.of("try", "disk", "127.0.0.1", "9"), List.of("send", "screen", "$(id)"), List.of("ready"))) says(1, no.toArray(String[]::new));
        assertThat(says(1, "try", "camera", "127.0.0.1", "9", "2", "usb-000000")).contains("this Mac has no such camera now");
        assertThat(helper()).noneMatch(l -> l.startsWith("once") || l.startsWith("send"));
    }

    @Test
    void whether_a_mac_is_ready_is_counted_there_and_nothing_of_it_goes_anywhere() throws Exception {
        is("camera", "yes");
        m.says("pictures");
        assertThat(says(0, "try", "camera")).contains("Nothing of it is kept or sent anywhere").contains("ready: 7 pictures, 2632 bytes").endsWith("nothing of Hermod holds it any more\n");
        assertThat(helper()).contains("once camera - 5");
        nothingIsLeft();
    }

    @Test
    void why_it_ended_in_the_middle_is_said_and_never_that_all_was_sent() throws Exception {
        is("camera", "yes");
        for (var why : List.of("stopped=3=it was ended in the menu of macOS", "elsewhere=4=this is not the account at the screen any more")) {
            is("ends", why.split("=")[0]);
            assertThat(says(Integer.parseInt(why.split("=")[1]), "send", "screen", "1")).contains(why.split("=")[2]);
        }
        for (var why : List.of("clicked=it was ended by a click on its notice", "in-use=a program of this Mac is using the camera now", "no-notice=the notice that it is on could not be shown")) {
            is("ends", why.split("=")[0]);
            assertThat(says(1, "try", "camera")).contains(why.split("=")[1]);
        }
        nothingIsLeft();
    }

    @Test
    void the_own_screen_is_written_out_and_with_more_than_one_display_it_says_which() throws Exception {
        assertThat(says(0, "send", "screen", "1")).isEqualTo("what it gives");
        is("displays", "display 2 3 1920 1080");
        assertThat(says(0, "send", "screen", "2")).contains("this Mac has 3 displays. This is number 2; another with --display and its number").contains("what it gives");
        assertThat(says(0, "send", "sound", "1")).isEqualTo("what it gives");
        assertThat(helper()).containsExactly("send screen 1", "send screen 2", "send sound 1");
        for (var why : List.of("not-allowed=macOS does not allow Hermod a recording of the screen now", "elsewhere=you are not at the screen of this Mac now", "display 0 2 0 0=there is no such display here: they are numbered from 1 to 2")) {
            is("refuses", why.substring(0, why.indexOf('=')));
            assertThat(says(1, "send", "screen", "1")).contains(why.substring(why.indexOf('=') + 1));
            nothingIsLeft();
        }
    }

    @Test
    void ended_in_the_middle_it_leaves_no_helper_behind() throws Exception {
        m.says("goes-on");
        m.says("stays"); // also one that takes no notice of whoever went away
        var p = start("send", "screen", "1");
        assertThat(p.getInputStream().readNBytes(5000)).hasSize(5000);
        p.destroy(); // as 'hermod show' does when Ctrl-C ends it
        try (var in = p.getInputStream()) { in.transferTo(java.io.OutputStream.nullOutputStream()); } catch (java.io.IOException closed) { /* that is so too */ }
        assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
        nothingIsLeft();
    }

    @Test
    void nobody_at_the_screen_is_said_in_the_words_of_linux() throws Exception {
        assumeTrue(Files.exists(folder));
        m.says("no-session");
        assertThat(says(1, "send", "screen", "1")).contains("there is no screen here that can be sent").contains("say it in a window of the desktop that you mean");
        assertThat(Files.readString(Path.of("src/main/java/org/wyrdsekai/hermod/node/Sending.java"))).contains("there is no screen here that can be sent: say it in a window of the desktop that you mean");
        nothingIsLeft();
    }
}
