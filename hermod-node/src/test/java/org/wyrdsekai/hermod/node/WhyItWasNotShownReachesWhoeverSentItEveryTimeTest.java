package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found on a real Mac on 2026-12-24: of seven refusals because of a locked screen two reached whoever had sent the picture, and
 * five were a connection that broke. What refuses says why and has ended, while more is still being sent; what is on its way
 * then breaks the connection, and the sentence with it. So the one end goes on taking what comes, for a moment, and the
 * other listens while it sends, and stops once it is told. Tried through the whole way of a loan: four real socats, the
 * real script of each system, and the real command.
 */
@Timeout(value = 160, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhyItWasNotShownReachesWhoeverSentItEveryTimeTest {

    private static final int TIMES = 8;

    @TempDir Path dir;
    private String film = "head -c 60000000 /dev/zero\n"; // more than all that the connection holds on its way

    private static int free() throws IOException { try (var s = new java.net.ServerSocket(0)) { return s.getLocalPort(); } }

    /** What whoever sends a film is told, so many times, where the player does this with what it is given. */
    private Map<String, Integer> told(String script, String player) throws Exception {
        var where = System.getenv().getOrDefault("HERMOD_TEST_SOCAT", "/usr/bin/socat"); // one that is there anyhow will do
        Assumptions.assumeTrue(where != null && Files.isExecutable(Path.of(where)), "HERMOD_TEST_SOCAT is not set, and there is no /usr/bin/socat");
        var tools = Files.createDirectories(dir.resolve("tools"));
        MacRig.stand(tools.resolve("mpv"), player);
        MacRig.stand(tools.resolve("osascript"), "echo 0\n");
        MacRig.stand(tools.resolve("ioreg"), "echo '\"IOConsoleUsers\" = ({\"kCGSSessionOnConsoleKey\"=Yes})'\n");
        MacRig.stand(tools.resolve("ffprobe"), "echo video\n");
        MacRig.stand(tools.resolve("ffmpeg"), film);
        var real = Path.of("src/main/dist", script).toAbsolutePath();
        var does = script.equals("carry-mac.sh") ? "exec /bin/sh '" + real + "' show '" + tools.resolve("mpv") + "' '" + tools + "'\n"
            : "unset DISPLAY\nHERMOD_MPV='" + tools.resolve("mpv") + "' exec unshare -r /bin/sh '" + real + "' show\n";
        var carry = Files.writeString(dir.resolve("does.sh"), does);
        var pipes = new Pipes(Path.of(where), Pipes.REAL);
        var short_ = Files.createTempDirectory(Path.of(System.getenv().getOrDefault("HERMOD_TEST_PLACE", "/tmp")), "hm");
        var lender = LoanKeys.make(dir.resolve("lender"), "127.0.0.1");
        var borrower = LoanKeys.make(dir.resolve("borrower"), "").trusting(lender.shown());
        lender.trusting(borrower.shown());
        int port = free();
        Process seat = null, a = null, b = null;
        try {
            seat = pipes.listen(short_.resolve("in"), 1, List.of("/bin/sh", carry.toString()), dir.resolve("log"));
            assertThat(LetIn.listens(short_.resolve("in"), seat)).isTrue();
            a = pipes.lend(lender, "127.0.0.1", port, Devices.Carrier.Lent.atSocket(short_.resolve("in"), false, Map.of(StreamCarrier.TAKES, "mpegts")));
            b = pipes.borrow(borrower, "127.0.0.1", port, false, short_.resolve("way"));
            assertThat(LetIn.listens(short_.resolve("way"), b)).isTrue();
            assertThat(DevicesRig.soon(() -> { try (var s = new java.net.Socket("127.0.0.1", port)) { return true; } catch (IOException notYet) { return false; } })).isTrue();
            Thread.sleep(300);
            var file = Files.writeString(dir.resolve("film.ts"), "x").toString();
            var heard = new TreeMap<String, Integer>();
            for (int i = 0; i < TIMES; i++) {
                var sends = new Sending((what, args) -> LocalSocket.JSON.readTree(what.equals("devices") ? "{\"borrowed\":[{\"sort\":\"screen\",\"name\":\"tv\",\"machine\":\"desk\",\"way\":\"" + short_.resolve("way") + "\",\"takes\":\"mpegts\"}]}" : "{}"),
                    q -> "", s -> { }, Map.of("PATH", tools + ":/usr/bin:/bin", "XDG_RUNTIME_DIR", dir.toString()));
                String why;
                try { sends.show(file, Map.of()); why = "played"; } catch (IOException no) { why = no.getMessage(); }
                heard.merge(why, 1, Integer::sum);
            }
            return heard;
        } finally {
            for (var p : java.util.Arrays.asList(b, a, seat)) Pipes.stop(p);
            try (var all = Files.walk(short_)) { for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
        }
    }

    private static List<String> scripts() throws Exception {
        var all = new ArrayList<>(List.of("carry-mac.sh"));
        if (!OnAMac.here()) { DevicesRig.assumeItCanRun(); all.add("carry.sh"); }
        return all;
    }

    @Test
    void a_refusal_that_comes_while_more_is_being_sent_is_never_lost() throws Exception {
        for (var script : scripts()) {
            for (var kind : List.of("exit 2\n", "head -c 100000 > /dev/null\nexit 2\n")) {
                assertThat(told(script, kind)).as(script + ": " + kind).isEqualTo(Map.of("it could not be played or shown there", TIMES));
            }
            assertThat(told(script, "head -c 100000 > /dev/null\nexit 9\n")).as(script + ": a key").isEqualTo(Map.of("somebody at that machine ended it", TIMES));
        }
    }

    /** What is sent live has no end: whoever sends has to hear the refusal while they send, and not when all is sent. */
    @Test
    void a_stream_without_an_end_stops_when_the_refusal_comes_and_not_when_the_other_end_gives_up() throws Exception {
        film = "exec cat /dev/zero\n";
        for (var script : scripts()) {
            long began = System.nanoTime();
            assertThat(told(script, "exit 2\n")).as(script).isEqualTo(Map.of("it could not be played or shown there", TIMES));
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).as(script + ": all " + TIMES + " of them in less time than one is let in for").isLessThan(java.time.Duration.ofSeconds(18));
        }
    }

    @Test
    void a_film_that_is_played_to_its_end_is_sent_whole() throws Exception {
        for (var script : scripts()) {
            assertThat(told(script, "cat | wc -c >> '" + dir.resolve("got") + "'\n")).as(script).isEqualTo(Map.of("played", TIMES));
            assertThat(Files.readAllLines(dir.resolve("got")).stream().map(String::strip)).hasSize(TIMES).allMatch("60000000"::equals);
            Files.delete(dir.resolve("got"));
        }
    }

    /** The script alone, with nothing between: so this is tried where no socat is, too. */
    private Process alone(String script) throws Exception {
        var tools = Files.createDirectories(dir.resolve("tools"));
        MacRig.stand(tools.resolve("mpv"), "exit 2\n");
        MacRig.stand(tools.resolve("osascript"), "echo 0\n");
        MacRig.stand(tools.resolve("ioreg"), "echo '\"IOConsoleUsers\" = ({\"kCGSSessionOnConsoleKey\"=Yes})'\n");
        var real = Path.of("src/main/dist", script).toAbsolutePath().toString();
        var b = script.equals("carry-mac.sh") ? new ProcessBuilder("/bin/sh", real, "show", tools.resolve("mpv").toString(), tools.toString()) : new ProcessBuilder("unshare", "-r", "/bin/sh", real, "show");
        b.environment().remove("DISPLAY");
        b.environment().put("HERMOD_MPV", tools.resolve("mpv").toString());
        return b.redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    /** An older Hermod does not listen while it sends: all that it sends is let in, and the reason is there when it looks. One that never stops is cut off after twenty seconds. */
    @Test
    void a_sender_that_does_not_listen_is_let_finish_and_one_that_never_stops_is_cut_off() throws Exception {
        var never = new ArrayList<Process>();
        for (var script : scripts()) {
            var p = alone(script);
            try (var to = p.getOutputStream()) { for (int i = 0; i < 300; i++) to.write(new byte[65536]); } // it would break here
            assertThat(new String(p.getInputStream().readAllBytes())).as(script).isEqualTo("hermod: it could not be played or shown there\n");
            never.add(alone(script));
        }
        long began = System.nanoTime();
        for (var p : never) Thread.ofVirtual().start(() -> { try (var to = p.getOutputStream()) { while (true) to.write(new byte[65536]); } catch (IOException cutOff) { /* at last */ } });
        for (var p : never) {
            assertThat(p.waitFor(40, java.util.concurrent.TimeUnit.SECONDS)).as("it does not go on for ever").isTrue();
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).isBetween(java.time.Duration.ofSeconds(15), java.time.Duration.ofSeconds(30));
        }
    }
}
