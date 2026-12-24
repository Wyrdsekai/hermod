package org.wyrdsekai.hermod;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Chooses by kind, then by what it is, then by where the private data lives: the work travels to the data, never the
 * other way. An offer that is busy or coming back is not asked. Of
 * what is left, free comes before lent, and those that are alike are asked in no fixed order, so that they share the work.
 */
public final class DefaultRouter implements Router {

    private final OfferTable table;
    private final Clock clock;
    private final Predicate<OfferTable.Listed> allowed;

    /**
     * A router over what one machine has heard.
     *
     * @param table what it has heard
     * @param clock its clock
     */
    public DefaultRouter(OfferTable table, Clock clock) { this(table, clock, l -> true); }

    /**
     * A router that does not ask where the answer is known to be no. The machine that is asked decides all the same.
     *
     * @param table   what it has heard
     * @param clock   its clock
     * @param allowed whether whoever asks may use an offer, as far as this machine knows
     */
    public DefaultRouter(OfferTable table, Clock clock, Predicate<OfferTable.Listed> allowed) {
        this.table = table;
        this.clock = clock;
        this.allowed = allowed;
    }

    @Override
    public List<OfferTable.Listed> candidates(Task t) {
        var all = new ArrayList<>(table.snapshot(clock.instant()));
        Collections.shuffle(all);
        return all.stream()
            .filter(l -> l.offer().kind().equals(t.kind()))
            .filter(l -> t.what().isEmpty() || l.offer().what().equals(t.what()))
            .filter(l -> !t.touchesPrivateData() || l.offer().residency().contains(t.dataDomain()))
            .filter(l -> l.offer().state().takesRequests())
            .filter(allowed)
            .sorted(Comparator.comparing((OfferTable.Listed l) -> l.offer().state()))
            .toList();
    }

    @Override
    public Optional<OfferTable.Listed> place(Task t, List<OfferTable.Listed> remaining) {
        return remaining.isEmpty() ? Optional.empty() : Optional.of(remaining.get(0));
    }
}
