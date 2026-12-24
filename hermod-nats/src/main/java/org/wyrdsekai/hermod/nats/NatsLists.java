package org.wyrdsekai.hermod.nats;

import io.nats.client.Connection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseList.Outcome;
import org.wyrdsekai.hermod.HouseRecord;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Keeps the copies of the house list alike, over NATS. Two that meet tell each other what they have, and each gives the
 * other what it lacks. What is new is told to everybody at once, so that a revocation does not wait for a meeting.
 */
public final class NatsLists {

    private static final Logger log = LoggerFactory.getLogger(NatsLists.class);
    /** How many bytes of records go in one message. A NATS message is at most a million, and the marks need room too. */
    private static final int AT_A_TIME = 400_000;
    private static final int ROUNDS = 200;

    private final Connection nats;
    private final HouseList list;
    private final String machineId;
    private final Clock clock;
    private final Duration patience;
    private final Runnable changed;
    private final Consumer<String> behind;

    /**
     * One copy of the list.
     *
     * @param nats      an open connection
     * @param list      this machine's copy
     * @param machineId this machine
     * @param clock     this machine's clock
     * @param patience  how long to wait for the other
     * @param changed   run when the list took something in, so that it can be kept
     * @param behind    told of a machine that has something which this copy could not take in by itself: a meeting with it
     *                  will help. Runs on the thread that hears the others, so it must not meet there and then.
     */
    public NatsLists(Connection nats, HouseList list, String machineId, Clock clock, Duration patience, Runnable changed, Consumer<String> behind) {
        this.nats = nats;
        this.list = list;
        this.machineId = machineId;
        this.clock = clock;
        this.patience = patience;
        this.changed = changed;
        this.behind = behind;
    }

    /** Answer others that want to compare, and hear what is new. */
    public void serve() {
        nats.createDispatcher(msg -> {
            if (msg.getReplyTo() == null) return;
            try {
                var theirs = ListWire.decode(msg.getData());
                take(theirs.give());
                nats.publish(msg.getReplyTo(), ListWire.encode(say(new HashSet<>(theirs.have()), Set.of())));
            } catch (IOException | RuntimeException e) {
                log.debug("hermod: an exchange about the house list was dropped: {}", e.getMessage());
            }
        }).subscribe(ListWire.listSubject(list.houseId(), machineId));
        nats.createDispatcher(msg -> {
            var from = msg.getSubject().substring(msg.getSubject().lastIndexOf('.') + 1);
            if (from.equals(machineId)) return;
            try {
                if (take(ListWire.decode(msg.getData()).give())) behind.accept(from);
            } catch (IOException | RuntimeException e) {
                log.debug("hermod: news that cannot be read was dropped: {}", e.getMessage());
            }
        }).subscribe(ListWire.newsSubject(list.houseId(), "*"));
    }

    /**
     * Tell everybody what is new. Whoever does not hear it gets it at the next meeting.
     *
     * @param records what was added here
     */
    public void tell(List<HouseRecord> records) {
        try {
            for (int i = 0; i < records.size(); i += 50) {
                nats.publish(ListWire.newsSubject(list.houseId(), machineId), ListWire.encode(new ListWire.Say(List.of(), records.subList(i, Math.min(records.size(), i + 50)), false)));
            }
        } catch (IOException | IllegalStateException e) {
            log.debug("hermod: the news could not be told: {}", e.getMessage());
        }
    }

    /**
     * Meet another machine: afterwards both have what either had, as far as each may take it.
     *
     * @param otherId the other machine
     * @return whether it answered
     * @throws InterruptedException if this thread is interrupted while it waits
     */
    public boolean meet(String otherId) throws InterruptedException {
        var theirs = Set.<String>of();
        var passed = new HashSet<String>(); // what has been sent either way, taken or not, so that it is not sent again
        boolean first = true;
        for (int round = 0; round < ROUNDS; round++) {
            try {
                var mine = first ? new ListWire.Say(marks(passed), List.of(), false) : say(theirs, passed);
                mine.give().forEach(r -> passed.add(markOf(r)));
                var answer = nats.request(ListWire.listSubject(list.houseId(), otherId), ListWire.encode(mine), patience);
                if (answer == null) return false;
                var say = ListWire.decode(answer.getData());
                say.give().forEach(r -> passed.add(markOf(r)));
                take(say.give());
                theirs = new HashSet<>(say.have());
                if (!first && !mine.more() && !say.more()) return true;
                if (first && !say.more() && say(theirs, passed).give().isEmpty()) return true;
                first = false;
            } catch (IOException | IllegalStateException | IllegalArgumentException e) {
                log.debug("hermod: no meeting with {}: {}", otherId, e.getMessage());
                return false;
            }
        }
        return true;
    }

    /** What this copy has, and what of it the other lacks, as much as goes in one message. */
    private ListWire.Say say(Set<String> theirs, Set<String> passed) throws IOException {
        var give = new ArrayList<HouseRecord>();
        int size = 0;
        boolean more = false;
        for (var r : list.lacking(Map.of(), clock.instant())) {
            if (theirs.contains(markOf(r)) || passed.contains(markOf(r))) continue;
            size += RecordWire.encode(List.of(r)).length;
            if (size > AT_A_TIME && !give.isEmpty()) { more = true; break; }
            give.add(r);
        }
        return new ListWire.Say(marks(passed), give, more);
    }

    private List<String> marks(Set<String> passed) {
        var all = new HashSet<>(passed);
        list.digest(clock.instant()).values().forEach(m -> all.add(m.substring(0, ListWire.MARK)));
        return List.copyOf(all);
    }

    private static String markOf(HouseRecord r) { return r.mark().substring(0, ListWire.MARK); }

    /** Take records in. Says whether one was refused that may only lack something which the other machine has. */
    private boolean take(List<HouseRecord> records) {
        boolean kept = false;
        boolean refused = false;
        for (var r : records) {
            var outcome = list.add(r, clock.instant()).outcome();
            kept |= outcome == Outcome.KEPT;
            refused |= outcome == Outcome.REFUSED;
        }
        if (kept) changed.run();
        return refused;
    }
}
