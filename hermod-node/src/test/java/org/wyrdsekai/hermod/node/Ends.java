package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * What a program that a test started says, and that it ends: no test waits for one without a limit. Read by itself, the
 * output of a program that hangs is waited for until somebody comes by, and a limit on the program's own end comes too
 * late, because it is looked at only after. Where the time is over, the program is stopped with everything that it
 * started, and the test fails with what it waited for.
 */
final class Ends {

    private Ends() {}

    /** All that it says at its output, once it has ended; within so many seconds, or the test fails. */
    static String said(Process p, int seconds) throws Exception {
        var what = p.info().commandLine().orElse("a program that has ended already");
        var reads = CompletableFuture.supplyAsync(() -> {
            try { return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8); } catch (IOException closed) { return ""; }
        }, r -> Thread.ofVirtual().start(r));
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        try {
            var said = reads.get(seconds, TimeUnit.SECONDS);
            if (p.waitFor(Math.max(1, until - System.nanoTime()), TimeUnit.NANOSECONDS)) return said;
        } catch (TimeoutException tooLong) { /* the same */ }
        stop(p);
        throw new AssertionError("waited " + seconds + " seconds for this to end, and stopped it: " + what);
    }

    /** Give it this to read, and then its end; not waited for, because one that hangs reads nothing. */
    static void fed(Process p, byte[] what) {
        Thread.ofVirtual().start(() -> { try (var to = p.getOutputStream()) { to.write(what); } catch (IOException e) { /* it had read all that it reads */ } });
    }

    /** With what it ended, within so many seconds. */
    static int code(Process p, int seconds) throws Exception {
        said(p, seconds);
        return p.exitValue();
    }

    /** It, and everything that it started. */
    static void stop(Process p) throws InterruptedException {
        var all = p.descendants().toList(); // taken first: what lost its parent is found by nobody
        p.destroyForcibly();
        all.forEach(ProcessHandle::destroyForcibly);
        p.waitFor(5, TimeUnit.SECONDS);
    }
}
