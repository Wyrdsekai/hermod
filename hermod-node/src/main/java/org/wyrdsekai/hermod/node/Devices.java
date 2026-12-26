package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The devices that this machine lends, and to whom each is lent now. A device is lent to one person at one machine at
 * a time, for a while, under a grant that names it; it is taken back when the time is over, when the grant ends or is
 * outside its hours, when somebody at this machine says "mine", when it is lent no more, and when the protected way of
 * the loan has died. Another program carries the device, the {@link Carrier}; this decides who has it and for how long.
 *
 * <p>No loan outlives the service: its way was a child of the service, and died with it. So a loan is kept in memory
 * alone, its keys on the disk only while it lasts, and what is left there from before is thrown away at the start. What
 * a carrier left of it outside the service, such as a USB device that is still bound to what lends it, the carrier is
 * asked to take back at the first look ({@link Carrier#leftOver}).</p>
 *
 * <p>What the log says of a loan is the sort of its device. Never who has it, nor the name that it is lent under, nor
 * its keys. For how long somebody had a device of a sort is counted by the day ({@link DevicesRan}).</p>
 */
final class Devices implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Devices.class);
    static final Duration LOOKS_EVERY = Duration.ofSeconds(5);
    /** What a machine is asked about a device of its own. */
    static final String TASK = "hermod.device";
    static final List<String> SORTS = List.of("usb", "printer", "speakers", "screen", "camera", "microphone", "storage", "scanner");
    /** The words after a machine that already say something in a grant: {@code tank/rooms} is not a device called rooms. */
    static final List<String> RESERVED = List.of("models", "cards", "storage", "rooms", "hand", "upkeep", "services");
    /** For how long a device is lent when nobody says, and at least and at most, in minutes. */
    static final int MINUTES = 120, LEAST = 1, MOST = 720;
    /** The ports at which the lending ends of the ways of this machine wait: one for each device, and so this many devices at most. */
    static final int FIRST_PORT = 22900, LAST_PORT = 22915;
    /** How many words a carrier may tell the other end, and how long each may be. */
    static final int MOST_TOLD = 8, LONGEST_TOLD = 64;
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{1,30}");
    private static final Pattern WHAT = Pattern.compile("(" + String.join("|", SORTS) + "):(" + NAME.pattern() + ")");
    static final String NOT_WRITTEN_TO = "only storage can be lent to be written to";
    static final String FOR_READING = "it was given to you for reading only: whoever gives it can say that it may be written to, with --write";
    private static final String CANNOT_TELL = "who may have a device could not be told, so what was lent of it was taken back";

    /**
     * What carries one sort of device between the two machines of a loan, through the protected way. It does what it is
     * told and decides nothing.
     *
     * <p>Every one of its methods comes back within thirty seconds: a look that waits for it takes back nothing else in
     * the meantime. {@link #takeBack} and {@link #giveUp} may be called for a device that is not lent or not borrowed,
     * and then do nothing; they are called also after {@link #lend} or {@link #borrow} threw, to undo whatever of it
     * was begun.</p>
     */
    interface Carrier {
        /**
         * What a carrier made ready for one loan: where the device answers on this machine alone, at a port or at a
         * socket. One of the two, by {@link #atPort} or {@link #atSocket}.
         *
         * @param port   a port of this machine, which every account of it could reach; 0 where it is a socket
         * @param socket a socket that only root and the service reach; null where it is a port
         * @param once   whether one connection is all that it needs; the way then takes one, and ends with it
         * @param told   a few words that the carrier at the borrowing machine needs, such as the bus of a USB device.
         *               Never anything of a person. See {@link #told(Map)}
         */
        record Lent(int port, Path socket, boolean once, Map<String, String> told) {
            public Lent {
                told = Map.copyOf(told);
                if ((socket == null) == (port == 0)) throw new IllegalArgumentException("a device answers at a port or at a socket, and at one of them");
                if (socket == null) Pipes.port(port);
            }

            /** What a device that takes a stream takes: document, pcm or mpegts; null for one that does not, such as a USB device. */
            String takes() { return told.get(StreamCarrier.TAKES); }

            /** At a port of this machine alone, as the queue of a printer is. */
            static Lent atPort(int port, boolean once, Map<String, String> told) { return new Lent(port, null, once, told); }

            /** At a socket, which no account of this machine reaches but root and the service. */
            static Lent atSocket(Path socket, boolean once, Map<String, String> told) { return new Lent(0, socket, once, told); }
        }

        /** Makes the device answer on this machine alone, for one loan. */
        Lent lend(Home.SharedDevice device) throws IOException;
        /** The same for a loan that may write to it; only what can be written to knows such a loan. */
        default Lent lend(Home.SharedDevice device, boolean writes) throws IOException {
            if (writes) throw new IllegalArgumentException(NOT_WRITTEN_TO);
            return lend(device);
        }
        /** @param minutes how long the loan lasts at most, for a carrier that can end it by itself should this service not be there */
        default Lent lend(Home.SharedDevice device, boolean writes, int minutes) throws IOException { return lend(device, writes); }
        void takeBack(Home.SharedDevice device);
        /**
         * At the borrowing machine: what came through the protected way is at this socket, which only the service and
         * root can open; make it usable here. Once it is let in it is this machine's, as a device plugged in by hand
         * is: whoever sits at its screen can use it too, also when the person who borrowed it came from elsewhere.
         *
         * @param told    what the carrier at the lending machine said, as it was checked
         * @param allowed what the person who borrows allowed at their own machine, from what they typed here and never
         *                from the other machine: {@code any} takes a device of any kind but those that are never taken
         */
        void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed) throws IOException;
        /**
         * The same, for what lets one account of this machine at the socket, and no other ({@link StreamCarrier}).
         *
         * @param account the account of whoever borrows, as the system told this service who asked: never a word of what
         *                they asked. Empty where nobody said, and then nobody is let in
         */
        default void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed, String account) throws IOException { borrow(what, socket, told, allowed); }
        /** Refuses where this machine cannot borrow such a device for that account, before the machine that lends is asked. */
        default void ready(String account) throws IOException {}
        /** How many documents were printed in the loan that ends now; asked once, before {@link #takeBack}. */
        default long documents(Home.SharedDevice device) { return 0; }
        /** @param socket the socket of the loan that is given up, as it was handed to {@link #borrow}: one device name can be borrowed of two machines */
        void giveUp(String what, Path socket);
        /**
         * What may be left of a loan before this service began, which nothing else would take back: a USB device stays
         * bound to what lends it when the service stops. Asked once for each device that it lends, while it is not lent.
         */
        default void leftOver(Home.SharedDevice device) {}
        /** Whether whoever is at this machine has just ended a loan of it by themselves, so that it is lent to nobody for a while. */
        default boolean rests(Home.SharedDevice device) { return false; }
        /** Whether what was made ready for a loan is there still; asked at each look, and answered at once. */
        default boolean isThere(Lent lent) { return true; }
    }

    /** Who may. Asked each time, so that what was taken back ends at once. */
    interface Rights {
        /** Whether somebody may have this device now, by the door's rule: a grant that names it, or the right to manage it, in its hours. */
        boolean may(String personId, String what);
        /** Whether they may write to it now: a grant that says so, and not only that they may use it. Nobody, where nobody says. */
        default boolean mayWrite(String personId, String what) { return false; }
        /** Whether somebody at this machine said that all of it is theirs, and that still holds. */
        boolean mine();
        /** The same for its cameras and microphones, which what was said at the machine itself keeps longer. */
        default boolean minePersons() { return mine(); }
        /** Which day it is in the house, for the count of how long devices were lent. */
        default java.time.LocalDate today(Instant now) { return java.time.LocalDate.ofInstant(now, java.time.ZoneOffset.UTC); }
    }

    /** One loan, as this machine sees it: whose, to which machine, until when, whether it may write, what carries it, and until when its time is counted already, and when the machine that has it was last heard to ask how it is. */
    private record Loan(String what, String personId, String machineId, Home.SharedDevice device, Carrier carrier, Carrier.Lent lent, boolean writes, Instant began, Instant until, LoanKeys keys, Process way, List<Forwarder> forwarders, AtomicReference<Instant> counted, AtomicReference<Instant> heard) {}

    /**
     * For so long a camera or a microphone goes on being lent to a machine that does not ask how it is. It asks every
     * {@link Borrowed#ASKS_EVERY}; one that lost its power or its network does not, and its connection would keep the camera at work for a quarter of an hour.
     */
    static final Duration UNHEARD = Duration.ofSeconds(90);

    /** What is lent now, for whoever runs this machine. */
    record Out(String personId, String machineId, Instant until) {}

    private final Path under;
    private final Map<String, Carrier> carriers;
    private final Supplier<Pipes> pipes;
    private final Rights rights;
    private final Clock clock;
    private volatile List<Home.SharedDevice> settings;
    /** By the device's {@code what}. A loan is in it only once everything for it was made, and whoever takes it out ends it. */
    private final Map<String, Loan> loans = new ConcurrentHashMap<>();
    /**
     * One at a time works on a device: begins a loan of it, or ends one. Two beginnings at once would both find it free,
     * and an end that is still at work would take back from what carries it the loan that began after.
     */
    private final Map<String, ReentrantLock> working = new ConcurrentHashMap<>();
    private final ReentrantLock looking = new ReentrantLock();
    /**
     * One USB device of this machine is lent at a time, whoever asks: what hands them over hands any device that is bound
     * to whoever asks for it by its bus, so two loans could reach each other's device, and the helper binds one. Held while a USB device begins to be lent, and from the moment that a loan of one ends
     * until it was taken back, so that two cannot begin at once, nor one begin while the last is still handed over.
     */
    private final ReentrantLock usb = new ReentrantLock();
    /**
     * The devices whose loan ended but which were not taken back: what carries them could not, and so somebody could
     * still reach them. Each counts as lent until a later look has taken it back as what is left of a loan
     * ({@link Carrier#leftOver}); while a USB device is among them, no USB device of this machine is lent.
     */
    private final Map<String, Home.SharedDevice> unreturned = new ConcurrentHashMap<>();
    /** The loans that are just ending: out of {@link #loans}, and what they had of a device still being taken back. Each counts as lent. */
    private final Map<String, Loan> ending = new ConcurrentHashMap<>();
    /** Who had each device last: they, and nobody else, are told when they give it back whether this machine has let go of it. */
    private final Map<String, String> had = new ConcurrentHashMap<>();
    /** One at a time asks for what was not taken back, and tells the helper whose the storage is; no loan waits for that. */
    private final ReentrantLock tidying = new ReentrantLock();
    /** Of the storage, whether whoever is at this machine has it for themselves, as the helper was told last; and when it was asked last. */
    private final Map<String, Boolean> theirs = new ConcurrentHashMap<>();
    private final Map<String, Instant> askedWhose = new ConcurrentHashMap<>();
    /** How often it is asked whether somebody at this machine has it open still, after they gave the machine back to the house. */
    static final Duration ASKS_WHETHER_OPEN = Duration.ofSeconds(15);
    /** The devices whose carrier was asked what is left of a loan before this one began; once for each. */
    private final java.util.Set<String> tidied = ConcurrentHashMap.newKeySet();
    /** For how long whoever had devices of each sort, by the day. */
    private final DevicesRan ran;
    private volatile String problem = "";
    private volatile Runnable changed = () -> { };
    private volatile boolean closed;
    private ScheduledExecutorService timer;

    /**
     * @param under    where each loan keeps its keys while it lasts, for the service alone
     * @param carriers what carries each sort, by the sort; read at each loan, so that a carrier can come later
     * @param pipes    the ends of the protected way
     */
    Devices(Path under, List<Home.SharedDevice> settings, Map<String, Carrier> carriers, Supplier<Pipes> pipes, Rights rights, Clock clock) {
        this.under = under;
        this.settings = List.copyOf(settings);
        this.carriers = carriers;
        this.pipes = pipes;
        this.rights = rights;
        this.clock = clock;
        this.ran = new DevicesRan(under.resolveSibling("devices-ran.json"));
        clear(under);
    }

    /** Look every few seconds from now on. */
    void start() {
        timer = Executors.newSingleThreadScheduledExecutor(r -> { var t = new Thread(r, "hermod-devices"); t.setDaemon(true); return t; });
        timer.scheduleWithFixedDelay(() -> {
            try { look(); } catch (Throwable e) { said(String.valueOf(e.getMessage())); } // a look says what it could not do itself; this is for what nobody foresaw
        }, 1, LOOKS_EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    /** Said once, and again only when something else is the matter. */
    private void said(String why) {
        if (!why.isEmpty() && !why.equals(problem)) log.warn("hermod: the devices that are lent are not all looked after now: {}", why);
        problem = why;
    }

    /** What it lends from now on. A loan of a device that is not among them any more ends at the next look. */
    void settings(List<Home.SharedDevice> now) {
        settings = List.copyOf(now);
        theirs.clear(); // what was set up anew may be hidden or shown otherwise than the helper was told last
        askedWhose.clear();
    }

    List<Home.SharedDevice> settings() { return settings; }

    // ── what the house is told ──

    /** Whom to tell when a device was lent or is free again. Told with no device held, and after it is so. */
    void onChange(Runnable r) { changed = r; }

    /** That one of a person's was lent or is free again is news for nobody: what the house is told holds nothing of it, and that it is told anything now would say when it is used. */
    private void tell(String what) { if (!Senses.isSense(sortOf(what))) tell(); }

    private void tell() {
        try {
            changed.run();
        } catch (RuntimeException e) { // a loan begins and ends all the same
            log.warn("hermod: that a device was lent or is free again could not be told: {}", e.getMessage());
        }
    }

    /** Whether somebody has it, or it was not taken back yet. */
    private boolean isOut(String what) { return loans.containsKey(what) || ending.containsKey(what) || unreturned.containsKey(what); }

    /** Whether another USB device of this machine is out: then this one is not lent to anybody. */
    private boolean heldByAnother(String what) {
        return isDevice(what) && sortOf(what).equals("usb") && java.util.stream.Stream.of(loans, ending, unreturned).flatMap(m -> m.keySet().stream()).anyMatch(w -> !w.equals(what) && sortOf(w).equals("usb"));
    }

    /**
     * These offers as they are now. A device that somebody has, or that was not taken back yet, is lent; to whom is not
     * said. One that nobody has and that nobody would be given now is busy, and why is not said either: somebody at this
     * machine keeps all of it, or another USB device of it is lent.
     *
     * @param mine whether somebody at this machine keeps all of it for themselves now
     */
    List<Offer> asLent(List<Offer> offers, boolean mine) {
        return offers.stream().map(o -> !isDevice(o.what()) ? o : isOut(o.what()) ? o.in(OfferState.LENT) : mine || heldByAnother(o.what()) ? o.in(OfferState.BUSY) : o).toList();
    }

    List<Offer> asLent(List<Offer> offers) { return asLent(offers, false); }

    // ── names ──

    /** Whether an offer's {@code what} is a device's: its sort, a colon, and its name. The door and the asker both know it by that. */
    static boolean isDevice(String what) { return what != null && WHAT.matcher(what).matches(); }

    /** Whether it is one that machines announce and the house gives: a camera or a microphone is neither, and an offer that says so is nobody's word. */
    static boolean isOfTheHouse(String what) { return isDevice(what) && !Senses.isSense(sortOf(what)); }

    static String what(Home.SharedDevice d) { return d.sort() + ":" + d.name(); }

    static String sortOf(String what) { return what.substring(0, what.indexOf(':')); }

    static String nameOf(String what) { return what.substring(what.indexOf(':') + 1); }

    /** What a device of a sort is, in a sentence: "a usb device", "a printer", "speakers", "storage". */
    static String kind(String sort) {
        return switch (sort) {
            case "usb" -> "a usb device";
            case "speakers", "storage" -> sort;
            default -> "a " + sort;
        };
    }

    /** Whether a word can be the name of a device: it could be, and means nothing else after a machine. */
    static boolean isName(String name) { return name != null && NAME.matcher(name).matches() && !RESERVED.contains(name); }

    static String name(String name) {
        if (name != null && RESERVED.contains(name)) throw new IllegalArgumentException("'" + name + "' says something else after a machine, as in tank/" + name + "; call the device otherwise");
        if (!isName(name)) throw new IllegalArgumentException("a device's name is a small word of letters, digits and dashes, from 2 to 31 of them, such as reader or tv");
        return name;
    }

    static String sort(String sort) {
        if (sort == null || !SORTS.contains(sort)) throw new IllegalArgumentException("a device is one of " + String.join(", ", SORTS));
        return sort;
    }

    /**
     * Whether a device can be lent as it is said: its name and sort by their rules; how it is found by its sort, as it
     * goes to a helper as root later; an address of version 4 at which another machine reaches it; a port of those for
     * devices. And none of it twice among the others.
     *
     * @param others the devices of this machine besides it
     * @return the device
     * @throws IllegalArgumentException with what does not hold
     */
    static Home.SharedDevice check(Home.SharedDevice d, List<Home.SharedDevice> others) {
        name(d.name());
        sort(d.sort());
        if (Senses.isSense(d.sort())) Senses.check(d, others);
        else if (WorkCarrier.isWork(d.sort())) {
            if (!Senses.WHICH.matcher(d.which()).matches()) throw new IllegalArgumentException("storage or a scanner is found by where it is plugged in and what it says that it is: set it up with hermod lend <machine> " + d.sort());
        }
        else if (d.sort().equals("usb") ? !d.which().matches("[0-9a-f]{4}:[0-9a-f]{4}") : !d.which().matches("[A-Za-z0-9._-]{0,64}")) {
            throw new IllegalArgumentException(d.sort().equals("usb") ? "a USB device is found by its maker and product, as lsusb shows them: 1d6b:0002" : "say how the device is found in letters, digits, dots, dashes and underscores, 64 at most");
        }
        if (!Pipes.isReachableList(d.address())) throw new IllegalArgumentException("say at which of its addresses the other machine reaches it: --at 10.0.0.2");
        if (d.port() < FIRST_PORT || d.port() > LAST_PORT) throw new IllegalArgumentException("a device is reached at a port from " + FIRST_PORT + " to " + LAST_PORT);
        for (var o : others) {
            if (d.name().equals(o.name())) throw new IllegalArgumentException("another device of this machine is called " + d.name());
            if (d.port() == o.port()) throw new IllegalArgumentException("another device of this machine is reached at port " + d.port());
            // One device is lent one way at a time: as the USB device that it is, or by what is done with it; and under one name.
            if (WorkCarrier.isWork(d.sort()) && d.sort().equals(o.sort()) && d.which().equals(o.which())) throw new IllegalArgumentException("this machine lends that already, under the name " + o.name() + "; stop that first");
            if (d.sort().equals("usb") && WorkCarrier.isWork(o.sort()) && idsOf(o).equals(d.which()) || o.sort().equals("usb") && WorkCarrier.isWork(d.sort()) && idsOf(d).equals(o.which())) {
                throw new IllegalArgumentException("a device is lent as the USB device that it is or by what is done with it, and not both; this machine lends that one already, as " + kind(o.sort()) + ", under the name " + o.name() + "; stop that first");
            }
            // A machine has one of each. Under two names two people could have it at once.
            if (d.sort().equals(o.sort()) && List.of("speakers", "screen").contains(d.sort())) throw new IllegalArgumentException("this machine lends its " + d.sort() + " already, under the name " + o.name() + "; stop that first");
        }
        if (d.sort().equals("printer") && !PrinterCarrier.isQueue(d.which())) throw new IllegalArgumentException(PrinterCarrier.WHICH_QUEUE);
        return d;
    }

    /** The maker and product of storage or a scanner, from what it was written down as: place/maker:product/serial number/part. */
    private static String idsOf(Home.SharedDevice d) { var p = d.which().split("/"); return p.length < 2 ? "" : p[1]; }

    /** Of the devices in the settings, those that can be lent as they are said; the first of two with one name or one port. */
    static List<Home.SharedDevice> lendable(List<Home.SharedDevice> all, Runnable notUnderstood) {
        var out = new ArrayList<Home.SharedDevice>();
        for (var d : all) {
            try {
                out.add(check(d, out));
            } catch (IllegalArgumentException | NullPointerException wrong) {
                notUnderstood.run();
            }
        }
        return List.copyOf(out);
    }

    /**
     * What a carrier tells the other end, as it may pass: a few words, each a small key and a short text that nobody
     * could read as more than one word of a command.
     *
     * @throws IllegalArgumentException if it is more, or other
     */
    static Map<String, String> told(Map<String, String> told) {
        if (told == null) return Map.of();
        if (told.size() > MOST_TOLD) throw new IllegalArgumentException("what the carrier of the device said is more than it may");
        for (var e : told.entrySet()) {
            if (e.getKey() == null || !e.getKey().matches("[a-z]{1,16}") || e.getValue() == null || !e.getValue().matches("[\\x20-\\x7e&&[^\"'`\\\\]]{0," + LONGEST_TOLD + "}")) {
                throw new IllegalArgumentException("what the carrier of the device said is not as it may be");
            }
        }
        return Map.copyOf(told);
    }

    /** For how long, in minutes, as somebody asked: two hours when they did not say. */
    static int minutes(String said) {
        if (said == null || said.isBlank()) return MINUTES;
        if (!said.matches("[0-9]{1,6}") || Integer.parseInt(said) < LEAST || Integer.parseInt(said) > MOST) throw new IllegalArgumentException("a device is lent for a minute at least and for twelve hours at most");
        return Integer.parseInt(said);
    }

    // ── at the door ──

    /** What somebody at another machine, or this one, asks of a device here: to have it, to give it back, or how it is. */
    ObjectNode asked(String what, String personId, String machineId, Map<String, String> params) throws IOException {
        if (params.containsKey("open")) return open(what, personId, machineId, params.get("certificate"), minutes(params.get("for")), params.containsKey("write"));
        if (params.containsKey("close")) return close(what, personId);
        return of(what, personId, machineId);
    }

    private ReentrantLock lock(String what) { return working.computeIfAbsent(what, w -> new ReentrantLock()); }

    private Home.SharedDevice device(String what) {
        return settings.stream().filter(d -> what(d).equals(what)).findFirst().orElseThrow(() -> new IllegalArgumentException("it is not lent now"));
    }

    /**
     * Lend a device to somebody, at the machine that they asked from.
     *
     * @param certificate the certificate of the other end of the protected way, from the request that they signed
     * @param minutes     for how long
     */
    ObjectNode open(String what, String personId, String machineId, String certificate, int minutes) throws IOException { return open(what, personId, machineId, certificate, minutes, false); }

    /** @param writes whether they asked to write to it too: that takes a grant that says so, and is lent only to whoever asks */
    ObjectNode open(String what, String personId, String machineId, String certificate, int minutes, boolean writes) throws IOException {
        var device = device(what);
        // Once more behind the door, by the door's rule: something that stands in for the door must not lend it.
        if (!rights.may(personId, what)) throw new IllegalArgumentException("you may not use that device");
        if (writes && !device.sort().equals("storage")) throw new IllegalArgumentException(NOT_WRITTEN_TO);
        if (writes && !rights.mayWrite(personId, what)) throw new IllegalArgumentException(FOR_READING);
        if (kept(what)) throw new IllegalArgumentException("it is not lent now"); // and nobody is told why
        if (minutes < LEAST || minutes > MOST) throw new IllegalArgumentException("a device is lent for a minute at least and for twelve hours at most");
        LoanKeys.read(certificate); // what is wrong with it is said before anything of a loan that there is ends for it
        var carrier = carriers.get(device.sort());
        if (carrier == null) throw new IllegalArgumentException("this machine cannot lend that yet");
        var one = lock(what);
        try {
            if (!one.tryLock(30, TimeUnit.SECONDS)) throw new IllegalArgumentException("it is in use just now; ask again in a moment");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        boolean other = false; // than it was when they asked
        try {
            if (closed) throw new IllegalArgumentException("it is not lent now");
            var held = loans.get(what);
            // Never said to whom: that somebody has it is all that anybody else learns.
            if (held != null && !(held.personId().equals(personId) && held.machineId().equals(machineId))) throw new IllegalArgumentException("it is in use");
            if (unreturned.containsKey(what)) throw new IllegalArgumentException("it is in use");
            boolean byUsb = device.sort().equals("usb");
            try {
                if (byUsb && !usb.tryLock(30, TimeUnit.SECONDS)) throw new IllegalArgumentException("it is in use just now; ask again in a moment");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
            Loan loan;
            ObjectNode said;
            try {
                if (byUsb && heldByAnother(what)) throw new IllegalArgumentException("another USB device of this machine is lent now");
                if (held != null) other = end(held); // they ask again from where they have it: what they had is ended, and they have it anew
                LoanKeys keys = null;
                boolean begun = false;
                Process way = null;
                var forwarders = new ArrayList<Forwarder>();
                try {
                    keys = LoanKeys.make(under, device.address());
                    keys.trusting(certificate);
                    begun = true;
                    var lent = carrier.lend(device, writes, minutes);
                    lent = new Carrier.Lent(lent.port(), lent.socket(), lent.once(), told(lent.told()));
                    way = pipes.get().lend(keys, device.primary(), device.port(), lent);
                    for (int i = 1; i < device.addresses().size(); i++) {
                        forwarders.add(new Forwarder(device.addresses().get(i) + ":" + device.port(), device.primary() + ":" + device.port()));
                    }
                    var began = clock.instant();
                    var until = began.plus(Duration.ofMinutes(minutes)).truncatedTo(ChronoUnit.MILLIS);
                    loan = new Loan(what, personId, machineId, device, carrier, lent, writes, began, until, keys, way, List.copyOf(forwarders), new AtomicReference<>(began), new AtomicReference<>(began));
                    said = answer(loan);
                } catch (IOException | RuntimeException e) {
                    forwarders.forEach(Forwarder::close);
                    if (way != null) Pipes.stop(way);
                    // Also when it threw: what it began of it, it undoes.
                    if (begun) try {
                        carrier.takeBack(device);
                    } catch (RuntimeException again) {
                        log.warn("hermod: a device ({}) whose loan did not begin could not be taken back", device.sort());
                        // It counts as lent until a look has it back; but where nothing is there that could have begun anything, nothing is out.
                        if (!(e instanceof DevicesHelper.NotThere)) {
                            unreturned.put(what, device);
                            other = true;
                        }
                    }
                    if (keys != null) keys.remove();
                    // For whoever runs this machine: the carrier's words, which name no device and nobody.
                    log.warn("hermod: a device ({}) could not be lent: {}", device.sort(), e.getMessage());
                    // What went wrong here is this machine's, such as an address of its own that will not do, and not the asker's.
                    // Of what they can do something about, they are told the kind of it.
                    if (e instanceof IllegalArgumentException && !NotNow.kind(e.getMessage()).isEmpty()) throw new NotNow(NotNow.kind(e.getMessage()), e);
                    if (e instanceof IllegalArgumentException) throw new IOException(e.getMessage(), e);
                    throw e;
                }
                loans.put(what, loan);
                other = true;
            } finally {
                if (byUsb) usb.unlock();
            }
            theirs.put(what, false); // the helper has hidden it for the loan
            // This ended while it began, and nothing would look after it. Or somebody at this machine said "mine" meanwhile, and was told that it is not out.
            boolean not = true;
            try { not = closed || kept(what); } finally { if (not) end(loan); }
            if (not) throw new IllegalArgumentException("it is not lent now");
            return said;
        } finally {
            one.unlock();
            if (other) tell(what); // once, for all that became of it: also when what they had is ended and they have it not anew
        }
    }

    private static ObjectNode answer(Loan l) throws IOException {
        var o = LocalSocket.JSON.createObjectNode().put("lent", true).put("sort", l.device().sort()).put("address", l.device().primary()).put("port", l.device().port())
            .put("certificate", l.keys().shown()).put("until", l.until().toEpochMilli()).put("once", l.lent().once());
        if (l.device().addresses().size() > 1) {
            var all = o.putArray("addresses");
            l.device().addresses().forEach(all::add);
        }
        var told = o.putObject("told");
        new TreeMap<>(l.lent().told()).forEach(told::put);
        return o;
    }

    /**
     * Whoever has it gives it back, from whichever machine they ask. Of somebody else's loan nothing is ended, and
     * nothing is said.
     */
    ObjectNode close(String what, String personId) throws IOException {
        var said = LocalSocket.JSON.createObjectNode().put("lent", false);
        var going = ending.get(what);
        if (going != null && going.personId().equals(personId)) return said.put("back", false); // it is being taken from them just now, and that may take its time
        var one = lock(what);
        try {
            if (!one.tryLock(10, TimeUnit.SECONDS)) throw new IllegalArgumentException("it is being lent or taken back just now; try again in a moment");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        boolean ended = false;
        try {
            var held = loans.get(what);
            if (held != null && held.personId().equals(personId)) ended = end(held);
        } finally {
            one.unlock();
        }
        if (ended) tell(what);
        // Whoever had it last, also where the loan was over before they gave it back: is it let go, and may it be pulled out? The first says
        // no until all of it is on the stick, and the second yes only when it was looked at now.
        if (!personId.equals(had.get(what)) || loans.containsKey(what)) return said;
        if (isOut(what)) return said.put("back", false);
        return canBePulledOut(what) ? said.put("unplug", true) : said;
    }

    /** That nothing of this machine has that storage mounted or open, by the helper, which looks now. Not where it is another sort, or where that could not be asked. */
    private boolean canBePulledOut(String what) {
        try {
            for (var d : settings) if (what(d).equals(what)) return d.sort().equals("storage") && carriers.get(d.sort()) instanceof WorkCarrier w && w.whether(d).equals(WorkCarrier.FREE);
            return false;
        } catch (IOException | RuntimeException notAsked) {
            return false;
        }
    }

    /**
     * Whoever is at this machine has said that it is theirs: storage of it is there for them from now on, on their desktop as any
     * stick is, until they release it. And whether it can be pulled out as it is.
     *
     * @return what the helper found when it looked: {@link WorkCarrier#FREE}, {@link WorkCarrier#USED} by somebody at this machine,
     *         {@link WorkCarrier#LENT} where it is not let go yet, {@link WorkCarrier#GONE}; or nothing, where that could not be asked
     */
    String toWhoeverIsHere(Home.SharedDevice device) {
        var what = what(device);
        var one = lock(what);
        boolean got = false;
        try {
            got = one.tryLock(2, TimeUnit.SECONDS);
            // Somebody is at it: a loan of it is beginning or ending, and what comes of that is not known yet.
            if (!got || isOut(what)) return WorkCarrier.LENT;
            if (!(carriers.get(device.sort()) instanceof WorkCarrier w)) return "";
            var is = w.show(device);
            if (!is.equals(WorkCarrier.LENT)) theirs.put(what, true);
            return is;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (IOException | RuntimeException notAsked) {
            return "";
        } finally {
            if (got) one.unlock();
        }
    }

    /**
     * Storage that is lent belongs to the house, and the desktop of this machine does not see it; but while somebody here has said
     * "mine" it is theirs, and seen. The helper is told each time that this changes, and after a start once. When it goes back to the
     * house while somebody has it open, it stays theirs until they let it go.
     */
    private void whose() {
        for (var d : settings) {
            var what = what(d);
            if (!d.sort().equals("storage") || !(carriers.get(d.sort()) instanceof WorkCarrier w)) continue;
            boolean now;
            try { now = kept(what); } catch (RuntimeException cannotTell) { continue; }
            if (theirs.get(what) instanceof Boolean known && known == now || isOut(what)) continue;
            if (now) { toWhoeverIsHere(d); continue; }
            var last = askedWhose.get(what);
            if (last != null && clock.instant().isBefore(last.plus(ASKS_WHETHER_OPEN))) continue;
            var one = lock(what);
            if (!one.tryLock()) continue;
            try {
                if (isOut(what)) continue;
                askedWhose.put(what, clock.instant());
                if (w.hide(d)) theirs.put(what, false);
            } catch (IOException | RuntimeException notNow) {
                // asked again a little later; and a loan sees to it by itself, or does not begin
            } finally {
                one.unlock();
            }
        }
    }

    /** How it is, as somebody may be told: all of it if they have it, else only whether it is free, by the rules by which it is lent. */
    ObjectNode of(String what, String personId, String machineId) throws IOException {
        var held = loans.get(what);
        if (held != null && held.personId().equals(personId)) {
            if (held.machineId().equals(machineId)) held.heard().set(clock.instant());
            return answer(held);
        }
        boolean free = !isOut(what) && !heldByAnother(what) && !kept(what);
        return LocalSocket.JSON.createObjectNode().put("lent", false).put("free", free);
    }

    /** What is lent now, by the device's {@code what}. */
    Map<String, Out> lent() {
        var out = new TreeMap<String, Out>();
        for (var m : List.of(ending, loans)) m.forEach((what, l) -> out.put(what, new Out(l.personId(), l.machineId(), l.until())));
        return out;
    }

    /** Whether nothing of this machine keeps a device from being lent now, besides "mine". */
    boolean isFree(String what) { return !isOut(what) && !heldByAnother(what); }

    /** Whether anybody said "mine" for all of this machine, so that this is not lent now. */
    boolean kept(String what) {
        if (!Senses.isSense(sortOf(what))) return rights.mine();
        var carrier = carriers.get(sortOf(what));
        return rights.minePersons() || carrier != null && settings.stream().filter(d -> what(d).equals(what)).anyMatch(carrier::rests);
    }

    /** Which of the two sorts that are a person's are out now, also where one could not be taken back yet. */
    java.util.Set<String> sensesOut() {
        return java.util.stream.Stream.of(loans, ending, unreturned).flatMap(m -> m.keySet().stream()).map(Devices::sortOf).filter(Senses::isSense).collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
    }

    /**
     * That a device cannot be lent just now, and for a reason about which whoever asked can do something. They are told the kind of it,
     * as one of these sentences, and never what this machine found: that can name what is on it, or what runs here. The rest is
     * in this machine's own log.
     */
    static final class NotNow extends IOException {
        private static final long serialVersionUID = 1;
        static final String IN_USE = "it is open or in use at that machine. Ask whoever is there to close it and to unmount it",
            NOTHING = "it is not plugged in there now, or no card is in the reader",
            KIND = "what is plugged in there now is of a kind that is not lent";

        NotNow(String kind, Exception why) { super(kind, why); }

        /** Which of them a refusal of the helper is, by its fixed words; empty where it is none. */
        static String kind(String why) {
            if (why == null) return "";
            if (List.of("that is not lent", "which is lent only when ").stream().anyMatch(why::contains)) return KIND;
            if (List.of("a disk in it is ", "a program of this machine is using it", "somebody at this machine has opened it", "it is lent another way now", "it is lent under another name now").stream().anyMatch(why::startsWith)) return IN_USE;
            if (List.of("it is not plugged in now", "there is no disk in it now", "nothing is on it now", "it was pulled out").stream().anyMatch(why::startsWith) || why.contains(" is not on it now")) return NOTHING;
            return "";
        }
    }

    /** The storage and the scanners that are out now, by their names, also where one could not be let go yet. */
    java.util.Set<String> worksOut() {
        return java.util.stream.Stream.of(loans, ending, unreturned).flatMap(m -> m.keySet().stream()).filter(w -> WorkCarrier.isWork(sortOf(w))).collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
    }

    // ── counting ──

    /** For how long whose devices of each sort were lent, each day from that one on. */
    List<DevicesRan.Total> ran(java.time.LocalDate first) { return ran.since(first); }

    /** What a loan lasted since it was counted last, and no longer than it may last: to the day that it is now. */
    private void count(Loan loan, Instant now) {
        synchronized (loan.counted()) {
            var since = loan.counted().get();
            long seconds = Duration.between(since, now.isAfter(loan.until()) ? loan.until() : now).toSeconds();
            if (seconds <= 0) return;
            var end = since.plusSeconds(seconds); // what is less than a second is counted the next time
            for (var from = since; from.isBefore(end); ) { // to each day what was of it: nobody may have looked for hours, while the machine slept
                var day = rights.today(from);
                var to = rights.today(end).equals(day) ? end : nextDay(from, end, day);
                ran.add(day, loan.personId(), loan.device().sort(), loan.device().owner(), Duration.between(from, to).toSeconds(), 0);
                from = to;
            }
            loan.counted().set(end);
        }
    }

    /** The first whole second after this moment, and not after the end, in which it is another day in the house. */
    private Instant nextDay(Instant from, Instant end, java.time.LocalDate day) {
        long same = 0, other = Duration.between(from, end).toSeconds();
        while (other - same > 1) {
            long middle = (same + other) / 2;
            if (rights.today(from.plusSeconds(middle)).equals(day)) same = middle; else other = middle;
        }
        return from.plusSeconds(other);
    }

    /** The last of a loan, and what was printed in it. What cannot be counted holds up no end of a loan. */
    private void countLast(Loan loan) {
        try {
            var now = clock.instant();
            count(loan, now);
            // To see what is on a stick takes less than a second, and that somebody did it all day is to be seen all the same.
            if (WorkCarrier.isWork(loan.device().sort()) && loan.counted().get().equals(loan.began())) ran.add(rights.today(now), loan.personId(), loan.device().sort(), loan.device().owner(), 1, 0);
            ran.add(rights.today(now), loan.personId(), loan.device().sort(), loan.device().owner(), 0, loan.carrier().documents(loan.device()));
            ran.keep(now, rights.today(now), true);
        } catch (IOException | RuntimeException e) {
            log.warn("hermod: how long a device ({}) was lent could not be written down", loan.device().sort());
        }
    }

    // ── taking back ──

    /**
     * End every loan that may last no longer. Every few seconds: nothing tells this when a grant ends or somebody says
     * "mine", so it is looked at. What can be told without asking anybody is looked at first, so that it is taken back
     * whatever else fails; and where it cannot be told whether somebody may still have it, they may not. It never throws.
     *
     * @return what could not be looked at; empty when everything was
     */
    String look() {
        // What is over ends first, and what does not come back by itself is asked for after that: a stick that is slow to be let go
        // keeps nobody waiting who has just said that the camera is to be off.
        var trouble = overs();
        tidying.lock();
        try {
            tidy();
            again();
            whose();
        } catch (RuntimeException e) {
            said("the devices that are lent could not all be looked at");
        } finally {
            tidying.unlock();
        }
        return trouble;
    }

    /** End every loan that may last no longer: cameras and microphones first. */
    private String overs() {
        looking.lock();
        try {
            if (loans.isEmpty()) {
                said("");
                return "";
            }
            var now = clock.instant();
            var have = settings;
            Boolean mine = null; // asked once, when a loan needs it
            var trouble = "";
            for (var loan : loans.values().stream().sorted(Comparator.comparing((Loan l) -> !Senses.isSense(l.device().sort())).thenComparing(Loan::what)).toList()) {
                boolean there = loan.carrier().isThere(loan.lent());
                if (!there && WorkCarrier.isWork(loan.device().sort())) log.info("hermod: a device ({}) that was lent is not plugged in any more, or what works with it has ended: its loan is over", loan.device().sort());
                boolean over = !now.isBefore(loan.until()) || !have.contains(loan.device()) || !loan.way().isAlive()
                    || Senses.isSense(loan.device().sort()) && !now.isBefore(loan.heard().get().plus(UNHEARD))
                    || !there;
                if (!over) {
                    try {
                        if (Senses.isSense(loan.device().sort())) {
                            over = rights.minePersons();
                        } else {
                            if (mine == null) mine = rights.mine();
                            over = mine;
                        }
                    } catch (RuntimeException e) {
                        mine = true;
                        over = true;
                        trouble = CANNOT_TELL;
                    }
                }
                if (!over) {
                    try {
                        over = !rights.may(loan.personId(), loan.what()) || loan.writes() && !rights.mayWrite(loan.personId(), loan.what()); // what they may only read from now on, they borrow anew
                    } catch (RuntimeException e) {
                        over = true;
                        trouble = CANNOT_TELL;
                    }
                }
                if (over) endUnlessBusy(loan);
                else try { count(loan, now); } catch (RuntimeException e) { /* it is counted at the next look */ }
            }
            try { ran.keep(now, rights.today(now), false); } catch (IOException | RuntimeException e) { if (trouble.isEmpty()) trouble = "how long devices were lent cannot be written down"; }
            said(trouble);
            return trouble;
        } catch (RuntimeException e) {
            var why = "the devices that are lent could not all be looked at";
            said(why);
            return why;
        } finally {
            looking.unlock();
        }
    }

    /**
     * For each device that it lends, until it was done once: what is left of a loan before this service began is taken
     * back, by the carrier, while the device is not lent. Where that fails, it counts as lent until a look has it back. One that is lent now is taken back when its loan ends.
     */
    private void tidy() {
        boolean out = false;
        for (var d : settings) {
            var what = what(d);
            var carrier = carriers.get(d.sort());
            if (carrier == null || tidied.contains(what)) continue; // a carrier that comes later is asked when it has come
            var one = lock(what);
            if (!one.tryLock()) continue; // somebody is at it; the next look is in a few seconds
            try {
                if (loans.containsKey(what)) { tidied.add(what); continue; }
                carrier.leftOver(d);
                tidied.add(what);
            } catch (RuntimeException e) {
                if (untidy.add(what)) log.warn("hermod: what was left of an earlier loan of a device ({}) could not be taken back, and is asked for again: {}", d.sort(), e.getMessage());
                // The helper may only be a moment later than this service. Where it is there and could not, something may still be out.
                if (e.getCause() instanceof DevicesHelper.NotThere) continue;
                tidied.add(what);
                unreturned.put(what, d);
                out |= !Senses.isSense(d.sort());
            } finally {
                one.unlock();
            }
        }
        if (out) tell();
    }

    /** The devices of which it was said already that what was left of them could not be taken back. */
    private final java.util.Set<String> untidy = ConcurrentHashMap.newKeySet();

    /**
     * What was not taken back when its loan ended is asked for again, as what is left of a loan; until that succeeds it
     * counts as lent. Not while somebody is at that device: the next look is in a few seconds.
     */
    private void again() {
        for (var e : List.copyOf(unreturned.entrySet())) {
            var carrier = carriers.get(e.getValue().sort());
            var one = lock(e.getKey());
            if (carrier == null || !one.tryLock()) continue;
            boolean byUsb = e.getValue().sort().equals("usb");
            boolean back = false;
            if (byUsb) usb.lock();
            try {
                carrier.leftOver(e.getValue());
                back = unreturned.remove(e.getKey(), e.getValue());
            } catch (RuntimeException e2) {
                // still not back: it stays counted as lent, and is asked for again at the next look
            } finally {
                if (byUsb) usb.unlock();
                one.unlock();
            }
            if (back) tell(e.getKey());
        }
    }

    /** End it, unless somebody is at that device just now: then the next look does, in a few seconds. */
    private void endUnlessBusy(Loan loan) {
        var one = lock(loan.what());
        if (!one.tryLock()) return;
        boolean ended;
        try {
            ended = end(loan);
        } finally {
            one.unlock();
        }
        if (ended) tell(loan.what());
    }

    /**
     * The end of a loan: the protected way is stopped, the device taken back, and the keys thrown away. Each once, by
     * whoever took the loan out of the list; and each also when another of them fails. Called with the device's own
     * lock held, so that nothing of the next loan of it has begun; whoever calls it tells the house, once they let go.
     *
     * @return whether this ended it, and not somebody before
     */
    private boolean end(Loan loan) {
        // A USB device is not free for the next loan of another until it was taken back: what hands it over would hand
        // it to them too.
        boolean byUsb = loan.device().sort().equals("usb");
        if (byUsb) usb.lock();
        try {
            if (loans.get(loan.what()) != loan) return false;
            ending.put(loan.what(), loan); // before it is out of the other: at no moment does it read free
            had.put(loan.what(), loan.personId());
            if (!loans.remove(loan.what(), loan)) { ending.remove(loan.what(), loan); return false; }
            boolean whole = true;
            // What takes a stream is ended before the way: a way that ends first looks to it like the end of what was sent,
            // and a printer would print half a document.
            boolean streams = loan.lent().takes() != null;
            if (!streams) {
                loan.forwarders().forEach(Forwarder::close);
                try { Pipes.stop(loan.way()); } catch (RuntimeException e) { whole = false; }
            }
            countLast(loan);
            try {
                loan.carrier().takeBack(loan.device());
            } catch (RuntimeException e) {
                whole = false;
                unreturned.put(loan.what(), loan.device());
            }
            if (streams) {
                loan.forwarders().forEach(Forwarder::close);
                try { Pipes.stop(loan.way()); } catch (RuntimeException e) { whole = false; }
            }
            try { loan.keys().remove(); } catch (RuntimeException e) { whole = false; }
            if (!whole) log.warn("hermod: a loan of a device ({}) was not taken back in full", loan.device().sort());
            return true;
        } finally {
            ending.remove(loan.what(), loan);
            if (byUsb) usb.unlock();
        }
    }

    /** Why not everything that is lent is looked after; empty when it is. */
    String problem() { return problem; }

    /** Whatever is left of loans before this: their keys, which nothing uses any more. */
    static void clear(Path under) {
        if (!Files.isDirectory(under)) return;
        try (var all = Files.walk(under)) {
            for (var p : all.sorted(Comparator.reverseOrder()).toList()) {
                if (!p.equals(under)) { try { Files.deleteIfExists(p); } catch (IOException left) { /* tried again at the next start */ } }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("hermod: what was left of earlier loans could not all be thrown away");
        }
    }

    /** Everything that is lent ends with this: what carries it are children of the service. */
    @Override
    public void close() {
        closed = true;
        if (timer != null) timer.shutdownNow();
        for (var loan : List.copyOf(loans.values())) {
            var one = lock(loan.what());
            boolean got;
            try { got = one.tryLock(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); got = false; }
            try {
                end(loan); // the service stops: also when somebody is at it still, it is not left to go on by itself
            } finally {
                if (got) one.unlock();
            }
        }
    }
}
