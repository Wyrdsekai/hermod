package org.wyrdsekai.hermod.node;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.LocalDoor.Underway;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.node.Home.SharedCard;
import org.wyrdsekai.hermod.node.Home.SharedModels;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The shared cards of this machine and the models on them: what is said of each, and how it is given back. A card is busy
 * when somebody said "mine now" or the house is seen to use it. When that begins while a model on it works for somebody,
 * nothing new is taken, running work has its notice to finish, a model that was loaded for a loan is unloaded, and it is
 * looked at whether the card's memory really came back.
 */
final class Lending {

    private static final Logger log = LoggerFactory.getLogger(Lending.class);
    static final String ALL = "all";
    static final Duration MINE_LASTS = Duration.ofHours(12);
    private static final Duration LOOK = Duration.ofSeconds(5);
    private static final Duration ASK_FOR_MODELS = Duration.ofSeconds(60);
    /** A model that was loaded for a loan and is not asked any more leaves the card as it was found. */
    private static final Duration IDLE = Duration.ofMinutes(10);
    /** A card, and a model, go on working for a moment after the last word. */
    private static final Duration AFTERWARDS = Duration.ofSeconds(15);
    private static final Duration MEMORY_COMES_BACK = Duration.ofSeconds(30);
    private static final long ABOUT = 500;
    /** How long a model server may be on the card that none of ours knows of, before it is taken for somebody else's. */
    private static final Duration ANOTHER = Duration.ofSeconds(20);

    /** A model server on a card. */
    private static final class Runner {
        final SharedModels shared;
        final LlamaSwap server;
        Map<String, Offer> offers = new LinkedHashMap<>();
        Instant asked = Instant.EPOCH;
        boolean answers = true;
        /** Said once, and not every five seconds. */
        boolean disbelieved;
        int loaded;
        /** The models that are in memory only because a loan asked for them. */
        final Set<String> forLoans = new HashSet<>();
        Runner(SharedModels shared) {
            this.shared = shared;
            this.server = new LlamaSwap(shared.url());
        }
    }

    /** A card, with everything that is known of it. */
    private static final class One {
        final SharedCard card;
        final Offer offer;
        final List<Runner> runners;
        /** Somebody's own work or a game, which wants the card; and the house's own use of a model, which can go on beside a loan. */
        final Noticing wanted;
        final Noticing asked = new Noticing(0);
        OfferState state = OfferState.BUSY;
        long used = -1;
        long beforeLoans = -1;
        Instant lastLoan = Instant.EPOCH;
        Instant wantedSince;
        Instant unloadedAt;
        Instant anotherSince;
        One(SharedCard card, Offer offer, List<Runner> runners) {
            this.card = card;
            this.offer = offer;
            this.runners = runners;
            this.wanted = new Noticing(card.idleMegabytes());
        }
        List<Offer> models() { return runners.stream().flatMap(r -> r.offers.values().stream()).toList(); }
        boolean hasLoaded() { return runners.stream().anyMatch(r -> !r.forLoans.isEmpty()); }
    }

    private final Home home;
    private final Cards graphics;
    private final Clock clock;
    private final Map<String, One> shared = new LinkedHashMap<>();
    private final Map<String, Instant> mine;
    /** Until when this machine's cameras and microphones stay off, by the account of whoever said at the machine itself that it is theirs. */
    private final Map<String, Instant> here = new HashMap<>();
    /** After these words that is written down among what else is somebody's. No card has them in its id. */
    private static final String HERE = "said here by ";
    /** Until when the machine keeps its cards back for something that it does itself; nobody's "mine", and gone with a restart. */
    private Instant held;
    private final Map<String, OfferState> said = new HashMap<>();
    private boolean saidMine;
    private Consumer<List<Offer>> offer = all -> { };
    private Supplier<List<Underway>> underway = List::of;
    private Instant looked = Instant.EPOCH;
    private boolean complained;
    private Map<String, Set<String>> keptLoans = Map.of();

    Lending(Home home, Home.Settings settings, Cards graphics, Clock clock) throws IOException {
        this.home = home;
        this.graphics = graphics;
        this.clock = clock;
        this.mine = new HashMap<>(home.mine());
        for (var k : List.copyOf(mine.keySet())) if (k.startsWith(HERE)) here.put(k.substring(HERE.length()), mine.remove(k));
        for (var c : settings.cards()) {
            shared.put(c.id(), new One(c, home.machine().offer(Offer.CARD, c.what(), c.id()), settings.models().stream().filter(m -> m.card().equals(c.id())).map(Runner::new).toList()));
        }
        // What a loan had loaded before this was started anew is still a loan's: a model that is on a card when this
        // begins is otherwise taken for the machine's own, and would stay there when its person wants the card. A card
        // is not lent in the first minute after a start, until it was seen quiet; in that minute these are taken off it.
        var before = home.forLoans();
        for (var o : shared.values()) for (var r : o.runners) r.forLoans.addAll(before.getOrDefault(r.shared.url(), Set.of()));
        keptLoans = written();
    }

    /** What is written down of the models that loans loaded, as it stands now. */
    private Map<String, Set<String>> written() {
        var all = new java.util.TreeMap<String, Set<String>>();
        for (var o : shared.values()) for (var r : o.runners) if (!r.forLoans.isEmpty()) all.put(r.shared.url(), new java.util.TreeSet<>(r.forLoans));
        return all;
    }

    /** Written down when it has changed, and at no other time. */
    private synchronized void keepLoans() {
        var now = written();
        if (now.equals(keptLoans)) return;
        try { home.keepForLoans(now); keptLoans = now; } catch (IOException e) { log.warn("hermod: which models a loan loaded could not be written down, and would not be known after a restart: {}", e.getMessage()); }
    }

    /** Whom to tell what is offered now, and who knows what work is under way. */
    synchronized void attach(Consumer<List<Offer>> offer, Supplier<List<Underway>> underway) {
        this.offer = offer;
        this.underway = underway;
    }

    /** Every offer as it is now. */
    synchronized List<Offer> offers() {
        var out = new ArrayList<Offer>();
        for (var o : shared.values()) {
            out.add(o.offer.in(stateOf(o, o.offer)));
            for (var m : o.models()) out.add(m.in(stateOf(o, m)));
        }
        return out;
    }

    private OfferState stateOf(One o, Offer f) {
        if (o.state != OfferState.FREE) return o.state;
        var running = underway.get().stream().map(Underway::offer).filter(r -> on(o, r)).toList();
        if (f == o.offer) return running.isEmpty() ? OfferState.FREE : OfferState.LENT;
        return isFor(f, running) ? OfferState.FREE : OfferState.LENT;
    }

    private static boolean on(One o, Offer f) { return o.models().stream().anyMatch(m -> m.id().equals(f.id())); }

    /** @param atOnce how many requests its server takes at once */
    private record Place(String card, int atOnce) {}

    /** On which card each model is, by offer id. Replaced whole, and read without a lock. */
    private volatile Map<String, Place> places = Map.of();

    /**
     * Whether one more request can begin: on one card one model at a time, and of that so many requests as its owner said.
     * The door asks this while it decides. It must wait for nothing here, because this asks the door what is under way.
     */
    boolean isFor(Offer f, List<Offer> running) {
        var all = places;
        var p = all.get(f.id());
        if (p == null) return true; // a question to the hand, which takes no card
        var here = running.stream().filter(x -> all.containsKey(x.id()) && all.get(x.id()).card().equals(p.card())).toList();
        return here.size() < p.atOnce() && here.stream().allMatch(x -> x.id().equals(f.id()));
    }

    private void setPlaces() {
        var all = new HashMap<String, Place>();
        for (var o : shared.values()) for (var r : o.runners) for (var m : r.offers.values()) all.put(m.id(), new Place(o.card.id(), r.shared.atOnce()));
        places = Map.copyOf(all);
    }

    private void tell() {
        var now = offers();
        var states = new HashMap<String, OfferState>();
        now.forEach(f -> states.put(f.id(), f.state()));
        boolean all = mineAll();
        if (states.equals(said) && all == saidMine) return; // what else this machine lends goes by "mine" too, also where it has no card
        saidMine = all;
        said.clear();
        said.putAll(states);
        offer.accept(now);
    }

    // ── working for somebody ──

    /** Have a model work for a loan. It is remembered whether it was in memory before: what was not, is taken out again. */
    LlamaSwap.Answer answer(Offer f, Function<LlamaSwap, LlamaSwap.Answer> work) {
        One on = null;
        Runner runner = null;
        synchronized (this) {
            for (var o : shared.values()) for (var r : o.runners) if (r.offers.values().stream().anyMatch(m -> m.id().equals(f.id()))) { on = o; runner = r; }
        }
        if (on == null) return new LlamaSwap.Answer(null, "this machine lends that no more", false);
        try {
            boolean there = runner.server.loaded().containsKey(f.what());
            synchronized (this) {
                if (!there) {
                    if (!on.hasLoaded()) on.beforeLoans = on.used;
                    runner.forLoans.add(f.what());
                    keepLoans();
                }
                on.lastLoan = clock.instant();
                tell();
            }
        } catch (IOException e) {
            return new LlamaSwap.Answer(null, e instanceof Authorities.NotBelieved ? e.getMessage() : "the model server does not answer", false);
        }
        try {
            return work.apply(runner.server);
        } finally {
            synchronized (this) { on.lastLoan = clock.instant(); }
        }
    }

    /** Something began or ended at the door. */
    synchronized void changed() {
        for (var o : shared.values()) if (underway.get().stream().anyMatch(u -> on(o, u.offer()))) o.lastLoan = clock.instant();
        tell();
    }

    // ── looking, every second, and at the cards every five ──

    void look() {
        if (shared.isEmpty()) {
            synchronized (this) { tell(); } // "mine" may have ended by its time
            return;
        }
        boolean again;
        synchronized (this) {
            again = !clock.instant().isBefore(looked.plus(LOOK)) || shared.values().stream().anyMatch(o -> o.state == OfferState.COMING_BACK);
            if (again) looked = clock.instant();
        }
        if (again) see();
        for (var o : List.copyOf(shared.values())) giveBack(o);
        synchronized (this) { tell(); }
    }

    private void see() {
        Map<String, Cards.Card> seen = new HashMap<>();
        try {
            for (var c : graphics.look()) seen.put(c.id(), c);
            complained = false;
        } catch (IOException e) {
            if (!complained) log.warn("hermod: the cards cannot be looked at, so they are said to be busy: {}", e.getMessage());
            complained = true;
        }
        for (var o : List.copyOf(shared.values())) {
            boolean houseAsks = false;
            boolean countable = true;
            for (var r : o.runners) {
                int theirs = askRunner(o, r);
                houseAsks |= theirs > 0;
                countable &= theirs >= 0;
            }
            synchronized (this) {
                var now = clock.instant();
                if (mine.values().removeIf(until -> !now.isBefore(until))) keepMine();
                if (held != null && !now.isBefore(held)) held = null;
                var c = seen.get(o.card.id());
                boolean wanted;
                boolean asked = false;
                if (c == null) {
                    wanted = o.wanted.unseen(now);
                } else {
                    o.used = c.usedMegabytes();
                    boolean ours = underway.get().stream().anyMatch(u -> on(o, u.offer())) || now.isBefore(o.lastLoan.plus(AFTERWARDS));
                    int loaded = o.runners.stream().mapToInt(r -> r.loaded).sum();
                    boolean modelThere = c.tellsWho() ? c.processes().stream().anyMatch(p -> p.kind() == Noticing.Kind.COMPUTES && o.card.runners().contains(p.name())) : loaded > 0;
                    // A model on the card that none of these servers has: somebody else's, and it needs the memory. One that was just told
                    // to stop takes a moment to go. Whatever else was said to may stay, such as a small server for embeddings, stays.
                    long servers = c.processes().stream().filter(p -> p.kind() == Noticing.Kind.COMPUTES && p.name().equals(LlamaSwap.STARTS)).count();
                    boolean another = !o.runners.isEmpty() && servers > loaded;
                    if (!another) o.anotherSince = null; else if (o.anotherSince == null) o.anotherSince = now;
                    boolean somebodyElses = another && !now.isBefore(o.anotherSince.plus(ANOTHER));
                    // How hard the card works says nothing while it works for a loan. Who asks the model is told by its server;
                    // where that does not tell, a loaded model that works is the house's.
                    boolean byModel = modelThere && c.use() > 10 && !ours && (!countable || o.runners.isEmpty());
                    int restOfUse = ours || modelThere && (houseAsks || byModel) ? 0 : c.use();
                    // Where nobody tells whose the memory is, a model of ours explains it, and without one it is the house's.
                    if (!c.tellsWho()) wanted = o.wanted.busy(List.of(new Noticing.Running(Noticing.Kind.DRAWS, modelThere || ours ? 0 : c.usedMegabytes(), false)), restOfUse, now);
                    else wanted = o.wanted.busy(c.processes().stream().map(p -> new Noticing.Running(p.kind(), p.megabytes(), o.card.runners().contains(p.name()) && !(somebodyElses && p.name().equals(LlamaSwap.STARTS)))).toList(), restOfUse, now);
                    asked = o.asked.busy(List.of(), houseAsks || byModel ? 100 : 0, now);
                }
                decide(o, wanted || isMine(o.card.id()), asked, now);
            }
        }
    }

    private void decide(One o, boolean wanted, boolean asked, Instant now) {
        if (!wanted) {
            o.wantedSince = null;
            o.unloadedAt = null;
            o.state = asked ? OfferState.BUSY : OfferState.FREE;
            return;
        }
        if (o.wantedSince == null) o.wantedSince = now;
        boolean stillOut = o.hasLoaded() || o.unloadedAt != null || underway.get().stream().anyMatch(u -> on(o, u.offer()));
        o.state = stillOut ? OfferState.COMING_BACK : OfferState.BUSY;
    }

    /** Which models there are, which are loaded, and how many requests of the house itself they work on; -1 when nobody can say. */
    private int askRunner(One o, Runner r) {
        var now = clock.instant();
        try {
            if (!now.isBefore(r.asked.plus(ASK_FOR_MODELS)) || !r.answers) {
                var names = r.server.models().stream().filter(n -> r.shared.only().isEmpty() || r.shared.only().contains(n)).toList();
                var offers = new LinkedHashMap<String, Offer>();
                for (var n : names) offers.put(n, home.machine().offer(Offer.MODEL, n, r.shared.url() + " " + n));
                synchronized (this) {
                    r.offers = offers;
                    r.asked = now;
                    setPlaces();
                }
            }
            r.answers = true;
            r.disbelieved = false;
            var loaded = r.server.loaded();
            int theirs = 0;
            synchronized (this) { r.loaded = loaded.size(); }
            for (var name : loaded.keySet()) {
                int working = r.server.working(loaded.get(name));
                if (working < 0) { theirs = -1; break; }
                long ours;
                synchronized (this) { ours = underway.get().stream().filter(u -> r.offers.values().stream().anyMatch(m -> m.id().equals(u.offer().id()) && m.what().equals(name))).count(); }
                boolean justEnded;
                synchronized (this) { justEnded = now.isBefore(o.lastLoan.plus(AFTERWARDS)); }
                if (working > ours && !justEnded) { // one that was just stopped may be at it for a moment yet, and is not the house
                    theirs += working - (int) ours;
                    synchronized (this) { r.forLoans.remove(name); } // the house uses it now, so it stays
                }
            }
            synchronized (this) { r.forLoans.retainAll(loaded.keySet()); keepLoans(); }
            return theirs;
        } catch (IOException e) {
            if (e instanceof Authorities.NotBelieved && !r.disbelieved) log.warn("hermod: the models of {} are not lent: {}", r.shared.url(), e.getMessage());
            r.disbelieved = e instanceof Authorities.NotBelieved;
            synchronized (this) {
                r.answers = false;
                r.offers = new LinkedHashMap<>(); // nobody can be lent what does not answer
                setPlaces();
            }
            return 0;
        }
    }

    // ── giving it back ──

    private void giveBack(One o) {
        var now = clock.instant();
        List<Runner> unload = new ArrayList<>();
        synchronized (this) {
            var work = underway.get().stream().filter(u -> on(o, u.offer())).toList();
            if (o.wantedSince != null) {
                for (var u : work) if (!now.isBefore(o.wantedSince.plus(u.notice()))) u.stop();
                if (work.isEmpty() && o.hasLoaded()) unload.addAll(o.runners);
            } else if (work.isEmpty() && o.hasLoaded() && !now.isBefore(o.lastLoan.plus(IDLE))) {
                unload.addAll(o.runners);
            }
        }
        for (var r : unload) for (var name : List.copyOf(r.forLoans)) {
            try {
                r.server.unload(name);
                synchronized (this) {
                    r.forLoans.remove(name);
                    keepLoans();
                    if (o.wantedSince != null) o.unloadedAt = now;
                }
            } catch (IOException e) {
                log.warn("hermod: a model that was loaded for a loan could not be unloaded, and is tried again: {}", e.getMessage());
            }
        }
        synchronized (this) {
            if (o.unloadedAt == null) return;
            boolean back = o.beforeLoans < 0 || o.used >= 0 && o.used <= o.beforeLoans + ABOUT;
            boolean late = !now.isBefore(o.unloadedAt.plus(MEMORY_COMES_BACK));
            // What is on the card now may be the house's own work, which has begun already. So this is looked at and said, and holds nothing up.
            if (!back && !late) return;
            log.info("hermod: a card was given back {} s after it was wanted; {} MB of it are in use, and before the loan it was {} MB", Duration.between(o.wantedSince == null ? o.unloadedAt : o.wantedSince, now).toSeconds(), o.used, o.beforeLoans);
            o.unloadedAt = null;
            if (o.wantedSince != null && !o.hasLoaded()) o.state = OfferState.BUSY;
        }
    }

    // ── mine now ──

    private boolean isMine(String cardId) { return held != null || mine.containsKey(ALL) || mine.containsKey(cardId); }

    /** The cards that are lent and that nobody at the machine keeps for themselves now, each with its offer. */
    synchronized Map<String, Offer> lendable() {
        var now = clock.instant();
        var out = new java.util.LinkedHashMap<String, Offer>();
        shared.forEach((id, o) -> {
            boolean kept = held != null && now.isBefore(held) || mine.entrySet().stream().anyMatch(m -> (m.getKey().equals(ALL) || m.getKey().equals(id)) && now.isBefore(m.getValue()));
            if (!kept) out.put(id, o.offer);
        });
        return out;
    }

    /**
     * Mine now. Nothing new is taken from this moment, and it outlives a restart.
     *
     * @param card  a card's id, or the number or name that people use, or {@link #ALL}
     * @param lasts for how long
     */
    synchronized void mine(String card, Duration lasts) {
        var now = clock.instant();
        mine.put(find(card), now.plus(lasts));
        keepMine();
        for (var o : shared.values()) if (isMine(o.card.id())) decide(o, true, false, now);
        tell();
    }

    /** Whether nothing on this machine's cards is in anybody's use now: not the house's own, nothing lent that runs, and nobody said that it is theirs. */
    synchronized boolean idle() {
        var now = clock.instant();
        return (held == null || !now.isBefore(held)) && mine.values().stream().noneMatch(now::isBefore) && offers().stream().allMatch(f -> f.state() == OfferState.FREE);
    }

    /**
     * The machine keeps its cards back for something that it does itself, such as bringing its drivers up to date:
     * nothing new is taken, and what runs is given its notice, as when somebody says mine. But this is nobody's:
     * what people said is theirs stays as they said it, and this does not outlive a restart.
     *
     * @param lasts      for how long at most
     * @param onlyIfIdle nothing is kept back where the cards are in somebody's use at this moment
     * @return whether they are kept back now
     */
    synchronized boolean hold(Duration lasts, boolean onlyIfIdle) {
        if (onlyIfIdle && !idle()) return false;
        var now = clock.instant();
        held = now.plus(lasts);
        for (var o : shared.values()) decide(o, true, false, now);
        tell();
        return true;
    }

    /** The machine keeps its cards back no longer. What somebody said is theirs is still theirs. */
    synchronized void letGo() { held = null; }

    /** How long running work still has, in seconds, on cards that were just said to be somebody's; -1 when nothing runs. */
    synchronized long stillRunning() {
        return underway.get().stream().filter(u -> shared.values().stream().anyMatch(o -> o.wantedSince != null && on(o, u.offer()))).mapToLong(u -> u.notice().toSeconds()).max().orElse(-1);
    }

    /**
     * Somebody at this machine itself, and not at another, said that all of it is theirs, or released it; for so long its
     * cameras and microphones stay off. What one account said, no other takes back or shortens: somebody who looks through
     * one may have an account here too. Only root does that for all.
     *
     * @param account who says so, as the system told this service
     * @param all     whether that is root, who releases for everybody
     * @param lasts   for how long; null when it is released
     */
    synchronized void saidHere(String account, boolean all, Duration lasts) {
        if (lasts != null) here.put(account, clock.instant().plus(lasts)); else if (all) here.clear(); else here.remove(account);
        keepMine();
    }

    /** Whether its cameras and microphones stay off now. */
    synchronized boolean isMineHere() { return mineAll() || here.values().stream().anyMatch(clock.instant()::isBefore); }

    /** Not mine any more. Whether the house is using it all the same is seen at the next look. */
    synchronized void release(String card) {
        var which = find(card);
        if (which.equals(ALL)) mine.clear(); else mine.remove(which);
        keepMine();
        tell();
    }

    /** Whether somebody said for all of this machine that it is theirs, and that still holds. */
    synchronized boolean mineAll() {
        var until = mine.get(ALL);
        return until != null && clock.instant().isBefore(until);
    }

    /** Until when somebody said they are theirs, by card id or "all". */
    synchronized Map<String, Instant> mine() { return Map.copyOf(mine); }

    private String find(String card) {
        if (card.equals(ALL) || card.isEmpty()) return ALL;
        var all = new ArrayList<>(shared.values());
        for (int i = 0; i < all.size(); i++) if (card.equals(all.get(i).card.id()) || card.equals(Integer.toString(i + 1)) || card.equalsIgnoreCase(all.get(i).card.name())) return all.get(i).card.id();
        throw new IllegalArgumentException("this machine shares no card '" + card + "'");
    }

    private void keepMine() {
        var all = new HashMap<>(mine);
        here.forEach((account, until) -> { if (clock.instant().isBefore(until)) all.put(HERE + account, until); });
        try { home.keepMine(all); } catch (IOException e) { log.warn("hermod: 'mine' could not be written down, and would not outlive a restart: {}", e.getMessage()); }
    }
}
