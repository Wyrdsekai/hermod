package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.TaskExecutor;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Models that phones of the house answer with. A phone is no machine of the house and has no copy of the house list, so
 * it cannot tell who may ask. The machine that serves it the page keeps the door for it: it offers the phone's model as
 * a model of its own, lets requests in as it does for any offer, and hands each one to the phone, for as long as the
 * phone goes on asking for work.
 *
 * The model is its person's. The offer says that this person's private data called {@link #dataName} lives there, and
 * a request is handed on only if it names that data to read: the door has then let it in only for the person or for
 * somebody they gave it to. A request that does not name it is refused here, or what the house allows for this
 * machine's models would open somebody's phone.
 *
 * Nothing of what is asked or answered is kept or written down.
 */
final class PhoneModels implements TaskExecutor, AutoCloseable {

    /** How long a phone's question for work is held open while there is none. */
    static final Duration HELD = Duration.ofSeconds(15);
    /** A phone that has not asked for work for so long lends no more. */
    static final Duration GONE_AFTER = Duration.ofSeconds(45);
    /** Work that the phone has not fetched within this is given up: the phone is not there after all. */
    static final Duration FETCHED_WITHIN = Duration.ofSeconds(30);
    /** And work that it fetched and did not answer within this. A phone writes some ten tokens a second. */
    static final Duration ANSWERED_WITHIN = Duration.ofMinutes(4);
    /** The most that a phone is asked to write, whatever the request allows. */
    static final long MOST_TOKENS = 1024;
    /** So many phones lend through one machine, and no more. */
    static final int MOST_PHONES = 32;
    static final String NOT_THERE = "the phone that answers for this model is not there now";

    /** Something for a phone to answer. */
    record Work(String id, String system, String prompt, long tokens) {}

    /** The offer for one phone's model: the same one each time, so that it keeps its id. */
    interface Offers { Offer of(String model, String keyId) throws IOException; }

    private static final class Pending {
        final Work work;
        boolean fetched;
        boolean cancelled;
        TaskResult result;
        Pending(Work work) { this.work = work; }
    }

    private static final class Phone {
        final String personId;
        final String keyId;
        String model;
        Offer offer;
        Instant seen;
        Pending running;
        Phone(String personId, String keyId) { this.personId = personId; this.keyId = keyId; }
    }

    /** As above, and shorter where it is tried out. */
    Duration fetchedWithin = FETCHED_WITHIN;
    Duration answeredWithin = ANSWERED_WITHIN;

    private final Object lock = new Object();
    private final Map<String, Phone> phones = new LinkedHashMap<>(); // by the id of the phone's key
    private final Offers offers;
    private final Clock clock;
    private final Runnable changed;
    private final ScheduledExecutorService looks = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-phone-models"); t.setDaemon(true); return t; });

    /**
     * @param offers  the offer for a phone's model
     * @param changed called when what is offered has changed, so that it is told to the house
     */
    PhoneModels(Offers offers, Clock clock, Runnable changed) {
        this.offers = offers;
        this.clock = clock;
        this.changed = changed;
        looks.scheduleWithFixedDelay(() -> { try { look(); } catch (RuntimeException e) { /* the next look is another chance */ } }, 5, 5, TimeUnit.SECONDS);
    }

    /** What a phone's model is called as its person's private data: by the phone's key, which says nothing of the phone. */
    static String dataName(String keyId) { return "phone-" + digits(keyId); }

    /** The digits by which a phone is told from others where its model is given. */
    static String digits(String keyId) { return keyId.substring(0, 16); }

    /** Whether an offer is somebody's phone, and then whose and which: the private data that it says lives there. */
    static java.util.Optional<PrivateData> phoneOf(Offer o) {
        return o.kind().equals(Offer.MODEL) ? o.residency().stream().map(PrivateData::parse).filter(d -> d.name().startsWith("phone-")).findFirst() : java.util.Optional.empty();
    }

    /**
     * A phone says that it lends its model, and asks for something to answer. It is held until there is something, or
     * for a while.
     *
     * @param held how long at most
     * @return what to answer, or nothing
     */
    Work lend(String personId, String keyId, String model, Duration held) throws IOException {
        if (!keyId.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("that is no key of a phone");
        if (!model.matches("[a-z0-9][a-z0-9._-]{0,47}")) throw new IllegalArgumentException("a model's name is small letters, digits, dots and dashes, 48 at most");
        boolean news = false;
        Phone p;
        synchronized (lock) {
            p = phones.get(keyId);
            if (p == null || !p.personId.equals(personId)) {
                if (p == null && phones.size() >= MOST_PHONES) throw new IllegalArgumentException("too many phones lend through this machine now");
                p = new Phone(personId, keyId);
                phones.put(keyId, p);
                news = true;
            }
            if (!model.equals(p.model)) {
                p.offer = offers.of(model, keyId);
                p.model = model;
                news = true;
            }
            p.seen = clock.instant();
        }
        if (news) changed.run();
        long until = System.nanoTime() + held.toNanos();
        synchronized (lock) {
            while (true) {
                if (phones.get(keyId) != p) return null; // it has stopped, from another question
                p.seen = clock.instant();
                if (p.running != null && !p.running.fetched && !p.running.cancelled) {
                    p.running.fetched = true;
                    lock.notifyAll();
                    return p.running.work;
                }
                long left = until - System.nanoTime();
                if (left <= 0) return null;
                try { lock.wait(Math.max(1, left / 1_000_000)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
            }
        }
    }

    /**
     * The phone's answer to what it was given, or that it could not.
     *
     * @param tokens how many it read and wrote, or below zero if it cannot say
     * @param failed why not, in words; empty when it answered
     */
    void lent(String personId, String keyId, String work, String text, long tokens, String failed) {
        synchronized (lock) {
            var p = phones.get(keyId);
            if (p == null || !p.personId.equals(personId) || p.running == null || !p.running.work.id().equals(work) || p.running.result != null) return; // too late, or not its own
            p.seen = clock.instant();
            var id = p.running.work.id();
            p.running.result = !failed.isBlank() ? TaskResult.fail(id, "the phone could not answer: " + (failed.length() > 200 ? failed.substring(0, 200) : failed))
                : text.isBlank() ? new TaskResult(id, false, "", "the phone's model wrote nothing", tokens) : TaskResult.ok(id, text, tokens);
            lock.notifyAll();
        }
    }

    /** The phone lends no more. What it was answering is given up. */
    void stop(String personId, String keyId) {
        synchronized (lock) {
            var p = phones.get(keyId);
            if (p == null || !p.personId.equals(personId)) return;
            phones.remove(keyId);
            lock.notifyAll();
        }
        changed.run();
    }

    /** What is offered now: one model for each phone that is asking for work. */
    List<Offer> offers() {
        var all = new ArrayList<Offer>();
        synchronized (lock) {
            for (var p : phones.values()) {
                if (p.offer == null || gone(p)) continue;
                all.add(new Offer(p.offer.id(), Offer.MODEL, p.model, 0, p.running != null ? OfferState.LENT : OfferState.FREE, List.of(new PrivateData(p.personId, dataName(p.keyId)).toString())));
            }
        }
        return all;
    }

    /** Whether an offer of this machine is a phone's, lending now or not. */
    boolean isOf(String offerId) {
        synchronized (lock) { return phones.values().stream().anyMatch(p -> p.offer != null && p.offer.id().equals(offerId)); }
    }

    /** How many phones lend through this machine now. */
    int lending() { synchronized (lock) { return (int) phones.values().stream().filter(p -> !gone(p)).count(); } }

    private boolean gone(Phone p) { return Duration.between(p.seen, clock.instant()).compareTo(GONE_AFTER) > 0; }

    /** Phones that stopped asking are forgotten, and the house is told that their models are gone. */
    void look() {
        boolean news;
        synchronized (lock) {
            news = phones.values().removeIf(this::gone);
            if (news) lock.notifyAll();
        }
        if (news) changed.run();
    }

    @Override public boolean handles(String taskType) { return taskType.equals(ModelWork.CHAT); }

    @Override
    public TaskResult execute(Job job) {
        var e = job.request();
        var id = e.envelopeId();
        Phone p;
        Pending mine;
        synchronized (lock) {
            p = phones.values().stream().filter(x -> x.offer != null && x.offer.id().equals(job.offer().id())).findFirst().orElse(null);
            if (p == null || gone(p)) return TaskResult.notBegun(id, NOT_THERE);
            // The door let this in for the house's grant alone unless it names the phone as its person's: then it has
            // also asked whether that person gave it. Without the name, nobody has asked them.
            if (!new PrivateData(p.personId, dataName(p.keyId)).toString().equals(e.dataDomain()) || !Grant.READ.equals(e.dataAccess())) {
                return TaskResult.notBegun(id, "this model is on somebody's phone, and is asked for as theirs");
            }
            if (e.tokenBudget() <= 0) return TaskResult.notBegun(id, "a model needs to be told how much it may write");
            if (!e.params().getOrDefault("model", p.model).equals(p.model)) return TaskResult.notBegun(id, "this offer is another model");
            if (e.params().getOrDefault("prompt", "").isBlank()) return TaskResult.notBegun(id, "there is nothing to answer");
            if (p.running != null) return TaskResult.notBegun(id, "lent");
            mine = p.running = new Pending(new Work(Keys.randomId(), e.params().getOrDefault("system", ""), e.params().get("prompt"), Math.min(MOST_TOKENS, e.tokenBudget())));
            lock.notifyAll();
        }
        changed.run();
        job.onCancel(() -> { synchronized (lock) { mine.cancelled = true; lock.notifyAll(); } });
        long began = System.nanoTime();
        try {
            synchronized (lock) {
                while (true) {
                    if (mine.result != null) return new TaskResult(id, mine.result.ok(), mine.result.output(), mine.result.error(), mine.result.tokens());
                    if (mine.cancelled) return mine.fetched ? TaskResult.fail(id, "it was cancelled") : TaskResult.notBegun(id, "it was cancelled");
                    if (phones.get(p.keyId) != p) return mine.fetched ? TaskResult.fail(id, "the phone stopped lending while it answered") : TaskResult.notBegun(id, NOT_THERE);
                    long waited = System.nanoTime() - began;
                    long most = (mine.fetched ? answeredWithin : fetchedWithin).toNanos();
                    if (waited >= most) {
                        if (mine.fetched) return TaskResult.fail(id, "the phone did not answer in time");
                        phones.remove(p.keyId); // it said it would ask, and did not
                        return TaskResult.notBegun(id, NOT_THERE);
                    }
                    try { lock.wait(Math.max(1, (most - waited) / 1_000_000)); } catch (InterruptedException x) { Thread.currentThread().interrupt(); return TaskResult.fail(id, "interrupted"); }
                }
            }
        } finally {
            synchronized (lock) { if (p.running == mine) p.running = null; }
            changed.run();
        }
    }

    @Override
    public void close() {
        looks.shutdownNow();
        synchronized (lock) { phones.clear(); lock.notifyAll(); }
    }
}
