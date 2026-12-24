package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The programs of others that this one starts. Each is held to the line of versions that this was written against
 * and tried with: another one may read its settings differently, or mean something else by the same words, and what
 * breaks then breaks without saying so. A newer one is taken on purpose: its number is changed where it is fetched
 * and here, and the tests that use the real program are run ({@code scripts/check-parts.sh} says when there is one).
 */
final class Parts {

    private Parts() {}

    /**
     * Ask a program which version it is, and refuse another line than the one that was tried.
     *
     * @param program where it is
     * @param begins  how what it says of itself has to begin, such as {@code "restic 0.20."}
     * @param fetch   what brings the right one, said to whoever reads the refusal
     * @param words   what it is asked with, such as {@code "version"}
     * @return what it says of itself, its first line
     * @throws IOException if it is another, or does not say
     */
    static String heldTo(Path program, String begins, String fetch, String... words) throws IOException {
        var command = new ArrayList<String>();
        command.add(program.toString());
        command.addAll(List.of(words));
        var p = new ProcessBuilder(command).redirectErrorStream(true).start();
        p.getOutputStream().close();
        String said;
        try (var in = p.getInputStream()) {
            said = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try {
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException(program + " does not say which version it is"); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            throw new IOException("interrupted");
        }
        var first = said.lines().findFirst().orElse("nothing").strip();
        if (!first.startsWith(begins)) throw new IOException("this was made for " + begins.strip() + "x and tried with it, and " + program + " says of itself: " + first + ". " + fetch);
        return first;
    }
}
