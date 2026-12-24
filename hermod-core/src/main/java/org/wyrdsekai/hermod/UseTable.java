package org.wyrdsekai.hermod;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** What the other machines have told of what they lent. The last word of each is kept, also when that machine is off. */
public final class UseTable implements Elsewhere {

    private static final Duration KEPT = Duration.ofDays(3);

    private final HouseList list;
    private final String machineId;
    private final Clock clock;
    private final Predicate<String> isThere;
    private final BooleanSupplier cutOff;
    private final Map<String, Used> last = new HashMap<>();

    /**
     * An empty table.
     *
     * @param list      the house list
     * @param machineId this machine, whose own use is not counted here
     * @param clock     this machine's clock
     * @param isThere   whether a machine is there now: what runs on one that is away does not run any more
     * @param cutOff    whether this machine hears none of the others
     */
    public UseTable(HouseList list, String machineId, Clock clock, Predicate<String> isThere, BooleanSupplier cutOff) {
        this.list = list;
        this.machineId = machineId;
        this.clock = clock;
        this.isThere = isThere;
        this.cutOff = cutOff;
    }

    /**
     * Take in what a machine told.
     *
     * @param u what was heard
     * @return whether it was believed
     */
    public synchronized boolean hear(Used u) {
        var now = clock.instant();
        if (u.version() != Protocol.VERSION || !u.houseId().equals(list.houseId()) || u.machineId().equals(machineId)) return false;
        var m = list.machine(u.machineId(), now);
        if (!m.good() || !m.body().shares() || !Keys.verify(m.body().key(), u.signedBytes(), u.signature())) return false;
        if (u.signedAt().isAfter(now.plus(Protocol.ANNOUNCEMENT_SLACK)) || u.signedAt().isBefore(now.minus(KEPT))) return false;
        var before = last.get(u.machineId());
        if (before != null && !u.signedAt().isAfter(before.signedAt())) return false;
        last.put(u.machineId(), u);
        return true;
    }

    /** The sums of all machines of one owner that count now. One that somebody brought has no say in what the house gives. */
    private Stream<Used.Sum> sums(String ownerId, boolean onlyThere) {
        var now = clock.instant();
        last.values().removeIf(u -> u.signedAt().isBefore(now.minus(KEPT)));
        return last.values().stream().filter(u -> {
            var m = list.machine(u.machineId(), now);
            return m.good() && m.body().ownerId().equals(ownerId) && (!onlyThere || isThere.test(u.machineId()));
        }).flatMap(u -> u.sums().stream());
    }

    @Override
    public synchronized long tokens(String account, String personId, LocalDate day, String ownerId) {
        return sums(ownerId, false).filter(s -> s.account().equals(account) && s.day().equals(day) && (personId.isEmpty() || s.personId().equals(personId))).mapToLong(Used.Sum::tokens).sum();
    }

    @Override
    public synchronized long tokensVia(String account, LocalDate day, String ownerId) {
        return sums(ownerId, false).filter(s -> s.viaAccount().equals(account) && s.day().equals(day)).mapToLong(Used.Sum::tokens).sum();
    }

    @Override
    public synchronized long running(String account, String personId, String ownerId) {
        return sums(ownerId, true).filter(s -> s.account().equals(account) && (personId.isEmpty() || s.personId().equals(personId))).mapToLong(Used.Sum::running).sum();
    }

    @Override
    public synchronized long runningVia(String account, String ownerId) {
        return sums(ownerId, true).filter(s -> s.viaAccount().equals(account)).mapToLong(Used.Sum::running).sum();
    }

    @Override
    public boolean isCutOff() { return cutOff.getAsBoolean(); }
}
