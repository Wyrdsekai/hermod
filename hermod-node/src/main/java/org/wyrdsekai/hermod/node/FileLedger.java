package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.wyrdsekai.hermod.DoorLedger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

/**
 * A door's ledger in a file, one line of JSON for each request. The last three days are read back at the start, so that
 * a restart gives nobody a second helping of today's tokens.
 *
 * <p>When a line cannot be written, the gate refuses the request. Of refusals, a thousand an hour are
 * written, and of those that anybody can cause, with things they made up or copied, a hundred. The rest are left out:
 * they cost nothing to send, and must not fill the disk.</p>
 *
 * <p>One program at a time: a second door beside the first would let everything in twice.</p>
 */
public final class FileLedger implements DoorLedger, AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private static final Duration KEPT = Duration.ofDays(92);

    private final Path file;
    private final InMemory recent = new InMemory();
    private Instant hour = Instant.EPOCH;
    private int refusals;
    private int strangers;
    private FileChannel lock;

    private FileLedger(Path file) { this.file = file; }

    /**
     * Open a ledger, or start one.
     *
     * @param file the file
     * @param now  the current time
     * @return the ledger
     * @throws IOException if it cannot be read or made, or if another program has it open
     */
    public static FileLedger open(Path file, Instant now) throws IOException {
        var ledger = new FileLedger(file);
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        ledger.lock = FileChannel.open(file.resolveSibling(file.getFileName() + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (ledger.lock.tryLock() == null) throw new OverlappingFileLockException();
        } catch (OverlappingFileLockException e) {
            ledger.lock.close();
            throw new IOException("another program is lending from " + file.toAbsolutePath().getParent());
        }
        if (!Files.exists(file)) {
            if (Files.getFileStore(file.toAbsolutePath().getParent()).supportsFileAttributeView("posix")) {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(file);
            }
            return ledger;
        }
        ledger.trim(now);
        try (var lines = Files.lines(file)) {
            for (var text : (Iterable<String>) lines::iterator) {
                var line = read(text);
                if (line != null && !line.at().isBefore(now.minus(Duration.ofDays(3)))) ledger.recent.write(line);
            }
        }
        return ledger;
    }

    /** Three months of it are kept, and what is older goes. Called at the start and once a day. */
    synchronized void trim(Instant now) throws IOException {
        var from = now.minus(KEPT);
        var kept = new java.io.ByteArrayOutputStream();
        boolean old = false;
        try (var lines = Files.lines(file)) {
            for (var text : (Iterable<String>) lines::iterator) {
                var l = read(text);
                if (l == null || l.at().isBefore(from)) { old = true; continue; }
                kept.writeBytes((text + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }
        if (old) Home.replace(file, kept.toByteArray());
    }

    /** Whether this program can read such lines at all. A line that was cut short is no matter, as when it is read in earnest. */
    static void readable(Path file) throws IOException {
        if (!Files.exists(file)) return;
        try (var lines = Files.lines(file)) {
            for (var text : (Iterable<String>) lines::iterator) {
                try { JSON.readValue(text, Line.class); }
                catch (com.fasterxml.jackson.databind.exc.InvalidDefinitionException e) { throw e; } // it is the program that lacks something
                catch (com.fasterxml.jackson.core.JacksonException e) { /* this line, and not the others */ }
            }
        }
    }

    private static Line read(String text) {
        try { return JSON.readValue(text, Line.class); } catch (com.fasterxml.jackson.core.JacksonException e) { return null; } // cut short when the machine lost power
    }

    /**
     * What somebody used here on a day, of one kind.
     *
     * @param requests how many requests were taken
     * @param tokens   what they used; nothing for what is not counted in tokens
     */
    record Total(String personId, String kind, LocalDate day, long requests, long tokens) {}

    /** Who used how much since a day. What it was, is written down nowhere. */
    synchronized java.util.List<Total> totals(LocalDate from) throws IOException {
        record Key(String person, String kind, LocalDate day) {}
        var all = new java.util.LinkedHashMap<Key, long[]>();
        try (var lines = Files.lines(file)) {
            for (var text : (Iterable<String>) lines::iterator) {
                var l = read(text);
                if (l == null || !l.admitted() || l.day() == null || l.day().isBefore(from) || l.personId().isEmpty()) continue;
                var t = all.computeIfAbsent(new Key(l.personId(), l.kind(), l.day()), k -> new long[2]);
                if (l.why() != org.wyrdsekai.hermod.AdmissionGate.Why.SETTLED) t[0]++;
                t[1] += l.tokens();
            }
        }
        return all.entrySet().stream().map(e -> new Total(e.getKey().person(), e.getKey().kind(), e.getKey().day(), e.getValue()[0], Math.max(0, e.getValue()[1]))).toList();
    }

    /** Let another program have it. */
    @Override
    public void close() throws IOException { lock.close(); }

    @Override
    public synchronized void write(Line line) {
        if (!line.admitted()) {
            if (line.at().isAfter(hour.plus(Duration.ofHours(1)))) {
                hour = line.at();
                refusals = 0;
                strangers = 0;
            }
            if (line.why().anybodyCanCause() ? ++strangers > 100 : ++refusals > 1000) return;
        }
        try {
            Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        recent.write(line);
    }

    @Override
    public long tokensUnder(String grantId, String personId, LocalDate day) { return recent.tokensUnder(grantId, personId, day); }

    @Override
    public java.util.List<org.wyrdsekai.hermod.Used.Sum> sums(LocalDate from) { return recent.sums(from); }

    @Override
    public long tokensVia(String viaId, LocalDate day) { return recent.tokensVia(viaId, day); }
}
