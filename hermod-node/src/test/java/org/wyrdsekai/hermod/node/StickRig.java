package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * What works with storage or a scanner at the machine that lends, the real {@code lent.pl}, as a unit of the system starts
 * it: handed a socket on which it listens. It runs as a pretend root in a space of its own ({@code unshare -r}), where it
 * takes a folder of the test's for the stick; nothing is mounted.
 */
final class StickRig implements AutoCloseable {

    static final Path SCRIPT = Path.of("src/main/dist/lent.pl").toAbsolutePath();
    /** Makes a socket, listens on it as descriptor 3, and becomes the program: what the system does for a unit. */
    private static final String HANDS_OVER = "use Socket; $^F = 9; my $p = shift; unlink $p; my $s; socket($s, PF_UNIX, SOCK_STREAM, 0) && bind($s, sockaddr_un($p)) && listen($s, 8) or exit 9; exit 8 unless fileno($s) == 3; exec @ARGV; exit 7";

    final Path stick, socket;
    final Process runs;
    private final List<Answering> open = new ArrayList<>();

    static void assumeItCanRun() throws Exception {
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/perl")), "perl");
        var can = new ProcessBuilder("unshare", "-r", "true").redirectErrorStream(true).start();
        assumeTrue(can.waitFor(10, TimeUnit.SECONDS) && can.exitValue() == 0, "a space of its own can be made here");
    }

    static StickRig files(Path dir, String writes) throws Exception { return files(dir, writes, "ext4", Map.of()); }

    static StickRig files(Path dir, String writes, String system, Map<String, String> more) throws Exception { return new StickRig(dir, more, "files", writes, system, more.containsKey("HERMOD_CARD") ? "41" : "-"); }

    /** With a card in the disk of which the kernel says that it is number 41; and what it says is in the folder that this names. */
    static StickRig card(Path dir, String writes, Map<String, String> more) throws Exception {
        var card = Files.createDirectories(dir.resolve("card"));
        exchanged(card, "41", "2048");
        var all = new HashMap<>(more);
        all.put("HERMOD_CARD", card.toString());
        return files(dir, writes, "ext4", all);
    }

    /** What the kernel says now: the number of what is in the disk, and its size. */
    static void exchanged(Path card, String number, String size) throws IOException {
        Files.writeString(card.resolve("size"), size + "\n");
        Files.writeString(card.resolve("diskseq"), number + "\n");
    }

    /** @param scanimage the program that scans */
    static StickRig scanner(Path dir, Path scanimage, Map<String, String> more) throws Exception {
        var all = new HashMap<>(more);
        all.put("HERMOD_SCANIMAGE", scanimage.toString());
        return new StickRig(dir, all, "scan");
    }

    private StickRig(Path dir, Map<String, String> more, String... words) throws Exception {
        stick = Files.createDirectories(dir.resolve("stick"));
        socket = dir.resolve("in");
        var command = new ArrayList<>(List.of("unshare", "-r", "/usr/bin/perl", "-e", HANDS_OVER, socket.toString(), "/usr/bin/perl", SCRIPT.toString()));
        command.addAll(List.of(words));
        var b = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(dir.resolve("said").toFile());
        b.environment().put("HERMOD_FILES", stick.toString());
        b.environment().putAll(more);
        runs = b.start();
        assertThat(DevicesRig.soon(() -> { try (var c = SocketChannel.open(java.net.UnixDomainSocketAddress.of(socket))) { return true; } catch (IOException notYet) { return false; } })).as("it listens").isTrue();
    }

    /** Whoever borrowed it, once more. */
    Answering asks() throws IOException {
        var a = new Answering(socket);
        open.add(a);
        return a;
    }

    /** What is on the stick now, by name: also what is hidden. */
    List<String> has() throws IOException { try (var all = Files.list(stick)) { return all.map(f -> f.getFileName().toString()).sorted().toList(); } }

    /** The loan ends, as the system ends a unit: every process of it is told. */
    void ends() throws Exception {
        var all = new ArrayList<>(runs.descendants().toList());
        all.add(runs.toHandle());
        all.forEach(ProcessHandle::destroy);
        for (var p : all) p.onExit().get(10, TimeUnit.SECONDS);
    }

    @Override
    public void close() throws Exception {
        open.forEach(Answering::close);
        Ends.stop(runs);
    }
}
