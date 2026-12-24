package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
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
 * Programs of the house that answer its people. A program has no door of its own: the machine that it lives on keeps
 * the door for it. It offers the program as a service, lets requests in by the house's list as for any offer, and
 * hands each one to the program together with who asks, which the door has checked: their id, and which of their keys
 * signed. The program says that it answers by asking for work, and answers for as long as it goes on asking; it needs
 * no address of its own, and nothing is ever sent to one.
 *
 * Nothing of what is asked or answered is kept or written down.
 */
final class Serving implements TaskExecutor, AutoCloseable {

    /** What is asked of a program: words, or a message from its own page. */
    static final String SAY = "program.say";
    /** How long a program's question for work is held open while there is none. */
    static final Duration HELD = Duration.ofSeconds(20);
    /** A program that has not asked for work for so long answers no more. */
    static final Duration GONE_AFTER = Duration.ofSeconds(60);
    /** So many questions wait for one program or are with it at once, and no more. */
    static final int AT_ONCE = 8;
    /**
     * What is said to a program at once, and what it says back, at most, in bytes: one message of the house carries
     * each, inside a text inside a text, and so up to four times as long.
     */
    static final int LARGEST = 200_000;

    private static int bytes(String a, String b) { return a.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + b.getBytes(java.nio.charset.StandardCharsets.UTF_8).length; }
    static final String NOT_THERE = "the program is not answering now";

    /** Something for a program to answer, and who asks it. */
    record Work(String id, String personId, String keyId, String machineId, String text, String frame, boolean pieces) {}

    /** The offer for one program: the same one each time, so that it keeps its id. */
    interface Offers { Offer of(String name, String account) throws IOException; }

    private static final class Pending {
        final Work work;
        Job job;
        int written;
        boolean fetched;
        boolean cancelled;
        TaskResult result;
        Pending(Work work) { this.work = work; }
    }

    private static final class Program {
        final String account;
        final String name;
        final Offer offer;
        Instant seen;
        final List<Pending> waiting = new ArrayList<>();
        Program(String account, String name, Offer offer) { this.account = account; this.name = name; this.offer = offer; }
    }

    /** As above, and shorter where it is tried out. */
    Duration fetchedWithin = Duration.ofSeconds(30);
    Duration answeredWithin = Duration.ofSeconds(100);

    private final Object lock = new Object();
    private final Map<String, Program> programs = new LinkedHashMap<>(); // by the account that each runs in
    private final Offers offers;
    private final Clock clock;
    private final Runnable changed;
    private final ScheduledExecutorService looks = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-serving"); t.setDaemon(true); return t; });

    Serving(Offers offers, Clock clock, Runnable changed) {
        this.offers = offers;
        this.clock = clock;
        this.changed = changed;
        looks.scheduleWithFixedDelay(() -> { try { look(); } catch (RuntimeException e) { /* the next look is another chance */ } }, 5, 5, TimeUnit.SECONDS);
    }

    /** What a program is offered as: a service of its machine, under its name in the house. */
    static String what(String name) { return "program " + name; }

    /** The name of the program that an offer is, if it is one. */
    static java.util.Optional<String> programOf(Offer o) {
        return o.kind().equals(Offer.SERVICE) && o.what().startsWith("program ") ? java.util.Optional.of(o.what().substring(8)) : java.util.Optional.empty();
    }

    /**
     * A program says that it answers, and asks for something to answer. It is held until there is something, or for a
     * while.
     *
     * @return what to answer, or nothing
     */
    Work serve(String account, String name, Duration held) throws IOException {
        boolean news = false;
        Program p;
        synchronized (lock) {
            p = programs.get(account);
            if (p == null || !p.name.equals(name)) {
                p = new Program(account, name, offers.of(name, account));
                programs.put(account, p);
                news = true;
            }
            p.seen = clock.instant();
        }
        if (news) changed.run();
        long until = System.nanoTime() + held.toNanos();
        synchronized (lock) {
            while (true) {
                if (programs.get(account) != p) return null; // it has stopped, from another question
                p.seen = clock.instant();
                for (var w : p.waiting) {
                    if (w.fetched || w.cancelled) continue;
                    w.fetched = true;
                    lock.notifyAll();
                    return w.work;
                }
                long left = until - System.nanoTime();
                if (left <= 0) return null;
                try { lock.wait(Math.max(1, left / 1_000_000)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
            }
        }
    }

    /**
     * The program's answer to what it was given: words, a page of its own, or both; or that it will not or cannot.
     *
     * @param failed why not, in words that whoever asked is told; empty when it answered
     * @return whether somebody was still waiting for it
     * @throws IllegalArgumentException when it is too large to carry; whoever asked is told that, in the house's words
     */
    boolean answer(String account, String work, String text, String page, String failed) {
        boolean large = bytes(text, page) > LARGEST;
        synchronized (lock) {
            var p = programs.get(account);
            if (p == null) return false;
            p.seen = clock.instant();
            for (var w : p.waiting) {
                if (!w.work.id().equals(work) || w.result != null) continue;
                if (large) {
                    w.result = TaskResult.fail(work, "what the program answered is too large to carry");
                } else if (!failed.isBlank()) {
                    w.result = TaskResult.fail(work, "the program says: " + (failed.length() > 300 ? failed.substring(0, 300) : failed));
                } else {
                    ObjectNode o = LocalSocket.JSON.createObjectNode();
                    if (!text.isEmpty()) o.put("text", text);
                    if (!page.isEmpty()) o.put("page", page);
                    w.result = o.isEmpty() ? TaskResult.fail(work, "the program answered nothing") : TaskResult.ok(work, o.toString());
                }
                lock.notifyAll();
                if (large) break;
                return true;
            }
        }
        if (large) throw new IllegalArgumentException("that is too large to carry: an answer may have " + LARGEST / 1000 + " KB");
        return false;
    }

    /**
     * The program has written some of its answer, and whoever asked reads along if they asked to. More follows, and
     * the answer, whole, ends it: that is what counts.
     *
     * @return whether somebody still waits for the answer
     */
    boolean piece(String account, String work, String text) {
        synchronized (lock) {
            var p = programs.get(account);
            if (p == null) return false;
            p.seen = clock.instant();
            for (var w : p.waiting) {
                if (!w.work.id().equals(work) || w.result != null || w.cancelled) continue;
                w.written += text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                if (w.written > LARGEST) throw new IllegalArgumentException("that is too large to carry: an answer may have " + LARGEST / 1000 + " KB");
                w.job.piece(text);
                return true;
            }
        }
        return false;
    }

    /** The program answers no more. What it had not answered is given up. */
    void stop(String account) {
        synchronized (lock) {
            if (programs.remove(account) == null) return;
            lock.notifyAll();
        }
        changed.run();
    }

    /** What is offered now: each program that is asking for work. */
    List<Offer> offers() {
        var all = new ArrayList<Offer>();
        synchronized (lock) {
            for (var p : programs.values()) if (!gone(p)) all.add(p.offer.in(p.waiting.size() >= AT_ONCE ? OfferState.LENT : OfferState.FREE));
        }
        return all;
    }

    boolean isOf(String offerId) {
        synchronized (lock) { return programs.values().stream().anyMatch(p -> p.offer.id().equals(offerId)); }
    }

    /** Whether a program that lives here is answering now. */
    boolean answers(String account) { synchronized (lock) { var p = programs.get(account); return p != null && !gone(p); } }

    private boolean gone(Program p) { return Duration.between(p.seen, clock.instant()).compareTo(GONE_AFTER) > 0; }

    void look() {
        boolean news;
        synchronized (lock) {
            news = programs.values().removeIf(this::gone);
            if (news) lock.notifyAll();
        }
        if (news) changed.run();
    }

    @Override public boolean handles(String taskType) { return taskType.equals(SAY); }

    @Override
    public TaskResult execute(Job job) {
        var e = job.request();
        var id = e.envelopeId();
        var text = e.params().getOrDefault("text", "");
        var frame = e.params().getOrDefault("frame", "");
        if (text.isBlank() && frame.isBlank()) return TaskResult.notBegun(id, "there is nothing said");
        if (bytes(text, frame) > LARGEST) return TaskResult.notBegun(id, "that is too much to say at once");
        Program p;
        Pending mine;
        synchronized (lock) {
            p = programs.values().stream().filter(x -> x.offer.id().equals(job.offer().id())).findFirst().orElse(null);
            if (p == null || gone(p)) return TaskResult.notBegun(id, NOT_THERE);
            if (p.waiting.size() >= AT_ONCE) return TaskResult.notBegun(id, "lent");
            // Who asks is what the door checked, and nothing that came with the question: the person, the key of theirs that signed, and the machine it came from.
            mine = new Pending(new Work(Keys.randomId(), e.personId(), e.personKeyId(), e.machineId(), text, frame, job.wantsPieces()));
            mine.job = job;
            p.waiting.add(mine);
            lock.notifyAll();
        }
        job.onCancel(() -> { synchronized (lock) { mine.cancelled = true; lock.notifyAll(); } });
        long began = System.nanoTime();
        try {
            synchronized (lock) {
                while (true) {
                    if (mine.result != null) return new TaskResult(id, mine.result.ok(), mine.result.output(), mine.result.error(), mine.result.tokens());
                    if (mine.cancelled) return mine.fetched ? TaskResult.fail(id, "it was cancelled") : TaskResult.notBegun(id, "it was cancelled");
                    if (programs.get(p.account) != p) return mine.fetched ? TaskResult.fail(id, "the program stopped answering") : TaskResult.notBegun(id, NOT_THERE);
                    long waited = System.nanoTime() - began;
                    long most = (mine.fetched ? answeredWithin : fetchedWithin).toNanos();
                    if (waited >= most) return mine.fetched ? TaskResult.fail(id, "the program did not answer in time") : TaskResult.notBegun(id, NOT_THERE);
                    try { lock.wait(Math.max(1, (most - waited) / 1_000_000)); } catch (InterruptedException x) { Thread.currentThread().interrupt(); return TaskResult.fail(id, "interrupted"); }
                }
            }
        } finally {
            synchronized (lock) { p.waiting.remove(mine); }
        }
    }

    @Override
    public void close() {
        looks.shutdownNow();
        synchronized (lock) { programs.clear(); lock.notifyAll(); }
    }
}
