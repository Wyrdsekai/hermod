package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * For how long each person had devices of this machine, day by day and by the sort of device, and how many documents
 * they printed. Seconds and numbers: neither a device's name, nor where it was used, nor anything of what was sent.
 * What is older than three months goes, as with rooms ({@link RoomsRan}).
 */
final class DevicesRan {

    static final Duration KEPT = Duration.ofDays(92);
    /** While a loan lasts it is written down no more often than this: it changes with every look. */
    private static final Duration WRITES_EVERY = Duration.ofMinutes(1);

    /** @param seconds how long they had devices of that sort that day; @param documents how many they printed; @param owner whose it was, of a camera or a microphone; else empty */
    record Total(String person, LocalDate day, String sort, long seconds, long documents, String owner) {
        /** Of a device of the house. */
        Total(String person, LocalDate day, String sort, long seconds, long documents) { this(person, day, sort, seconds, documents, ""); }
    }

    private final Path file;
    /** By day, then by person, then by sort: seconds, and documents. */
    private final TreeMap<String, TreeMap<String, TreeMap<String, long[]>>> days = new TreeMap<>();
    private Instant written = Instant.EPOCH;
    private boolean changed;

    DevicesRan(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            for (var d : LocalSocket.JSON.readTree(Files.readAllBytes(file)).properties()) {
                LocalDate.parse(d.getKey());
                for (var p : d.getValue().properties()) for (var s : p.getValue().properties()) {
                    // A sort that this version does not know is one of a newer: it is kept as it is, and loses nobody the rest.
                    if (!s.getKey().matches("[a-z]{1,16}( [0-9a-f]{64})?")) continue;
                    of(d.getKey(), p.getKey(), s.getKey())[0] = s.getValue().path("seconds").asLong();
                    of(d.getKey(), p.getKey(), s.getKey())[1] = s.getValue().path("documents").asLong();
                }
            }
        } catch (IOException | RuntimeException e) {
            days.clear(); // a count that cannot be read is begun anew; nobody loses a device for it
        }
    }

    private long[] of(String day, String person, String sort) {
        return days.computeIfAbsent(day, d -> new TreeMap<>()).computeIfAbsent(person, p -> new TreeMap<>()).computeIfAbsent(sort, s -> new long[2]);
    }

    synchronized void add(LocalDate day, String person, String sort, long seconds, long documents) { add(day, person, sort, "", seconds, documents); }

    /** @param owner whose it is, of a camera or a microphone: they are told for how long who used it, and nobody else is */
    synchronized void add(LocalDate day, String person, String sort, String owner, long seconds, long documents) {
        if (seconds <= 0 && documents <= 0) return;
        var n = of(day.toString(), person, owner.isEmpty() ? sort : sort + " " + owner);
        n[0] += Math.max(0, seconds);
        n[1] += Math.max(0, documents);
        changed = true;
    }

    synchronized List<Total> since(LocalDate first) {
        var out = new ArrayList<Total>();
        days.tailMap(first.toString(), true).forEach((day, people) -> people.forEach((person, sorts) -> sorts.forEach((sort, n) -> out.add(new Total(person, LocalDate.parse(day), sort.split(" ")[0], n[0], n[1], sort.contains(" ") ? sort.substring(sort.indexOf(' ') + 1) : "")))));
        return out;
    }

    /** Write it down if it changed and was not written just now, or at once. */
    synchronized void keep(Instant now, LocalDate today, boolean atOnce) throws IOException {
        days.headMap(today.minusDays(KEPT.toDays()).toString(), false).clear();
        if (!changed || !atOnce && Duration.between(written, now).compareTo(WRITES_EVERY) < 0) return;
        var all = LocalSocket.JSON.createObjectNode();
        days.forEach((day, people) -> {
            var d = all.putObject(day);
            people.forEach((person, sorts) -> {
                var p = d.putObject(person);
                sorts.forEach((sort, n) -> p.putObject(sort).put("seconds", n[0]).put("documents", n[1]));
            });
        });
        KeyFile.replacePrivate(file, LocalSocket.JSON.writeValueAsBytes(all));
        written = now;
        changed = false;
    }
}
