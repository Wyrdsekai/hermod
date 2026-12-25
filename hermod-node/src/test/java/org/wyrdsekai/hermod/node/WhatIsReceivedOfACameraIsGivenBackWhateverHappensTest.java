package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod see} and {@code hermod hear}: which program of this machine shows or plays what comes and with which
 * words, that a file gets it as it comes and nobody else reads that file, and that what the command borrowed goes back
 * whatever the end was. The program on the machine, the way and the players are stand-ins; a real mpv
 * ({@code HERMOD_TEST_MPV}) is run with null outputs.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatIsReceivedOfACameraIsGivenBackWhateverHappensTest {

    @TempDir Path dir;
    private Path bin, ran, way, got;
    private ServerSocketChannel listens;
    /** What the other end gives to whoever comes, and whether it then goes on giving nothing until they go. */
    private volatile byte[] gives = "a stream".getBytes(StandardCharsets.UTF_8);
    private volatile boolean goesOn;
    private volatile int sent;
    private final List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> said = Collections.synchronizedList(new ArrayList<>());
    private final List<String> prompts = new ArrayList<>();
    private JsonNode had;
    private String kind = "mpegts";
    private RuntimeException useRefuses;

    @BeforeEach
    void aWayAndPlayers() throws Exception {
        bin = Files.createDirectories(dir.resolve("bin"));
        ran = dir.resolve("ran");
        got = dir.resolve("got");
        way = dir.resolve("way");
        for (var p : List.of("mpv", "pw-cat")) stand(p, "cat > '" + got + "'\n");
        listens = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        listens.bind(UnixDomainSocketAddress.of(way));
        Thread.ofVirtual().start(() -> {
            while (listens.isOpen()) {
                try (var c = listens.accept()) {
                    c.write(ByteBuffer.wrap(gives));
                    if (goesOn) { var b = ByteBuffer.allocate(64); int n; while ((n = c.read(b)) >= 0) { sent += n; b.clear(); } }
                } catch (IOException over) { /* closed */ }
            }
        });
    }

    @AfterEach
    void close() throws IOException { listens.close(); }

    private void stand(String name, String body) throws IOException {
        Files.writeString(bin.resolve(name), "#!/bin/sh\n{ echo " + name + "; for a; do echo \"$a\"; done; } > '" + ran + "'\n" + body);
        Files.setPosixFilePermissions(bin.resolve(name), PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private JsonNode ask(String what, Map<String, String> args) {
        asked.add(what + " " + new TreeMap<>(args));
        var o = LocalSocket.JSON.createObjectNode();
        switch (what) {
            case "devices" -> { if (had != null) o.putArray("borrowed").add(had); }
            case "which-device" -> o.put("name", args.get("name")).put("machine", "tank").put("pin", true);
            case "use" -> {
                if (args.containsKey("stop")) return o;
                if (useRefuses != null) throw useRefuses;
                o.put("name", args.get("name")).put("machine", "tank").put("way", way.toString()).put("gives", kind);
            }
            default -> throw new AssertionError(what);
        }
        return o;
    }

    private Sending sending() { return new Sending(this::ask, q -> { prompts.add(q); return "1111"; }, said::add, Map.of("PATH", bin.toString(), "XDG_RUNTIME_DIR", dir.toString())); }

    private static final String GIVEN_BACK = "use {machine=tank, name=eye, stop=yes}";

    @Test
    void a_camera_is_shown_in_a_window_by_a_player_that_is_held_to_one_kind_of_stream() throws Exception {
        sending().see("eye", Map.of("on", "tank"));
        assertThat(Files.readAllLines(ran)).containsExactly("mpv", "--no-config", "--no-terminal", "--no-input-terminal", "--ytdl=no", "--load-scripts=no", "--autoload-files=no", "--sid=no", "--aid=no",
            "--demuxer=lavf", "--demuxer-lavf-format=mpegts", "--vd=h264,-", "--profile=low-latency", "-");
        assertThat(got).content().isEqualTo("a stream");
        assertThat(asked).containsExactly("devices {}", "which-device {machine=tank, name=eye, sort=camera}", "devices {}", "use {for=10, machine=tank, name=eye, pin=1111, sort=camera}", GIVEN_BACK);
        assertThat(prompts).containsExactly("Your PIN, to borrow eye of tank: ");
        assertThat(said).containsExactly("from eye of tank; Ctrl-C ends it", "eye of tank has ended: its time may be over, or it was taken back");
    }

    @Test
    void a_microphone_is_played_as_raw_sound() throws Exception {
        kind = "pcm";
        sending().hear("ear", Map.of("on", "tank", "for", "1h"));
        assertThat(Files.readAllLines(ran)).containsExactly("pw-cat", "--playback", "--raw", "--format", "s16", "--rate", "48000", "--channels", "2", "-");
        assertThat(asked).contains("use {for=60, machine=tank, name=ear, pin=1111, sort=microphone}", "use {machine=tank, name=ear, stop=yes}");
    }

    @Test
    void at_a_mac_a_microphone_is_heard_with_the_player_that_a_mac_has_and_without_the_helper_its_own_screen_is_not_sent() throws Exception {
        var system = System.getProperty("os.name");
        System.setProperty("os.name", "Mac OS X");
        try {
            kind = "pcm";
            sending().hear("ear", Map.of("on", "tank"));
            assertThat(Files.readAllLines(ran)).containsExactly("mpv", "--no-config", "--no-terminal", "--no-input-terminal", "--ytdl=no", "--load-scripts=no", "--autoload-files=no", "--no-video", "--audio-display=no", "--input-media-keys=no",
                "--demuxer=rawaudio", "--demuxer-rawaudio-format=s16le", "--demuxer-rawaudio-rate=48000", "--demuxer-rawaudio-channels=2", "--profile=low-latency", "-");
            assertThat(got).content().isEqualTo("a stream");
            asked.clear();
            if (!Files.exists(OnAMac.APP)) for (var own : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(() -> sending().playWhatPlaysHere(Map.of()), () -> sending().showThisScreen(Map.of()))) assertThatThrownBy(own).hasMessage(OnAMac.NO_HELPER);
            Files.delete(bin.resolve("mpv"));
            if (OnAMac.HOMEBREWS.stream().noneMatch(h -> Files.exists(h.resolve("bin/mpv")))) assertThatThrownBy(() -> sending().hear("ear", Map.of("on", "tank"))).hasMessage("this needs mpv, which is not on this machine. hermod borrows, said for this Mac at a computer of the house, brings it");
            assertThat(asked).isEmpty();
        } finally {
            System.setProperty("os.name", system);
        }
    }

    @Test
    void into_a_file_it_is_written_as_it_comes_and_nobody_else_reads_it() throws Exception {
        var file = dir.resolve("room.ts");
        sending().see("eye", Map.of("on", "tank", "into", file.toString()));
        assertThat(file).content().isEqualTo("a stream");
        assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(ran).as("no player is started").doesNotExist();
        assertThat(asked).contains(GIVEN_BACK);
        asked.clear();
        assertThatThrownBy(() -> sending().see("eye", Map.of("on", "tank", "into", file.toString()))).hasMessage("there is a file " + file + " already, and it is left as it is");
        assertThat(asked).as("and nothing is borrowed for that").isEmpty();
        kind = "pcm";
        sending().hear("ear", Map.of("on", "tank", "into", dir.resolve("room.raw").toString()));
        assertThat(said).anyMatch(l -> l.contains("as raw sound: 48000 times a second, two channels of 16 bits (s16le)"));
    }

    @Test
    void where_nothing_comes_that_is_said_and_it_goes_back() throws Exception {
        gives = new byte[0];
        assertThatThrownBy(() -> sending().see("eye", Map.of("on", "tank"))).hasMessage("nothing came from eye of tank: somebody at that machine may be using it, or it was taken back");
        assertThat(asked).contains(GIVEN_BACK);
        var file = dir.resolve("room.ts");
        assertThatThrownBy(() -> sending().see("eye", Map.of("on", "tank", "into", file.toString()))).hasMessageStartingWith("nothing came from eye of tank");
        assertThat(file).as("nor is an empty file left").doesNotExist();
        kind = "opus";
        assertThatThrownBy(() -> sending().see("eye", Map.of("on", "tank"))).hasMessage("this version cannot receive what that device gives");
        useRefuses = new IllegalArgumentException(Senses.NOT_YOURS);
        asked.clear();
        assertThatThrownBy(() -> sending().see("eye", Map.of("on", "tank"))).hasMessage(Senses.NOT_YOURS);
        assertThat(asked).as("what was not borrowed is not given back").doesNotContain(GIVEN_BACK);
    }

    @Test
    void it_goes_back_when_the_window_is_closed_also_while_nothing_comes_and_when_the_command_is_ended() throws Exception {
        goesOn = true;
        stand("mpv", "head -c 3 > /dev/null\n"); // whoever watches closes it
        sending().see("eye", Map.of("on", "tank"));
        assertThat(asked).contains(GIVEN_BACK);
        assertThat(said).noneMatch(l -> l.contains("has ended"));
        assertThat(sent).as("nothing is ever sent to it").isZero();

        asked.clear();
        stand("mpv", "exec sleep 30\n");
        var s = sending();
        var sees = CompletableFuture.supplyAsync(() -> { try { s.see("eye", Map.of("on", "tank")); return "ended"; } catch (Exception e) { return String.valueOf(e.getMessage()); } });
        assertThat(DevicesRig.soon(() -> Files.exists(ran) && Files.readString(ran).startsWith("mpv") && asked.stream().anyMatch(a -> a.startsWith("use {for")))).isTrue();
        s.over();
        assertThat(asked).contains(GIVEN_BACK);
        assertThat(sees.get(20, TimeUnit.SECONDS)).isNotNull();
        assertThat(asked.stream().filter(GIVEN_BACK::equals)).as("once").hasSize(1);
    }

    @Test
    void one_that_they_had_borrowed_already_stays_theirs() throws Exception {
        had = LocalSocket.JSON.createObjectNode().put("name", "eye").put("sort", "camera").put("machine", "tank").put("way", way.toString()).put("gives", "mpegts");
        sending().see("eye", Map.of("on", "tank"));
        assertThat(got).content().isEqualTo("a stream");
        assertThat(asked).containsOnly("devices {}");
        assertThat(prompts).isEmpty();
    }

    @Test
    void what_is_missing_here_is_said_before_anything_is_borrowed() throws Exception {
        Files.delete(bin.resolve("mpv"));
        assertThatThrownBy(() -> sending().see("eye", Map.of("on", "tank"))).hasMessageContaining("this needs mpv");
        assertThatThrownBy(() -> sending().see("../eye", Map.of("on", "tank"))).hasMessageStartingWith("a device's name is a small word");
        assertThat(asked).isEmpty();
    }

    @Test
    void a_real_player_shows_what_a_camera_sends_and_refuses_another_kind() throws Exception {
        var mpv = System.getenv("HERMOD_TEST_MPV");
        org.junit.jupiter.api.Assumptions.assumeTrue(mpv != null && Files.isExecutable(Path.of(mpv)), "HERMOD_TEST_MPV is not set");
        var log = dir.resolve("log");
        stand("mpv", "unset DISPLAY WAYLAND_DISPLAY\nexec '" + mpv + "' --vo=null --ao=null --log-file='" + log + "' \"$@\"\n");
        gives = made("libx264");
        sending().see("eye", Map.of("on", "tank"));
        assertThat(log).content().contains("Selected decoder: h264").contains("VO: [null]");
        gives = made("mpeg2video");
        sending().see("eye", Map.of("on", "tank"));
        assertThat(log).content().contains("Failed to initialize a decoder for codec 'mpeg2video'").doesNotContain("Selected decoder");
    }

    /** A made-up picture in that encoding, with no camera. */
    private byte[] made(String codec) throws Exception {
        var into = dir.resolve(codec + ".ts");
        var p = new ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=duration=0.5:size=128x96:rate=25", "-an", "-c:v", codec, "-pix_fmt", "yuv420p", "-f", "mpegts", into.toString())
            .redirectErrorStream(true).redirectInput(new java.io.File("/dev/null")).start();
        assertThat(Ends.said(p, 30)).isEmpty();
        return Files.readAllBytes(into);
    }
}
