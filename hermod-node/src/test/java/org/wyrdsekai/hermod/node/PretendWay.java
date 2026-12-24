package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * In the place of socat: it starts something harmless that goes on running, so that a way that died can be tried by
 * ending it, and remembers the words that socat would have been given.
 */
final class PretendWay implements Pipes.Runs, AutoCloseable {

    /** A started end, with the words that socat would have had. */
    record End(List<String> words, Process process) {
        boolean lends() { return words.stream().anyMatch(w -> w.startsWith("OPENSSL-LISTEN:")); }
        /** What takes a stream for a device at the machine that lends it, and is no end of a way. */
        boolean serves() { return words.stream().anyMatch(w -> w.startsWith("EXEC:")); }
        /** Where it listens, if at a socket; or null. */
        static Path listensAt(List<String> words) { return words.stream().filter(w -> w.startsWith("UNIX-LISTEN:")).map(w -> Path.of(w.substring(12, w.indexOf(',')))).findFirst().orElse(null); }
        /** The file that one of the words names, such as cafile. */
        Path file(String which) {
            for (var part : String.join(",", words).split(",")) if (part.startsWith(which + "=")) return Path.of(part.substring(which.length() + 1));
            throw new AssertionError("no " + which + " in " + words);
        }
    }

    final List<End> started = Collections.synchronizedList(new ArrayList<>());
    /** Which end does not start: "OPENSSL-LISTEN" for the lending one, "UNIX-LISTEN" for the borrowing one; nothing when empty. */
    volatile String fails = "";
    /** Whether a socket is there where socat would listen, for its owner alone, as socat makes it. */
    volatile boolean makesSockets;
    private final List<java.nio.channels.ServerSocketChannel> sockets = Collections.synchronizedList(new ArrayList<>());

    @Override
    public Process start(List<String> command, Path log) throws IOException {
        if (!fails.isEmpty() && command.stream().anyMatch(w -> w.startsWith(fails + ":"))) throw new IOException("it could not be started");
        var p = new ProcessBuilder("sleep", "120").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
        var at = End.listensAt(command);
        if (makesSockets && at != null) {
            var s = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX);
            s.bind(java.net.UnixDomainSocketAddress.of(at));
            java.nio.file.Files.setPosixFilePermissions(at, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            sockets.add(s);
        }
        started.add(new End(List.copyOf(command), p));
        return p;
    }

    Pipes pipes() { return new Pipes(Path.of("/usr/bin/socat"), this); }

    /** The ends at the machine that lends, or at the one that borrows, the last one last. */
    List<End> ends(boolean lending) { synchronized (started) { return started.stream().filter(e -> !e.serves() && e.lends() == lending).toList(); } }

    End last(boolean lending) {
        var all = ends(lending);
        if (all.isEmpty()) throw new AssertionError("no end was started there");
        return all.get(all.size() - 1);
    }

    boolean anyRuns() { synchronized (started) { return started.stream().anyMatch(e -> e.process().isAlive()); } }

    @Override
    public void close() {
        synchronized (sockets) { sockets.forEach(s -> { try { s.close(); } catch (IOException e) { /* gone with the folder */ } }); }
        synchronized (started) { started.forEach(e -> e.process().destroyForcibly()); }
    }
}
