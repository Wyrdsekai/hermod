package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;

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
 * How long each person's room ran on this machine, day by day, and how much of that with a card in it. Seconds, and
 * nothing of what ran in a room. What is older than three months goes, as with the door's own ledger.
 *
 * <p>It is what the machine saw: a room is looked at every few seconds, and what it ran while this program was not
 * there to look is not counted.</p>
 */
final class RoomsRan {

    static final Duration KEPT = Duration.ofDays(92);
    /** Written down no more often than this: it changes with every look. */
    private static final Duration WRITES_EVERY = Duration.ofMinutes(1);

    /** @param seconds how long it ran that day; @param withCard how much of that with a card of the machine in it */
    record Total(String person, LocalDate day, long seconds, long withCard) {}

    private final Path file;
    /** By day, then by person: seconds, and seconds with a card. */
    private final TreeMap<String, TreeMap<String, long[]>> days = new TreeMap<>();
    private Instant written = Instant.EPOCH;
    private boolean changed;

    RoomsRan(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            var all = LocalSocket.JSON.readTree(Files.readAllBytes(file));
            all.fields().forEachRemaining(d -> {
                LocalDate.parse(d.getKey());
                d.getValue().fields().forEachRemaining(p -> days.computeIfAbsent(d.getKey(), x -> new TreeMap<>()).put(p.getKey(), new long[]{p.getValue().path("seconds").asLong(), p.getValue().path("card").asLong()}));
            });
        } catch (IOException | RuntimeException e) {
            days.clear(); // a count that cannot be read is begun anew; nobody loses a room for it
        }
    }

    synchronized void add(LocalDate day, String person, long seconds, boolean withCard) {
        if (seconds <= 0) return;
        var n = days.computeIfAbsent(day.toString(), d -> new TreeMap<>()).computeIfAbsent(person, p -> new long[2]);
        n[0] += seconds;
        if (withCard) n[1] += seconds;
        changed = true;
    }

    synchronized List<Total> since(LocalDate first) {
        var out = new ArrayList<Total>();
        days.tailMap(first.toString(), true).forEach((day, people) -> people.forEach((person, n) -> out.add(new Total(person, LocalDate.parse(day), n[0], n[1]))));
        return out;
    }

    /** Write it down if it changed and was not written just now, or at once. */
    synchronized void keep(Instant now, LocalDate today, boolean atOnce) throws IOException {
        days.headMap(today.minusDays(KEPT.toDays()).toString(), false).clear();
        if (!changed || !atOnce && Duration.between(written, now).compareTo(WRITES_EVERY) < 0) return;
        ObjectNode all = LocalSocket.JSON.createObjectNode();
        days.forEach((day, people) -> { var d = all.putObject(day); people.forEach((person, n) -> d.putObject(person).put("seconds", n[0]).put("card", n[1])); });
        KeyFile.replacePrivate(file, LocalSocket.JSON.writeValueAsBytes(all));
        written = now;
        changed = false;
    }
}
