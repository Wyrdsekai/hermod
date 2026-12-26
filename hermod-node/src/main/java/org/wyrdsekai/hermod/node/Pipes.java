package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The two ends of the protected way of a loan. Each is socat, a program of the machine's own package archive, started
 * for the loan and stopped with it. The end at the lending machine waits where the other machine reaches it and passes
 * what comes on to the tool that carries the device, which listens on this machine alone. The end at the borrowing
 * machine waits at a socket in the loan's own directory, which only the service and root can enter, and passes on to
 * the lending one: not at a port, which every account and every program of that machine could reach. Both ends speak
 * TLS 1.3, each proves itself with the key of the loan, and each lets in the certificate of the other and no other
 * ({@link LoanKeys}).
 *
 * <p>The service does not pass the bytes on itself: it is kept small, and other programs carry.</p>
 */
final class Pipes {

    /** Starts a program that goes on running. A test puts something else in its place. */
    interface Runs { Process start(List<String> command, Path log) throws IOException; }

    /**
     * In a session of its own (util-linux's setsid), so that its process group is its own: what it starts for each
     * connection is in it too, and is stopped with it. On a Mac perl does that.
     */
    static final Runs REAL = (command, log) -> {
        var all = new ArrayList<String>(OnAMac.here() ? OnAMac.inItsOwnGroup().toList() : List.of("setsid"));
        all.addAll(command);
        return new ProcessBuilder(all).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
    };

    /** As many connections at once as one loan may have. A printer's queue takes several; nothing takes many. */
    static final int AT_ONCE = 16;
    /** The socket at which the borrowing end waits, in the directory of the loan. */
    static final String WAY = "way";
    /**
     * For so long, in seconds, socat goes on after one side has said all that it has, where a stream is carried. By
     * itself it ends everything half a second later: a printer would never get to say that it took the document, and
     * the last of what was sent to speakers or a screen would not be heard or seen.
     */
    static final int AFTER_THE_LAST = 600;

    private final Supplier<Path> where;
    private final Runs runs;

    Pipes(Path socat, Runs runs) { this(() -> socat, runs); }

    /** @param where the socat of this machine now; nothing, where there is none that may be run */
    private Pipes(Supplier<Path> where, Runs runs) {
        this.where = where;
        this.runs = runs;
    }

    /** With this machine's own socat. That of a Mac is Homebrew's, and is there once somebody set it up to lend or to borrow. */
    static Pipes here() { return new Pipes(() -> OnAMac.here() ? OnAMac.program("socat") : Path.of("/usr/bin/socat"), REAL); }

    private Path socat() throws IOException {
        var socat = where.get();
        if (socat == null) throw new IOException("what makes the protected way of a loan, socat, is not here, or this Mac was not set up to lend or borrow devices");
        return socat;
    }

    /**
     * The end at the machine that lends.
     *
     * @param keys    the keys of the loan at this end, which trust the other end already
     * @param address where the other machine reaches this one
     * @param port    and at which port
     * @param at      where the tool that carries the device answers on this machine alone: a port, or a socket
     */
    Process lend(LoanKeys keys, String address, int port, Devices.Carrier.Lent at) throws IOException {
        var words = at.takes() != null ? patient(lending(socat(), keys, address, port, at.socket())) : at.socket() != null ? lending(socat(), keys, address, port, at.socket()) : lending(socat(), keys, address, port, at.port());
        var way = runs.start(words, keys.dir().resolve("log"));
        if (runs != REAL) return way;
        try {
            listens(way, address, port);
            return way;
        } catch (IOException | RuntimeException e) {
            stop(way);
            throw e;
        }
    }

    /** For so long the lending end is waited for. */
    static final Duration BEGINS_WITHIN = Duration.ofSeconds(5);

    /**
     * Wait until the lending end takes connections: whoever borrows is answered only then. They connect within some hundredths of a
     * second, and socat takes longer than that to begin on a slow machine, or on one where this service has little of the
     * processor: measured on a Mac, eight hundredths. Whoever came before it found nobody, and took the loan for ended.
     *
     * <p>It is tried by connecting, as the other machine will, and going again: without the key of the loan nothing gets further than
     * that. Where this machine cannot tell, because something keeps it from its own address, the end that runs counts as begun.</p>
     */
    private static void listens(Process way, String address, int port) throws IOException {
        long until = System.nanoTime() + BEGINS_WITHIN.toNanos();
        while (true) {
            boolean refused = false;
            try (var s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress(address, port), 500);
                if (way.isAlive()) return; // and not another that has that port
            } catch (java.net.ConnectException notYet) {
                refused = true;
            } catch (IOException cannotTell) { /* no way from here to there; or it did not answer */ }
            if (!way.isAlive()) throw new IOException("this machine's end of the protected way ended as soon as it began: something else may have its port");
            if (System.nanoTime() >= until) {
                if (refused) throw new IOException("this machine's end of the protected way did not begin");
                return;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }
    }

    /**
     * The end at the machine that borrows. It waits at {@link #socket}.
     *
     * @param keys    the keys of the loan at this end, which trust the other end already
     * @param address where the lending machine is reached
     * @param port    and at which port
     * @param once    one connection, and the way ends with it, for what needs no more than one
     */
    Process borrow(LoanKeys keys, String address, int port, boolean once) throws IOException {
        return runs.start(borrowing(socat(), keys, address, port, once), keys.dir().resolve("log"));
    }

    /**
     * The same, for a device that takes a stream: at a socket elsewhere, which one account of this machine is let to.
     *
     * @param socket where it waits
     */
    Process borrow(LoanKeys keys, String address, int port, boolean once, Path socket) throws IOException {
        return runs.start(patient(borrowing(socat(), keys, address, port, once, socket)), keys.dir().resolve("log"));
    }

    /**
     * The same, for a camera or a microphone, which gives a stream, and for storage and a scanner, which answer. It is not
     * patient: once whoever receives has gone, nothing goes on that would keep the device at work.
     */
    Process receive(LoanKeys keys, String address, int port, Path socket) throws IOException {
        return runs.start(borrowing(socat(), keys, address, port, false, socket), keys.dir().resolve("log"));
    }

    /**
     * What a device that takes a stream answers with at a socket of this machine: for each connection a command is
     * started anew, which reads what arrives, and what it says goes back.
     *
     * @param socket where it waits, for the service alone
     * @param atOnce as many at once
     * @param does   the command, each of whose words is made of letters, digits, and {@code / . _ -}: socat takes it apart at spaces
     */
    Process listen(Path socket, int atOnce, List<String> does, Path log) throws IOException { return runs.start(listening(socat(), socket, atOnce, does), log); }

    static List<String> listening(Path socat, Path socket, int atOnce, List<String> does) {
        for (var word : does) if (!word.matches("[A-Za-z0-9/._-]+")) throw new IllegalArgumentException("that cannot be a word of a command here");
        return patient(List.of(socat.toString(), "UNIX-LISTEN:" + file(socket) + ",mode=600,unlink-early,fork,max-children=" + atOnce, "EXEC:" + String.join(" ", does)));
    }

    private static List<String> patient(List<String> words) {
        var all = new ArrayList<>(words);
        all.addAll(1, List.of("-t", Integer.toString(AFTER_THE_LAST)));
        return List.copyOf(all);
    }

    /** Whether what makes a way is on this machine; where a test puts something else in its place, it is. */
    boolean areThere() {
        if (runs != REAL) return true;
        var socat = where.get();
        var openssl = LoanKeys.tool();
        return socat != null && openssl != null && Files.isExecutable(socat) && Files.isExecutable(openssl);
    }

    /** Where the borrowing end of a loan waits: in the loan's own directory, for the service alone. */
    static Path socket(LoanKeys keys) { return keys.dir().resolve(WAY); }

    /** @param target a port of this machine, at which the tool that carries the device listens on this machine alone */
    static List<String> lending(Path socat, LoanKeys keys, String address, int port, int target) {
        return lending(socat, keys, address, port, "TCP:127.0.0.1:" + port(target));
    }

    /**
     * @param target a socket at which the tool that carries the device listens, which no account of this machine
     *               reaches but root and the service: what carries a USB device answers anybody who reaches it
     */
    static List<String> lending(Path socat, LoanKeys keys, String address, int port, Path target) {
        if (!target.isAbsolute()) throw new IllegalArgumentException("a socket is said by its whole path");
        return lending(socat, keys, address, port, "UNIX-CONNECT:" + file(target));
    }

    private static List<String> lending(Path socat, LoanKeys keys, String address, int port, String target) {
        return List.of(socat.toString(),
            "OPENSSL-LISTEN:" + port(port) + ",bind=" + host(address) + ",reuseaddr,fork,max-children=" + AT_ONCE + "," + proving(keys),
            target);
    }

    static List<String> borrowing(Path socat, LoanKeys keys, String address, int port, boolean once) { return borrowing(socat, keys, address, port, once, socket(keys)); }

    static List<String> borrowing(Path socat, LoanKeys keys, String address, int port, boolean once, Path socket) {
        return List.of(socat.toString(),
            "UNIX-LISTEN:" + file(socket) + ",mode=600,unlink-early" + (once ? "" : ",fork,max-children=" + AT_ONCE),
            "OPENSSL:" + host(address) + ":" + port(port) + "," + proving(keys));
    }

    /** With which key an end proves itself, whom alone it lets in, and that nothing older than TLS 1.3 will do. */
    private static String proving(LoanKeys keys) {
        return "cert=" + file(keys.certificate()) + ",key=" + file(keys.key()) + ",cafile=" + file(keys.other()) + ",verify=1,openssl-min-proto-version=TLS1.3";
    }

    /**
     * Stop an end, with everything in its process group: what it started for each connection, also for one that it
     * started while it was being stopped, which a list of its children taken first would miss. First asked, then,
     * after three seconds at most, made to.
     */
    static void stop(Process end) {
        if (end == null) return;
        long group = end.pid(); // setsid made it the first of a group of its own, and the group bears its number
        signal("-TERM", group);
        end.destroy();
        try {
            if (!end.waitFor(3, TimeUnit.SECONDS)) end.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            end.destroyForcibly();
        }
        // A group's number is given to nobody else while one of the group lives, and numbers are handed out in turn, so
        // not within these few seconds either: this reaches what is left of this group, and nothing else.
        signal("-KILL", group);
    }

    /** To a whole process group. Where the end has no group of its own, there is none of that number, and nothing happens. */
    private static void signal(String which, long group) {
        try {
            var p = new ProcessBuilder("kill", which, "--", "-" + group).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (IOException e) {
            // then the end alone is stopped
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // socat reads commas and colons in what it is given as the ends of one word and the beginning of the next. Nothing
    // that came from another machine gets there but an address that is one, and a number.

    /** A name or an address of a machine, of version 4: letters, digits, dots and dashes. */
    static String host(String address) {
        if (address == null || !address.matches("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")) throw new IllegalArgumentException("that is not an address of a machine");
        return address;
    }

    /**
     * An address of version 4 that another machine can reach: four numbers, and not 0.0.0.0, nor one of this machine
     * alone (127.x). What a device is lent at, and what a borrowing machine is told to reach.
     */
    static boolean isReachable(String address) {
        if (address == null || !address.matches("(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])){3}")) return false;
        return !address.equals("0.0.0.0") && !address.startsWith("127.");
    }

    /** One to four distinct reachable IPv4 addresses separated by commas, such as {@code 10.0.0.2,100.64.0.2}. */
    static boolean isReachableList(String addresses) {
        if (addresses == null || addresses.isEmpty()) return false;
        var parts = addresses.split(",", -1);
        if (parts.length > 4) return false;
        var seen = new java.util.HashSet<String>();
        for (var p : parts) if (!isReachable(p) || !seen.add(p)) return false;
        return true;
    }

    static int port(int port) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("that is not a port");
        return port;
    }

    private static String file(Path path) {
        var name = path.toString();
        if (!name.matches("[A-Za-z0-9/._-]+")) throw new IllegalArgumentException("the keys of a loan lie in a place whose name this cannot hand on");
        return name;
    }
}
