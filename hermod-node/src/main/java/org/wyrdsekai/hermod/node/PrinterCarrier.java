package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Lends a printer: a queue of this machine's own printing system, which prints for any account of the machine, the
 * service's too. So it needs no helper as root and nobody's session. For each loan a socat listens in a folder of the
 * loan's own, and hands each connection to {@code carry.sh print}, which takes one document and gives it to that queue.
 */
final class PrinterCarrier extends StreamCarrier {

    /** So many documents of one loan at once; the next one waits. */
    static final int AT_ONCE = 4;
    static final String WHICH_QUEUE = "say which printer by the name of its queue, as lpstat -p shows it: letters, digits, dashes and underscores, 64 at most";

    private record At(Path folder, Process listens) {}

    private final Path under;
    private final Supplier<Path> carry;
    private final Supplier<Pipes> pipes;
    /** By the name of the device: a device is lent once at a time. */
    private final Map<String, At> lent = new ConcurrentHashMap<>();

    /**
     * @param under where each loan has its folder while it lasts, for the service alone
     * @param carry the script that prints what arrives
     */
    PrinterCarrier(Path under, Supplier<Path> carry, Supplier<Pipes> pipes, Supplier<LetIn> letIn) {
        super(letIn);
        this.under = under;
        this.carry = carry;
        this.pipes = pipes;
        Devices.clear(under); // what was sent in a loan that ended with the service is nobody's to keep
    }

    static boolean isQueue(String which) { return which != null && which.matches("[A-Za-z0-9_-]{1,64}"); }

    @Override
    public Lent lend(Home.SharedDevice device) throws IOException {
        if (!isQueue(device.which())) throw new IllegalArgumentException(WHICH_QUEUE);
        takeBack(device);
        Files.createDirectories(under);
        var folder = Files.createTempDirectory(under, "loan"); // for its owner only, like every temporary directory
        var in = folder.resolve("in");
        try {
            var listens = pipes.get().listen(in, AT_ONCE, List.of("/bin/sh", carry.get().toString(), "print", device.which(), folder.toString()), folder.resolve("log"));
            lent.put(device.name(), new At(folder, listens));
            if (!LetIn.listens(in, listens)) throw new IOException("what takes a document for the printer did not start");
        } catch (IOException | RuntimeException e) {
            if (lent.containsKey(device.name())) takeBack(device); else gone(folder);
            throw e;
        }
        return Lent.atSocket(in, false, Map.of(TAKES, KINDS.get("printer")));
    }

    /** One line for each document that the queue took, which {@code carry.sh} added to a file; the line says nothing. */
    @Override
    public long documents(Home.SharedDevice device) {
        var at = lent.get(device.name());
        try {
            return at == null || !Files.exists(at.folder().resolve("count")) ? 0 : Files.size(at.folder().resolve("count"));
        } catch (IOException e) {
            return 0;
        }
    }

    @Override
    public void takeBack(Home.SharedDevice device) {
        var at = lent.remove(device.name());
        if (at == null) return;
        Pipes.stop(at.listens());
        gone(at.folder());
    }

    private static void gone(Path folder) {
        Devices.clear(folder);
        try { Files.deleteIfExists(folder); } catch (IOException left) { /* it goes with the next start of the service */ }
    }
}
