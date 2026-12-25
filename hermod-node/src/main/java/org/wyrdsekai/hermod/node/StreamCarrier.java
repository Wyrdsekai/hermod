package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What a printer, speakers, a screen, a camera and a microphone have in common: a stream goes through the way of the loan.
 * To the first three it is sent: each takes a stream and does one thing with it, and nothing
 * comes back but a word of how it went. So at the borrowing machine nothing is made of what comes through the way. The
 * way waits at a socket, which the person who borrowed reaches and nobody else, and their own command sends into it
 * ({@link Sending}). From a camera and a microphone it comes, and their command receives it at the same socket. With
 * storage and a scanner it goes both ways: their command asks there, and is answered.
 */
abstract class StreamCarrier implements Devices.Carrier {

    /** The sorts that take a stream or give one. */
    static final List<String> SORTS = List.of("printer", "speakers", "screen", "camera", "microphone", "storage", "scanner");
    /** The word by which the borrower is told what the device takes. */
    static final String TAKES = "takes";
    /** And the word by which they are told what it gives. */
    static final String GIVES = "gives";
    /** And the word by which they are told in which way it answers what they ask. */
    static final String ANSWERS = "answers";
    /** What each sort takes, or gives, or how it answers, in this version. */
    static final Map<String, String> KINDS = Map.of("printer", "document", "speakers", "pcm", "screen", "mpegts", "camera", "mpegts", "microphone", "pcm", "storage", "files1", "scanner", "scan1");

    /** By which of the three words that is said of a sort. */
    static String word(String sort) { return Senses.isSense(sort) ? GIVES : WorkCarrier.isWork(sort) ? ANSWERS : TAKES; }

    private final Supplier<LetIn> letIn;

    StreamCarrier(Supplier<LetIn> letIn) { this.letIn = letIn; }

    @Override
    public final void ready(String account) { letIn.get().ready(account); }

    @Override
    public final void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed) throws IOException { borrow(what, socket, told, allowed, ""); }

    /** Whether the kind of stream is one that can be sent is for the command to say that sends it: it may be newer than this service, or older. */
    @Override
    public final void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed, String account) throws IOException {
        var word = word(Devices.sortOf(what));
        if (told.getOrDefault(word, "").isEmpty()) throw new IllegalArgumentException("the machine that lends it did not say what it " + word);
        letIn.get().to(socket, account);
    }

    /** Nothing was made of it here: the way ends, and its socket goes with the loan. */
    @Override
    public final void giveUp(String what, Path socket) {}
}
