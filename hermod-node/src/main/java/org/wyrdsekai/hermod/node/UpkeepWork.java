package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.TaskExecutor;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * A machine brings itself up to date, and starts again, when the house asks it: for a house whose machines nobody can
 * reach from one desk. An offer of its own, {@code upkeep}, and so a grant of its own: whoever has a machine's hand does
 * not have this by it. It is off on every machine until somebody who runs that machine switches it on there.
 *
 * <p>The service has no right to do any of it, and gets none. Beside it stands a small helper that the system starts
 * as root for one request, behind a socket that only the service reaches ({@code upkeep.sh}). The helper does three
 * things: ask the archives for news, bring packages up to date that are installed already, and start the machine
 * again. It is handed names and nothing else, and looks at each. Who may ask is decided at the door, which counts
 * only a grant that names this ({@code LocalAdmissionGate.byNameOnly}). Which packages, and when not, is decided
 * here.</p>
 *
 * <ul>
 * <li>Only what is on the machine already is named. What a newer package needs that is not there yet comes with it,
 *     as the machine's own archives say; nothing is taken away, and what could only be brought up to date by taking
 *     something away is left.</li>
 * <li>The kernel, drivers, docker and systemd and their like are left out, unless the request says {@code all}; and
 *     so is what would bring one of them with it, new or old.</li>
 * <li>What a program asks is refused where it would end somebody's work: starting again, or everything, while the
 *     machine is busy or somebody said that it is theirs now. That is looked at when it asks, and once more just
 *     before anything is ended. A person may; their work on the cards is given its notice first, as when it is done
 *     from a desk. What anybody said is theirs stays theirs.</li>
 * <li>Bringing up to date takes a while, so a request only begins it, one thing at a time. How it went is said with
 *     the machine's updates.</li>
 * </ul>
 */
final class UpkeepWork implements TaskExecutor {

    static final String WHAT = "upkeep";
    static final String UPDATE = "hermod.update";
    static final String RESTART = "hermod.restart";
    /** Where the helper listens, when it was put there. */
    static final Path SOCKET = Path.of("/run/hermod-upkeep.sock");
    static final Duration NEWS = Duration.ofMinutes(5);
    static final Duration UPGRADE = Duration.ofMinutes(45);
    /** How many names go to the helper at once: it takes 500 at most, and a machine that was left alone for long has more. */
    static final int AT_ONCE = 200;
    private static final String BUSY = "that would end work that runs on this machine now, or it is somebody's just now: a person can say it, a program cannot";

    /** What runs now, by the file that it is written down in: one thing at a time, also after the service has read its settings anew. */
    private record Underway(Thread thread, String what) {}
    private static final Map<Path, Underway> UNDERWAY = new ConcurrentHashMap<>();

    /** The helper: one line in, and what it says back. {@code ok}, or {@code no: } and why. */
    interface Helper { String ask(String line, Duration patience) throws IOException; }

    /** What is known of this machine, and done with its cards, by the rest of the service. */
    interface Machine {
        /** What a command would do, without doing it: run as the service, which may look and no more. */
        String pretended(List<String> command) throws IOException;
        /**
         * Whether nothing here is in anybody's use: no work of the house's own on a card, nothing lent that runs,
         * nobody said mine, no room that runs, and no request at the door but the one that asks this.
         */
        boolean idle();
        /**
         * Keep the cards from new work, and say how many seconds running work still has; below zero when none runs.
         * This is the machine's own doing and nobody's "mine": what people said is theirs is not touched by it.
         *
         * @param onlyIfIdle for a program: nothing is kept back, and nothing is returned, where the machine is in
         *                   somebody's use at this moment
         */
        OptionalLong quiet(boolean onlyIfIdle);
        /** The machine keeps its cards back no longer. */
        void released();
        /** Whether whoever asks is a program and not a person. */
        boolean isProgram(String personId);
        /** Whether a restart is due. */
        boolean restartDue();
    }

    private final Helper helper;
    private final Machine machine;
    private final Path file;
    private final Supplier<Instant> now;
    /** How long a second is: shorter where it is tried out. */
    long second = 1000;

    UpkeepWork(Helper helper, Machine machine, Path file, Supplier<Instant> now) {
        this.helper = helper;
        this.machine = machine;
        this.file = file;
        this.now = now;
    }

    /** The helper as it stands on a real machine. A machine where it was not switched on has no socket, and says so. */
    static Helper bySocket(Path socket) { return new BySocket(socket); }

    /** That helper, and where it listens: a trial can so be seen to ask none of the machine that it runs on. */
    record BySocket(Path socket) implements Helper {
        @Override public String ask(String line, Duration patience) throws IOException {
            if (!line.matches("[a-z0-9 .+-]{1,60000}")) throw new IOException("that is not for the helper"); // names and three words: nothing else ever goes there
            if (!Files.exists(socket)) throw new IOException("this machine was not told to do that for itself: hermod upkeep <machine>, at a computer");
            return oneLine(socket, line, patience);
        }
    }

    /**
     * One line to a helper as root behind a socket, and the first line that it answers, for so long at most. What it
     * says after that line, and what is longer than a line can be, is not read.
     */
    static String oneLine(Path socket, String line, Duration patience) throws IOException {
        try (var channel = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            channel.connect(UnixDomainSocketAddress.of(socket));
            channel.write(ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8)));
            channel.shutdownOutput(); // one line and no more: the helper reads until here
            var late = new Thread(() -> {
                try { Thread.sleep(patience.toMillis()); channel.close(); } catch (InterruptedException | IOException e) { /* it answered in time */ }
            }, "hermod-helper-waits");
            late.setDaemon(true);
            late.start();
            try {
                var said = new StringBuilder();
                var buffer = ByteBuffer.allocate(4096);
                while (said.length() < 4000 && channel.read(buffer) >= 0) {
                    buffer.flip();
                    said.append(StandardCharsets.UTF_8.decode(buffer));
                    buffer.clear();
                    if (said.indexOf("\n") >= 0) break;
                }
                return said.toString().lines().findFirst().orElse("").strip();
            } catch (java.nio.channels.ClosedChannelException closed) {
                throw new IOException("it did not answer in " + Hand.span(patience) + ", and may still be at it");
            } finally {
                late.interrupt();
            }
        }
    }

    @Override
    public boolean handles(String taskType) { return taskType.equals(UPDATE) || taskType.equals(RESTART); }

    @Override
    public TaskResult execute(Job j) {
        var e = j.request();
        try {
            boolean program = machine.isProgram(e.personId());
            return TaskResult.ok(e.envelopeId(), e.taskType().equals(UPDATE) ? update("yes".equals(e.params().get("all")), program) : restart(program), 0);
        } catch (IllegalArgumentException wrong) {
            return TaskResult.notBegun(e.envelopeId(), wrong.getMessage());
        }
    }

    /**
     * Begins it, one thing at a time. What it says of itself is this request's from the moment that it is begun:
     * whoever asks and then looks is not told how the request before went.
     */
    private void begin(String what, String first, Runnable work) {
        synchronized (UNDERWAY) {
            var before = UNDERWAY.get(file);
            if (before != null && before.thread().isAlive()) throw new IllegalArgumentException("it is " + before.what() + " just now");
            keep(first, true);
            var thread = new Thread(() -> {
                try { work.run(); } catch (RuntimeException e) { keep("it failed", false); }
            }, "hermod-upkeep");
            thread.setDaemon(true);
            UNDERWAY.put(file, new Underway(thread, what));
            thread.start();
        }
    }

    /** Wait for what was begun: for tests, and for nothing else. */
    void finished() throws InterruptedException {
        var u = UNDERWAY.get(file);
        if (u != null) u.thread().join();
    }

    private String update(boolean all, boolean program) {
        if (all && program && !machine.idle()) throw new IllegalArgumentException(BUSY);
        begin("being brought up to date", "it asks for news", () -> {
            try {
                said(helper.ask("news", NEWS));
                var names = chosen(all);
                if (names.isEmpty()) { keep(leftOut(), false); return; }
                if (!all) {
                    upgrade(names);
                } else {
                    // With the kernel and the drivers among them, the cards are kept from new work first, and what runs is given its notice.
                    // What a program asked is looked at once more, at the moment that it would end something: the news took minutes.
                    var still = machine.quiet(program);
                    if (still.isEmpty()) { keep("nothing was done: " + BUSY, false); return; }
                    try {
                        pause(still.getAsLong());
                        upgrade(names);
                    } finally {
                        machine.released();
                    }
                }
                keep(names.size() + (names.size() == 1 ? " was" : " were") + " brought up to date; " + leftOut(), false);
            } catch (IOException | IllegalArgumentException e) {
                keep("it failed: " + e.getMessage(), false);
            }
        });
        return "begun. How it went is said with this machine's updates";
    }

    /** The names go to the helper some at a time. It brings them up to date, with what they need, and takes nothing away. */
    private void upgrade(List<String> names) throws IOException {
        keep(names.size() + (names.size() == 1 ? " is" : " are") + " being brought up to date", true); // not to be read as done
        for (int i = 0; i < names.size(); i += AT_ONCE) said(helper.ask("upgrade " + String.join(" ", names.subList(i, Math.min(names.size(), i + AT_ONCE))), UPGRADE));
    }

    private String restart(boolean program) {
        if (program && !machine.idle()) throw new IllegalArgumentException(BUSY);
        begin("about to start again", "it is about to start again", () -> {
            try {
                var still = machine.quiet(program); // for a program, only if the machine is still nobody's
                if (still.isEmpty()) { keep("nothing was done: " + BUSY, false); return; }
                keep("it starts again" + (still.getAsLong() < 0 ? "" : ", when somebody's work has had its " + still.getAsLong() + " seconds"), true);
                pause(still.getAsLong());
                keep("it was told to start again", false); // written first: after this it may not get to write anything
                said(helper.ask("restart", Duration.ofMinutes(1)));
                // It goes down now, and this ends with it. Where it is still up after two minutes it did not, and its cards are not kept back for that.
                pause(115);
                machine.released();
                keep("it was told to start again, and did not go down", false);
            } catch (IOException | IllegalArgumentException e) {
                machine.released();
                keep("it could not be started again: " + e.getMessage(), false);
            }
        });
        return "begun. It goes down, and is back in the house when it has started";
    }

    private void pause(long seconds) {
        if (seconds < 0) return;
        try { Thread.sleep((seconds + 5) * second); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void said(String answer) throws IOException {
        if (!answer.equals("ok")) throw new IOException(answer.startsWith("no: ") ? answer.substring(4) : "the helper did not answer");
    }

    private Updates look(List<String> names) throws IOException {
        var command = new ArrayList<>(List.of("apt-get", "-s", "-y", "-o", "Debug::NoLocking=true"));
        if (names.isEmpty()) command.addAll(List.of("upgrade", "--with-new-pkgs")); else { command.addAll(List.of("install", "--only-upgrade")); command.addAll(names); }
        return Updates.read(machine.pretended(command));
    }

    /**
     * Which of what waits is brought up to date now: only what is on the machine already. Nothing that would take
     * something away; and without {@code all}, nothing serious and nothing that would bring something serious with
     * it, new or old. What cannot be told apart from those is left, and so is everything, rather than one of them by
     * mistake.
     */
    private List<String> chosen(boolean all) throws IOException {
        var names = look(List.of()).there(all);
        if (names.isEmpty() || harmless(look(names), all)) return names;
        var alone = new ArrayList<String>();
        for (var name : names) if (harmless(look(List.of(name)), all)) alone.add(name);
        if (!alone.isEmpty() && !harmless(look(alone), all)) throw new IOException("what waits cannot be told from " + (all ? "what would take something away" : "the kernel, the drivers and their like") + ", so nothing was done");
        return alone;
    }

    /** Whether bringing these up to date takes nothing away and, without {@code all}, brings nothing serious. */
    private static boolean harmless(Updates u, boolean all) { return u.goes().isEmpty() && (all || u.serious().isEmpty()); }

    private String leftOut() {
        try {
            var left = look(List.of());
            return (left.usual().isEmpty() ? "nothing else waits" : left.usual().size() + " still wait")
                + (left.serious().isEmpty() ? "" : "; left out, because somebody should be there for them: " + left.serious().size())
                + (machine.restartDue() ? "; a restart is due" : "");
        } catch (IOException e) {
            return "what still waits cannot be looked at";
        }
    }

    private synchronized void keep(String said, boolean underway) {
        try {
            Home.replace(file, LocalSocket.JSON.writeValueAsBytes(LocalSocket.JSON.createObjectNode().put("at", now.get().toString()).put("said", said).put("underway", underway)));
        } catch (IOException e) { /* then it is not known afterwards, and done all the same */ }
    }

    /** What became of the last time that it was asked: a line for whoever looks at this machine's updates; empty when it never was. */
    synchronized String last() {
        try {
            if (!Files.exists(file)) return "";
            var o = (ObjectNode) LocalSocket.JSON.readTree(Files.readAllBytes(file));
            var ago = Duration.between(Instant.parse(o.path("at").asText()), now.get());
            var u = UNDERWAY.get(file);
            boolean alive = u != null && u.thread().isAlive();
            // Something that was underway when the service stopped, or the machine, is not underway any more.
            if (o.path("underway").asBoolean() && !alive) return "asked by the house " + Hand.span(ago) + " ago: it is not known how that ended";
            return "asked by the house " + (ago.toMinutes() < 1 ? "just now" : Hand.span(ago) + " ago") + ": " + o.path("said").asText();
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }
}
