package org.wyrdsekai.hermod.node;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.TaskExecutor;
import org.wyrdsekai.hermod.nats.HermodService;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The program that runs on each machine: it looks at the cards, says what is free, hears the others, keeps the house
 * list, runs the message server if this machine is a carrier, and answers the commands. On a machine that belongs to no
 * house yet it only waits to be given one.
 */
final class Program implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Program.class);

    /** Everything there is once this machine belongs to a house. */
    record Open(HouseList list, SigningKey key, HouseLink link, HermodService service, Lending cards, Hand hand, FileLedger ledger, Home.Settings settings) {}

    /** The largest answer that one request may ask of a model here, in tokens. */
    static final long MOST_TOKENS = 65_536;

    final Home home;
    final Clock clock;
    final Cards graphics;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "hermod-timer");
        t.setDaemon(true);
        return t;
    });
    /** Beside the other, because a model server or a card may keep it waiting. */
    private final ScheduledExecutorService watch = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "hermod-watch");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean saving = new AtomicBoolean();
    private volatile Open open;
    private LocalSocket socket;
    private Address address;
    final Asking asking = new Asking(this);
    private MessageServer server;
    Operations operations;
    int addressPort = Integer.getInteger("hermod.port", Address.PORT);
    /** The helper that does as root what this machine does for itself when the house asks, and what looks at the packages: others where it is tried out. */
    UpkeepWork.Helper upkeepHelper = UpkeepWork.bySocket(UpkeepWork.SOCKET);
    Nvidia.Run pretends = Nvidia::run;
    long upkeepSecond = 1000;
    volatile UpkeepWork upkeepNow;
    /** The cards as they were last looked at, and which cards and models that was for. */
    private Lending seenCards;
    private List<? extends List<?>> seenCardsOf;

    Program(Home home, Clock clock, Cards graphics) {
        this.home = home;
        this.clock = clock;
        this.graphics = graphics;
        this.pairings = new Pairings(clock);
        this.phoneModels = new PhoneModels((model, keyId) -> home.machine().offer(Offer.MODEL, model, "phone " + keyId.substring(0, 16)), clock, this::tellOfPhones);
        this.framed = new Framed(clock);
        this.serving = new Serving((name, account) -> home.machine().offer(Offer.SERVICE, Serving.what(name), "program " + account), clock, this::tellOfPhones);
        // What takes a stream needs nothing of this machine to be there before it is asked: it says itself what is missing.
        carriers.put("printer", new PrinterCarrier(home.state().resolve("printing"), () -> carry, () -> pipes, () -> letIn));
        var seat = new SeatCarrier(line -> helper().ask(line), () -> letIn);
        carriers.put("speakers", seat);
        carriers.put("screen", seat);
        var sense = new SenseCarrier(line -> helper().ask(line), () -> letIn);
        Senses.SORTS.forEach(s -> carriers.put(s, sense));
        var work = new WorkCarrier(line -> helper().ask(line), () -> letIn, Path.of("/sys"));
        WorkCarrier.SORTS.forEach(s -> carriers.put(s, work));
        this.devices = new Devices(home.state().resolve("lending"), List.of(), carriers, () -> pipes, new Devices.Rights() {
            // Asked while this program begins anew, they wait until it has: nobody loses a device for that.
            @Override public boolean may(String person, String what) {
                synchronized (Program.this) {
                    if (open == null) throw new IllegalStateException("the house is not open");
                    if (Senses.isSense(Devices.sortOf(what))) { // a person's, and by a rule of its own
                        return Program.this.devices.settings().stream().filter(d -> Devices.what(d).equals(what)).anyMatch(d -> Senses.mayUse(open.list(), d, person, clock.instant()));
                    }
                    var thing = deviceThings.get(what);
                    return thing != null && mayByName(open.list(), person, thing, clock.instant());
                }
            }
            @Override public boolean mayWrite(String person, String what) {
                synchronized (Program.this) {
                    if (open == null) throw new IllegalStateException("the house is not open");
                    var thing = deviceThings.get(what);
                    return thing != null && mayByName(open.list(), person, thing, clock.instant(), org.wyrdsekai.hermod.RecordBody.Grant.WRITE);
                }
            }
            @Override public boolean mine() {
                synchronized (Program.this) {
                    if (open == null) throw new IllegalStateException("the house is not open");
                    // Said for all of the machine, and not over: a machine with no card to lend keeps it all the same.
                    var until = open.cards().mine().get(Lending.ALL);
                    return until != null && clock.instant().isBefore(until);
                }
            }
            @Override public boolean minePersons() {
                synchronized (Program.this) {
                    if (open == null) throw new IllegalStateException("the house is not open");
                    return open.cards().isMineHere();
                }
            }
            // Without the lock: it is asked while a loan is ended.
            @Override public java.time.LocalDate today(Instant now) {
                var o = open;
                return o == null ? java.time.LocalDate.ofInstant(now, java.time.ZoneOffset.UTC) : o.list().today(now);
            }
        }, clock);
        this.senses = new Senses(devices, () -> house().list(), clock::instant, () -> house().key().id());
        this.borrowed = new Borrowed(home.state().resolve("borrowing"), home.socket().resolveSibling("borrowed"), carriers, () -> pipes, new Borrowed.Rights() {
            private java.util.Optional<org.wyrdsekai.hermod.OfferTable.Listed> heard(String machine, String what) {
                if (open == null) throw new IllegalStateException("the house is not open");
                return open.service().table().snapshot(clock.instant()).stream().filter(l -> l.machineId().equals(machine) && l.offer().kind().equals(Offer.SERVICE) && l.offer().what().equals(what)).findFirst();
            }
            @Override public boolean may(String person, String machine, String what) {
                synchronized (Program.this) {
                    // As this machine knows it: what it has not heard of now, it does not take back for that.
                    var heard = heard(machine, what);
                    return heard.isEmpty() || mayByName(open.list(), person, heard.get().thing(), clock.instant());
                }
            }
            @Override public boolean busy(String machine, String what) {
                synchronized (Program.this) { return heard(machine, what).filter(l -> l.offer().state() == org.wyrdsekai.hermod.OfferState.BUSY).isPresent(); }
            }
        }, clock);
    }

    /**
     * The offers that take a grant of their own: one for every service of a machine, or for everything, was not
     * meant to say that a machine may be started again. Every door of the house counts it so, and so does whatever
     * shows somebody what they may ask.
     */
    static boolean byNameOnly(Offer offer) { return offer.kind().equals(Offer.SERVICE) && (offer.what().equals(UpkeepWork.WHAT) || Devices.isDevice(offer.what())); }

    /**
     * The offers whose work answers also while they are lent: whoever has a device gives it back through its door and asks
     * there how it is, and anybody else is told by {@link Devices} that it is in use.
     */
    static boolean answersWhileLent(Offer offer) { return offer.kind().equals(Offer.SERVICE) && Devices.isDevice(offer.what()); }

    /**
     * The door's rule for an offer that takes a grant of its own, for whatever looks once more behind the door, where the
     * house list alone would let in a grant for everything: it is theirs; or a grant names it, or they may manage it and a
     * grant lets them use it. In the hours of that grant.
     */
    static boolean mayByName(HouseList list, String personId, org.wyrdsekai.hermod.Thing.OfferOf thing, Instant now) { return mayByName(list, personId, thing, now, org.wyrdsekai.hermod.RecordBody.Grant.USE); }

    /** @param also what one and the same grant has to allow besides the use of it: to write to storage takes a grant that says both */
    private static boolean mayByName(HouseList list, String personId, org.wyrdsekai.hermod.Thing.OfferOf thing, Instant now, String also) {
        boolean manages = list.may(personId, thing, org.wyrdsekai.hermod.RecordBody.Grant.MANAGE, now); // also whose it is, if they are in the house
        if (thing.ownerId().equals(personId)) return manages;
        return list.allowances(personId, thing, org.wyrdsekai.hermod.RecordBody.Grant.USE, now).stream()
            .anyMatch(a -> a.open() && a.grant().may().contains(also) && (manages || org.wyrdsekai.hermod.LocalAdmissionGate.names(a.grant().on(), thing.offer())));
    }

    /** Start, with a house or without. */
    void start() throws IOException {
        operations = new Operations(this);
        devices.start();
        borrowed.start();
        if (home.machine().hasHouse()) open();
        socket = new LocalSocket(home.socket(), operations::answer);
        openAddress();
        watch.scheduleWithFixedDelay(this::look, 1, 1, TimeUnit.SECONDS);
        timer.scheduleWithFixedDelay(() -> {
            var o = open;
            try { if (o != null) o.ledger().trim(clock.instant()); } catch (IOException | RuntimeException e) { log.warn("hermod: the old lines of the door could not be dropped: {}", e.getMessage()); }
        }, 24, 24, TimeUnit.HOURS);
        timer.scheduleWithFixedDelay(() -> { carry(); servePage(); lendSpace(); giveRooms(); }, 60, 60, TimeUnit.SECONDS); // what has ended since changes who may connect
    }

    /** The address for programs, from the moment that one has a key for it. */
    synchronized void openAddress() {
        if (address != null || !operations.hasKeys()) return;
        try {
            address = new Address(addressPort, operations);
            log.info("hermod: programs of this machine find the house's models at http://127.0.0.1:{}/v1", address.port());
        } catch (IOException e) {
            log.warn("hermod: the address for programs cannot be opened at port {}: {}", addressPort, e.getMessage());
        }
    }

    /** Where programs find it, or 0 while nobody needs it. */
    synchronized int addressPort() { return address == null ? 0 : address.port(); }

    /** What there is, or why there is nothing yet. */
    Open house() {
        var o = open;
        if (o == null) throw new IllegalStateException("this machine belongs to no house yet: hermod house create, or hermod install from a machine that does");
        return o;
    }

    boolean hasHouse() { return open != null; }

    /** Take up the house whose list is now in the directory. */
    synchronized void open() throws IOException {
        if (open != null) return;
        var files = home.machine();
        var settings = home.settings();
        var now = clock.instant();
        var list = files.houseList(now);
        var key = files.machineKey();
        // What the cards were seen to do is kept when the service only reads its settings anew and lends the same cards and models
        // as before. A card is lent again a minute after it was last seen at work; without this, every change of whatever else a
        // machine lends would have its cards and models read busy to the whole house for that minute.
        var lends = List.of(settings.cards(), settings.models());
        var cards = seenCards != null && lends.equals(seenCardsOf) ? seenCards : new Lending(home, settings, graphics, clock);
        seenCards = cards;
        seenCardsOf = lends;
        var hand = new Hand(cards, graphics, home.state(), person -> operations.keptFor(person));
        hand.pretends = pretends;
        var own = new OwnWork(this::way, new OwnWork.Proposals() {
            @Override public com.fasterxml.jackson.databind.JsonNode of(String personId) throws IOException { return operations.proposalsFor(personId); }
            @Override public void decline(String personId, String number, String how) throws IOException { operations.declineFor(personId, number, how); }
            @Override public com.fasterxml.jackson.databind.JsonNode used(String personId, String days) throws IOException { return operations.usedFor(personId, days); }
            @Override public com.fasterxml.jackson.databind.JsonNode told(String personId) throws IOException { return operations.toldFor(personId); }
            @Override public void toldDone(String personId, String id) throws IOException { operations.toldDoneFor(personId, id); }
            @Override public void toldAnswer(String personId, String keyId, java.util.Map<String, String> said) throws IOException { operations.toldAnswerFor(personId, keyId, said); }
        }, senses, pairings);
        var models = new ModelWork(cards);
        var services = new java.util.LinkedHashMap<String, TaskExecutor>(); // by the id of their offer
        var offers = new ArrayList<Offer>();
        for (var s : settings.page() == null ? List.of(Hand.WHAT, OwnWork.WHAT) : List.of(Hand.WHAT, OwnWork.WHAT, PageWork.WHAT)) {
            var offer = files.offer(Offer.SERVICE, s);
            offers.add(offer);
            services.put(offer.id(), s.equals(Hand.WHAT) ? hand : s.equals(OwnWork.WHAT) ? own : new PageWork(pairings, settings.page(), this::authorityAt));
        }
        if (settings.rooms() != null) {
            var offer = files.offer(Offer.SERVICE, RoomWork.WHAT);
            offers.add(offer);
            services.put(offer.id(), new RoomWork(this::roomed));
            roomsThing = new org.wyrdsekai.hermod.Thing.OfferOf(settings.ownerId(), key.id(), offer);
        }
        // A device takes a grant that names it: the offer's 'what' says that it is a device, and so every door counts it so.
        // What the settings say of one is checked as 'share-device' checks it: a file may have been written by hand.
        carriersAsTheMachineIs();
        var odd = new boolean[1];
        var lendable = Devices.lendable(settings.devices(), () -> odd[0] = true);
        if (odd[0]) log.warn("hermod: a device in the settings was not understood, and is not lent");
        var lent = new java.util.HashMap<String, org.wyrdsekai.hermod.Thing.OfferOf>();
        for (var d : lendable) {
            if (Senses.isSense(d.sort())) continue; // a person's: no offer, and so nothing of it is said to the house and no grant of the house's opens it
            var offer = files.offer(Offer.SERVICE, Devices.what(d));
            offers.add(offer);
            services.put(offer.id(), new DeviceWork(devices));
            lent.put(offer.what(), new org.wyrdsekai.hermod.Thing.OfferOf(settings.ownerId(), key.id(), offer));
        }
        deviceThings = java.util.Map.copyOf(lent);
        devices.settings(lendable);
        if (settings.upkeep()) {
            // An offer of its own, and so a grant of its own: a machine's hand does not bring this with it.
            var offer = files.offer(Offer.SERVICE, UpkeepWork.WHAT);
            offers.add(offer);
            var upkeep = new UpkeepWork(upkeepHelper, new UpkeepWork.Machine() {
                @Override public String pretended(List<String> command) throws IOException { return pretends.run(command); }
                /** Apart from the cards: no room that runs, no device that is lent, and nothing underway at the door but what asks for this very thing. */
                private boolean nobodyElse() {
                    var o = open;
                    return (o == null || o.service().door().underway().stream().allMatch(u -> u.offer().id().equals(offer.id()))) && rooms().map(r -> !r.anyRuns()).orElse(true)
                        && devices.lent().isEmpty();
                }
                @Override public boolean idle() { return cards.idle() && nobodyElse(); }
                @Override public java.util.OptionalLong quiet(boolean onlyIfIdle) {
                    if (onlyIfIdle && !nobodyElse() || !cards.hold(Duration.ofMinutes(120), onlyIfIdle)) return java.util.OptionalLong.empty();
                    return java.util.OptionalLong.of(cards.stillRunning());
                }
                @Override public void released() { cards.letGo(); }
                @Override public boolean isProgram(String personId) { var p = list.person(personId, clock.instant()); return p.good() && !p.body().livesOn().isEmpty(); }
                @Override public boolean restartDue() { return java.nio.file.Files.exists(java.nio.file.Path.of("/run/reboot-required")); }
            }, home.state().resolve("upkeep.json"), clock::instant);
            upkeep.second = upkeepSecond;
            services.put(offer.id(), upkeep);
            hand.asked = upkeep::last;
            upkeepNow = upkeep;
        }
        var spaceOffer = settings.space() == null ? null : files.offer(Offer.STORAGE, "space", settings.space().dir());
        if (spaceOffer != null) services.put(spaceOffer.id(), new SpaceWork(this::way, this::carried));
        spaceThing = spaceOffer == null ? null : new org.wyrdsekai.hermod.Thing.OfferOf(settings.ownerId(), key.id(), spaceOffer);
        boolean page = settings.page() != null; // where phones are served, their models are offered too
        java.util.function.Supplier<List<Offer>> others = () -> both(both(both(devices.asLent(offers, cards.mineAll()), spaceNow()), page ? phoneModels.offers() : List.of()), serving.offers());
        var ledger = files.ledger(now);
        var link = new HouseLink(list, key, files.natsKey(), clock, this::changed);
        var work = new TaskExecutor() {
            @Override public boolean handles(String t) { return models.handles(t) || serving.handles(t) || services.values().stream().anyMatch(s -> s.handles(t)); }
            @Override public boolean counts(String unit) { return services.values().stream().anyMatch(s -> s.counts(unit)); }
            @Override public TaskResult execute(Job j) { // an offer does its own kind of work and no other
                var does = page && phoneModels.isOf(j.offer().id()) ? phoneModels : serving.isOf(j.offer().id()) ? serving : services.getOrDefault(j.offer().id(), models);
                return does.handles(j.request().taskType()) ? does.execute(j) : TaskResult.notBegun(j.request().envelopeId(), "this offer does not do that");
            }
        };
        // Alone is only who would have company: with nobody else that lends, nothing is counted elsewhere.
        var service = new HermodService(link, list, key, settings.ownerId(), both(cards.offers(), others.get()), work, ledger, clock,
            (f, running) -> page && phoneModels.isOf(f.id()) ? running.stream().noneMatch(x -> x.id().equals(f.id())) : serving.isOf(f.id()) || cards.isFor(f, running), // a phone answers one at a time; a program says itself how many
            () -> !link.isConnected() && list.machines(clock.instant()).stream().anyMatch(m -> m.body().shares() && !m.record().id().equals(key.id())), MOST_TOKENS);
        service.byNameOnly(Program::byNameOnly);
        service.answersWhileLent(Program::answersWhileLent);
        cards.attach(all -> service.offers(both(all, others.get())), service.door()::underway);
        // With the cards held, as they are when they tell it themselves: of two that tell at once, the later one says how it is now.
        tellSpace = () -> { synchronized (cards) { service.offers(both(cards.offers(), others.get())); } };
        devices.onChange(this::tellOfPhones); // a device that was lent, or is free again, is told of as at once as what a phone lends
        service.onEnd(cards::changed);
        service.remoteDoors(link::door);
        service.onNewcomer(link::newcomer);
        open = new Open(list, key, link, service, cards, hand, ledger, settings);
        carry();
        servePage();
        lendSpace();
        giveRooms();
        service.start();
        link.start(service.door(), service::speak, id -> service.table().isThere(id, clock.instant()));
    }

    private static List<Offer> both(List<Offer> one, List<Offer> other) {
        var all = new ArrayList<>(one);
        all.addAll(other);
        return all;
    }

    // ── rooms ──

    private volatile Rooms rooms;
    private volatile org.wyrdsekai.hermod.Thing.OfferOf roomsThing;
    private String roomsProblem = "";

    /** Rooms for people to run programs in, where this machine gives them. Tried again each minute, like the page and the space. */
    private synchronized void giveRooms() {
        var o = open;
        var s = o == null ? null : o.settings().rooms();
        if (rooms != null && s == null) {
            rooms.close();
            rooms = null;
        }
        // The same one goes on with other numbers: a second one beside it would not know what the first is just doing.
        if (rooms != null) rooms.settings(s);
        if (s == null || rooms != null) return;
        try {
            var made = new Rooms(new Incus(home.state().resolve("incus")), home.state().resolve("rooms.json"), s, new Rooms.Rights() {
                // Asked while this program begins anew, they wait until it has: nobody loses a room for that.
                @Override public boolean may(String person) {
                    synchronized (Program.this) {
                        if (open == null || roomsThing == null) throw new IllegalStateException("the house is not open");
                        return open.list().may(person, roomsThing, org.wyrdsekai.hermod.RecordBody.Grant.USE, clock.instant());
                    }
                }
                @Override public java.time.LocalDate today(java.time.Instant now) {
                    synchronized (Program.this) {
                        if (open == null) throw new IllegalStateException("the house is not open");
                        return open.list().today(now);
                    }
                }
                @Override public List<String> cards(String person) {
                    synchronized (Program.this) {
                        if (open == null) throw new IllegalStateException("the house is not open");
                        var now = open;
                        // A card is somebody's in a room as long as they may use that card, and nobody has said "mine now" for it.
                        var out = new ArrayList<String>();
                        now.cards().lendable().forEach((id, f) -> {
                            if (now.list().may(person, new org.wyrdsekai.hermod.Thing.OfferOf(now.settings().ownerId(), now.key().id(), f), org.wyrdsekai.hermod.RecordBody.Grant.USE, clock.instant())) out.add(id);
                        });
                        return out;
                    }
                }
            }, clock);
            made.start(); // it looks by itself in a moment; nothing of Incus is waited for with this program held
            rooms = made;
            roomsProblem = "";
        } catch (IOException | RuntimeException e) {
            var why = String.valueOf(e.getMessage());
            if (!why.equals(roomsProblem)) log.warn("hermod: no rooms can be given: {}", why);
            roomsProblem = why;
        }
    }

    /** What somebody says of their room here, and how it is. */
    private String roomed(String person, java.util.Map<String, String> said) throws IOException {
        var r = rooms;
        if (r == null) throw new IllegalArgumentException("gives no rooms" + (roomsProblem().isEmpty() ? "" : " now")); // why not is for whoever runs the machine
        if (said.containsKey("key")) return r.open(person, said.get("key"), said.containsKey("card")).toString();
        if (said.containsKey("close")) return r.close(person).toString();
        if (said.containsKey("drop")) r.drop(person);
        return r.of(person).toString();
    }

    /** The rooms that this machine gives, if it does now. */
    java.util.Optional<Rooms> rooms() { return java.util.Optional.ofNullable(rooms); }

    /** Why it gives no rooms although it should; empty when it does or is not to. */
    synchronized String roomsProblem() { return rooms == null ? roomsProblem : ""; }

    // ── devices ──

    /** What carries each sort of device, by the sort. A sort with none is neither lent nor borrowed here; a test puts a stand-in in. */
    final java.util.Map<String, Devices.Carrier> carriers = new java.util.concurrent.ConcurrentHashMap<>();
    /** Where the helper as root for devices listens on a machine that was set up to lend or borrow them, and the helper: others where it is tried out. */
    volatile Path devicesSocket = DevicesHelper.SOCKET;
    volatile DevicesHelper devicesHelper;

    /**
     * What carries a USB device comes once this machine was set up to lend or borrow one, which puts the helper's socket
     * there: when the program begins anew, and when somebody here borrows. A carrier that is there already stays.
     */
    void carriersAsTheMachineIs() {
        if (carriers.containsKey("usb") || OnAMac.here() || !java.nio.file.Files.exists(devicesSocket)) return;
        carriers.putIfAbsent("usb", new UsbCarrier(helper()));
    }

    private DevicesHelper helper() {
        var helper = devicesHelper;
        return helper != null ? helper : DevicesHelper.bySocket(devicesSocket);
    }

    /** What prints, plays or shows what arrives, and what lets one account at a socket: others where it is tried out. */
    volatile Path carry = Path.of("/opt/hermod/carry.sh");
    volatile LetIn letIn = LetIn.HERE;
    /** The two ends of the protected way of a loan. A test puts something harmless in the place of socat. */
    volatile Pipes pipes = Pipes.here();
    /** These two outlive a new beginning: a loan goes on when what else this machine lends changes. */
    private final Devices devices;
    private final Senses senses;
    private final Borrowed borrowed;
    /** The offers of the devices that this machine lends, by their 'what'. */
    private volatile java.util.Map<String, org.wyrdsekai.hermod.Thing.OfferOf> deviceThings = java.util.Map.of();

    /** The devices that this machine lends, and to whom each is lent now. */
    Devices devices() { return devices; }

    /** Those of them that are a person's own: cameras and microphones. */
    Senses senses() { return senses; }

    /** The way to another machine's door: the house's messages. Another where two machines are tried out without a message server. */
    volatile java.util.function.Function<String, org.wyrdsekai.hermod.Mesh.Door> doors = id -> house().link().door(id);

    /** What people at this machine have borrowed. */
    Borrowed borrowed() { return borrowed; }

    /** The offer of a device that this machine lends now, by its 'what'. */
    java.util.Optional<org.wyrdsekai.hermod.Thing.OfferOf> deviceThing(String what) { return java.util.Optional.ofNullable(deviceThings.get(what)); }

    // ── space on its disks ──

    /** These two are read without a lock: whoever asks may hold another one. */
    private volatile Space space;
    private volatile org.wyrdsekai.hermod.Thing.OfferOf spaceThing;
    private String spaceProblem = "";
    private volatile Folders folders;
    private boolean foldersStarting;
    private Home.SharedSpace foldersFor;
    private final List<Forwarder> folderForwarders = new ArrayList<>();
    private String foldersProblem = "";
    private List<Offer> spaceSaid = List.of();
    private Runnable tellSpace = () -> { };

    /** Lend it, if this machine is to and its disk is there. Like the page, it is tried again each minute, and holds nothing up. */
    private synchronized void lendSpace() {
        var o = open;
        var s = o == null ? null : o.settings().space();
        if (s == null) {
            carryFolders(null); // what carried folders for a space that is lent no more ends with it
            return;
        }
        if (space == null) {
            try {
                space = new Space(Path.of(s.dir()), s.bytes(), s.address(), s.port(), PageCertificate.own(home.state().resolve("space"), s.address()),
                    new Space.Rights() {
                        @Override public long mayKeep(String person, java.util.Map<String, Long> kept) { return o.list().mayKeep(person, spaceThing, kept, clock.instant()); }
                        @Override public boolean isIn(String person) { return o.list().person(person, clock.instant()).good(); }
                    }, clock);
                spaceProblem = "";
            } catch (IOException | RuntimeException e) {
                var why = e instanceof java.net.BindException ? "nothing can listen at " + s.address() + " port " + s.port() + ": " + e.getMessage() : String.valueOf(e.getMessage());
                if (!why.equals(spaceProblem)) log.warn("hermod: the space cannot be lent: {}", why);
                spaceProblem = why;
            }
        }
        carryFolders(s);
        var now = spaceNow();
        if (now.equals(spaceSaid)) return;
        spaceSaid = now;
        tellSpace.run();
    }

    /**
     * Folders that people's own devices bring, where this machine is to carry them. What carries them is started beside
     * everything else, because it may take a while, and again if it has died or has not been looked after for a while:
     * then nothing holds anybody to what they may keep. It goes on when this program begins anew for some other reason,
     * so that nothing that is on its way is cut off for that.
     */
    private void carryFolders(Home.SharedSpace s) {
        var sp = space;
        var f = folders;
        boolean wanted = s != null && s.folders() > 0 && sp != null;
        if (f != null && (!wanted || !s.equals(foldersFor) || !f.alive() || Duration.between(f.looked(), clock.instant()).compareTo(Duration.ofMinutes(5)) > 0)) {
            var last = f.kept();
            folderForwarders.forEach(Forwarder::close);
            folderForwarders.clear();
            f.close();
            folders = null;
            if (sp != null) sp.also(() -> last); // what is on the disk is still there
        }
        if (folders != null) sp.also(folders::kept); // the space may be a new one
        if (!wanted || folders != null || foldersStarting) return;
        foldersStarting = true;
        foldersFor = s;
        var starter = new Thread(() -> {
            Folders made = null;
            String why = "";
            try {
                var keys = home.state().resolve("folders");
                var part = Syncthing.start(Syncthing.program, keys, Path.of(s.dir()).resolve("folders.index"), s.primary(), s.folders());
                try {
                    made = new Folders(part, Path.of(s.dir()).resolve("folders"), keys.resolve("known.json"), new Folders.Rights() {
                        // Asked while this program begins anew, they wait until it has: nobody is out of the house for that.
                        @Override public boolean isIn(String person) {
                            synchronized (Program.this) {
                                if (open == null) throw new IllegalStateException("the house is not open");
                                return open.list().person(person, clock.instant()).good();
                            }
                        }
                        @Override public boolean shared(String owner, String folder, String person) {
                            synchronized (Program.this) {
                                if (open == null) throw new IllegalStateException("the house is not open");
                                return open.list().may(person, new org.wyrdsekai.hermod.Thing.Data(new org.wyrdsekai.hermod.PrivateData(owner, Folders.dataName(folder))), org.wyrdsekai.hermod.RecordBody.Grant.WRITE, clock.instant());
                            }
                        }
                        @Override public long room(String person) {
                            synchronized (Program.this) {
                                var now = space;
                                long free = now == null || open == null ? -1 : now.free();
                                if (free < 0) return -1;
                                var kept = now.kept();
                                long may = open.list().mayKeep(person, spaceThing, kept, clock.instant());
                                return may == Long.MAX_VALUE ? free : Math.min(may - kept.getOrDefault(person, 0L), free);
                            }
                        }
                    }, clock);
                } catch (IOException | RuntimeException e) {
                    part.close();
                    throw e;
                }
            } catch (IOException | RuntimeException e) {
                why = String.valueOf(e.getMessage());
            }
            synchronized (this) {
                foldersStarting = false;
                var now = open == null ? null : open.settings().space();
                if (made != null && !s.equals(now)) { // it is wanted no more, or otherwise
                    made.close();
                    if (now != null) carryFolders(now);
                } else if (made != null) {
                    if (space != null) space.also(made::kept);
                    made.start();
                    folders = made;
                    for (int i = 1; i < s.addresses().size(); i++) {
                        folderForwarders.add(new Forwarder(s.addresses().get(i) + ":" + s.folders(), s.primary() + ":" + s.folders()));
                    }
                    foldersProblem = "";
                } else {
                    if (!why.equals(foldersProblem)) log.warn("hermod: folders cannot be carried: {}", why);
                    foldersProblem = why;
                }
                notifyAll();
            }
        }, "hermod-folders-start");
        starter.setDaemon(true);
        starter.start();
    }

    /** Wait until what carries the folders is up or is known not to come up; for whoever has just said that it should. */
    synchronized void foldersSettled() {
        long until = System.nanoTime() + 120_000_000_000L;
        while (foldersStarting && System.nanoTime() < until) {
            try { wait(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    /** What somebody says of their folders here, and how those are. */
    private String carried(String person, java.util.Map<String, String> said) throws IOException {
        var f = folders;
        var sp = space;
        var o = open;
        if (f == null || sp == null || o == null) throw new IllegalArgumentException("carries no folders" + (foldersProblem().isEmpty() ? "" : " now: " + foldersProblem()));
        if (said.containsKey("device")) f.mine(person, said.get("device"));
        if (said.containsKey("forget")) f.notMine(person, said.get("forget"));
        if (said.containsKey("drop")) f.drop(person, said.get("drop"));
        if (said.containsKey("again")) f.again(person);
        var s = o.settings().space();
        var kept = sp.kept();
        var primary = s.primary();
        var out = f.of(person).put("at", "tcp://" + (primary.contains(":") ? "[" + primary + "]" : primary) + ":" + s.folders())
            .put("kept", kept.getOrDefault(person, 0L)).put("may", o.list().mayKeep(person, spaceThing, kept, clock.instant()));
        if (s.addresses().size() > 1) {
            var also = out.putArray("also");
            for (int i = 1; i < s.addresses().size(); i++) {
                var extra = s.addresses().get(i);
                also.add("tcp://" + (extra.contains(":") ? "[" + extra + "]" : extra) + ":" + s.folders());
            }
        }
        return out.toString();
    }

    /** The folders that this machine carries, if it does now. */
    java.util.Optional<Folders> folders() { return java.util.Optional.ofNullable(folders); }

    /** Why it carries no folders although it should; empty when it does or is not to. */
    synchronized String foldersProblem() { return folders != null ? "" : foldersStarting ? "what carries them is starting" : foldersProblem; }

    /** The offer as it is now, its size rounded down, so that not every file that comes is news; none while its disk is not there. */
    private List<Offer> spaceNow() {
        var s = space;
        var t = spaceThing;
        long free = s == null || t == null ? -1 : s.free();
        if (free < 0) return List.of();
        var f = t.offer();
        long step = free < 10_000_000_000L ? 100_000_000L : 1_000_000_000L;
        long whole = free / step * step;
        return List.of(new Offer(f.id(), f.kind(), f.what(), whole, org.wyrdsekai.hermod.OfferState.FREE, f.residency())); // also when it is full: whoever keeps something there must get in to let it go
    }

    /** What whoever was let in needs to reach their place. */
    private SpaceWork.Way way() {
        var s = space;
        var o = open;
        if (s == null || o == null || s.free() < 0) return null;
        return (person, writes, removes) -> {
            var shared = o.settings().space();
            var a = LocalSocket.JSON.createObjectNode().put("url", "https://" + shared.primary() + ":" + s.port() + "/").put("pass", s.pass(person, writes, removes));
            if (shared.addresses().size() > 1) {
                var urls = a.putArray("urls");
                for (var addr : shared.addresses()) urls.add("https://" + addr + ":" + s.port() + "/");
            }
            try { a.put("certificate", PageCertificate.own(home.state().resolve("space"), shared.address()).pem()); } catch (IOException e) { throw new IllegalStateException("its certificate cannot be read"); }
            long may = o.list().mayKeep(person, spaceThing, s.kept(), clock.instant());
            var arrived = a.putObject("arrived");
            s.arrived(person).forEach(arrived::put);
            return a.put("kept", s.kept().getOrDefault(person, 0L)).put("may", may).put("free", s.free()).toString();
        };
    }

    /** The space that this machine lends, if it does now. */
    java.util.Optional<Space> space() { return java.util.Optional.ofNullable(space); }

    org.wyrdsekai.hermod.Thing.OfferOf spaceThing() { return spaceThing; }

    /** Why there is no space although there should be; empty when there is. */
    synchronized String spaceProblem() { return space == null ? spaceProblem : ""; }

    // ── the page for phones ──

    /** By the address that each listens at. */
    private final java.util.Map<String, PageServer> pages = new java.util.LinkedHashMap<>();

    /** The authority of the page at one of its addresses, while it is served there under the house's own certificate. */
    private synchronized byte[] authorityAt(String at) {
        var served = pages.get(at);
        return served == null ? null : served.authority();
    }
    /** These outlive a new beginning: a phone may be half way in, and what it has asked once is not to be asked again. */
    final Pairings pairings;
    /** And so do the models that phones lend through this machine: a phone asks for work again within seconds. */
    private final PhoneModels phoneModels;

    /** What phones lend through this machine. It is offered only while this machine serves the page. */
    PhoneModels phoneModels() { return phoneModels; }

    /** The programs of the house that live here and answer its people, for as long as they ask for work. */
    private final Serving serving;
    /** Programs' own pages, kept for a short while for the browsers of phones to fetch. */
    private final Framed framed;

    Framed framed() { return framed; }

    Serving serving() { return serving; }

    synchronized void tellOfPhones() { if (open != null) tellSpace.run(); }
    private final java.util.Map<String, Instant> askedByPhones = new java.util.HashMap<>();
    private final java.util.Map<String, String> certified = new java.util.HashMap<>();
    private Instant certifiedAt = Instant.EPOCH;
    private String pageProblem = "";

    /** Serve the page, if this machine is to. The house goes on without it when that does not work, and it is tried again each minute: an address may come later than this program. */
    private synchronized void servePage() {
        var o = open;
        var p = o == null ? null : o.settings().page();
        if (p == null) return;
        boolean look = !clock.instant().isBefore(certifiedAt.plus(Duration.ofHours(1)));
        if (look) certifiedAt = clock.instant();
        var problems = new ArrayList<String>();
        for (var at : p.addresses()) {
            if (pages.containsKey(at) && !look) continue;
            try {
                // A certificate ends, and the one for a name of one's own is replaced by whatever renews it.
                var certificate = p.byOutsideName(at) ? PageCertificate.of(Path.of(p.outsideCertificate()), Path.of(p.outsideKey()))
                    : p.certificate().isEmpty() ? PageCertificate.own(home.state().resolve("page").resolve(at.replace(':', '_')), at) : PageCertificate.of(Path.of(p.certificate()), Path.of(p.key()));
                if (pages.containsKey(at) && certificate.fingerprint().equals(certified.get(at))) continue;
                var old = pages.remove(at);
                if (old != null) old.close();
                pages.put(at, new PageServer(at, p.port(), certificate, o.key().id(), new PageServer.Answers() {
                    @Override public java.util.Optional<byte[]> keyOf(String personId, String keyId) { return o.list().keyOf(personId, keyId, clock.instant()); }
                    @Override public com.fasterxml.jackson.databind.JsonNode answer(String personId, org.wyrdsekai.hermod.Signs phone, String what, java.util.Map<String, String> args, java.util.function.Consumer<String> pieces) throws Exception {
                        return operations.byPhone(new Operations.Me(personId, phone), what, args, pieces);
                    }
                    @Override public String houseId() { return o.list().houseId(); }
                    @Override public String houseName() { return o.list().house(clock.instant()).body().name(); }
                    @Override public String nameOf(String personId) { return new Words(o.list(), clock.instant()).person(personId); }
                    @Override public java.util.Optional<String> framed(String name) { return framed.kept(name); }
                    @Override public List<PageServer.PageWay> ways() {
                        synchronized (Program.this) {
                            var current = open == null ? null : open.settings().page();
                            if (current == null) return List.of();
                            var b64 = java.util.Base64.getEncoder();
                            var out = new ArrayList<PageServer.PageWay>();
                            for (var addr : current.addresses()) {
                                var served = pages.get(addr);
                                var auth = served != null ? served.authority() : null;
                                if (served == null && !current.byOutsideName(addr) && current.certificate().isEmpty()) continue;
                                var url = current.port() == 0 && served != null ? current.url(addr).replaceFirst(":0$", ":" + served.port()) : current.url(addr);
                                out.add(new PageServer.PageWay(url, auth == null ? "" : b64.encodeToString(auth)));
                            }
                            return out;
                        }
                    }
                }, pairings, askedByPhones, clock));
                certified.put(at, certificate.fingerprint());
                log.info("hermod: the page for phones is at {}", p.url(at));
            } catch (IOException | RuntimeException e) {
                problems.add(e instanceof java.net.BindException ? "nothing can listen at " + at + " port " + p.port() + ": " + e.getMessage() : String.valueOf(e.getMessage()));
            }
        }
        var why = String.join("; ", problems);
        if (!why.isEmpty() && !why.equals(pageProblem)) log.warn("hermod: the page for phones cannot be served: {}", why);
        pageProblem = why;
    }

    /** Why there is no page somewhere although there should be one; empty when there is. */
    synchronized String pageProblem() { return pageProblem; }

    /** The port of the page, or 0. */
    synchronized int pagePort() { return pages.values().stream().findFirst().map(PageServer::port).orElse(0); }

    /** Begin again with the same house, because what this machine lends has changed. */
    synchronized void reopen() throws IOException {
        letGo();
        open();
    }

    private synchronized void letGo() {
        var o = open;
        if (o == null) return;
        open = null;
        pages.values().forEach(PageServer::close);
        pages.clear();
        certifiedAt = Instant.EPOCH;
        pageProblem = "";
        if (space != null) space.close();
        space = null;
        spaceProblem = "";
        spaceSaid = List.of();
        o.service().close();
        o.link().flush();
        o.link().close();
        try { home.machine().keep(o.list().houseKey(), o.list().records(clock.instant())); } catch (IOException e) { log.warn("hermod: the house list could not be written down: {}", e.getMessage()); }
        try { o.ledger().close(); } catch (IOException e) { /* the lock goes with the program */ }
        if (server != null) server.close();
        server = null;
    }

    /**
     * What this machine is to do for the house and does not do now, each by its kind. That the service answers says that it
     * has read what it keeps and is in the house; it answers too where one of these did not start.
     */
    synchronized List<String> notWorking() {
        var o = open;
        var all = new ArrayList<String>();
        if (o == null) return all;
        var self = o.list().machine(o.key().id(), clock.instant());
        if (self.good() && self.body().carries() && (server == null || !server.isRunning())) all.add("the message server of the house");
        if (o.settings().page() != null && !pageProblem.isEmpty()) all.add("the page for phones");
        if (!spaceProblem().isEmpty()) all.add("the space that it lends");
        if (!roomsProblem().isEmpty()) all.add("the rooms");
        return all;
    }

    private void look() {
        var o = open;
        try { if (o != null) o.cards().look(); } catch (RuntimeException e) { log.warn("hermod: the cards could not be looked at", e); }
    }

    /** The list took something in: keep it, and tell the message server. Many at once are kept once. */
    void changed() {
        if (!saving.compareAndSet(false, true)) return;
        try {
            timer.schedule(() -> {
                saving.set(false);
                save();
                carry();
                speak();
            }, 200, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) { /* it is closing, and saves then */ }
    }

    private synchronized void save() {
        var o = open;
        if (o == null) return;
        try { home.machine().keep(o.list().houseKey(), o.list().records(clock.instant())); }
        catch (IOException e) { log.warn("hermod: the house list could not be written down: {}", e.getMessage()); }
    }

    /** Records that were signed here: kept at once, and told to everybody. */
    void signed(List<HouseRecord> records) {
        save();
        house().link().tell(records);
        timer.execute(() -> { carry(); speak(); });
    }

    /** What the list says now may change what is said of an offer, such as that it is kept for somebody. */
    private void speak() {
        var o = open;
        if (o != null) o.service().speak();
    }

    /** Run the message server as the list says now: if this machine is a carrier, for whoever may connect. */
    private synchronized void carry() {
        var o = open;
        if (o == null) return;
        try {
            var self = o.list().machine(o.key().id(), clock.instant());
            if (server == null) {
                if (!self.good() || !self.body().carries()) return;
                var dir = home.state().resolve("carrier");
                server = new MessageServer(Path.of(home.settings().natsServer()), dir, o.list(), o.key().id(), ServerCertificate.loadOrCreate(dir, self.body().carrierAt()), clock);
            }
            server.update();
        } catch (IOException | RuntimeException e) {
            log.warn("hermod: the message server could not be brought in line with the house list: {}", e.getMessage());
        }
    }

    @Override
    public void close() {
        // What carries a loan is this service's child: it ends here, and not some time after.
        devices.close();
        borrowed.close();
        timer.shutdownNow();
        watch.shutdownNow();
        phoneModels.close();
        serving.close();
        synchronized (this) { if (address != null) address.close(); }
        try { if (socket != null) socket.close(); } catch (IOException e) { /* nobody can ask any more either way */ }
        letGo();
        foldersSettled(); // what carries folders may just be starting: it sees that this has ended, and ends too
        synchronized (this) {
            folderForwarders.forEach(Forwarder::close);
            folderForwarders.clear();
            if (folders != null) folders.close();
            folders = null;
            if (rooms != null) rooms.close(); // the rooms themselves go on: they are the people's, and not this program's children
            rooms = null;
        }
    }
}
