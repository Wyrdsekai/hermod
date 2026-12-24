package org.wyrdsekai.hermod;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * What a machine writes down about the requests it was sent: who, which kind of offer, how much, yes or no. Never what
 * was asked, never a model's name, never a word the asker chose. Each machine keeps its own.
 */
public interface DoorLedger {

    /**
     * One request.
     *
     * @param at        when it was decided
     * @param day       the day it is counted for, in the house's time, see {@link Allowance#day}
     * @param personId  who signed it; empty when that was not proven
     * @param machineId the machine that signed it; empty when that was not proven
     * @param grantId   what it counts against, see {@link Allowance#account}; empty when it was refused, or when the offer is
     *                  their own
     * @param viaId     the same for the grant to manage under which that one was given; empty when the owner gave it
     * @param offerId   the offer, when it is one of ours; empty otherwise
     * @param kind      the kind of that offer; empty otherwise
     * @param tokens    the most it may use; in a line that settles, what it used more or less than that
     * @param admitted  whether it was taken
     * @param why       the reason in one word
     */
    record Line(Instant at, LocalDate day, String personId, String machineId, String grantId, String viaId, String offerId, String kind,
                long tokens, boolean admitted, AdmissionGate.Why why) {}

    /**
     * Write a line. Called before an admitted request runs.
     *
     * @param line the line
     */
    void write(Line line);

    /**
     * The tokens admitted under one grant that are counted for a day.
     *
     * @param grantId  the grant
     * @param personId only what this person asked; empty for everybody it is for
     * @param day      the day
     * @return the sum of what those requests were allowed to use
     */
    long tokensUnder(String grantId, String personId, LocalDate day);

    /**
     * The tokens counted for a day under everything that was given by virtue of one grant to manage.
     *
     * @param viaId the grant to manage
     * @param day   the day
     * @return the sum of what those requests were allowed to use
     */
    long tokensVia(String viaId, LocalDate day);

    /**
     * Everything that was admitted under a grant, in sums.
     *
     * @param from the first day
     * @return one sum for each grant, person and day; with nothing said of what runs
     */
    List<Used.Sum> sums(LocalDate from);

    /** Keeps three days of admitted requests in memory, because a day can last until the end of the next, and the last thousand refusals. */
    final class InMemory implements DoorLedger {

        private static final Duration KEPT = Duration.ofDays(3);
        private static final int REFUSALS = 1000;
        private final Deque<Line> admitted = new ArrayDeque<>();
        private final Deque<Line> refused = new ArrayDeque<>();

        /** An empty ledger. */
        public InMemory() {}

        @Override
        public synchronized void write(Line line) {
            if (line.admitted()) {
                admitted.addLast(line);
                while (admitted.peekFirst().at().isBefore(line.at().minus(KEPT))) admitted.removeFirst();
            } else {
                refused.addLast(line);
                if (refused.size() > REFUSALS) refused.removeFirst();
            }
        }

        @Override
        public synchronized long tokensUnder(String grantId, String personId, LocalDate day) {
            return sum(l -> l.grantId().equals(grantId) && (personId.isEmpty() || l.personId().equals(personId)), day);
        }

        @Override
        public synchronized long tokensVia(String viaId, LocalDate day) { return sum(l -> l.viaId().equals(viaId), day); }

        @Override
        public synchronized List<Used.Sum> sums(LocalDate from) {
            record Key(String account, String via, String person, LocalDate day) {}
            var all = new java.util.LinkedHashMap<Key, Long>();
            for (var l : admitted) if (!l.grantId().isEmpty() && l.day() != null && !l.day().isBefore(from)) all.merge(new Key(l.grantId(), l.viaId(), l.personId(), l.day()), l.tokens(), Long::sum);
            return all.entrySet().stream().map(e -> new Used.Sum(e.getKey().account(), e.getKey().via(), e.getKey().person(), e.getKey().day(), Math.max(0, e.getValue()), 0)).toList();
        }

        private long sum(java.util.function.Predicate<Line> which, LocalDate day) {
            return admitted.stream().filter(l -> day.equals(l.day()) && which.test(l)).mapToLong(Line::tokens).sum();
        }

        /**
         * What was written and is still kept.
         *
         * @return admitted requests, then refusals, each oldest first
         */
        public synchronized List<Line> lines() {
            var all = new java.util.ArrayList<>(admitted);
            all.addAll(refused);
            return all;
        }
    }
}
