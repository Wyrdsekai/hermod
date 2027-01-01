package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.DefaultRouter;
import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.NameKey;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferTable;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.Revocation;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Signs;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.Thing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What can be asked of the program on a machine, by its commands now, and later by the page and by agents. Looking needs
 * nothing. A change is made in two steps: it is said in sentences what will be different, and then a person signs, with
 * their PIN or with the passphrase of the house. Nothing is decided here: the list and the door decide.
 */
final class Operations implements Address.Answers {

    private static final Duration PLAN_LASTS = Duration.ofMinutes(10);

    /** Who signs: the person who asked, the owner with the key their id is made from, or the house. */
    enum By { ME, OWNER, HOUSE }

    /** @param renews the record that this one goes on from, or null */
    record Step(RecordBody body, By by, Duration lasts, HouseRecord renews, Look look) {
        Step(RecordBody body, By by) { this(body, by, NewHouse.LASTS, null); }
        Step(RecordBody body, By by, Duration lasts, HouseRecord renews) { this(body, by, lasts, renews, null); }
    }

    /**
     * How it was found that a key is whose the house's own key will say it is: the machines looked, and nobody compares anything.
     */
    enum Look {
        /** It answered the code on the screen of whoever has the passphrase, read by the app or typed at the computer that has the key. */
        SCAN,
        /** It was made by this program, on this machine, and whoever it belongs to says which account has it and types its PIN: see {@code showsTheirs}. */
        HERE,
        /** The house's own key said it before, of the same key. */
        BEFORE
    }

    interface After { void run() throws IOException; }

    /** What a new machine is given once the house has signed for it. Only whoever signed sees it. */
    interface Gives { JsonNode what() throws IOException; }

    /** What can only be signed once the house's paper is open: a key that follows from it. */
    private interface Late { List<Step> steps(OwnerSecret secret) throws IOException; }

    /** A change that was said and not yet signed. */
    /** @param theirs the account of this machine that somebody has to say is theirs, with its PIN, because the house is to say whose key it holds; or empty */
    private record Plan(String user, String personId, List<String> says, List<Step> steps, After after, Gives gives, Instant until, Late late, String theirs) {
        boolean needsHouse() { return late != null || steps.stream().anyMatch(s -> s.by() != By.ME); }
    }

    /**
     * Somebody at this computer who asked to be let in. Their key is here and nowhere else until they are.
     *
     * @param madeHere whether this program made the key; not where it came from 24 words, which somebody else may have made or seen
     */
    private record Waiting(String user, String name, SigningKey key, String storageKey, boolean madeHere) {}

    private final Program program;
    private final Pins pins;
    private final Map<String, Plan> plans = new HashMap<>();
    private final Map<String, Waiting> waiting = new TreeMap<>();

    Operations(Program program) {
        this.program = program;
        this.pins = new Pins(people(), program.clock);
        this.told = new Told(program.home.state().resolve("told.json"), this::list, this::now);
    }

    /** What the programs that live here tell people and ask them, until those people look. */
    private final Told told;

    private Path people() { return program.home.state().resolve("people"); }

    private Path ownerSecret() { return program.home.state().resolve("owner-secret.json"); }

    private Instant now() { return program.clock.instant(); }

    private HouseList list() { return program.house().list(); }

    private Words words() { return new Words(list(), now(), () -> program.house().service().table().snapshot(now())); }

    /** Whoever asks, as the house knows them, and what signs for them: a key on this machine, or their phone. */
    record Me(String personId, Signs key) {
        boolean byPhone() { return !(key instanceof SigningKey); }
        /** Whether this is the key that their id is made from. Only that one adds keys and takes them away; of the owner it is behind the passphrase. */
        boolean isFirstKey() { return key.id().equals(personId); }
    }

    private java.util.Optional<String> personOf(String user) throws IOException { return java.util.Optional.ofNullable(program.home.settings().people().get(user)); }

    Me me(String user) throws IOException {
        var id = personOf(user).orElseThrow(() -> new IllegalArgumentException("the house does not know you on this machine yet: hermod hello <your name>"));
        return new Me(id, KeyFile.load(keyFile(user)));
    }

    private Path keyFile(String user) {
        if (!user.matches("[A-Za-z0-9_][A-Za-z0-9_.$-]{0,63}(:[A-Za-z0-9_.-]{1,32})?")) throw new IllegalArgumentException("this user name cannot be used here");
        return people().resolve(user + "-key.json");
    }

    /** A program of somebody at this computer, such as an agent, has a name of its own here. No user name has a colon in it. */
    static String programOf(String user, String name) {
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,31}")) throw new IllegalArgumentException("a program's name has letters, digits, dots and dashes");
        return user + ":" + name;
    }

    /**
     * What a program may ask of the Hermod on its machine. A program in somebody's account cannot be told from whatever
     * else runs there, and looks, asks a model and proposes. A program of the house has an account to itself, and may
     * ask more, by one rule: it does not sit at its machine. Whatever it asks goes through a door as itself, also on
     * this machine, and is let in by what it was given; nothing comes to it from being here, as it does to a person at
     * the keyboard. It has no PIN, so what takes one stays with a person, and it signs nothing for the house's list.
     */
    private JsonNode fromProgram(String program, String what, Map<String, String> args) throws Exception {
        if (!program.contains(":")) {
            var me = me(program);
            // The machine that is asked: this one, unless it names another. What is to be woken is no machine of the house while it sleeps.
            var machine = what.equals("wake") || !args.containsKey("machine") ? this.program.house().key().id() : words().machineId(args.get("machine"));
            switch (what) {
                case "list": return theHouse(me, args);
                case "serve": {
                    // It says that it answers by asking for something to answer, and answers for as long as it goes on asking.
                    var serving = this.program.serving();
                    if (args.containsKey("stop")) {
                        serving.stop(program);
                        return object().put("serving", false);
                    }
                    var work = serving.serve(program, programName(program), Serving.HELD);
                    var o = object().put("serving", true);
                    if (work != null) {
                        var q = o.putObject("question").put("id", work.id()).put("person", work.personId()).put("key", work.keyId()).put("machine", work.machineId());
                        if (work.pieces()) q.put("pieces", true); // whoever asks reads along, if the program answers in pieces
                        if (!work.text().isEmpty()) q.put("text", work.text());
                        if (!work.frame().isEmpty()) q.put("frame", work.frame());
                    }
                    return o;
                }
                case "answer": {
                    // What it has written so far, for whoever asked to read along: more of it follows, and the whole ends it.
                    if (args.containsKey("piece")) return object().put("taken", this.program.serving().piece(program, need(args, "id"), args.get("piece")));
                    // Whether somebody still waited for it: they may have gone, or its time may have passed.
                    return object().put("taken", this.program.serving().answer(program, need(args, "id"), args.getOrDefault("text", ""), args.getOrDefault("page", ""), args.getOrDefault("failed", "")));
                }
                // A machine that was told to brings itself up to date, or starts again, for a program that was given that.
                case "update", "restart": return upkeep(me, what, args);
                case "look": return text(atMachine(me, machine, Hand.WHAT, Hand.LOOK, Map.of()));
                case "mine": {
                    var q = new HashMap<>(args);
                    q.remove("machine");
                    return text(atMachine(me, machine, Hand.WHAT, Hand.MINE, q));
                }
                case "kept": return LocalSocket.JSON.readTree(atMachine(me, machine, Hand.WHAT, Hand.KEPT, Map.of()));
                case "wake": {
                    if (args.containsKey("card")) throw new IllegalArgumentException("which card a machine is called by is said by a person at this machine");
                    return wakeByDoors(me, need(args, "machine"));
                }
                case "used": return used(me, args.getOrDefault("days", "31"));
                case "keep-open": {
                    if (args.containsKey("removes")) throw new IllegalArgumentException("to remove copies takes somebody's PIN, and a program has none");
                    return keepOpen(program, me, args);
                }
                case "folders": {
                    if (args.containsKey("drop")) throw new IllegalArgumentException("to take a folder away takes somebody's PIN, and a program has none");
                    return folders(program, me, args);
                }
                case "room": {
                    if (args.containsKey("drop")) throw new IllegalArgumentException("to take a room away takes somebody's PIN, and a program has none");
                    return room(program, me, args);
                }
                // Alone in its account, it names what it borrows itself, as it opens a room.
                case "use": {
                    // A device of any kind goes into this machine as if somebody had plugged it in here: a person at it says so, and no program.
                    if (args.containsKey("whatever-it-is")) throw new IllegalArgumentException("that a device of any kind is taken here is for a person at this machine to say, and not for a program");
                    return use(program, me, args);
                }
                case "which-device": return whichDevice(program, me, args);
                case "devices": return devices(program, args);
                default: break;
            }
        }
        return switch (what) {
            case "status" -> {
                var s = (ObjectNode) status(program);
                s.remove("senses"); // that a camera of this machine is in use is for people who are at it
                yield s;
            }
            case "me" -> object().put("person", me(program).personId()).put("house", list().houseId());
            case "can" -> lines(words().can(me(program).personId()));
            case "models" -> models(me(program));
            case "updates" -> updates(me(program), false);
            case "ask" -> ask(me(program), args);
            case "say" -> say(me(program), args);
            case "propose" -> propose(program, args);
            case "proposed" -> proposedBy(program);
            case "tell" -> tell(program, args);
            case "told" -> toldBy(program, args);
            // Its key for the address: a program in a person's account is given it by that person, with their PIN.
            case "program-key" -> { if (program.contains(":")) throw new IllegalArgumentException("a program can look, ask and propose"); yield newKeyFor(program); }
            default -> throw new IllegalArgumentException("a program can look, ask and propose");
        };
    }

    JsonNode answer(String asker, String what, Map<String, String> given) throws Exception {
        var user = asker;
        var args = given;
        // Root keeps copies of the machine itself, as one of its people: it could read their key here anyhow.
        if (asker.equals(ROOT) && what.equals("keep-open") && given.containsKey("for-user")) {
            args = new HashMap<>(given);
            user = args.remove("for-user");
        }
        return answerTo(user, what, args);
    }

    private JsonNode answerTo(String user, String what, Map<String, String> args) throws Exception {
        if (args.containsKey("as")) { // asked by a program of this user, as itself: it looks, and no more
            var program = programOf(user, args.get("as"));
            if (personOf(program).isEmpty()) throw new IllegalArgumentException("the house does not know '" + args.get("as") + "' on this machine: hermod program add " + args.get("as"));
            return fromProgram(program, what, args);
        }
        // A program of the house has an account to itself: whatever asks from there is the program, and is held to
        // what a program may ask, whoever started it.
        if (isHouseProgram(user) && !what.equals("program-take")) return fromProgram(user, what, args);
        return switch (what) {
            case "status" -> statusForUser(user, args.containsKey("versions"));
            case "look" -> text(atThisOrAnother(user, args, Hand.LOOK));
            case "mine" -> text(atThisOrAnother(user, args, Hand.MINE));
            case "page" -> page(user, args);
            case "share-space" -> shareSpace(user, args);
            case "kept" -> {
                var machine = args.getOrDefault("machine", "");
                if (machine.isEmpty() || words().machineId(machine).equals(program.house().key().id())) yield kept();
                yield LocalSocket.JSON.readTree(atMachine(me(user), words().machineId(machine), Hand.WHAT, Hand.KEPT, Map.of()));
            }
            case "drop-kept" -> dropKept(user, args);
            case "keep-open" -> keepOpen(user, me(user), args);
            case "folders" -> folders(user, me(user), args);
            case "share-rooms" -> shareRooms(user, args);
            case "room" -> room(user, me(user), args);
            case "rooms" -> roomsHere(user, args);
            case "share-device" -> shareDevice(user, args);
            case "use" -> {
                if (!user.equals(ROOT)) yield use(user, me(user), args);
                if (!args.containsKey("stop")) throw new IllegalArgumentException("root borrows nothing: ask as yourself, without sudo");
                yield giveBackHere(args);
            }
            case "which-device" -> whichDevice(user, me(user), args);
            case "devices" -> devices(user, args);
            case "asks" -> asks(me(user));
            case "pair" -> pair(me(user), args);
            case "paired" -> paired(user, me(user), args);
            case "let-in" -> letInBegins(user, me(user), args);
            case "confirm" -> confirmBegins(user, me(user), args);
            case "confirmed" -> confirmed(user, me(user), args);
            case "code" -> code(user, me(user), args);
            case "code-seen" -> codeSeen(user, args);
            case "phones" -> phones(me(user));
            case "people" -> {
                var o = (ObjectNode) peopleOfTheHouse();
                personOf(user).filter(id -> list().person(id, now()).good()).ifPresent(id -> o.put("you", id.substring(0, 16)));
                if (o.has("you")) o.put("youAre", whatTheHouseSaysOf(personOf(user).orElseThrow()));
                if (o.has("you")) o.put("further", !me(user).isFirstKey()); // whose it is was told to this computer, and is not of its own key
                yield o;
            }
            case "can" -> can(user, args);
            case "who" -> lines(words().whoMayUse(words().machineId(need(args, "machine"))));
            case "cards" -> cards();
            case "me" -> object().put("person", me(user).personId()).put("house", list().houseId());
            case "counts" -> object().put("counts", list().machine(org.wyrdsekai.hermod.Keys.idOf(java.util.Base64.getDecoder().decode(need(args, "key"))), now()).good());
            case "measure" -> measure(args);
            case "carriers" -> carriers();
            case "hosts" -> {
                var o = object();
                var a = o.putArray("hosts");
                program.home.settings().hosts().forEach((name, host) -> a.addObject().put("name", name).put("host", host));
                yield o;
            }
            case "keys" -> keys(user, args);
            case "ready" -> { // for the install scripts, once it answers
                needRoot(user);
                var o = object();
                program.notWorking().forEach(o.putArray("not")::add);
                yield o;
            }
            case "join" -> joinHouse(user, args);
            case "share" -> share(user, args);
            case "share-models" -> shareModels(user, args);
            case "models" -> models(me(user));
            case "ask" -> ask(me(user), args);
            case "say" -> say(me(user), args);
            case "program-key" -> programKey(user, args);
            case "program-take" -> takeProgram(user, args);
            case "proposals" -> proposals(user);
            case "decline" -> { dropProposal(user, need(args, "number"), how(args)); yield text("gone"); }
            case "upkeep" -> upkeep(me(user), need(args, "what"), args);
            case "share-upkeep" -> shareUpkeep(user, args);
            case "config" -> config(user, args);
            case "notices-setting" -> object().put("enabled", program.home.settings().notices());
            case "told" -> toldTo(me(user));
            case "told-done" -> { var it = oneTold(me(user), need(args, "id")); atMachine(me(user), words().machineId(it.path("machine").asText()), OwnWork.WHAT, OwnWork.TOLD_DONE, Map.of("id", it.path("id").asText())); yield text("put away"); }
            case "answer" -> answerAtAKeyboard(user, args);
            case "pin" -> pin(user, args);
            case "hello" -> args.containsKey("words") ? withPaper(user, args) : hello(user, args);
            case "house-create" -> create(user, args);
            case "house-restore" -> restore(user, args);
            case "list" -> {
                needRoot(user);
                yield theList();
            }
            case "news" -> { // the whole list, for a machine that cannot hear it
                if (!list().may(me(user).personId(), new Thing.People(list().houseId()), Grant.MANAGE, now())) throw new IllegalArgumentException("that is for whoever manages the house");
                yield theList();
            }
            case "reached" -> { // how a machine is reached from here, after this computer took the place of a lost one
                if (!list().may(me(user).personId(), new Thing.People(list().houseId()), Grant.MANAGE, now())) throw new IllegalArgumentException("that is for whoever manages the house");
                var s = program.home.settings().withHost(words().machine(words().machineId(need(args, "name"))), args.getOrDefault("host", "")); // none, where it is reached by its own name
                program.home.keep(args.getOrDefault("cards", "").isBlank() ? s : s.withWaking(need(args, "name"), String.join(",", Waking.addresses(args.get("cards")))));
                yield text("");
            }
            case "page-heard" -> { // for 'hermod page': whether this machine has heard since then that that one serves the page
                var since = Instant.ofEpochMilli(Long.parseLong(need(args, "since")));
                var there = args.getOrDefault("machine", "").isEmpty() ? program.house().key().id() : words().machineId(args.get("machine"));
                yield object().put("since", now().toEpochMilli()).put("heard", program.house().service().table().snapshot(now()).stream().anyMatch(l -> isThePage(l) && l.machineId().equals(there) && l.heardAt().isAfter(since)));
            }
            case "hear" -> hear(user, args);
            case "wake" -> wake(me(user), args);
            case "used" -> used(me(user), args.getOrDefault("days", "31"));
            case "updates" -> updates(me(user), true);
            case "plan" -> plan(user, args);
            case "sign" -> sign(user, args);
            default -> throw new IllegalArgumentException("this version does not know '" + what + "'");
        };
    }

    private static String need(Map<String, String> args, String name) {
        var v = args.get(name);
        if (v == null || v.isBlank()) throw new IllegalArgumentException("'" + name + "' is missing");
        return v;
    }

    private static ObjectNode object() { return LocalSocket.JSON.createObjectNode(); }

    private static ObjectNode text(String s) { return object().put("text", s); }

    private static JsonNode lines(List<Words.Line> all) {
        var o = object();
        var a = o.putArray("lines");
        all.forEach(l -> a.addObject().put("id", l.id().substring(0, 8)).put("text", l.text()));
        return o;
    }

    // ── looking ───────────────────────────────────────────────────────────

    /** Every machine, and of what it lends the things that whoever asks may use. A user the house does not know sees this machine. */
    private JsonNode status(String user) throws IOException { return statusForUser(user, false); }

    private JsonNode statusForUser(String user, boolean versions) throws IOException {
        var me = personOf(user).orElse("");
        Me caller = null;
        if (versions && !me.isEmpty()) {
            try { caller = me(user); } catch (IllegalArgumentException | IOException ignored) { /* local status still works */ }
        }
        return status(me, true, caller);
    }

    /** @param atKeyboard whoever sits at this machine sees all of it */
    private JsonNode status(String me, boolean atKeyboard) { return status(me, atKeyboard, null); }

    /** @param caller non-null only when {@code hermod upgrade} explicitly requests remote software versions */
    private JsonNode status(String me, boolean atKeyboard, Me caller) {
        var o = object();
        if (atKeyboard) o.put("runs", Kind.here().word); // which kind of hermod it is; whoever may look at the machine from elsewhere reads it there
        if (!program.hasHouse()) return o.put("house", "");
        var h = program.house();
        var now = now();
        var house = h.list().house(now);
        o.put("house", house.good() ? house.body().name() : "").put("carrier", h.link().carrier().orElse(""))
            .put("person", me.isEmpty() ? "" : words().person(me)).put("carriers", h.list().carriers(now).size());
        var offers = h.service().table().snapshot(now);
        var all = o.putArray("machines");
        for (var m : h.list().machines(now)) {
            var id = m.record().id();
            boolean here = id.equals(h.key().id());
            if (me.isEmpty() && !here) continue;
            boolean there = here || h.service().table().isThere(id, now);
            var x = all.addObject().put("id", id).put("name", m.body().name()).put("owner", words().person(m.body().ownerId())).put("here", here).put("there", there)
                .put("expected", m.body().expected()).put("carrier", m.body().carries());
            h.service().table().lastHeard(id).ifPresent(t -> x.put("heard", Hand.span(Duration.between(t, now)) + " ago"));
            // Software version is not a protocol version. Only queried on explicit upgrade checks; older hands simply report none.
            var version = here ? Kind.VERSION : "";
            if (!here && there && atKeyboard && caller != null) {
                try { version = atMachine(caller, id, Offer.SERVICE, Hand.WHAT, Hand.VERSION, Map.of(), null, false).strip(); }
                catch (IllegalArgumentException oldOrRefused) { /* it can still be upgraded by its name */ }
            }
            x.put("version", version);
            x.put("busy", offers.stream().anyMatch(l -> l.machineId().equals(id)
                && (l.offer().state() == org.wyrdsekai.hermod.OfferState.LENT || l.offer().state() == org.wyrdsekai.hermod.OfferState.COMING_BACK)));
            var of = x.putArray("offers");
            for (var l : offers) {
                if (!l.machineId().equals(id)) continue;
                boolean hand = l.offer().kind().equals(Offer.SERVICE) && l.offer().what().equals(Hand.WHAT);
                if (hand && mayEverUse(me, l)) x.put("hand", true); // whether they may say "mine" there
                if (hand || Words.isPlumbing(l.offer().kind(), l.offer().what())) continue;
                // The model of somebody's phone is shown to them and to whom they gave it, and to nobody for the house's sake.
                var phone = PhoneModels.phoneOf(l.offer());
                if (phone.isPresent() && !list().may(me, new Thing.Data(phone.get()), Grant.READ, now())) continue;
                var what = l.offer().kind().equals(Offer.STORAGE) ? l.offer().what() + ", " + amount(l.offer().size()) : phone.isPresent() ? l.offer().what() + ", on " + words().person(phone.get().personId()) + "'s phone" : l.offer().what();
                if (here && atKeyboard || mayEverUse(me, l)) of.addObject().put("kind", l.offer().kind()).put("what", what).put("state", l.offer().state().word());
            }
            // On a phone, which may be far away, a machine that has nothing for somebody is none of their business.
            if (!atKeyboard && of.isEmpty() && !x.has("hand") && !mayManageAny(me)) all.remove(all.size() - 1);
            if (here && atKeyboard) h.cards().mine().forEach((card, until) -> x.put("mine", "until " + words().day(until)));
        }
        // Whoever is at this machine, known to the house or not, sees that a camera or a microphone of it is in use: neither whose nor by whom.
        if (atKeyboard) {
            var senses = o.putArray("senses");
            program.devices().sensesOut().forEach(senses::add);
        }
        return o;
    }

    private boolean mayManageAny(String personId) { return list().may(personId, new Thing.People(list().houseId()), Grant.MANAGE, now()); }

    /** Also outside its hours: somebody who may use it on Saturdays wants to see that it is there. */
    private boolean mayEverUse(String personId, OfferTable.Listed l) { return mayEverUse(personId, l.thing()); }

    private boolean mayEverUse(String personId, Thing.OfferOf thing) {
        if (thing.ownerId().equals(personId)) return true;
        var covering = list().allowances(personId, thing, Grant.USE, now());
        // What takes a grant of its own is shown, and asked, only to whoever has one that names it: as its door counts it.
        boolean byName = Program.byNameOnly(thing.offer()) && !list().may(personId, thing, Grant.MANAGE, now());
        return byName ? covering.stream().anyMatch(a -> org.wyrdsekai.hermod.LocalAdmissionGate.names(a.grant().on(), thing.offer())) : !covering.isEmpty();
    }

    /** Ask the hand of a machine. Here, anybody at this computer may; elsewhere it goes through that machine's door like any other request. */
    private String atThisOrAnother(String user, Map<String, String> args, String question) throws IOException {
        var h = program.house();
        var machine = args.getOrDefault("machine", "");
        var id = machine.isEmpty() ? h.key().id() : words().machineId(machine);
        if (id.equals(h.key().id())) return question.equals(Hand.LOOK) ? h.hand().look() : mineHere(user, args);
        return atMachine(me(user), id, Hand.WHAT, question, args);
    }

    /**
     * "Mine", or the end of it, said by somebody at this machine. For its cameras and microphones that holds until the
     * account that said it releases it here, or root does, or its time is over: whoever looks through one may have this
     * machine's hand, or an account on it, and would switch it on again from where they are.
     */
    private String mineHere(String user, Map<String, String> args) {
        boolean all = !args.containsKey("release") && args.getOrDefault("card", Lending.ALL).equals(Lending.ALL);
        var seats = all ? program.devices().settings().stream().filter(d -> List.of("speakers", "screen").contains(d.sort()) && isOut(d)).toList() : List.<Home.SharedDevice>of(); // before anything is ended
        boolean looks = !program.devices().sensesOut().isEmpty() || !program.devices().worksOut().isEmpty(); // then mineOf ends all of it
        var said = mineOf(user, args);
        if (!looks && !seats.isEmpty()) endsNow();
        for (var d : seats) {
            boolean screen = d.sort().equals("screen");
            said += "\n" + (isOut(d) ? d.name() + ": what another machine " + (screen ? "shows" : "plays") + " here has not ended yet, and this machine goes on trying to end it. Say this again in a moment"
                : "what another machine " + (screen ? "showed" : "played") + " here was ended: " + d.name() + " is this machine's again");
        }
        for (var sort : all ? program.devices().sensesOut() : java.util.Set.<String>of()) said += "\nA " + sort + " of this machine is still on: it could not be ended yet, and this machine goes on trying to. Say this again in a moment";
        return said;
    }

    private boolean isOut(Home.SharedDevice d) { return !program.devices().isFree(Devices.what(d)); }

    /** For so long whoever says "mine" waits for what is lent to end. The person at the machine comes first: a helper that hangs does not keep them waiting, and what has not ended by then is said. */
    static volatile Duration endsWithin = Duration.ofSeconds(4);

    /** What is lent and may be lent no longer ends now, and not in a few seconds. Where that takes longer than somebody can be kept waiting, it goes on without them. */
    private void endsNow() {
        var looks = Thread.ofVirtual().start(() -> program.devices().look());
        try { looks.join(endsWithin); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /**
     * The storage of this machine is there for whoever said "mine" from now on; and what the helper found when it looked, by its name.
     * A helper that hangs keeps nobody waiting here either: of what it has not answered in that time, nothing is promised.
     *
     * @param left of the time that they are kept waiting at most; a quarter of it this has in any case
     */
    private Map<String, String> storageIsTheirs(Duration left) {
        var all = program.devices().settings().stream().filter(d -> d.sort().equals("storage")).toList();
        var found = new java.util.concurrent.ConcurrentHashMap<String, String>();
        var asks = Thread.ofVirtual().start(() -> all.forEach(d -> found.put(d.name(), program.devices().toWhoeverIsHere(d))));
        try { asks.join(left.compareTo(endsWithin.dividedBy(4)) > 0 ? left : endsWithin.dividedBy(4)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        var said = new HashMap<String, String>();
        for (var d : all) said.put(d.name(), found.getOrDefault(d.name(), isOut(d) ? WorkCarrier.LENT : ""));
        return said;
    }

    private String mineOf(String user, Map<String, String> args) {
        var cards = program.house().cards();
        var said = program.house().hand().mine(args);
        if (!args.getOrDefault("card", Lending.ALL).equals(Lending.ALL)) return said;
        boolean release = args.containsKey("release");
        cards.saidHere(user, user.equals(ROOT), release ? null : Duration.ofMinutes(Long.parseLong(args.getOrDefault("minutes", Long.toString(Lending.MINE_LASTS.toMinutes())))));
        var out = release ? java.util.Set.<String>of() : program.devices().worksOut();
        long began = System.nanoTime();
        boolean hides = release && program.devices().settings().stream().anyMatch(d -> d.sort().equals("storage"));
        if (!program.devices().sensesOut().isEmpty() || !out.isEmpty() || hides) endsNow(); // off now, and not in a few seconds; and hidden again now, where nobody has it open
        if (hides) {
            for (var d : program.devices().settings()) if (d.sort().equals("storage")) said += "\n" + d.name() + " is the house's to borrow again, and hidden from the desktop of this machine as soon as nobody here has it open";
        }
        if (!release) {
            var found = storageIsTheirs(endsWithin.minusNanos(System.nanoTime() - began));
            var still = program.devices().worksOut();
            for (var d : program.devices().settings()) {
                var what = Devices.what(d);
                if (d.sort().equals("storage")) said += "\n" + d.name() + switch (found.get(d.name())) {
                    case WorkCarrier.LENT -> ": not yet. Whoever borrowed it is not done with it, or the last of what they copied is still on its way to it: leave it plugged in, and say this again in a moment";
                    case WorkCarrier.FREE -> " is yours now, and this machine's desktop shows it like any other stick. Nothing is being written to it any more, and what was copied to it as a whole is on it: it can be pulled out, unless you or the desktop open it now";
                    case WorkCarrier.USED -> " is not lent, but it is open at this machine: somebody here, or the desktop, has something on it mounted or open. Close it and unmount it before it is pulled out";
                    case WorkCarrier.GONE -> " is not lent now. It is not plugged in where it was when it was set up";
                    default -> " is not lent now. Whether it is open at this machine could not be looked at: unmount it before it is pulled out";
                };
                else if (out.contains(what)) said += "\n" + d.name() + (still.contains(what) ? " is not let go yet; say this again in a moment" : " is this machine's again");
            }
        }
        if (program.devices().settings().stream().noneMatch(d -> Senses.isSense(d.sort()))) return said;
        return said + (!release ? "\nIts cameras and microphones are off for so long, or until you say hermod release at this machine, or root does; nobody else can switch them on again before, here or from another machine"
            : cards.isMineHere() ? "\nIts cameras and microphones stay off: from another account of this machine it was said too that it is theirs. That account releases it, or root: " + OnAMac.sudoHermod() + " release" : "\nIts cameras and microphones can be used again by whoever was given them");
    }

    /** Ask a service of a machine, at its door, as somebody. Also when it is this machine: a phone does not sit at it. */
    String atMachine(Me me, String id, String service, String question, Map<String, String> args) { return atMachine(me, id, Offer.SERVICE, service, question, args); }

    private String atMachine(Me me, String id, String kind, String service, String question, Map<String, String> args) { return atMachine(me, id, kind, service, question, args, null); }

    private String atMachine(Me me, String id, String kind, String service, String question, Map<String, String> args, java.util.function.Consumer<String> pieces) { return atMachine(me, id, kind, service, question, args, pieces, true); }

    /**
     * @param pieces takes what is written of the answer as it comes, when what is asked says {@code pieces}; or nothing
     * @param waits  whether a machine that has just started is waited for; not where every machine is asked, one after the other
     */
    private String atMachine(Me me, String id, String kind, String service, String question, Map<String, String> args, java.util.function.Consumer<String> pieces, boolean waits) {
        var h = program.house();
        var hand = h.service().table().snapshot(now()).stream().filter(l -> l.machineId().equals(id) && l.offer().kind().equals(kind) && l.offer().what().equals(service)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException(words().machine(id) + " is away"));
        if (!mayEverUse(me.personId(), hand)) throw new IllegalArgumentException("you may not ask that of " + words().machine(id));
        var params = new HashMap<>(args);
        params.remove("machine");
        var router = new DefaultRouter(h.service().table(), program.clock, l -> l.machineId().equals(id) && list().may(me.personId(), l.thing(), Grant.USE, now()));
        var mesh = new Mesh(h.list(), router, to -> to.equals(h.key().id()) ? h.service().door() : program.doors.apply(to), (t, to) -> TaskEnvelope.seal(t, h.list().houseId(), me.personId(), me.key(), h.key(), to.machineId(), to.offer().id(), now()), program.clock);
        var r = mesh.submit(Task.of(question, kind, service, params, 1), pieces);
        // A machine that has just started takes nothing for half a minute, and that is soon after 'hermod page'.
        for (int i = 0; waits && i < 20 && !r.ok() && r.error().contains("has just started"); i++) {
            try { Thread.sleep(2_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            r = mesh.submit(Task.of(question, kind, service, params, 1));
        }
        if (!r.ok()) throw new IllegalArgumentException(r.error().replaceFirst("^all declined: ", ""));
        return r.output();
    }

    // ── phones ────────────────────────────────────────────────────────────

    /** A QR code that was shown here, until a phone has answered it. */
    private record Shown(String personId, String code, String machineId, String kind, String name, String groups, Duration lasts, boolean byTheHouse, Instant until) {}

    private final Map<String, Shown> shown = new HashMap<>();

    /** Serve the page for phones from this machine, or stop it. */
    private JsonNode page(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var settings = program.home.settings();
        if (args.containsKey("not")) {
            program.home.keep(settings.withPage(null));
            program.reopen();
            return text("there is no page here any more");
        }
        var at = need(args, "at");
        if (!at.matches("[0-9.]+(,[0-9.]+){0,3}(:[0-9]{1,5})?")) throw new IllegalArgumentException("addresses are written like 10.0.0.2, or 10.0.0.2,100.64.0.2, and a port after the last");
        int colon = at.lastIndexOf(':');
        boolean withPort = colon > 0;
        var p = new Home.ServedPage(withPort ? at.substring(0, colon) : at, withPort ? Integer.parseInt(at.substring(colon + 1)) : PageServer.PORT, args.get("name"), args.get("certificate"), args.get("key"),
            args.get("outside-name"), args.get("outside-certificate"), args.get("outside-key"));
        if (p.outsideCertificate().isEmpty() != p.outsideName().isEmpty() || p.outsideCertificate().isEmpty() != p.outsideKey().isEmpty()) throw new IllegalArgumentException("a name for outside needs its certificate and its key, and they need the name");
        program.home.keep(settings.withPage(p));
        program.reopen();
        var problem = program.pageProblem();
        if (!problem.isEmpty()) {
            program.home.keep(settings);
            program.reopen();
            throw new IllegalArgumentException(problem);
        }
        return object().put("text", "the page for phones is at " + p.url()).put("address", p.address()).put("port", p.port());
    }

    /**
     * Refuses a name that cannot be given to somebody: one that will not do, and one that is the same as the name of
     * somebody who counts, a program included ({@link NameKey}). One person for each name, so that whoever reads a name
     * knows whom it means. A record is taken in whatever name it says; this only keeps honest people from making two.
     *
     * @param but the id of whoever is to have it, who may have it already; or empty
     */
    private void needsAFreeName(String name, String but) { needsAFreeName(name, but, name + " B."); }

    /** @param such another name of the same form, for whoever has to choose one */
    private void needsAFreeName(String name, String but, String such) {
        var wrong = Names.problem(name);
        if (!wrong.isEmpty()) throw new IllegalArgumentException(wrong);
        var has = list().called(name, now()).stream().filter(id -> !id.equals(but)).map(id -> words().person(id)).findFirst();
        if (has.isPresent()) throw new IllegalArgumentException("there is a '" + has.get() + "' in the house already" + (has.get().equalsIgnoreCase(name) ? "" : ", and '" + name + "' looks the same") + "; choose another name, such as '" + such + "'");
        // Or whoever puts the machine out would put them out, and believe that the machine is gone.
        var machine = list().machines(now()).stream().map(m -> m.body().name()).filter(m -> NameKey.same(m, name)).findFirst();
        if (machine.isPresent()) throw new IllegalArgumentException("there is a '" + machine.get() + "' in the house already, a machine" + (machine.get().equalsIgnoreCase(name) ? "" : ", and '" + name + "' looks the same") + "; choose another name, such as '" + such + "'");
        if (words().groups().contains(name)) throw new IllegalArgumentException("there is a '" + name + "' in the house already");
    }

    /** The other way round: no machine is called like somebody, a program included. */
    private static void needsToBeNobodysName(String machine, HouseList list, Instant now) {
        var has = list.called(machine, now).stream().findFirst();
        if (has.isPresent()) throw new IllegalArgumentException("there is a '" + Names.plain(list.person(has.get(), now).body().name()) + "' in the house already, and not a machine: a machine and a person do not share a name. Choose another for the machine");
    }

    /** The one who is out of the house and is meant by what was typed, where nobody who is in is meant; empty where there is none. */
    private String goneOf(Words w, String typed) {
        if (w.people().entrySet().stream().anyMatch(e -> Names.isMeant(typed, e.getKey(), e.getValue()))) return "";
        var fits = list().records(now()).stream().filter(r -> r.type().equals(RecordBody.PERSON) && !list().person(r.id(), now()).good() && !list().isKeyRevoked(r.id()) && Names.isMeant(typed, r.id(), nameIn(r))).map(HouseRecord::id).distinct().toList();
        if (fits.size() > 1) throw new IllegalArgumentException("there are " + fits.size() + " who are out of the house and are meant by '" + Names.plain(typed) + "'; say which: " + fits.stream().limit(MOST_SHOWN).map(i -> Names.DIGITS + i.substring(0, 12)).collect(java.util.stream.Collectors.joining(", ")));
        return fits.isEmpty() ? "" : fits.get(0);
    }

    /** Whether what was typed means a machine, and not somebody. Where it fits both nothing is put out, because one would go in place of the other. */
    private String machineMeant(Words w, String typed) {
        var people = w.people().entrySet().stream().filter(e -> Names.isMeant(typed, e.getKey(), e.getValue())).map(Map.Entry::getKey).toList();
        var machines = list().machines(now()).stream().filter(m -> Names.isMeant(typed, m.record().id(), m.body().name())).map(m -> m.record().id()).toList();
        if (!people.isEmpty() && !machines.isEmpty()) {
            throw new IllegalArgumentException("'" + Names.plain(typed) + "' is a person and a machine. Say which by the digits: "
                + java.util.stream.Stream.concat(people.stream().map(id -> Names.DIGITS + id.substring(0, 12) + " is a person"), machines.stream().map(id -> Names.DIGITS + id.substring(0, 12) + " is a machine")).collect(java.util.stream.Collectors.joining(", ")));
        }
        if (machines.size() > 1) throw new IllegalArgumentException("there are " + machines.size() + " machines that '" + Names.plain(typed) + "' fits. Say which by the digits: " + machines.stream().map(id -> Names.DIGITS + id.substring(0, 12)).collect(java.util.stream.Collectors.joining(", ")));
        return machines.isEmpty() ? "" : machines.get(0);
    }

    /**
     * Whoever says what they read on a screen is refused where the house's list calls that person otherwise by now. What is
     * signed says the name in this machine's own list, and nobody else's word.
     */
    private void needsToBeRead(String personId, Map<String, String> args) {
        var read = args.getOrDefault("named", "");
        if (!read.isEmpty() && !NameKey.isOf(read, words().nameOf(personId))) throw new IllegalArgumentException("whom you read as '" + Names.plain(read) + "' is called '" + words().person(personId) + "' in the house's list. Look again whom you mean");
    }

    private Grant readBy(Grant g, Map<String, String> args) {
        if (g.who() instanceof org.wyrdsekai.hermod.Who.Person p) needsToBeRead(p.id(), args);
        return g;
    }

    // ── what somebody is called ──

    /**
     * A picture that was shown to confirm somebody. The code in it is here and on that screen, and nowhere else.
     *
     * @param called  who could be meant when it was shown, and what the list called them then
     * @param machineId the one with the page; empty where none is
     * @param told    the other machines that keep an answer for it
     * @param spoiled the machines of which it was said that something came from there that is no answer
     * @param toLetIn whether it was shown to let somebody in again; else to confirm somebody who is in
     */
    private record Asked(String personId, String code, String machineId, Map<String, String> args, Map<String, String> called, boolean toLetIn, Instant until, java.util.Set<String> told, java.util.Set<String> spoiled) {}

    private final Map<String, Asked> asked = new HashMap<>();

    /**
     * The house confirms somebody. Where their key was made on this very computer, or the house said it before, or digits are to
     * be compared, that is a change like any other. Else their own phone shows that the key is theirs: it reads a picture, and
     * what it answers is looked at in {@link #confirmed}.
     */
    private JsonNode confirmBegins(String user, Me me, Map<String, String> args) throws IOException {
        if (!Files.exists(ownerSecret())) throw new IllegalArgumentException("that takes the key of the house, which is kept on another machine");
        var w = words();
        var typed = need(args, "person");
        var change = new HashMap<>(args);
        change.put("change", "confirm");
        var meant = w.people().entrySet().stream().filter(e -> Names.isMeant(typed, e.getKey(), e.getValue())).map(Map.Entry::getKey).toList();
        if (meant.isEmpty() || meant.size() == 1 && (list().confirmed(meant.get(0), now()).good() || madeHere(meant.get(0)).isPresent())) return plan(user, me, change);
        // Whatever would go wrong once the phone has answered is better said before the picture is shown. Of two with one name the phone says which.
        if (meant.size() == 1) confirm(me, args, "Somebody", w, new ArrayList<>(), new ArrayList<>());
        return shows(me, args, w.person(meant.get(0)), meant.stream().collect(java.util.stream.Collectors.toMap(id -> id, w::nameOf)), false, w);
    }

    /**
     * Somebody is let in. Where the house's own key has to say who they are, and it is not known here whose the key is, their
     * phone shows it as it does to be confirmed. All else is a change like any other.
     */
    private JsonNode letInBegins(String user, Me me, Map<String, String> args) throws IOException {
        var change = new HashMap<>(args);
        change.put("change", "let-in");
        var comes = whoComes(me, need(args, "name"));
        var id = comes.id();
        boolean out = comes.machine() == null && putOutByTheHouse(id).isPresent();
        if (comes.machine() != null || !out && !args.containsKey("confirm") || madeHere(id).isPresent() || wasConfirmed(id, comes.name()) || !Files.exists(ownerSecret())) return plan(user, me, change);
        drafted(user, me, change, new Answered(id, "Somebody")); // whatever would go wrong afterwards is better said before the picture is shown
        var o = shows(me, args, Names.plain(comes.name()), Map.of(id, comes.name()), true, words());
        // Who came back here with their paper has the key here, and it cannot answer: better said now than after ten minutes.
        return comes.waits() == null ? o : o.put("text", o.path("text").asText() + "\nThe key that asks at this computer came from 24 words, and that is not enough here. Only the phone or the account in which it was made can answer. If there is none: hermod invite <name> --confirm, for a new key.");
    }

    /**
     * Show a code: as a picture for the app, where a machine serves the page, and in a form for typing, for whoever has their key
     * in an account on a computer. The list says of nobody which of the two they have. The code itself goes to no machine: each
     * is told a hash of it and keeps answers for that: the one with the page for what an app brings to it, and all for what is typed.
     */
    private ObjectNode shows(Me me, Map<String, String> args, String name, Map<String, String> called, boolean toLetIn, Words w) throws IOException {
        var code = Pairings.newCode();
        var o = object();
        String text, at = null;
        try { at = withThePage(args, w); } catch (IllegalArgumentException none) { if (args.containsKey("machine") || args.containsKey("outside")) throw none; }
        program.pairings.open(Pairings.idToType(code), me.personId(), "type", name);
        if (at != null) {
            var picture = forTheApp("confirm", LocalSocket.JSON.readTree(atMachine(me, at, PageWork.WHAT, PageWork.OPEN, Map.of("id", Pairings.idToConfirm(code), "kind", "confirm", "name", name))), args, list().houseId(), code);
            o.put("url", picture).put("picture", Qr.svg(picture));
            text = besideThePicture(name, ", on the phone with which they joined", args) + "\n\nOr, if " + name + " joined at a computer: ";
        } else text = "";
        var typed = Pairings.typed(code);
        var s = new Asked(me.personId(), code, at == null ? "" : at, Map.copyOf(args), called, toLetIn, now().plus(Pairings.LASTS), java.util.concurrent.ConcurrentHashMap.newKeySet(), java.util.concurrent.ConcurrentHashMap.newKeySet());
        waitsAt(me, s);
        var token = org.wyrdsekai.hermod.Keys.randomId();
        synchronized (asked) {
            asked.values().removeIf(x -> !now().isBefore(x.until()));
            asked.put(token, s);
        }
        return o.put("pairing", token).put("typed", typed).put("text", text + "at the computer and in the account in which " + name + " typed hermod hello, " + name + " types hermod code, and then within ten minutes\n\n    " + typed
            + "\n\nThis is for " + name + " alone. Show it or say it to them, and send it to nobody: whoever answers first is taken for " + name + ".");
    }

    /** Every other machine that is heard keeps answers for this code where it is typed. One that is heard only later is told of it then. */
    private void waitsAt(Me me, Asked s) {
        var here = program.house().key().id();
        var there = list().machines(now()).stream().map(m -> m.record().id()).filter(m -> !m.equals(here) && !s.told().contains(m) && program.house().service().table().isThere(m, now())).toList();
        s.told().addAll(fromAll(me, there, PageWork.OPEN, Map.of("id", Pairings.idToType(s.code()), "kind", "type", "name", Names.plain(s.called().values().iterator().next()))).keySet());
    }

    /**
     * Whether a phone has answered; and if one has, what is to be signed. The answer came through the machine with the page, of
     * which nothing is believed: the seal shows that whoever made it saw the picture, the signature that they hold the key, and
     * whose first key it is says the list on this computer. One answer is looked at, and whatever comes of it the code is over.
     */
    private JsonNode confirmed(String user, Me me, Map<String, String> args) throws IOException {
        Asked s;
        synchronized (asked) { s = asked.get(need(args, "pairing")); }
        if (s == null || !s.personId().equals(me.personId())) throw new IllegalArgumentException("that picture is good no more; show a new one");
        var again = s.toLetIn() ? "hermod let-in " + s.args().get("name") : "hermod confirm " + s.args().get("person");
        if (!now().isBefore(s.until())) {
            synchronized (asked) { asked.remove(args.get("pairing")); }
            throw new IllegalArgumentException("nobody answered within ten minutes, and nothing is signed. To show a new code: " + again);
        }
        waitsAt(me, s);
        var spoiled = new ArrayList<String>();
        var right = answers(me, s, spoiled);
        if (right.isEmpty()) {
            var o = object().put("answered", false);
            var names = spoiled.stream().distinct().filter(s.spoiled()::add).map(m -> words().machine(m)).toList();
            if (!names.isEmpty()) o.put("note", "By way of the computer " + String.join(" and ", names) + " came something that is no answer to this code. It is left out, and the code stays open for the right one. If this comes with the next code too, look who runs that computer, or what runs on it");
            return o;
        }
        synchronized (asked) { if (asked.remove(args.get("pairing")) == null) throw new IllegalArgumentException("that picture is good no more; show a new one"); }
        over(me, s, right.size() > 1 ? Pairings.TWO : right.keySet().iterator().next());
        if (right.size() > 1) throw new IllegalArgumentException(two(right, again));
        var came = right.values().iterator().next();
        var a = came.answer();
        var by = came.toThePage() ? "A phone or a computer" : "Somebody, by way of the computer " + words().machine(came.machine()) + ","; // who comes to the page nobody knows
        var w = words();
        var who = org.wyrdsekai.hermod.Keys.idOf(a.key());
        if (s.toLetIn()) return showsAgain(letInByCode(user, me, s, new Answered(who, by), a.made(), w), s, who);
        var typed = s.args().get("person");
        var called = w.people().get(who);
        if (called == null) {
            var whose = w.people().keySet().stream().filter(p -> keysOf(p).stream().anyMatch(k -> k.keyId().equals(who))).findFirst();
            throw new IllegalArgumentException(whose.isPresent() ? "the key that answered is a further one of " + w.person(whose.get()) + ", and nothing is signed. It takes the phone with which they joined, or the account in which they typed hermod hello"
                : "the key that answered belongs to nobody in the house, and nothing is signed");
        }
        if (!Names.isMeant(typed, who, called)) throw new IllegalArgumentException("the key that answered belongs to '" + w.person(who) + "', by the list of the house, and nothing is signed. If that is the one you mean, the list calls them otherwise than you do: hermod confirm " + Names.DIGITS + who.substring(0, 12) + " --as <name>");
        // Said by digits, or to somebody who was called otherwise a moment ago: the name that was read beside the picture is the one that is signed.
        var before = s.called().get(who);
        if (before == null || !NameKey.isOf(before, called)) throw new IllegalArgumentException("while the picture was shown the list of the house began to call the one whose key answered '" + w.person(who) + "'" + (before == null ? "" : ", and no more '" + Names.plain(before) + "'") + ". Nothing is signed. Look who called them so, and then: " + again);
        // A key that the house has confirmed once under this name it knows, whatever phone it is on now, and also when that has run out.
        var name = Names.typed(s.args().getOrDefault("name", called));
        if (a.made().equals(Pairings.WORDS) && !list().confirmed(who, now()).good() && !wasConfirmed(who, name)) throw new IllegalArgumentException(fromWords(who, w.person(who), w));
        var change = new HashMap<>(s.args());
        change.put("person", Names.DIGITS + who);
        var says = new ArrayList<String>();
        var steps = new ArrayList<Step>();
        confirm(me, change, by, w, says, steps);
        return showsAgain(kept(user, me, says, steps, () -> { }, () -> null).put("answered", true), s, who);
    }

    /** An answer that is right, the machine that handed it on, and whether it had been brought to the page there. */
    private record Came(String machine, Pairings.Answer answer, boolean toThePage) {}

    /**
     * What is an answer to this code now. Every machine is asked, and each can say what it likes. Only what is sealed with the
     * code and signed by its key is one, and only for the way that it came by; what else came is left out.
     *
     * @param spoiled takes the machines from which something else came
     * @return by the id of the key
     */
    private Map<String, Came> answers(Me me, Asked s, List<String> spoiled) {
        var right = new java.util.LinkedHashMap<String, Came>();
        var self = program.house().key().id();
        for (boolean page : s.machineId().isEmpty() ? new boolean[] {false} : new boolean[] {false, true}) {
            var id = page ? Pairings.idToConfirm(s.code()) : Pairings.idToType(s.code());
            var here = program.pairings.slot(id);
            if (here != null) for (var a : here.answers()) sorted(s, id, new Came(self, a, page), right, spoiled);
            var others = page ? java.util.stream.Stream.of(s.machineId()).filter(m -> !m.equals(self)).toList() : List.copyOf(s.told());
            fromAll(me, others, PageWork.LOOK, Map.of("id", id)).forEach((machine, said) -> {
                for (var x : said.path("answers")) {
                    Pairings.Answer a = null;
                    try { a = Pairings.read(x); } catch (IllegalArgumentException unreadable) { /* none */ }
                    sorted(s, id, new Came(machine, a, page), right, spoiled);
                }
            });
        }
        return right;
    }

    /** Of two by one key the one counts that says that it came from words: it is the same person, and the more careful of the two. */
    private void sorted(Asked s, String id, Came c, Map<String, Came> right, List<String> spoiled) {
        if (c.answer() == null || !Pairings.isConfirmed(s.code(), id, list().houseId(), c.answer())) { spoiled.add(c.machine()); return; }
        right.merge(org.wyrdsekai.hermod.Keys.idOf(c.answer().key()), c, (x, y) -> x.answer().made().equals(Pairings.WORDS) ? x : y);
    }

    /** Every machine hears that the code is over, and by which key, so that whoever comes second is told that another was first. */
    private void over(Me me, Asked s, String by) {
        var typed = Pairings.idToType(s.code());
        program.pairings.close(typed, me.personId(), by);
        fromAll(me, List.copyOf(s.told()), PageWork.DONE, Map.of("id", typed, "key", by));
        if (s.machineId().isEmpty()) return;
        var shown = Pairings.idToConfirm(s.code());
        if (s.machineId().equals(program.house().key().id())) program.pairings.close(shown, me.personId(), by);
        else fromAll(me, List.of(s.machineId()), PageWork.DONE, Map.of("id", shown, "key", by));
    }

    private String two(Map<String, Came> right, String again) {
        return "two different keys answered this code, and nothing is signed: " + right.entrySet().stream().map(e -> whoseKey(e.getKey()) + ", by way of the computer " + words().machine(e.getValue().machine())).collect(java.util.stream.Collectors.joining("; "))
            + ". Unless both are of the same person, somebody else has seen or heard the code. Show a new one, to the one who is meant and to nobody else: " + again;
    }

    /** A code that was answered, and by whose key: before that is signed it is looked at once more. */
    private record Shows(Asked asked, String keyId) {}

    private final Map<String, Shows> shownFor = new HashMap<>(); // by the plan

    private ObjectNode showsAgain(ObjectNode kept, Asked s, String keyId) {
        synchronized (this) {
            shownFor.keySet().retainAll(plans.keySet());
            shownFor.put(kept.path("plan").asText(), new Shows(s, keyId));
        }
        return kept;
    }

    /** Whether another key has answered rightly by now: the machines keep what comes until the ten minutes are over. */
    private void nobodyElseAnswered(Me me, String plan) {
        Shows x;
        synchronized (this) { x = shownFor.get(plan); }
        if (x == null) return;
        var right = answers(me, x.asked(), new ArrayList<>());
        if (right.keySet().stream().allMatch(x.keyId()::equals)) return;
        synchronized (this) { plans.remove(plan); }
        over(me, x.asked(), Pairings.TWO);
        throw new IllegalArgumentException(two(right, x.asked().toLetIn() ? "hermod let-in " + x.asked().args().get("name") : "hermod confirm " + x.asked().args().get("person")));
    }

    /** Whose a key is, by the list of the house. */
    private String whoseKey(String id) {
        var w = words();
        if (w.people().containsKey(id)) return "that of '" + w.person(id) + "'";
        return w.people().keySet().stream().filter(p -> keysOf(p).stream().anyMatch(k -> k.keyId().equals(id))).findFirst().map(p -> "a further one of '" + w.person(p) + "'").orElse("one that belongs to nobody in the house");
    }

    /** The same for somebody who is not in the house now: the key has to be the one that was put out, or that asks, under the name beside the picture. */
    private ObjectNode letInByCode(String user, Me me, Asked s, Answered answered, String made, Words w) throws IOException {
        var who = answered.id();
        var name = s.called().get(who);
        if (name == null) throw new IllegalArgumentException("the key that answered is not the one of " + Names.plain(s.called().values().iterator().next()) + (w.people().containsKey(who) ? ": it belongs to '" + w.person(who) + "', by the list of the house" : "") + ". Nothing is signed");
        var comes = whoComes(me, s.args().get("name"));
        if (!comes.id().equals(who) || !NameKey.isOf(name, comes.name())) throw new IllegalArgumentException("while the picture was shown the list of the house changed, and the one whose key answered is called otherwise now. Nothing is signed. Look who did that, and then: hermod let-in " + Names.DIGITS + who.substring(0, 12));
        if (made.equals(Pairings.WORDS) && !wasConfirmed(who, name)) throw new IllegalArgumentException(fromWords(who, Names.plain(name), w));
        var change = new HashMap<>(s.args());
        change.put("change", "let-in");
        var d = drafted(user, me, change, answered);
        return kept(user, me, d.says(), d.steps(), d.after(), d.gives(), d.late()).put("answered", true);
    }

    /**
     * That the house's own key put somebody out after it had last said who they are: then what it said is no ground to say it
     * again. The clock is not asked: the taking back may have run out, and what it took back is still in the list.
     */
    private java.util.Optional<HouseRecord> putOutSince(String id) {
        var said = list().records(now()).stream().filter(r -> r.type().equals(RecordBody.PERSON) && r.id().equals(id) && r.signerId().equals(list().houseId())).map(HouseRecord::signedAt).max(Instant::compareTo).orElse(Instant.EPOCH);
        return list().records(now()).stream().filter(r -> r.signerId().equals(list().houseId()) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof Revocation v && v.ofType().equals(RecordBody.PERSON) && v.ofRecord().equals(id) && !r.signedAt().isBefore(said))
            .max(java.util.Comparator.comparing(HouseRecord::signedAt));
    }

    /** That the house's own key put somebody out, the last time: nobody else can let them in again while that lasts. */
    private java.util.Optional<HouseRecord> putOutByTheHouse(String id) {
        return list().records(now()).stream().filter(r -> r.signerId().equals(list().houseId()) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof Revocation v && v.ofType().equals(RecordBody.PERSON) && v.ofRecord().equals(id)
            && now().isBefore(r.signedAt().plusSeconds(r.validForSeconds()))).max(java.util.Comparator.comparing(HouseRecord::signedAt));
    }

    /** Whether the house's own key has said once that this key is somebody of this name, and has not put them out since; also where that is over. */
    private boolean wasConfirmed(String id, String name) {
        return putOutSince(id).isEmpty() && list().records(now()).stream().anyMatch(r -> r.type().equals(RecordBody.PERSON) && r.id().equals(id) && r.signerId().equals(list().houseId()) && NameKey.isOf(nameIn(r), name));
    }

    /** Why nothing is signed for a key that came from 24 words, what is done about it, and what that costs. */
    private String fromWords(String id, String name, Words w) {
        var says = new ArrayList<String>();
        says.add(name + "'s key came back from its 24 words, and the house cannot know where those were made: a page in a browser could have kept them. So nothing is signed. " + name + " can have a new key by a new invitation: " + (list().person(id, now()).good() ? "hermod put-out " + Names.DIGITS + id.substring(0, 12) + ", then " : "") + "hermod invite <name> --confirm. This ends with the old key:");
        for (var k : keysOf(id)) says.add("  '" + Names.plain(k.name()) + "', a further phone or computer of theirs");
        var ends = list().records(now()).stream().filter(r -> list().problemWith(r, now()).isEmpty()).filter(r -> switch (RecordBody.read(r.type(), r.body()).orElse(null)) {
            case Grant g -> r.inNameOf().equals(id) || g.who() instanceof org.wyrdsekai.hermod.Who.Person p && p.id().equals(id);
            case Membership m -> r.inNameOf().equals(id) || m.personId().equals(id);
            case RecordBody.Person p -> r.inNameOf().equals(id);
            case null, default -> false;
        }).toList();
        ends.stream().limit(20).forEach(r -> says.add("  " + w.sentence(r) + (r.inNameOf().equals(id) ? ". " + name + " gave it" : "")));
        if (ends.size() > 20) says.add("  and " + (ends.size() - 20) + " more");
        says.add("  copies and folders that " + name + " keeps on machines of the house: they are locked with the old key. Fetch them back first");
        return String.join("\n", says);
    }

    // ── at the computer of the one whom the house confirms ──

    /** A code that somebody typed here with the key of their account, answered or found answered. */
    private record Typed(String user, String personId, String name, Instant at) {}

    private final Map<String, Typed> typed = new java.util.concurrent.ConcurrentHashMap<>();
    /** By how much two clocks of a house may differ. */
    private static final Duration CLOCKS = Duration.ofMinutes(5);
    private static final String TWO_ANSWERED = "Two different keys have answered this code, and nothing was signed. If the other was not your own, somebody else has seen or heard the code: tell whoever has the passphrase of the house. They show a new one.";
    private static final String TAKEN = "Another has answered this code before you. If you did not do that yourself, tell whoever has the passphrase of the house not to type it.";

    /**
     * Somebody types the code of the house at the computer that has their key, and it answers as an app does. Without a PIN it is
     * said what is asked, and nothing is answered. The code goes no further than this: what leaves this computer is its hash,
     * a seal under it, and what the key signed.
     */
    private JsonNode code(String user, Me me, Map<String, String> args) throws IOException {
        var code = Pairings.fromTyped(need(args, "code"));
        var id = Pairings.idToType(code);
        if (!me.isFirstKey()) throw new IllegalArgumentException("the key of this account is a further one of yours, and not the one that the house asks for. Type the code in the account in which you typed hermod hello; or use the app on the phone with which you joined");
        var s = program.pairings.slot(id);
        if (s == null || !s.kind().equals("type")) throw new IllegalArgumentException("no computer of the house waits for this code now, and nothing was answered. It is over after ten minutes. If it is newer, look whether this computer hears the others (hermod status), and type it again");
        if (s.over().equals(me.personId()) || s.over().equals(Pairings.TWO)) return cameSecond(user, me, id, s);
        var known = list().person(me.personId(), now());
        var name = known.good() ? known.body().name() : saidOf(me.personId(), "").stream().map(Operations::nameIn).findFirst().orElse(s.name());
        if (!args.containsKey("pin")) return text("The house asks whether the key of this account, which it calls " + Names.plain(name) + ", is your own." + (NameKey.isOf(s.name(), name) ? "" : " It asks for '" + Names.plain(s.name()) + "'."));
        pins.need(user, args.get("pin"));
        var made = madeHere(me.personId()).equals(java.util.Optional.of(user)) ? Pairings.HERE : Pairings.WORDS;
        try { program.pairings.answer(id, Pairings.toBeConfirmed(code, list().houseId(), KeyFile.load(keyFile(user)), made)); }
        catch (Pairings.Taken another) { return cameSecond(user, me, id, program.pairings.slot(id)); } // and whoever has the passphrase is told, if they have not signed yet
        remember(id, new Typed(user, me.personId(), s.name(), now()));
        return text("Answered. Now whoever has the passphrase of the house types it.").put("watch", id);
    }

    private ObjectNode cameSecond(String user, Me me, String id, Pairings.Slot s) {
        remember(id, new Typed(user, me.personId(), s.name(), now()));
        return text(s.over().equals(me.personId()) ? "You have answered this code already." : s.over().equals(Pairings.TWO) ? TWO_ANSWERED : TAKEN).put("watch", id);
    }

    private void remember(String id, Typed t) {
        typed.values().removeIf(x -> !now().isBefore(x.at().plus(Pairings.LASTS.multipliedBy(6))));
        typed.putIfAbsent(id, t);
    }

    /**
     * What became of a code that was typed here, from the list of this computer, in which every record was checked and what was
     * taken back counts no more. Only what the house's key signed after the answer says anything of it.
     */
    private JsonNode codeSeen(String user, Map<String, String> args) {
        var id = need(args, "id");
        var t = typed.get(id);
        if (t == null || !t.user().equals(user)) throw new IllegalArgumentException("nothing was answered here for that code");
        var after = t.at().minus(CLOCKS);
        var sure = list().confirmed(t.personId(), now());
        if (sure.good()) return text(sure.record().signedAt().isBefore(after) ? "The house had confirmed this key before, as " + Names.plain(sure.body().name()) + ", on " + words().day(sure.record().signedAt()) + "." : "Confirmed by the house, as " + Names.plain(sure.body().name()) + ".").put("done", true);
        if (list().confirmedAs(t.name(), now()).stream().anyMatch(x -> !list().confirmed(x, now()).record().signedAt().isBefore(after))) return text("The house has confirmed another key as " + Names.plain(t.name()) + ", and not this one. Is that one yours, on a phone or a computer that you have or had? If you do not know it, tell whoever has the passphrase of the house.").put("done", true);
        if (!now().isBefore(t.at().plus(Pairings.LASTS))) return text("This computer has not seen that the house confirmed you. That proves nothing yet: the passphrase may not be typed, or this computer may not have heard of it. Look again later with: hermod people").put("done", true);
        var s = program.pairings.slot(id);
        return text(s == null || s.over().isEmpty() || s.over().equals(t.personId()) ? "" : s.over().equals(Pairings.TWO) ? TWO_ANSWERED : TAKEN).put("done", false);
    }

    /** For whoever looks later: what the house's own key says of them now, and whom else it calls so. It asks, and concludes nothing. */
    private String whatTheHouseSaysOf(String personId) {
        var sure = list().confirmed(personId, now());
        if (sure.good()) return "Confirmed by the house, as " + Names.plain(sure.body().name()) + ", on " + words().day(sure.record().signedAt()) + ".";
        return list().confirmedAs(words().nameOf(personId), now()).stream().findFirst().map(x -> list().confirmed(x, now()))
            .map(x -> "On " + words().day(x.record().signedAt()) + " the house confirmed another key as " + Names.plain(x.body().name()) + ", and not this one. Is that one yours, on a phone or a computer that you have or had? If you do not know it, tell whoever has the passphrase of the house.").orElse("The house has not confirmed you.");
    }

    /** What stands beside a picture for the app. Whoever reads it first is the one who is confirmed; and a page could read it too, with the camera. */
    private static String besideThePicture(String name, String where, Map<String, String> args) {
        return name + " scans this in the Hermod app" + where + ", within ten minutes. A page in a browser that offers to read it is not the app, whatever it looks like."
            + (args.containsKey("outside") ? " Whoever sees it first is taken for " + name + ": show it to them in a call, and send it to nobody." : "");
    }

    private static boolean isThePage(OfferTable.Listed l) { return l.offer().kind().equals(Offer.SERVICE) && l.offer().what().equals(PageWork.WHAT); }

    /** The machine that serves the page, through which a phone that is not in the house yet is heard. */
    private String withThePage(Map<String, String> args, Words w) {
        return program.house().service().table().snapshot(now()).stream().filter(Operations::isThePage).map(OfferTable.Listed::machineId).distinct()
            .filter(m -> args.getOrDefault("machine", "").isEmpty() || m.equals(w.machineId(args.get("machine")))).findFirst().orElseThrow(() -> new IllegalArgumentException("no machine serves the page for phones now: hermod page, on one that is always on"));
    }

    private static final java.util.regex.Pattern AT = java.util.regex.Pattern.compile("https://([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+])(:[0-9]{1,5})?");

    /** The picture that only the app reads, with the address that the machine with the page says: an address and nothing else. */
    static String forTheApp(String kind, JsonNode said, Map<String, String> args, String houseId, String code) {
        var url = said.path(args.containsKey("outside") ? "outside" : "url").asText();
        var print = said.path(args.containsKey("outside") ? "outsidePrint" : "print").asText();
        if (!AT.matcher(url).matches() || !print.matches("([A-Za-z0-9_-]{43})?")) throw new IllegalArgumentException("the machine with the page says an address that is none: " + Names.plain(url));
        return Pairings.forTheApp(kind, url, houseId, code, print);
    }

    /**
     * The house's own key says who somebody is, by the name that they have or by another: once, by whoever has the
     * passphrase, and with their digits compared. Only such a person can be given a camera or a microphone, or have one here
     * as their own, because nobody else can say another name of them then.
     */
    private void confirm(Me me, Map<String, String> args, String by, Words w, List<String> says, List<Step> steps) throws IOException {
        var id = w.personId(need(args, "person"));
        needsToBeRead(id, args);
        var name = Names.typed(args.getOrDefault("name", w.nameOf(id)));
        var sure = list().confirmed(id, now());
        if (sure.good() && NameKey.same(name, sure.body().name()) && name.equals(sure.body().name())) throw new IllegalArgumentException("the house has confirmed " + w.person(id) + " already, until " + w.day(sure.record().signedAt().plusSeconds(sure.record().validForSeconds())));
        var look = !by.isEmpty() ? Look.SCAN : sure.good() ? Look.BEFORE : madeHere(id).isPresent() ? Look.HERE : null;
        if (look == null) throw new IllegalArgumentException("the key of " + w.person(id) + " was not made on this computer, so they show that it is theirs by a code: hermod confirm " + Names.DIGITS + id.substring(0, 12));
        saidByTheHouse(id, name, look, by, w, says, steps);
        // Whoever needs another name while their digits are compared may be another than was thought: nothing goes along by itself.
        if (!name.equals(w.nameOf(id))) stops(me, id, name, w, says);
    }

    /** Where a key was made says not whose it is: that shows the PIN, as a scan shows it of a phone. */
    private static String madeHereSays(String name) { return "The key of the one whom the list of the house calls " + name + " was made on this computer. " + name + " shows that it is theirs, by typing here which account is theirs, and their PIN for it."; }

    /**
     * The house's own record of somebody: with what whoever has the passphrase reads before they type it.
     *
     * @param by who answered the code, as far as that is known; empty where none was
     */
    private void saidByTheHouse(String id, String name, Look look, String by, Words w, List<String> says, List<Step> steps) throws IOException {
        var known = list().person(id, now());
        // Whoever may let people in can sign one more record of a program that says nothing of its machine. It is one all the same.
        if (list().records(now()).stream().anyMatch(r -> r.type().equals(RecordBody.PERSON) && r.id().equals(id) && !r.signerId().equals(list().houseId()) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p && !p.livesOn().isEmpty())) {
            throw new IllegalArgumentException(w.person(id) + " is a program in somebody's account, and cannot be told from whatever else runs there: the house does not confirm it");
        }
        var wrong = Names.problem(name);
        if (!wrong.isEmpty()) throw new IllegalArgumentException("the house does not confirm somebody as '" + Names.plain(name) + "': " + wrong + ". Say the name that they are to have: hermod confirm " + Names.DIGITS + id.substring(0, 12) + " --as <name>");
        var has = list().confirmedAs(name, now()).stream().filter(x -> !x.equals(id)).findFirst();
        if (has.isPresent()) throw new IllegalArgumentException("the house has confirmed a '" + w.person(has.get()) + "' already (" + Hermod.digits(has.get().substring(0, 16)) + "), and has one of each name. If this is somebody else, say another name for them: hermod confirm " + Names.DIGITS + id.substring(0, 12) + " --as <name>");
        if (!name.equals(w.nameOf(id))) needsAFreeName(name, id);
        var lasts = left(known.record(), now());
        var until = " The house will say from now on that this is " + name + ", until " + w.day(now().plus(lasts));
        says.add(switch (look) {
            case SCAN -> by + " answered the code on this screen, with the key of the one whom the list of the house calls " + w.person(id) + ".";
            case HERE -> madeHereSays(w.person(id));
            case BEFORE -> "The house has confirmed " + w.person(id) + " before.";
        } + until);
        if (list().called(name, now()).stream().anyMatch(x -> !x.equals(id))) says.add("  Somebody else in the house is called " + name + " too, and is not confirmed by this");
        steps.add(new Step(new RecordBody.Person(known.body().key(), name, known.body().livesOn()), By.HOUSE, lasts, null, look));
    }

    /**
     * How the house's own key finds that this is who it lets in; or nothing, where whoever asks lets them in themselves. The
     * house does it where that is asked for, and where it had put them out: then nobody else can.
     */
    private Look byTheHouse(String id, String name, Map<String, String> args, Answered answered, List<String> says) throws IOException {
        var out = putOutByTheHouse(id);
        if (out.isEmpty() && !args.containsKey("confirm")) {
            if (!asksHere(id)) says.add("  A name alone is the word of whoever let them in before, or of whoever asks. For them to show that it is theirs: the same with --confirm, at the computer with the key of the house");
            // A camera that was given to them opens no more, and nobody would know why.
            list().records(now()).stream().filter(r -> r.type().equals(RecordBody.PERSON) && r.id().equals(id) && r.signerId().equals(list().houseId())).findFirst()
                .ifPresent(r -> says.add("  The house had confirmed them until " + words().day(r.signedAt().plusSeconds(r.validForSeconds())) + ". To be given a camera or a microphone they must be confirmed anew: hermod confirm " + Names.DIGITS + id.substring(0, 12)));
            return null;
        }
        var has = list().confirmedAs(name, now()).stream().filter(x -> !x.equals(id)).findFirst();
        if (has.isPresent()) throw new IllegalArgumentException("the house has confirmed a '" + words().person(has.get()) + "' already, and has one of each name");
        // It may have been put out because it was the wrong one: what the house said before that is no ground to say it again.
        putOutSince(id).ifPresent(r -> says.add("  The house itself had put " + name + " out on " + words().day(r.signedAt()) + ". This lets that same key in again. If it was put out because another had answered in their place, do not sign, and end that key: hermod put-out " + Names.DIGITS + id.substring(0, 12) + " --lost"));
        if (wasConfirmed(id, name)) {
            says.add("  The house has confirmed them before, and says again that this is " + name);
            return Look.BEFORE;
        }
        if (answered != null && answered.id().equals(id)) {
            says.add("  " + answered.by() + " answered the code on this screen, with the key of the one whom the list of the house called " + name + ". The house itself says that this is " + name);
            return Look.SCAN;
        }
        if (madeHere(id).isPresent()) {
            says.add("  " + madeHereSays(name) + " The house itself says that this is " + name);
            return Look.HERE;
        }
        throw new IllegalArgumentException((out.isEmpty() ? "" : "the house itself had put " + name + " out, and nobody else lets them in again. ") + "The key of " + name + " was not made on this computer, so they show that it is theirs by a code: hermod let-in " + Names.DIGITS + id.substring(0, 12) + " --confirm");
    }

    /** To be called otherwise, without being put out: whom the house confirmed by its key, anybody else by whoever let them in. */
    private void rename(Me me, Map<String, String> args, Words w, List<String> says, List<Step> steps) throws IOException {
        var id = w.personId(need(args, "person"));
        var name = Names.typed(need(args, "name"));
        var known = list().person(id, now());
        if (!known.body().livesOn().isEmpty()) throw new IllegalArgumentException("a program is known by its name, and is added anew under another: hermod program add");
        needsAFreeName(name, id);
        if (name.equals(known.body().name())) throw new IllegalArgumentException("they are called that already");
        says.add("Is this the same person whom you meant by '" + w.person(id) + "' until now? Then only their name is another, and what was given to them goes on. If you had taken somebody else for them, do not sign this: "
            + "hermod confirm " + Names.DIGITS + id.substring(0, 12) + " --as <name> calls them otherwise and gives them nothing anew. It takes the passphrase of the house: if you do not have it, ask whoever has");
        if (list().confirmed(id, now()).good()) {
            saidByTheHouse(id, name, Look.BEFORE, "", w, says, steps);
            givenAnew(me, id, name, true, w, says, steps);
            return;
        }
        var r = known.record();
        var other = "Whoever has the passphrase of the house can say it for all: hermod confirm " + Names.DIGITS + id.substring(0, 12) + " --as <name>";
        if (!r.inNameOf().equals(me.personId())) throw new IllegalArgumentException(w.person(r.inNameOf()) + " let " + w.person(id) + " in, and says what they are called. " + other);
        says.add(w.person(id) + " will be called " + name + " in the house, until " + w.day(now().plus(left(r, now()))));
        // Of one's own records the older by another key would go on naming them.
        if (!r.signerId().equals(me.key().id())) steps.add(new Step(Revocation.of(r), By.ME));
        steps.add(new Step(new RecordBody.Person(known.body().key(), name), By.ME, left(r, now()), null));
        if (!me.byPhone()) {
            var copy = new HouseList(list().houseKey());
            list().records(now()).forEach(x -> copy.add(x, now()));
            for (var s : steps) copy.add(copy.next(s.body(), me.personId(), me.key(), s.lasts(), now()), now());
            var then = copy.person(id, now());
            if (!then.good() || !then.body().name().equals(name)) throw new IllegalArgumentException("somebody else has let " + w.person(id) + " in as well, and what they said would count. " + other);
        }
        givenAnew(me, id, name, false, w, says, steps);
    }

    /**
     * What was given to somebody says the name that they had, and counts no more under another. What the same yes can give is
     * given anew here, and goes on as it was; the rest is named, so that whoever gave it hears of it. A camera is always among
     * the rest: that somebody goes on looking is said by itself.
     */
    private void givenAnew(Me me, String id, String name, boolean house, Words w, List<String> says, List<Step> steps) {
        var again = new ArrayList<String>();
        var others = new ArrayList<String>();
        var mine = wordsFor(me, !me.byPhone()); // of their own cameras whoever says this reads which one it is
        for (var r : list().records(now())) {
            var body = RecordBody.read(r.type(), r.body()).orElse(null);
            RecordBody anew = switch (body) {
                case Grant g when g.who() instanceof org.wyrdsekai.hermod.Who.Person p && p.id().equals(id) && !NameKey.isOf(p.called(), name) ->
                    new Grant(g.ownerId(), new org.wyrdsekai.hermod.Who.Person(id, name), g.on(), g.may(), g.limits(), g.together(), g.when(), g.start(), g.holds(), g.notice(), g.longest(), g.renews());
                case Membership m when m.personId().equals(id) && !NameKey.isOf(m.called(), name) -> new Membership(m.group(), id, name);
                case null, default -> null;
            };
            if (anew == null || !list().problemWith(r, now()).isEmpty()) continue;
            var by = r.signerId().equals(list().houseId()) ? house ? By.HOUSE : null : r.inNameOf().equals(me.personId()) ? By.ME : null;
            if (by == null || givesASense(r)) { others.add("  " + mine.sentence(r) + ". " + (r.inNameOf().equals(list().houseId()) ? "The house" : w.person(r.inNameOf())) + " gave it"); continue; }
            again.add("  " + w.sentence(r));
            steps.add(new Step(anew, by, left(r, now()), r));
            steps.add(new Step(Revocation.of(r), by)); // or it would count besides, if they had the old name again
        }
        if (!again.isEmpty()) { says.add("given to them anew under that name:"); says.addAll(again); }
        if (!others.isEmpty()) { says.add("this says the name that they had, and counts no more until whoever gave it gives it anew:"); says.addAll(others); }
    }

    /** The same where nothing is given anew: what ends with the name that they had, and who gave it. */
    private void stops(Me me, String id, String name, Words w, List<String> says) {
        var mine = wordsFor(me, !me.byPhone());
        var ends = list().records(now()).stream().filter(r -> list().problemWith(r, now()).isEmpty()).filter(r -> switch (RecordBody.read(r.type(), r.body()).orElse(null)) {
            case Grant g -> g.who() instanceof org.wyrdsekai.hermod.Who.Person p && p.id().equals(id) && !NameKey.isOf(p.called(), name);
            case Membership m -> m.personId().equals(id) && !NameKey.isOf(m.called(), name);
            case null, default -> false;
        }).toList();
        if (ends.isEmpty()) return;
        says.add("this was given to them under the name that they had. It counts no more, and nothing of it is given anew by this: whoever gave it does that, if they meant this person:");
        for (var r : ends) says.add("  " + mine.sentence(r) + ". " + (r.inNameOf().equals(list().houseId()) ? "The house" : w.person(r.inNameOf())) + " gave it");
    }

    /** Begin with a QR code: for a phone of whoever asks, or for somebody new who has nothing but a phone. */
    private ObjectNode pair(Me me, Map<String, String> args) throws IOException {
        var kind = args.containsKey("invite") ? "person" : "phone";
        var name = kind.equals("phone") ? "phone" : Names.typed(need(args, "name"));
        var w = words();
        boolean byTheHouse = args.containsKey("confirm");
        if (byTheHouse) {
            if (!kind.equals("person")) throw new IllegalArgumentException("a further phone is signed for by its person, and not by the house");
            if (me.byPhone() || !Files.exists(ownerSecret())) throw new IllegalArgumentException("that takes the key of the house, at the computer that has it");
        }
        // Whatever would go wrong once the phone has answered is better said before the picture is shown.
        if (kind.equals("person")) {
            needsAFreeName(name, "");
            if (!byTheHouse && !list().may(me.personId(), new Thing.People(list().houseId()), Grant.MANAGE, now())) throw new IllegalArgumentException("you may not let people in");
            var says = new ArrayList<String>();
            var steps = new ArrayList<Step>();
            var trial = SigningKey.generate();
            if (byTheHouse) steps.add(new Step(new RecordBody.Person(trial.publicKey(), name), By.HOUSE));
            for (var g : args.getOrDefault("groups", "").isBlank() ? new String[0] : args.get("groups").split(" *, *")) join(me, trial.id(), name, g, says, steps);
        } else if (!me.isFirstKey() && (me.byPhone() || !Files.exists(ownerSecret()))) {
            throw new IllegalArgumentException("that takes your first key: do it on the machine where that is");
        }
        var at = withThePage(args, w);
        var lasts = args.getOrDefault("for", "").isBlank() ? NewHouse.LASTS : duration(args.get("for"));
        if (lasts.compareTo(NewHouse.LASTS) > 0 || lasts.compareTo(Duration.ofMinutes(10)) < 0) throw new IllegalArgumentException("from ten minutes to a year");
        var code = Pairings.newCode();
        var said = LocalSocket.JSON.readTree(atMachine(me, at, PageWork.WHAT, PageWork.OPEN, Map.of("id", Pairings.idOf(code), "kind", kind, "name", name)));
        var token = org.wyrdsekai.hermod.Keys.randomId();
        synchronized (shown) {
            shown.values().removeIf(s -> !now().isBefore(s.until()));
            shown.put(token, new Shown(me.personId(), code, at, kind, name, args.getOrDefault("groups", ""), lasts, byTheHouse, now().plus(byTheHouse ? Pairings.LASTS : Pairings.LASTS.multipliedBy(2))));
        }
        if (byTheHouse) {
            var picture = forTheApp("invite", said, args, list().houseId(), code);
            return object().put("pairing", token).put("url", picture).put("kind", kind).put("picture", Qr.svg(picture)).put("text", besideThePicture(name, "", args));
        }
        // After the code, by what the phone knows the house: the print of the authority that the page shows at that address.
        var print = said.path(args.containsKey("outside") ? "outsidePrint" : "print").asText();
        var url = said.path(args.containsKey("outside") ? "outside" : "url").asText() + "/#" + code + (print.isEmpty() ? "" : "." + print);
        return object().put("pairing", token).put("url", url).put("kind", kind).put("picture", Qr.svg(url));
    }

    /** Whether a phone has answered; and if one has, what is to be signed for it. */
    private JsonNode paired(String who, Me me, Map<String, String> args) throws IOException {
        Shown s;
        synchronized (shown) { s = shown.get(need(args, "pairing")); }
        if (s == null || !s.personId().equals(me.personId()) || !now().isBefore(s.until())) throw new IllegalArgumentException("that QR code is good no more; show a new one");
        var id = Pairings.idOf(s.code());
        var said = LocalSocket.JSON.readTree(atMachine(me, s.machineId(), PageWork.WHAT, PageWork.LOOK, Map.of("id", id)));
        if (!said.path("answered").asBoolean()) return object().put("answered", false);
        var a = Pairings.read(said);
        if (!Pairings.isSealed(s.code(), a)) throw new IllegalArgumentException("what came back was not made by the phone that saw this QR code. Show a new one, and look who has access to the machine with the page");
        // Only a key that was made for this is taken. One that the house has heard of would bring back what it had, under a new name.
        var key = org.wyrdsekai.hermod.Keys.idOf(a.key());
        var claim = new RecordBody.OwnKey(a.key(), a.name(), a.proof());
        if (list().hasHeardOf(key)) throw new IllegalArgumentException("the house knows the key of this phone already, so it is nobody new. If somebody is to come back: hermod let-in <their name>");
        if (!claim.isProvenFor(s.kind().equals("phone") ? me.personId() : key)) throw new IllegalArgumentException("this phone has not shown that its key is its own");
        var says = new ArrayList<String>();
        var steps = new ArrayList<Step>();
        if (s.kind().equals("phone")) {
            var name = a.name().strip();
            for (int i = 2; isTaken(me, name); i++) name = a.name().strip() + " " + i;
            says.add("'" + name + "' will be yours, until " + words().day(now().plus(NewHouse.LASTS)) + ". Whoever holds it unlocked can do what you can, but for what takes the passphrase");
            steps.add(new Step(new RecordBody.OwnKey(a.key(), name, a.proof()), me.isFirstKey() ? By.ME : By.OWNER));
        } else {
            needsAFreeName(s.name(), ""); // somebody may have it since the picture was shown
            if (s.byTheHouse()) says.add("A phone answered the code on this screen, with a key that it made. The house will say from now on that this is " + s.name() + ", until " + words().day(now().plus(s.lasts())));
            else says.add(s.name() + " will be in the house, until " + words().day(now().plus(s.lasts())));
            steps.add(new Step(new RecordBody.Person(a.key(), s.name()), s.byTheHouse() ? By.HOUSE : By.ME, s.lasts(), null, s.byTheHouse() ? Look.SCAN : null));
            for (var g : s.groups().isBlank() ? new String[0] : s.groups().split(" *, *")) join(me, key, s.name(), g, says, steps);
        }
        // Signed for, the pairing is done with, and the machine with the page is told: else it would count for ten minutes more
        // against the few that one person may have open, and a household that adds its phones one after another would be told to wait.
        var page = s.machineId();
        var plan = kept(who, me, says, steps, () -> {
            if (me.byPhone()) return; // a phone signs what it is asked to sign, and is asked nothing for this: there it lapses by itself
            try { atMachine(me, page, PageWork.WHAT, PageWork.DONE, Map.of("id", id)); } catch (RuntimeException e) { /* then it lapses by itself */ }
        }, () -> null).put("answered", true).put("key", key).put("name", steps.get(0).body() instanceof RecordBody.OwnKey k ? k.name() : s.name()); // for an app, which makes the line itself and has its digits compared
        synchronized (shown) { shown.remove(args.get("pairing")); }
        return plan;
    }

    private boolean isMachine(String name) { return list().machines(now()).stream().anyMatch(m -> m.body().name().equalsIgnoreCase(name)); }

    private boolean isTaken(Me me, String name) { return isMachine(name) || keysOf(me.personId()).stream().anyMatch(k -> k.name().equalsIgnoreCase(name)); }

    /** A further key of somebody that counts now. */
    private record Further(String name, String keyId, Instant until) {}

    private List<Further> keysOf(String personId) {
        var all = new TreeMap<String, Further>(); // once, also when its record was renewed
        for (var r : list().records(now())) {
            if (!r.inNameOf().equals(personId) || !(RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.OwnKey k) || !list().problemWith(r, now()).isEmpty()) continue;
            var f = new Further(k.name(), org.wyrdsekai.hermod.Keys.idOf(k.key()), r.signedAt().plusSeconds(r.validForSeconds()));
            all.merge(f.keyId(), f, (x, y) -> x.until().isAfter(y.until()) ? x : y);
        }
        return List.copyOf(all.values());
    }

    /** The phones of somebody. The keys that they have on machines of the house go with the machine. */
    private JsonNode phones(Me me) {
        var o = object().put("first", me.isFirstKey());
        var a = o.putArray("phones");
        for (var k : keysOf(me.personId())) {
            if (!isMachine(k.name())) a.addObject().put("name", k.name()).put("id", k.keyId().substring(0, 8)).put("until", words().day(k.until())).put("this", k.keyId().equals(me.key().id()));
        }
        return o;
    }

    /** A phone that is passed on, or lost. With the key of the house also somebody else's. */
    private void phoneOut(Me me, Map<String, String> args, Words w, List<String> says, List<Step> steps) {
        var typed = need(args, "phone");
        var whose = args.containsKey("of") ? w.personId(args.get("of")) : me.personId();
        boolean lost = args.containsKey("lost");
        var found = keysOf(whose).stream().filter(k -> !isMachine(k.name())).filter(k -> k.name().equalsIgnoreCase(typed) || typed.length() >= 6 && k.keyId().startsWith(typed)).toList();
        if (found.size() != 1) throw new IllegalArgumentException("there is no phone '" + typed + "' of " + w.person(whose) + ": hermod phones");
        var key = found.get(0);
        if (!lost && !whose.equals(me.personId())) throw new IllegalArgumentException("only " + w.person(whose) + " can give up a phone of theirs; if it is lost: --lost");
        says.add("'" + key.name() + "' will not be " + w.person(whose) + "'s any more" + (lost ? ", and its key never counts again" : "") + ", nor what was signed with it");
        if (lost) {
            steps.add(new Step(Revocation.ofKey(key.keyId()), By.HOUSE));
            againAfterLosing(key.keyId(), By.HOUSE, says, steps);
        } else {
            againAfterLosing(key.keyId(), By.ME, says, steps);
            list().givingUp(whose, key.keyId(), now()).forEach(v -> steps.add(new Step(v, me.isFirstKey() ? By.ME : By.OWNER)));
        }
        if (!whose.equals(me.personId())) return; // they sign again themselves what they had meant
        chosen(signedWith(list(), key.keyId(), now()), w, wordsFor(me, !me.byPhone()), args.getOrDefault("without", ""), says).forEach(a -> steps.add(new Step(RecordBody.read(a.type(), a.body()).orElseThrow(), By.ME, left(a, now()), null)));
    }

    private boolean lends(Me me) { return !list().allowances(me.personId(), new Thing.OfferOf(list().houseId(), program.house().key().id(), Offer.of(Offer.CARD, "")), Grant.MANAGE, now()).isEmpty(); }

    private static final List<String> FROM_A_PHONE = List.of("allow", "stop", "group-add", "group-remove", "put-out");

    /** What a phone asks. It can do what its person can at the keyboard, but for what takes the passphrase; and it signs instead of a PIN. */
    JsonNode byPhone(Me me, String what, Map<String, String> args) throws Exception { return byPhone(me, what, args, null); }

    /** @param pieces takes what is written of an answer as it comes, for a phone that asked to read along; or nothing */
    JsonNode byPhone(Me me, String what, Map<String, String> args, java.util.function.Consumer<String> pieces) throws Exception {
        var who = "phone " + me.key().id();
        return switch (what) {
            case "me" -> {
                var w = words();
                var o = object().put("name", w.person(me.personId())).put("house", list().house(now()).body().name()).put("confirmed", list().confirmed(me.personId(), now()).good());
                var groups = o.putArray("groups");
                w.groups().stream().filter(g -> list().isMember(me.personId(), new GroupName(list().houseId(), g), now())).forEach(groups::add);
                yield o.put("letsIn", list().may(me.personId(), new Thing.People(list().houseId()), Grant.MANAGE, now()))
                    .put("lends", lends(me));
            }
            case "status" -> status(me.personId(), false);
            // To name what somebody gave of their own cameras, those machines are asked, and the phone signs for that: only one that says it does.
            case "can" -> lines(words().can(me.personId()));
            case "gave" -> lines(wordsFor(me, args.containsKey("senses")).gave(me.personId()));
            case "senses" -> {
                var o = object();
                var a = o.putArray("senses");
                boolean gives = args.containsKey("give"); // what a grant says is fetched when one is to be given, and not to look
                for (var s : sensesOf(me, gives)) {
                    var x = told(s);
                    if (!gives) x.remove("args");
                    a.add(x);
                }
                yield o;
            }
            // An app signs for somebody only what it has checked itself, against the house's own key.
            case "record" -> ShownToAPhone.records(list(), words(), now(), me.personId(), args, program.pairings::hasScanned);
            case "people" -> { // who else there is, is for whoever has something to do with them
                if (!list().may(me.personId(), new Thing.People(list().houseId()), Grant.MANAGE, now()) && !lends(me)) throw new IllegalArgumentException("that is for whoever lends or lets people in");
                var o = (ObjectNode) peopleOfTheHouse();
                o.remove("waiting"); // they ask at that computer, and are let in there
                yield o;
            }
            case "models" -> models(me);
            case "ask" -> ask(me, args, pieces);
            case "say" -> {
                // A page of the program's own is for a phone to show shut in. An app does that itself, with the page as it is.
                // A browser cannot, so it asks that the page be kept here, and fetches it under a name with rules that shut it in.
                var a = (ObjectNode) say(me, args, pieces);
                if (a.has("page") && args.getOrDefault("keep", "").equals("yes")) a.put("frame", program.framed().keep(Framed.page(a.remove("page").asText())));
                yield a;
            }
            case "look" -> text(atMachine(me, words().machineId(need(args, "machine")), Hand.WHAT, Hand.LOOK, Map.of()));
            case "mine" -> {
                var q = new HashMap<>(args);
                q.remove("machine");
                yield text(atMachine(me, words().machineId(need(args, "machine")), Hand.WHAT, Hand.MINE, q));
            }
            case "used" -> used(me, "31");
            case "phones" -> phones(me);
            case "folders" -> {
                // To have a folder gone takes the PIN, and that is typed at a computer.
                if (args.containsKey("drop")) throw new IllegalArgumentException("that is done at a computer: hermod folders --drop");
                yield folders(who, me, args);
            }
            case "room" -> {
                // To take a room away is to lose what is in it. That takes the PIN, and the PIN is typed at a computer,
                // as for a folder. To open one, the phone signs in place of the PIN, as it does for everything else.
                if (args.containsKey("drop")) throw new IllegalArgumentException("that is done at a computer: hermod room --drop. Or whoever runs the machine does it");
                yield room(who, me, args);
            }
            case "pair" -> pair(me, args);
            case "paired" -> paired(who, me, args);
            case "lend" -> {
                // The phone lends its own model through this machine: it says so by asking for something to answer, and
                // lends for as long as it goes on asking. Its person gives the use of it; here nobody is asked.
                var models = program.phoneModels();
                if (args.containsKey("stop")) {
                    models.stop(me.personId(), me.key().id());
                    yield object().put("lending", false);
                }
                var work = models.lend(me.personId(), me.key().id(), need(args, "model"), PhoneModels.HELD);
                var o = object().put("lending", true).put("phone", PhoneModels.digits(me.key().id()));
                if (work != null) o.put("job", work.id()).put("system", work.system()).put("prompt", work.prompt()).put("tokens", work.tokens());
                yield o;
            }
            case "lent" -> {
                long tokens;
                try { tokens = Long.parseLong(args.getOrDefault("tokens", "-1")); } catch (NumberFormatException e) { tokens = -1; }
                program.phoneModels().lent(me.personId(), me.key().id(), need(args, "job"), args.getOrDefault("text", ""), tokens, args.getOrDefault("failed", ""));
                yield object();
            }
            case "proposals" -> proposalsOf(me);
            // A phone plans what a program proposed like anything else, and signs it; then it says here that it did, or that the proposal was done, or put away.
            case "decline" -> text(atMachine(me, words().machineId(need(args, "machine")), OwnWork.WHAT, OwnWork.DECLINE,
                how(args).isEmpty() ? Map.of("number", need(args, "number")) : Map.of("number", need(args, "number"), how(args), "yes")));
            case "update", "restart" -> upkeep(me, what, args);
            case "told" -> toldTo(me);
            case "told-done" -> text(atMachine(me, words().machineId(need(args, "machine")), OwnWork.WHAT, OwnWork.TOLD_DONE, Map.of("id", need(args, "id"))));
            // The phone has signed the answer itself, from what it showed: the words, the answers and the one chosen. Here it is only carried.
            case "answer" -> text(atMachine(me, words().machineId(need(args, "machine")), OwnWork.WHAT, OwnWork.TOLD_ANSWER,
                Map.of("id", need(args, "id"), "chosen", need(args, "chosen"), "at", need(args, "at"), "signature", need(args, "signature"))));
            case "plan" -> {
                if (!FROM_A_PHONE.contains(args.getOrDefault("change", ""))) throw new IllegalArgumentException("that cannot be done from a phone");
                var q = new HashMap<>(args);
                q.remove("proposal"); // which are kept elsewhere, and dropped there
                yield plan(who, me, q);
            }
            case "sign" -> sign(who, me, args);
            default -> throw new IllegalArgumentException("this version does not know '" + what + "'");
        };
    }

    /** What this person's own programs propose, on whichever machine they live, and who asks for a camera or a microphone of theirs. */
    private JsonNode proposalsOf(Me me) {
        var o = object();
        var a = o.putArray("proposals");
        var machines = new java.util.TreeSet<String>();
        for (var r : list().records(now())) {
            // Their own programs, and the programs of the house, which propose to whoever could sign.
            if ((r.inNameOf().equals(me.personId()) || r.signerId().equals(list().houseId())) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p && !p.livesOn().isEmpty() && list().person(r.id(), now()).good()) machines.add(p.livesOn());
        }
        var silent = o.putArray("silent"); // what waits there is not known now, and that is said
        // And who asks for a camera or a microphone of theirs: at whichever machine that is. It could be any, and so each is asked.
        fromAll(me, list().machines(now()).stream().map(m -> m.record().id()).filter(id -> program.house().service().table().isThere(id, now())).toList(), OwnWork.PROPOSALS, Map.of(), id -> silent.add(words().machine(id))).forEach((id, said) -> {
            for (var p : said.path("proposals")) {
                if (isAsking(p)) {
                    var x = asking(me, id, p);
                    if (x != null) a.add(x);
                } else if (machines.contains(id)) {
                    a.add(((ObjectNode) p).put("machine", words().machine(id)));
                }
            }
        });
        return o;
    }

    /** So long several machines that are asked side by side are waited for, all of them together; a phone signs for each of them, one after the other, and may be far away. */
    private static final Duration ALL_ANSWER = Duration.ofSeconds(3), ALL_ANSWER_A_PHONE = Duration.ofSeconds(10);
    /** The questions that a machine had not answered when it was waited for no longer: it is not asked the same again until that has ended. */
    private final Map<String, Thread> late = new java.util.concurrent.ConcurrentHashMap<>();

    /** What signs for somebody, one thing at a time, and nothing more once it is closed: a phone that is asked for a signature is shown one question. */
    private static final class OneAtATime implements Signs {
        private final Signs real;
        private boolean closed;
        OneAtATime(Signs real) { this.real = real; }
        @Override public String id() { return real.id(); }
        @Override public synchronized byte[] sign(byte[] data) {
            if (closed) throw new IllegalStateException("nobody waits for this any more");
            return real.sign(data);
        }
        /** Comes back once nothing is being signed. */
        synchronized void close() { closed = true; }
    }

    /**
     * Ask these machines the same of what is one's own there, side by side. One that does not answer in time, or cannot
     * say, is not among the answers, and holds up nobody: also one that is heard, and answers nothing on purpose.
     *
     * @return what each said, by the machine's id, in the order in which they were named
     */
    private Map<String, JsonNode> fromAll(Me me, List<String> machines, String question, Map<String, String> args) { return fromAll(me, machines, question, args, id -> { }); }

    /** @param silent told the id of each machine of which there is no answer */
    private Map<String, JsonNode> fromAll(Me me, List<String> machines, String question, Map<String, String> args, java.util.function.Consumer<String> silent) {
        var got = new java.util.concurrent.ConcurrentHashMap<String, JsonNode>();
        var signs = me.byPhone() ? new OneAtATime(me.key()) : null;
        var asks = signs == null ? me : new Me(me.personId(), signs);
        var asked = new java.util.LinkedHashMap<String, Thread>();
        for (var id : machines) {
            var key = me.personId() + " " + question + " " + id;
            if (late.computeIfPresent(key, (k, t) -> t.isAlive() ? t : null) != null) continue;
            asked.put(key, Thread.ofVirtual().start(() -> {
                try { got.put(id, LocalSocket.JSON.readTree(atMachine(asks, id, Offer.SERVICE, OwnWork.WHAT, question, args, null, false))); }
                catch (IOException | RuntimeException e) { /* that one does not say now */ }
            }));
        }
        long until = System.nanoTime() + (signs == null ? ALL_ANSWER : ALL_ANSWER_A_PHONE).toNanos();
        asked.forEach((key, t) -> {
            try {
                long left = until - System.nanoTime();
                if (left > 0) t.join(Duration.ofNanos(left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) late.put(key, t); // which is heeded for as long as it lives, and no longer
        });
        if (signs != null) signs.close();
        var out = new java.util.LinkedHashMap<String, JsonNode>();
        for (var id : machines) { var a = got.get(id); if (a != null) out.put(id, a); else silent.accept(id); }
        return out;
    }

    // ── what programs tell people, and ask them ──

    /** A program tells somebody something, or a group, or asks them. Each is told only if they said that it may. */
    private JsonNode tell(String program, Map<String, String> args) throws IOException {
        var me = me(program);
        var w = words();
        var to = switch (w.who(need(args, "to"))) {
            case org.wyrdsekai.hermod.Who.Person p -> List.of(p.id());
            case org.wyrdsekai.hermod.Who.Group g -> w.people().keySet().stream().filter(id -> list().person(id, now()).body().livesOn().isEmpty() && list().isMember(id, g.name(), now())).toList();
            default -> throw new IllegalArgumentException("say whom: a person, or a group");
        };
        if (to.isEmpty()) throw new IllegalArgumentException("nobody is in that group");
        var o = told.tell(me.personId(), programName(program), to, need(args, "text"), args.getOrDefault("opens", ""), Told.answers(args.get("answers")));
        if (o.path("told").isEmpty()) throw new IllegalArgumentException(o.path("not").get(0).path("why").asText());
        return o;
    }

    /** What became of something that a program told. With {@code wait} it is held until that changes, or for a while. */
    private JsonNode toldBy(String program, Map<String, String> args) throws IOException {
        var me = me(program);
        long until = System.nanoTime() + (args.containsKey("wait") ? listHeld.toNanos() : 0);
        while (true) {
            var o = told.told(me.personId(), need(args, "id"));
            if (!o.path("waiting").asBoolean() || System.nanoTime() >= until) return o;
            try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        }
    }

    /**
     * What waits for somebody from programs, on whichever machine those live: the programs that they have said may
     * tell them things, and no others, so that nothing is asked of a machine that could have nothing for them.
     */
    private JsonNode toldTo(Me me) {
        var o = object();
        var a = o.putArray("told");
        var mine = new Thing.Data(new org.wyrdsekai.hermod.PrivateData(me.personId(), Told.DATA));
        var machines = new java.util.TreeSet<String>();
        for (var r : list().records(now())) {
            if (RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p && !p.livesOn().isEmpty() && list().person(r.id(), now()).good() && list().may(r.id(), mine, Grant.WRITE, now())) machines.add(p.livesOn());
        }
        for (var m : machines) {
            if (!program.house().service().table().isThere(m, now())) continue;
            try {
                for (var t : LocalSocket.JSON.readTree(atMachine(me, m, OwnWork.WHAT, OwnWork.TOLD, Map.of())).path("told")) a.add(((ObjectNode) t).put("machine", words().machine(m)));
            } catch (IOException | IllegalArgumentException e) { /* that one does not say now */ }
        }
        return o;
    }

    /** The one thing that waits for somebody whose id begins as they typed. */
    private JsonNode oneTold(Me me, String typed) {
        var found = new ArrayList<JsonNode>();
        if (typed.length() >= 6) for (var t : toldTo(me).path("told")) if (t.path("id").asText().startsWith(typed)) found.add(t);
        if (found.size() != 1) throw new IllegalArgumentException("say which by the digits that 'hermod told' shows in front of it");
        return found.get(0);
    }

    /**
     * Somebody answers a program's question at a computer. Their key here signs the words as they were shown, the
     * answers and the one chosen: with their PIN, because it is a yes or a no that the program can show afterwards.
     */
    private JsonNode answerAtAKeyboard(String user, Map<String, String> args) throws IOException {
        var me = me(user);
        var it = oneTold(me, need(args, "id"));
        var offered = new ArrayList<String>();
        it.path("answers").forEach(x -> offered.add(x.asText()));
        if (offered.isEmpty()) throw new IllegalArgumentException("that is not a question: hermod told done " + args.get("id") + " puts it away");
        var chosen = offered.stream().filter(need(args, "chosen")::equalsIgnoreCase).findFirst().orElseThrow(() -> new IllegalArgumentException("the answers are: " + String.join(", ", offered)));
        pins.need(user, args.get("pin"));
        long at = now().toEpochMilli();
        var signature = me.key().sign(Told.bytes(list().houseId(), it.path("programId").asText(), me.personId(), me.key().id(), it.path("id").asText(), it.path("text").asText(), offered, chosen, at));
        atMachine(me, words().machineId(it.path("machine").asText()), OwnWork.WHAT, OwnWork.TOLD_ANSWER,
            Map.of("id", it.path("id").asText(), "chosen", chosen, "at", Long.toString(at), "signature", java.util.Base64.getEncoder().encodeToString(signature)));
        return text("answered '" + chosen + "', signed by your key here, and handed to " + it.path("program").asText());
    }

    /** What waits on this machine for somebody who asks from elsewhere. */
    JsonNode toldFor(String personId) throws IOException { return object().set("told", told.waitingFor(personId)); }

    void toldDoneFor(String personId, String id) throws IOException { told.done(personId, id); }

    void toldAnswerFor(String personId, String keyId, Map<String, String> said) throws IOException {
        long at;
        try { at = Long.parseLong(said.getOrDefault("at", "")); } catch (NumberFormatException e) { throw new IllegalArgumentException("an answer says when it was signed"); }
        byte[] signature;
        try { signature = java.util.Base64.getDecoder().decode(said.getOrDefault("signature", "")); } catch (IllegalArgumentException e) { throw new IllegalArgumentException("an answer comes with its signature"); }
        told.answer(personId, keyId, said.getOrDefault("id", ""), said.getOrDefault("chosen", ""), at, signature);
    }

    // ── what another machine asks of this one for somebody ──

    /** Every user of this computer who is that person. */
    private List<String> usersWhoAre(String personId) throws IOException { return program.home.settings().people().entrySet().stream().filter(e -> e.getValue().equals(personId) && !e.getKey().contains(":")).map(Map.Entry::getKey).toList(); }

    /** For somebody who asks from elsewhere, such as from their phone: they may have no account on this machine at all. */
    JsonNode proposalsFor(String personId) throws IOException {
        var o = (ObjectNode) proposals(usersWhoAre(personId), new Me(personId, LOOKS));
        program.senses().waitingFor(personId).forEach(o.withArray("proposals")::add);
        return o;
    }

    void declineFor(String personId, String number, String how) throws IOException {
        if (Senses.isAsking(number)) { program.senses().putAway(personId, number); return; }
        dropProposal(usersWhoAre(personId), new Me(personId, LOOKS), number, how);
    }

    private JsonNode peopleOfTheHouse() {
        var o = object();
        var a = o.putArray("people");
        var w = words();
        w.people().entrySet().stream().sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER)).forEach(p -> {
            // Sixteen digits, as a phone shows them of somebody: so that whoever sits at a computer can compare the two.
            var x = a.addObject().put("person", p.getKey()).put("id", p.getKey().substring(0, 8)).put("digits", p.getKey().substring(0, 16)).put("name", Names.plain(p.getValue()));
            x.put("confirmed", list().confirmed(p.getKey(), now()).good());
            if (!list().person(p.getKey(), now()).body().livesOn().isEmpty()) x.put("program", true);
            if (list().called(p.getValue(), now()).size() > 1) x.put("twin", true);
            var groups = x.putArray("groups");
            w.groups().stream().filter(g -> list().isMember(p.getKey(), new GroupName(list().houseId(), g), now())).forEach(groups::add);
        });
        synchronized (this) {
            var asks = o.putArray("waiting");
            waiting.values().forEach(x -> asks.addObject().put("name", x.name()).put("user", x.user()));
        }
        return o;
    }

    private JsonNode can(String user, Map<String, String> args) throws IOException {
        var typed = args.getOrDefault("person", "");
        // Whoever gave something of their own reads what it is, also in what somebody else may; and nobody else does.
        return lines((personOf(user).isPresent() ? wordsFor(me(user), true) : words()).can(typed.isEmpty() ? me(user).personId() : words().personId(typed)));
    }

    // ── this machine's cards ──────────────────────────────────────────────

    private JsonNode cards() throws IOException {
        var shared = program.home.settings().cards();
        var o = object();
        var a = o.putArray("cards");
        for (var c : program.graphics.look()) {
            var s = shared.stream().filter(x -> x.id().equals(c.id())).findFirst();
            var x = a.addObject().put("number", c.number()).put("id", c.id()).put("name", c.name()).put("size", Hand.gigabytes(c.megabytes() << 20)).put("shared", s.isPresent());
            x.put("drawing", c.drawing());
            var runs = x.putArray("computing"); // shown to whoever sits here, so that they can say which may stay; kept nowhere
            c.processes().stream().filter(p -> p.kind() == Noticing.Kind.COMPUTES).forEach(p -> runs.addObject().put("name", p.name()).put("megabytes", p.megabytes())
                .put("mayStay", s.isPresent() && s.get().runners().contains(p.name())));
        }
        return o;
    }

    /** Share a card, or stop sharing it. It is said of this machine, by somebody who manages what it lends; the program starts again with it. */
    private JsonNode share(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var typed = need(args, "card");
        var card = program.graphics.look().stream().filter(c -> c.isCalled(typed)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("there is no card '" + typed + "' here"));
        var settings = program.home.settings();
        var all = new ArrayList<>(settings.cards().stream().filter(c -> !c.id().equals(card.id())).toList());
        if (!args.containsKey("not")) {
            long idle = Long.parseLong(args.getOrDefault("idle", Long.toString(card.drawing())));
            var runners = args.getOrDefault("runners", "").isBlank() ? List.<String>of() : List.of(args.get("runners").split(" *, *"));
            all.add(new Home.SharedCard(card.id(), card.name(), card.megabytes(), runners, idle));
        }
        program.home.keep(settings.with(all));
        if (program.hasHouse()) program.reopen();
        return text((args.containsKey("not") ? "not shared any more: " : "shared: ") + card.name());
    }

    /** What this machine lends is for somebody to say who manages that. */
    private void needManager(String user, Map<String, String> args) throws IOException {
        if (user.equals(ROOT)) return; // who could write it in the file as well, and is how 'hermod install' comes here
        var me = me(user);
        var h = program.house();
        var owner = h.list().machine(h.key().id(), now()).body().ownerId();
        var anyCard = new Thing.OfferOf(owner, h.key().id(), Offer.of(Offer.CARD, ""));
        if (!owner.equals(me.personId()) && !list().may(me.personId(), anyCard, Grant.MANAGE, now())) throw new IllegalArgumentException("only somebody who manages what this machine lends can say that");
        pins.need(user, args.get("pin"));
    }

    /** What the drawing processes hold at most in a while in which nobody uses the machine. */
    private JsonNode measure(Map<String, String> args) throws Exception {
        var typed = args.getOrDefault("card", "0");
        long seconds = Math.min(600, Math.max(1, Long.parseLong(args.getOrDefault("seconds", "300"))));
        long most = -1;
        for (long until = System.nanoTime() + Duration.ofSeconds(seconds).toNanos(); System.nanoTime() < until; Thread.sleep(Math.min(5_000, seconds * 200))) {
            for (var c : program.graphics.look()) {
                if (c.isCalled(typed)) most = Math.max(most, c.drawing());
            }
        }
        if (most < 0) throw new IllegalArgumentException("there is no card '" + typed + "' here");
        return object().put("megabytes", most).put("text", "with nobody using it, " + most + " MB of the card are taken by what is on the screen");
    }

    /** Lend the models of a model server on this machine, or stop that. The card that they are on is shared with it. */
    private JsonNode shareModels(String user, Map<String, String> args) throws IOException {
        var url = need(args, "url");
        var settings = program.home.settings();
        var all = new ArrayList<>(settings.models().stream().filter(m -> !m.url().equals(url)).toList());
        if (args.containsKey("not")) {
            needManager(user, args);
            program.home.keep(settings.withModels(all));
            if (program.hasHouse()) program.reopen();
            return text("not lent any more: the models of " + url);
        }
        List<String> has;
        try { has = new LlamaSwap(url).models(); }
        catch (Authorities.NotBelieved e) { throw new IllegalArgumentException(e.getMessage() + ". It is the one at " + url + ". What can be done is in INSTALL.md, under \"If something goes wrong\""); }
        catch (IOException e) { throw new IllegalArgumentException("no model server answers at " + url + ". This knows llama-swap"); }
        var only = args.getOrDefault("only", "").isBlank() ? List.<String>of() : List.of(args.get("only").split(" *, *"));
        for (var o : only) if (!has.contains(o)) throw new IllegalArgumentException("it has no model '" + o + "', but " + String.join(", ", has));
        var typed = args.getOrDefault("card", "0");
        var card = program.graphics.look().stream().filter(c -> c.isCalled(typed)).findFirst().orElseThrow(() -> new IllegalArgumentException("there is no card '" + typed + "' here"));
        var before = settings.cards().stream().filter(c -> c.id().equals(card.id())).findFirst();
        long idle = args.containsKey("idle") ? Long.parseLong(args.get("idle")) : before.map(Home.SharedCard::idleMegabytes).orElse(card.drawing());
        if (!card.tellsWho() && before.isEmpty() && !args.containsKey("idle") && !loadedAt(url).isEmpty()) {
            throw new IllegalArgumentException(card.name() + " does not tell whose its memory is, and a model is loaded now, so it cannot be seen what it holds when nobody uses it. Say it again when the model is out, or say how much: --idle 400");
        }
        if (before.isEmpty() || !before.get().runners().contains(LlamaSwap.STARTS)) { // what llama-swap starts is what may stay on the card
            var runners = new ArrayList<>(before.map(Home.SharedCard::runners).orElse(List.of()));
            runners.add(LlamaSwap.STARTS);
            var cards = new ArrayList<>(settings.cards().stream().filter(c -> !c.id().equals(card.id())).toList());
            cards.add(new Home.SharedCard(card.id(), card.name(), card.megabytes(), runners, idle));
            settings = settings.with(cards);
        }
        needManager(user, args);
        all.add(new Home.SharedModels(url, card.id(), only, Integer.parseInt(args.getOrDefault("at-once", "1"))));
        program.home.keep(settings.withModels(all));
        if (program.hasHouse()) program.reopen();
        return text("lent from now on, whenever the house does not use " + card.name() + ": " + String.join(", ", only.isEmpty() ? has : only));
    }

    private static java.util.Set<String> loadedAt(String url) {
        try { return new LlamaSwap(url).loaded().keySet(); } catch (IOException e) { return java.util.Set.of(); }
    }

    // ── rooms ─────────────────────────────────────────────────────────────

    /** Give rooms on this machine, or stop that: then every room is stopped, and what is in them stays until its owner takes it all away. */
    private JsonNode shareRooms(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var settings = program.home.settings();
        if (args.containsKey("not")) {
            // Stopped before nobody looks after them any more: or they would go on, with their cards, whoever may still have one.
            var stopped = "";
            if (program.rooms().isPresent()) {
                try { program.rooms().get().stopAll(); stopped = "; every room was stopped, and what is in them is still there"; }
                catch (IOException e) { throw new IllegalArgumentException("not every room could be stopped, so rooms are still given here; look at them: hermod rooms"); }
            }
            program.home.keep(settings.withRooms(null));
            program.reopen();
            return text("no rooms are given here any more" + stopped);
        }
        int most = number(args, "up-to", 1, 100);
        var r = new Home.SharedRooms(most, number(args, "cpus", 1, 256), number(args, "memory", 256, 4_000_000), number(args, "disk", 1, 100_000), need(args, "at"), number(args, "first", 1024, 65535 - most), args.containsKey("card"), need(args, "net"), args.getOrDefault("elsewhere", ""));
        if (!r.address().matches("[0-9.]{7,15}") || !r.bridge().matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}\\.1")) throw new IllegalArgumentException("say at which of its addresses people come into their rooms: --at 10.0.0.2");
        if (!r.outside().isEmpty() && (!r.outside().matches("[0-9.]{7,15}") || r.outside().equals(r.address()))) throw new IllegalArgumentException("the second address is another one of this machine, for whoever is not at home: --at 10.0.0.2,100.64.0.2");
        program.home.keep(settings.withRooms(r));
        program.reopen();
        // Whether rooms can be given at all is tried now, and said to whoever asked for them: they run this machine.
        var problem = program.roomsProblem();
        if (problem.isEmpty() && program.rooms().isPresent()) {
            // Only that nothing can be made at all undoes this; trouble with one room is shown by 'hermod rooms'.
            try { program.rooms().get().look(); } catch (IOException | RuntimeException e) { problem = String.valueOf(e.getMessage()); }
        }
        if (!problem.isEmpty()) {
            program.home.keep(settings);
            program.reopen();
            throw new IllegalArgumentException(problem);
        }
        return text((most == 1 ? "one room" : "up to " + most + " rooms") + " from now on, " + (most == 1 ? "" : "each ") + "with " + r.cpus() + " processors, " + Hermod.memory(r.megabytes()) + " of memory and " + r.gigabytes() + " GB of disk" + (r.card() ? ", and the card for whoever may use it" : "") + (r.outside().isEmpty() ? "" : "; whoever is not at home comes in at " + r.outside()));
    }

    private static int number(Map<String, String> args, String name, int least, int most) {
        var s = need(args, name);
        if (!s.matches("[0-9]{1,7}") || Integer.parseInt(s) < least || Integer.parseInt(s) > most) throw new IllegalArgumentException("--" + name + " is a number from " + least + " to " + most);
        return Integer.parseInt(s);
    }

    /**
     * Whose rooms there are on this machine: who, since when, whether it runs; never what is in one. For whoever manages
     * the machine, who can also have one taken away: somebody's by their name, or one that nobody knows of by its own.
     */
    private JsonNode roomsHere(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var r = program.rooms().orElseThrow(() -> new IllegalArgumentException("this machine gives no rooms" + (program.roomsProblem().isEmpty() ? "" : " now: " + program.roomsProblem())));
        var w = words();
        if (args.containsKey("drop")) {
            var typed = args.get("drop");
            var found = r.whose().entrySet().stream().filter(e -> e.getKey().equals(typed) || Names.isMeant(typed, e.getValue(), w.person(e.getValue()))).map(Map.Entry::getKey).toList();
            if (found.size() > 1) throw new IllegalArgumentException("more than one room is called so; say its own name: hermod rooms");
            r.dropByName(found.isEmpty() ? typed : found.get(0));
            return text("gone");
        }
        var o = (ObjectNode) r.all();
        for (var room : o.path("rooms")) ((ObjectNode) room).put("name", w.person(room.path("person").asText())).remove("person");
        return o;
    }

    /**
     * Somebody's room on a machine that gives them: opened with their key for SSH, stopped, or taken away, which takes
     * their PIN, because everything in it goes with it.
     */
    private JsonNode room(String user, Me me, Map<String, String> args) throws IOException {
        var said = new HashMap<String, String>();
        for (var k : List.of("key", "card", "close", "drop")) if (args.containsKey(k)) said.put(k, args.get(k));
        if (said.containsKey("card") && !said.containsKey("key")) throw new IllegalArgumentException("the card comes with opening the room: say your key too");
        // To open a room is to say whose key opens it, and to take one away is to lose what is in it: both take the PIN,
        // because whatever runs under somebody's name here could ask for either. A phone signs in place of the PIN to
        // open one. To take one away it has nothing to put in its place.
        // A key for SSH opens the room to whoever has it: a person's own programs must not be able to name one, so it
        // takes the PIN. A phone signs for it, and a program in an account of its own is alone there.
        if (said.containsKey("drop") || said.containsKey("key") && !me.byPhone() && !isHouseProgram(user)) pins.need(user, args.get("pin"));
        var givers = program.house().service().table().snapshot(now()).stream().filter(l -> l.offer().kind().equals(Offer.SERVICE) && l.offer().what().equals(RoomWork.WHAT)).filter(l -> args.getOrDefault("machine", "").isEmpty() || l.machineId().equals(words().machineId(args.get("machine")))).toList();
        if (givers.isEmpty()) throw new IllegalArgumentException(args.getOrDefault("machine", "").isEmpty() ? "no machine of the house gives rooms now" : args.get("machine") + " gives no rooms now");
        var o = object();
        var machines = o.putArray("machines");
        String why = null;
        var answers = new java.util.ArrayList<ObjectNode>();
        for (var l : givers) {
            try {
                answers.add(((ObjectNode) LocalSocket.JSON.readTree(atMachine(me, l.machineId(), Offer.SERVICE, RoomWork.WHAT, RoomWork.ROOM, Map.of()))).put("machine", words().machine(l.machineId())).put("machineId", l.machineId()));
            } catch (IllegalArgumentException e) {
                why = e.getMessage().startsWith("you may not") ? e.getMessage() : words().machine(l.machineId()) + " " + e.getMessage();
            }
        }
        if (answers.isEmpty()) throw new IllegalArgumentException(why);
        if (!said.isEmpty()) {
            // To one machine: the one that was named, the one where they have a room, or the only one.
            var theirs = answers.stream().filter(a -> a.path("room").asBoolean()).toList();
            var one = answers.size() == 1 ? answers : theirs.size() == 1 ? theirs : null;
            if (one == null) throw new IllegalArgumentException("say on which machine: " + String.join(", ", answers.stream().map(a -> a.path("machine").asText()).toList()));
            var id = one.get(0).path("machineId").asText();
            var after = ((ObjectNode) LocalSocket.JSON.readTree(atMachine(me, id, Offer.SERVICE, RoomWork.WHAT, RoomWork.ROOM, said))).put("machine", words().machine(id));
            answers.replaceAll(a -> a.path("machineId").asText().equals(id) ? after : a);
        }
        for (var a : answers) { a.remove("machineId"); machines.add(a); }
        return o;
    }

    // ── cameras and microphones, which are a person's ─────────────────────

    /** One of somebody's, as its machine told it to them, and to nobody else. */
    private record Sense(String machineId, String name, String sort, String data, String seed, JsonNode said) {
        Words.Sense word() { return new Words.Sense(machineId, sort, name, false); }
    }

    /**
     * What is said of one belongs together: that this data stands for that camera, of that machine, of this person. It is
     * looked at whoever says it. A machine that asks for a yes to something of its own, and names the data of another's,
     * would otherwise be given the other's.
     */
    private Sense checked(String ownerId, String machineId, String name, String sort, String data, String seed, JsonNode said) {
        if (!Devices.isName(name) || !Senses.isSense(sort) || !Senses.isData(data) || !Senses.isSeed(seed) || !machineId.matches("[0-9a-f]{64}") || !Senses.data(list().houseId(), machineId, ownerId, sort, name, seed).equals(data)) {
            throw new IllegalArgumentException("what was said of that camera or microphone does not hold together, and nothing is given for it");
        }
        var s = new Sense(machineId, name, sort, data, seed, said);
        if (known.size() > 1000) known.clear();
        known.put(ownerId + " " + data, s.word());
        return s;
    }

    /**
     * What was found once to belong together: what a name of data stands for never changes, because it is worked out from
     * it. So the machines are not asked for it, with all that says, each time that somebody reads what they gave.
     */
    final Map<String, Words.Sense> known = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * What a machine said of somebody's own there. With their seeds, for something to be given, each is checked; to be only
     * looked at, each must have the form that it has, because it is shown as it came.
     */
    private List<Sense> sensesIn(Me me, String id, JsonNode said, boolean seeds) {
        var all = new ArrayList<Sense>();
        for (var s : said) {
            String name = s.path("name").asText(), sort = s.path("sort").asText(), data = s.path("data").asText();
            if (seeds) all.add(checked(me.personId(), id, name, sort, data, s.path("seed").asText(), s));
            else if (Devices.isName(name) && Senses.isSense(sort) && Senses.isData(data)) all.add(new Sense(id, name, sort, data, "", s));
        }
        return all;
    }

    /** Those of somebody at one machine, which tells them to nobody else: with what a grant says, or with who has each now. */
    private List<Sense> sensesAt(Me me, String id, boolean seeds) {
        if (id.equals(program.house().key().id()) && !me.byPhone()) return sensesIn(me, id, program.senses().mine(me.personId(), seeds, !seeds), seeds);
        try { return sensesIn(me, id, LocalSocket.JSON.readTree(atMachine(me, id, OwnWork.WHAT, Senses.TASK, Map.of("mine", "", seeds ? "seeds" : "who", ""))).path("senses"), seeds); }
        catch (IOException e) { throw new IllegalArgumentException(words().machine(id) + " answered something else than it was asked"); }
    }

    /** And at every machine that is there; one that does not say, such as an older one, is passed over. */
    private List<Sense> sensesOf(Me me, boolean seeds) {
        var here = program.house().key().id();
        var all = new ArrayList<Sense>();
        if (!me.byPhone()) all.addAll(sensesAt(me, here, seeds));
        fromAll(me, list().machines(now()).stream().map(m -> m.record().id()).filter(id -> (me.byPhone() || !id.equals(here)) && program.house().service().table().isThere(id, now())).toList(),
            Senses.TASK, Map.of("mine", "", seeds ? "seeds" : "who", "")).forEach((id, said) -> {
                try { all.addAll(sensesIn(me, id, said.path("senses"), seeds)); } catch (IllegalArgumentException e) { /* what does not hold together is not shown */ }
            });
        return all;
    }

    /** One of theirs as it is shown to them, and with what a grant of it says. */
    private ObjectNode told(Sense s) {
        var x = object().put("name", s.name()).put("sort", s.sort()).put("machine", words().machine(s.machineId())).put("state", List.of("free", "in use").contains(s.said().path("state").asText()) ? s.said().path("state").asText() : "not lent now");
        x.putObject("args").put("what", s.data()).put("called", s.name()).put("at", s.machineId()).put("sort", s.sort()).put("seed", s.seed());
        var has = s.said().path("person").asText();
        if (has.matches("[0-9a-f]{64}") && s.said().path("machine").asText().matches("[0-9a-f]{64}") && s.said().path("until").canConvertToLong()) {
            x.put("person", words().person(has)).put("personsMachine", words().machine(s.said().path("machine").asText())).put("until", words().day(Instant.ofEpochMilli(s.said().path("until").asLong())));
        }
        return x;
    }

    /**
     * The house's words for somebody, with the names of what they gave of their own cameras and microphones. Only where
     * they gave any is a machine asked for it.
     */
    private Words wordsFor(Me me, boolean ask) {
        if (!ask) return words();
        var gave = list().records(now()).stream().map(r -> RecordBody.read(r.type(), r.body()).orElse(null)).filter(b -> b instanceof Grant g && g.ownerId().equals(me.personId()) && g.on() instanceof Target.Data d && Senses.isData(d.name()))
            .map(b -> ((Target.Data) ((Grant) b).on()).name()).distinct().toList();
        if (gave.isEmpty()) return words();
        if (!gave.stream().allMatch(d -> known.containsKey(me.personId() + " " + d))) sensesOf(me, true); // what holds together is known from then on
        // Whether each is lent still, its machine says now, where it answers; without that, what is known of it is said.
        var here = program.house().key().id();
        var there = new HashMap<String, java.util.Set<String>>();
        if (!me.byPhone()) there.put(here, dataIn(LocalSocket.JSON.createObjectNode().set("senses", program.senses().mine(me.personId(), false, false))));
        var machines = gave.stream().map(d -> known.get(me.personId() + " " + d)).filter(java.util.Objects::nonNull).map(Words.Sense::machineId).filter(id -> !there.containsKey(id)).distinct().filter(id -> program.house().service().table().isThere(id, now())).toList();
        fromAll(me, machines, Senses.TASK, Map.of("mine", "")).forEach((id, said) -> there.put(id, dataIn(said)));
        var mine = new HashMap<String, Words.Sense>();
        for (var d : gave) {
            var s = known.get(me.personId() + " " + d);
            if (s != null) mine.put(d, new Words.Sense(s.machineId(), s.sort(), s.name(), there.containsKey(s.machineId()) && !there.get(s.machineId()).contains(d)));
        }
        return words().to(me.personId(), mine);
    }

    private static java.util.Set<String> dataIn(JsonNode said) {
        var all = new java.util.HashSet<String>();
        said.path("senses").forEach(s -> all.add(s.path("data").asText()));
        return all;
    }

    /**
     * Which camera or microphone of theirs somebody means who gives something: {@code tank/eye}, {@code eye} at tank
     * itself, or its data with all that belongs to it, as a phone says it. Nothing where it is something else; whatever
     * somebody names that is not theirs is answered as if it were not there.
     */
    private Sense senseMeant(Me me, Map<String, String> args, Words w) {
        var what = need(args, "what");
        if (Senses.isData(what)) return checked(me.personId(), args.getOrDefault("at", ""), args.getOrDefault("called", ""), args.getOrDefault("sort", ""), what, args.getOrDefault("seed", ""), object());
        int slash = what.indexOf('/');
        var name = what.substring(slash + 1);
        if (!Devices.isName(name)) return null;
        var here = program.house().key().id();
        if (slash < 0) { // a word that says something else already says that: a machine, or all that is lent
            if (me.byPhone() || List.of("everything", "list", Told.DATA).contains(name) || list().machines(now()).stream().anyMatch(m -> m.body().name().equalsIgnoreCase(name))) return null;
            return sensesAt(me, here, true).stream().filter(s -> s.name().equals(name)).findFirst().orElse(null);
        }
        var id = w.machineId(what.substring(0, slash));
        if (isLentByTheHouse(id, name)) return null;
        if (!id.equals(here) && !program.house().service().table().isThere(id, now())) throw new IllegalArgumentException(w.machine(id) + Words.NOT_HEARD_NOW + "'" + name + "' there; try again when it is on");
        return sensesAt(me, id, true).stream().filter(s -> s.name().equals(name)).findFirst().orElse(null);
    }

    /** Whether that machine is heard to lend a device of that name, as machines lend what is the house's. */
    private boolean isLentByTheHouse(String machineId, String name) {
        return program.house().service().table().snapshot(now()).stream().anyMatch(l -> l.machineId().equals(machineId) && l.offer().kind().equals(Offer.SERVICE) && Devices.isOfTheHouse(l.offer().what()) && Devices.nameOf(l.offer().what()).equals(name));
    }

    /**
     * What gives somebody the use of a camera or a microphone: by its owner, on this one thing, to one person or one
     * program of the house. Whatever else could be said with a grant is refused in words, and would open nothing.
     *
     * @param data the name of what is given
     */
    private Grant senseGrant(String ownerId, String data, Map<String, String> args, Words w) {
        if (args.containsKey("manage")) throw new IllegalArgumentException("a camera or a microphone is given by its owner alone: nobody is let give it for them");
        for (var k : List.of("keep", "up-to", "tokens", "notice", "times")) if (args.containsKey(k)) throw new IllegalArgumentException("a camera or a microphone is given with its hours and for how long, and nothing else can be said with it");
        if (!(w.who(need(args, "who")) instanceof org.wyrdsekai.hermod.Who.Person p)) throw new IllegalArgumentException("a camera or a microphone is given to one person, or to one program of the house, and never to a group or to everyone: say whom");
        if (p.id().equals(ownerId)) throw new IllegalArgumentException("it is yours already");
        if (Senses.isOfAnAccount(list(), p.id(), now())) throw new IllegalArgumentException(w.person(p.id()) + " is a program in somebody's account, and cannot be told from whatever else runs there. A camera or a microphone is given to a person or to a program of the house");
        if (!list().confirmed(p.id(), now()).good()) throw new IllegalArgumentException(Senses.notConfirmed(w, p.id()) + ". Then give it again");
        if (!list().isConfirmedAlone(p.id(), now())) throw new IllegalArgumentException("the house has confirmed two under the name '" + w.person(p.id()) + "', so nothing of a camera or a microphone is given to either until one of them is called otherwise: hermod rename " + Names.DIGITS + p.id().substring(0, 12) + " <name>");
        if (args.containsKey("once")) for (var k : List.of("when", "from", "for")) if (args.containsKey(k)) throw new IllegalArgumentException("once is for ten minutes from now: leave out --" + k + ", or say it without --once");
        var g = readBy(Grant.of(ownerId, p, new Target.Data(data), now(), Grant.READ), args);
        if (args.containsKey("when")) g = g.at(args.get("when").split(" *; *"));
        if (args.containsKey("from")) g = g.from(now().plus(duration(args.get("from"))));
        return g;
    }

    /**
     * Whether what a program proposes to give may be somebody's camera or microphone: a word after a machine that no
     * device of the house is called there. More than that is told to nobody but its owner, and so not to the program.
     */
    private boolean mayBeSense(Map<String, String> asked, Words w) {
        var p = asked.getOrDefault("what", "").split("/", 2);
        return p.length == 2 && Devices.isName(p[1]) && !isLentByTheHouse(w.machineId(p[0]), p[1]);
    }

    private static boolean isAsking(JsonNode p) { return p.has("asking") || Senses.isAsking(p.path("number").asText()); }

    private static String plain(String name) { return Names.plain(name); }

    /**
     * Somebody who asks for a camera or a microphone of theirs, as it is shown to them. A machine says who, from where,
     * when and for what, and each is looked at: a person of the house, a machine of it, a moment in the last minutes, and
     * something of that very machine's that holds together. Every word is made here. Nothing where any of it is otherwise.
     */
    ObjectNode asking(Me me, String machineId, JsonNode x) {
        try {
            var a = x.path("args");
            var s = checked(me.personId(), machineId, a.path("called").asText(), a.path("sort").asText(), a.path("what").asText(), a.path("seed").asText(), x);
            var who = x.path("person").asText();
            var from = x.path("from").asText();
            var person = list().person(who, now());
            var ago = Duration.between(Instant.ofEpochMilli(x.path("at").asLong()), now());
            if (!Senses.isAsking(x.path("number").asText()) || !person.good() || !person.body().livesOn().isEmpty() || !list().machine(from, now()).good() || ago.compareTo(Senses.ONCE.plus(Told.CLOCKS)) > 0 || ago.compareTo(Told.CLOCKS.negated()) < 0) return null;
            if (ago.isNegative()) ago = Duration.ZERO;
            var w = words();
            var name = plain(w.person(who));
            var here = plain(w.machine(machineId));
            // What is there to be copied into a shell is a plain word, and names nobody else: else the first digits of who it is.
            var typed = name;
            if (!name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}") || list().called(name, now()).size() != 1 || w.groups().contains(name) || name.equals("everyone")) typed = Names.DIGITS + who.substring(0, 12);
            boolean sure = list().confirmed(who, now()).good();
            var o = object().put("number", x.path("number").asInt()).put("asking", true).put("program", name).put("typed", typed).put("change", "allow").put("machine", here).put("name", s.name()).put("sort", s.sort()).put("from", plain(w.machine(from))).put("ago", Hand.span(ago))
                .put("says", "to " + Senses.verb(s.sort()) + " your " + s.sort() + " " + s.name() + " of " + here + " for ten minutes. Asked at " + plain(w.machine(from)) + ", " + Hand.span(ago) + " ago" + (sure ? "" : ". But " + Senses.notConfirmed(w, who))).put("confirmed", sure);
            o.putObject("args").put("who", "person:" + Names.DIGITS + who).put("named", name).put("what", s.data()).put("once", "yes").put("called", s.name()).put("at", machineId).put("sort", s.sort()).put("seed", s.seed());
            return o;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Who asks for a camera or a microphone of theirs, at whichever machine of the house; and what they had given of those
     * before they were out of the house, which counts again since they were let in anew, and which nobody else is told of.
     */
    private JsonNode asks(Me me) {
        var o = object();
        var a = o.putArray("asks");
        var silent = o.putArray("silent");
        var here = program.house().key().id();
        for (var x : program.senses().waitingFor(me.personId())) { var y = asking(me, here, x); if (y != null) a.add(y); }
        fromAll(me, list().machines(now()).stream().map(m -> m.record().id()).filter(id -> !id.equals(here) && program.house().service().table().isThere(id, now())).toList(), OwnWork.PROPOSALS, Map.of(), id -> silent.add(plain(words().machine(id)))).forEach((id, said) -> {
            for (var x : said.path("proposals")) if (isAsking(x)) { var y = asking(me, id, x); if (y != null) a.add(y); }
        });
        var again = o.putArray("again");
        var in = list().person(me.personId(), now());
        if (in.good()) {
            // Out is whom the house put out; that a record of theirs was signed by another key since then is not.
            var out = list().records(now()).stream().filter(r -> RecordBody.read(r.type(), r.body()).orElse(null) instanceof Revocation v && v.ofType().equals(RecordBody.PERSON) && v.ofRecord().equals(me.personId()) && !r.signedAt().isAfter(in.record().signedAt()))
                .map(HouseRecord::signedAt).max(Instant::compareTo).orElse(Instant.EPOCH);
            var before = list().records(now()).stream().filter(r -> r.signedAt().isBefore(out) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant g && g.ownerId().equals(me.personId()) && g.on() instanceof Target.Data d && Senses.isData(d.name()) && list().problemWith(r, now()).isEmpty()).toList();
            if (!before.isEmpty()) {
                var w = wordsFor(me, true);
                before.forEach(r -> again.addObject().put("id", r.id().substring(0, 8)).put("text", plain(w.sentence(r))));
            }
        }
        return o;
    }

    /** That machine's own door for its people's things, asked for one camera or microphone there. */
    private Borrowed.Door senseDoor(Me me, String id, String name, String sort) {
        return q -> {
            var said = new HashMap<>(q);
            said.put("name", name);
            try {
                var a = atMachine(me, id, OwnWork.WHAT, Senses.TASK, said);
                if (q.containsKey("open") && !LocalSocket.JSON.readTree(a).path("sort").asText().equals(sort)) throw new IOException(name + " of " + words().machine(id) + " is not " + Devices.kind(sort)); // and it is told to take it back
                return a;
            } catch (IllegalArgumentException e) {
                // Whoever has it is answered. So this says that they have it no more: nothing else would, because nothing of it is heard.
                if (!q.containsKey("open") && e.getMessage().equals(Senses.NOT_YOURS)) return object().put("lent", false).toString();
                throw e;
            }
        };
    }

    /** What sort it is, where its machine tells them, because they may have it; else empty. */
    private String sortOfSense(Me me, String id, String name) throws IOException {
        try {
            return LocalSocket.JSON.readTree(atMachine(me, id, OwnWork.WHAT, Senses.TASK, Map.of("name", name))).path("sort").asText();
        } catch (IllegalArgumentException e) {
            if (e.getMessage().equals(Senses.NOT_YOURS)) return "";
            throw e;
        }
    }

    /**
     * Borrow a camera or a microphone. Its machine is named, because nothing of it is heard; and where they may not have
     * it, that machine keeps their asking for its owner.
     *
     * @param meant the sort that they mean, where they said
     */
    private ObjectNode useSense(String user, Me me, Map<String, String> args, String id, String name, String meant) throws IOException {
        int minutes = args.getOrDefault("for", "").isBlank() ? Senses.MINUTES : Devices.minutes(args.get("for"));
        if (!program.pipes.areThere()) throw new IllegalArgumentException("this machine was not set up to borrow devices. At a computer of the house: hermod borrows " + words().machine(program.house().key().id()));
        var is = sortOfSense(me, id, name);
        if (!is.isEmpty() && !meant.isEmpty() && !is.equals(meant)) throw new IllegalArgumentException(name + " of " + words().machine(id) + " is " + Devices.kind(is) + ", and this is for " + Devices.kind(meant));
        var sort = !is.isEmpty() ? is : !meant.isEmpty() ? meant : Senses.SORTS.get(0); // one that they may not have is asked for all the same: that is how its owner hears of it
        ObjectNode o;
        try {
            o = program.borrowed().use(me.personId(), user, id, sort + ":" + name, minutes, Map.of(), senseDoor(me, id, name, sort));
        } catch (IllegalArgumentException e) {
            // Somebody who did not say that they mean a camera may have mistyped the name of a printer. It is said alike of every name that is not heard.
            if (meant.isEmpty() && e.getMessage().equals(Senses.NOT_YOURS)) throw new IllegalArgumentException(words().machine(id) + " is not heard to lend a device called '" + name + "'. Or: " + Senses.NOT_YOURS);
            throw e;
        }
        return o.put("machine", words().machine(id)).put("ends", words().day(Instant.ofEpochMilli(o.path("until").asLong())));
    }

    // ── devices ───────────────────────────────────────────────────────────

    /**
     * Lend a device of this machine, under a name, or stop that. Whoever manages what this machine lends says so, as for
     * rooms; what the device is and where it is found is never told to anybody else.
     */
    private JsonNode shareDevice(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var settings = program.home.settings();
        // A camera or a microphone is somebody's own, and its owner needs no grant: who could write down whose it is could
        // look. So only root does, who could look anyhow. Whoever else manages this machine is told of none that is there.
        boolean root = user.equals(ROOT);
        if (!root && (Senses.isSense(args.getOrDefault("sort", "")) || args.containsKey("whose") || args.containsKey("no-asking"))) throw new IllegalArgumentException(ONLY_ROOT);
        if (args.containsKey("not") && args.containsKey("all")) { // for 'hermod lend <machine> --not --remove', which is root there
            var stay = root ? List.<Home.SharedDevice>of() : settings.devices().stream().filter(d -> Senses.isSense(d.sort())).toList();
            if (settings.devices().size() > stay.size()) {
                program.home.keep(settings.withDevices(stay));
                program.reopen();
                program.devices().look();
            }
            return text("this machine lends no device any more");
        }
        var name = need(args, "name");
        var others = new ArrayList<>(settings.devices().stream().filter(d -> !name.equals(d.name())).toList());
        boolean persons = !root && settings.devices().stream().anyMatch(d -> name.equals(d.name()) && Senses.isSense(d.sort()));
        if (persons && !args.containsKey("not")) throw new IllegalArgumentException(NOT_THIS_NAME);
        if (args.containsKey("not")) {
            if (persons || others.size() == settings.devices().size()) throw new IllegalArgumentException("this machine lends no device called '" + name + "'");
            program.home.keep(settings.withDevices(others));
            program.reopen();
            program.devices().look(); // taken back now, and not in a few seconds
            return text(name + " is not lent any more");
        }
        int port;
        // Only root says a port. To anybody else a refusal of one would tell that something is there which they are not told of,
        // and so would the first that is free: theirs is one of the free ones, by chance.
        if (!root) port = anyFreePort(settings.devices(), name);
        else if (!args.containsKey("port")) port = freePort(settings.devices(), name); // for 'hermod lend', which says no port
        else try { port = Integer.parseInt(args.get("port")); } catch (NumberFormatException e) { port = 0; }
        // Checked as the program checks what it reads at its start: by the rules for each, and against the others that it lends.
        var sort = args.getOrDefault("sort", "");
        if (OnAMac.here() && !OnAMac.LENDS.contains(sort)) throw new IllegalArgumentException(OnAMac.LENDS_ONLY);
        var said = new Home.SharedDevice(name, sort, args.getOrDefault("which", ""), need(args, "at"), port);
        if (Senses.isSense(sort)) said = ofAPerson(said, args, settings.devices().stream().filter(x -> name.equals(x.name())).findFirst().orElse(null));
        else if (args.containsKey("whose") || args.containsKey("no-asking")) throw new IllegalArgumentException("only a camera or a microphone is one person's own");
        var d = Devices.check(said, Devices.lendable(others, () -> { }));
        others.add(d);
        program.home.keep(settings.withDevices(others));
        try {
            program.reopen();
            if (!program.devices().settings().contains(d)) throw new IOException("it is not among what this machine offers");
        } catch (IOException | RuntimeException e) {
            program.home.keep(settings);
            program.reopen();
            throw new IllegalArgumentException("it cannot be lent: " + e.getMessage());
        }
        program.devices().look(); // what was lent of it as it was before is taken back now
        if (Senses.isSense(d.sort())) {
            return text(name + " is " + words().person(d.owner()) + "'s " + d.sort() + " from now on, and given by nobody else: hermod allow <who> " + words().machine(program.house().key().id()) + "/" + name + (d.quiet() ? ". They are told of nobody who asks for it" : ""));
        }
        if (d.sort().equals("storage")) return text(name + " is set up, and it is lent whenever nobody at " + words().machine(program.house().key().id()) + " has it open, to whoever is given it by name: hermod allow <who> " + words().machine(program.house().key().id()) + "/" + name);
        return text(name + " is lent from now on, to whoever is given it by name: hermod allow <who> " + words().machine(program.house().key().id()) + "/" + name);
    }

    static final String ONLY_ROOT = "a camera or a microphone is somebody's own, and only root at that machine sets one up, changes it or stops it: hermod lend <machine>, at a computer from which you become root there";
    static final String NOT_THIS_NAME = "that name cannot be used on this machine; call the device otherwise";

    /**
     * A camera or a microphone, with whose it is and what stands for it in the house's list. That is made once: said anew
     * of the same thing of the same person, it stays, and what they gave of it with it; and of any other it is another.
     *
     * @param before what was lent under this name until now; or null
     */
    private Home.SharedDevice ofAPerson(Home.SharedDevice d, Map<String, String> args, Home.SharedDevice before) {
        Devices.name(d.name());
        var typed = args.getOrDefault("whose", "");
        if (typed.isBlank()) throw new IllegalArgumentException("a camera or a microphone is somebody's own: say whose, with --whose");
        var owner = words().personId(typed);
        if (list().person(owner, now()).body().livesOn().isEmpty() && !list().confirmed(owner, now()).good()) throw new IllegalArgumentException(Senses.notConfirmed(words(), owner));
        if (!list().person(owner, now()).body().livesOn().isEmpty()) throw new IllegalArgumentException("a camera or a microphone is a person's, and " + words().person(owner) + " is a program");
        boolean same = before != null && before.sort().equals(d.sort()) && before.which().equals(d.which()) && before.owner().equals(owner) && !before.seed().isEmpty();
        var seed = same ? before.seed() : org.wyrdsekai.hermod.Keys.randomId();
        return new Home.SharedDevice(d.name(), d.sort(), d.which(), d.address(), d.port(), owner, Senses.data(list().houseId(), program.house().key().id(), owner, d.sort(), d.name(), seed), seed, args.containsKey("no-asking"));
    }

    /** The port of the protected way for a device: the one that it has where it is lent already, else the first that no other device of this machine has. */
    static int freePort(List<Home.SharedDevice> devices, String name) {
        for (var d : devices) if (d.name() != null && d.name().equals(name) && d.port() >= Devices.FIRST_PORT && d.port() <= Devices.LAST_PORT) return d.port();
        for (int p = Devices.FIRST_PORT; p <= Devices.LAST_PORT; p++) {
            int port = p;
            if (devices.stream().noneMatch(d -> d.port() == port)) return port;
        }
        throw new IllegalArgumentException("this machine lends " + (Devices.LAST_PORT - Devices.FIRST_PORT + 1) + " devices already, and that is the most");
    }

    /** The same for whoever is not told of all that this machine lends: the one that it has, or any that is free. */
    private static int anyFreePort(List<Home.SharedDevice> devices, String name) {
        for (var d : devices) if (name.equals(d.name()) && d.port() >= Devices.FIRST_PORT && d.port() <= Devices.LAST_PORT) return d.port();
        var free = java.util.stream.IntStream.rangeClosed(Devices.FIRST_PORT, Devices.LAST_PORT).filter(p -> devices.stream().noneMatch(d -> d.port() == p)).boxed().toList();
        if (free.isEmpty()) throw new IllegalArgumentException("this machine can lend no more devices now");
        return free.get(new java.security.SecureRandom().nextInt(free.size()));
    }

    /** The machines that lend a device of this name, or the one that was named. */
    private List<OfferTable.Listed> lenders(String name, String machine) {
        var lenders = program.house().service().table().snapshot(now()).stream()
            .filter(l -> l.offer().kind().equals(Offer.SERVICE) && Devices.isOfTheHouse(l.offer().what()) && Devices.nameOf(l.offer().what()).equals(name))
            .filter(l -> machine.isEmpty() || l.machineId().equals(words().machineId(machine))).toList();
        if (lenders.isEmpty()) throw new IllegalArgumentException(machine.isEmpty() ? "no machine of the house lends a device called '" + name + "' now" : machine + " lends no device called '" + name + "' now");
        return lenders;
    }

    /**
     * Which device of a sort somebody means who wants to send something to one: the one that they named, or the only one
     * of that sort in the house that they may use. Nothing is borrowed by this.
     */
    private JsonNode whichDevice(String user, Me me, Map<String, String> args) {
        var sort = Devices.sort(need(args, "sort"));
        var name = args.getOrDefault("name", "");
        var machine = args.getOrDefault("machine", "");
        var id = machine.isEmpty() ? "" : words().machineId(machine);
        if (Senses.isSense(sort)) { // nothing of it is heard, so it is not looked for: its machine is asked, and says what it is only to whoever may have it
            if (name.isEmpty() || id.isEmpty()) throw new IllegalArgumentException("say which " + sort + ", and of which machine with --on: machines do not announce it, because it is somebody's own");
            String is;
            try { is = sortOfSense(me, id, name); } catch (IOException e) { throw new IllegalArgumentException(words().machine(id) + " answered something else than it was asked"); }
            if (!is.isEmpty() && !is.equals(sort)) throw new IllegalArgumentException(name + " of " + words().machine(id) + " is " + Devices.kind(is) + ", and this is for " + Devices.kind(sort));
            return object().put("name", name).put("machine", words().machine(id)).put("pin", !isHouseProgram(user));
        }
        var all = program.house().service().table().snapshot(now()).stream()
            .filter(l -> l.offer().kind().equals(Offer.SERVICE) && Devices.isOfTheHouse(l.offer().what()) && mayEverUse(me.personId(), l))
            .filter(l -> (name.isEmpty() || Devices.nameOf(l.offer().what()).equals(name)) && (id.isEmpty() || l.machineId().equals(id))).toList();
        var fit = all.stream().filter(l -> Devices.sortOf(l.offer().what()).equals(sort)).toList();
        var kind = Devices.kind(sort);
        if (fit.isEmpty()) {
            if (!name.isEmpty() && !all.isEmpty()) throw new IllegalArgumentException(name + " of " + words().machine(all.get(0).machineId()) + " is " + Devices.kind(Devices.sortOf(all.get(0).offer().what())) + ", and this is for " + kind);
            throw new IllegalArgumentException((machine.isEmpty() ? "no machine of the house lends " + kind : machine + " lends no " + kind.replaceFirst("^a ", "")) + (name.isEmpty() ? "" : " called '" + name + "'") + " that you may use now");
        }
        if (fit.size() > 1) throw new IllegalArgumentException("you may use more than one; say which: " + String.join(", or ", fit.stream().map(l -> (WorkCarrier.isWork(sort) ? "--from " : "--to ") + Devices.nameOf(l.offer().what()) + " --on " + words().machine(l.machineId())).toList()));
        var l = fit.get(0);
        return object().put("name", Devices.nameOf(l.offer().what())).put("machine", words().machine(l.machineId())).put("pin", !isHouseProgram(user));
    }

    /** The one that was named, the only one, or the only one that they may use. */
    private OfferTable.Listed oneLender(String personId, List<OfferTable.Listed> lenders, String name) {
        var usable = lenders.stream().filter(l -> mayEverUse(personId, l)).toList();
        var one = lenders.size() == 1 ? lenders : usable.size() == 1 ? usable : null;
        if (one == null) throw new IllegalArgumentException("more than one machine lends a device called '" + name + "'; say which: " + String.join(", ", (usable.isEmpty() ? lenders : usable).stream().map(l -> "--on " + words().machine(l.machineId())).toList()));
        return one.get(0);
    }

    /**
     * Borrow a device that a machine of the house lends, or give it back. To borrow one takes the PIN, as to open a room:
     * whatever runs under somebody's name here could ask for it otherwise. A program of the house is alone in its
     * account, and asks as itself. To give one back takes nothing, and the machine that lends is told whether or not this
     * one knows of the loan: an answer that was lost, or an end here that ended by itself, leaves a loan there that is
     * theirs to end from any machine of theirs.
     */
    private JsonNode use(String user, Me me, Map<String, String> args) throws IOException {
        var name = need(args, "name");
        var machine = args.getOrDefault("machine", "");
        var borrowed = program.borrowed();
        if (args.containsKey("stop")) {
            var theirs = borrowed.of(me.personId()).stream().filter(b -> Devices.nameOf(b.what()).equals(name) && (machine.isEmpty() || b.machineId().equals(words().machineId(machine)))).toList();
            if (theirs.size() > 1) throw new IllegalArgumentException("you have borrowed a " + name + " of more than one machine; say which: " + String.join(", ", theirs.stream().map(b -> "--on " + words().machine(b.machineId())).toList()));
            if (theirs.size() == 1) {
                var b = theirs.get(0);
                var stopped = borrowed.end(me.personId(), b.machineId(), b.what());
                var o = object().put("borrowed", false).put("name", name).put("machine", words().machine(b.machineId())).put("told", stopped.told());
                var sort = Devices.sortOf(b.what());
                // What still plays or shows there has not ended for whoever gives it back either.
                if (OnAMac.LENDS.contains(sort) && stopped.back() == Borrowed.Back.NOT_YET) return o.put("back", false).put("sort", sort);
                if (!sort.equals("storage")) return o; // of the rest, nothing is on its way to it that would be lost
                return switch (stopped.back()) { case YES -> stopped.unplug() ? o.put("unplug", true) : o; case NOT_YET -> o.put("back", false); case NOT_KNOWN -> o.put("unknown", true); };
            }
            if (!machine.isEmpty() && !isLentByTheHouse(words().machineId(machine), name)) { // it may be a camera or a microphone there, of a loan that this machine does not know
                var id = words().machineId(machine);
                if (sortOfSense(me, id, name).isEmpty()) throw new IllegalArgumentException("you have not borrowed " + name + " here");
                atMachine(me, id, OwnWork.WHAT, Senses.TASK, Map.of("name", name, "close", ""));
                return object().put("borrowed", false).put("name", name).put("machine", words().machine(id)).put("told", true);
            }
            // Only where they could have it: elsewhere they have nothing to give back.
            var could = lenders(name, machine).stream().filter(x -> mayEverUse(me.personId(), x)).toList();
            if (could.isEmpty()) throw new IllegalArgumentException("you have not borrowed " + name + " here");
            var l = oneLender(me.personId(), could, name);
            atMachine(me, l.machineId(), Offer.SERVICE, l.offer().what(), Devices.TASK, Map.of("close", ""));
            return object().put("borrowed", false).put("name", name).put("machine", words().machine(l.machineId())).put("told", true);
        }
        if (!me.byPhone() && !isHouseProgram(user)) pins.need(user, args.get("pin"));
        var meant = args.getOrDefault("sort", "");
        if (Senses.isSense(meant) && machine.isEmpty()) throw new IllegalArgumentException("say of which machine, with --on: machines do not announce a camera or a microphone, because it is somebody's own");
        if (!machine.isEmpty() && !isLentByTheHouse(words().machineId(machine), name)) return useSense(user, me, args, words().machineId(machine), name, Senses.isSense(meant) ? meant : "");
        int minutes = Devices.minutes(args.get("for"));
        var l = oneLender(me.personId(), lenders(name, machine), name);
        if (OnAMac.here() && Devices.sortOf(l.offer().what()).equals("usb")) throw new IllegalArgumentException(OnAMac.NO_USB);
        program.carriersAsTheMachineIs();
        if (Devices.sortOf(l.offer().what()).equals("usb") && program.carriers.get("usb") == null) {
            throw new IllegalArgumentException("this machine was not set up to borrow USB devices. At a computer of the house: hermod borrows " + words().machine(program.house().key().id()));
        }
        if (StreamCarrier.SORTS.contains(Devices.sortOf(l.offer().what())) && !program.pipes.areThere()) {
            throw new IllegalArgumentException("this machine was not set up to borrow devices. At a computer of the house: hermod borrows " + words().machine(program.house().key().id()));
        }
        // Its machine would lend it to nobody now, and says no more than that; so neither does this.
        if (l.offer().state() == org.wyrdsekai.hermod.OfferState.BUSY) throw new IllegalArgumentException(name + " of " + words().machine(l.machineId()) + ": it is not lent now; ask again later");
        boolean writes = args.containsKey("write");
        if (writes && !Devices.sortOf(l.offer().what()).equals("storage")) throw new IllegalArgumentException(name + " of " + words().machine(l.machineId()) + " is " + Devices.kind(Devices.sortOf(l.offer().what())) + ", and " + Devices.NOT_WRITTEN_TO);
        // What the person allows here is for what carries it here, and goes nowhere else: the machine that lends is not asked.
        var allowed = args.containsKey("whatever-it-is") ? Map.of("any", "") : Map.<String, String>of();
        var there = words().machine(l.machineId());
        try {
            // Whom it lets at what takes a stream is the account that the system said asks, and no word of what it asked.
            var o = borrowed.use(me.personId(), user, l.machineId(), l.offer().what(), minutes, allowed, writes, q -> atMachine(me, l.machineId(), Offer.SERVICE, l.offer().what(), Devices.TASK, q));
            return o.put("machine", there).put("ends", words().day(Instant.ofEpochMilli(o.path("until").asLong())));
        } catch (UsbCarrier.OnlyWhenSaid e) {
            throw new IllegalArgumentException(e.getMessage() + ". To take it all the same: hermod use " + name + " --on " + there + " --whatever-it-is. A machine that takes such a device trusts "
                + there + " as if somebody had plugged it in here by hand");
        } catch (UsbCarrier.NotSetUpForIt e) {
            // The person's word is not enough here: whoever runs this machine said, when they set it up, which kinds it takes.
            var here = words().machine(program.house().key().id());
            throw new IllegalArgumentException(e.getMessage() + ". Whoever runs " + here + " can set it up so, at a computer of the house: hermod borrows " + here + " --whatever-it-is"
                + (args.containsKey("whatever-it-is") ? "" : "; and then: hermod use " + name + " --on " + there + " --whatever-it-is"));
        }
    }

    /** Root ends this end of somebody's loan here; the machine that lends is told, in that person's name, as for any end but the time. */
    private JsonNode giveBackHere(Map<String, String> args) throws IOException {
        var name = need(args, "name");
        var machine = args.getOrDefault("machine", "");
        var all = program.borrowed().of(null).stream().filter(b -> Devices.nameOf(b.what()).equals(name) && (machine.isEmpty() || b.machineId().equals(words().machineId(machine)))).toList();
        if (all.isEmpty()) throw new IllegalArgumentException("nobody has borrowed " + name + " here");
        boolean told = true;
        for (var b : all) {
            try { told &= program.borrowed().stop(b.personId(), b.machineId(), b.what()); } catch (IllegalArgumentException gone) { /* ended in the meantime */ }
        }
        return object().put("borrowed", false).put("name", name).put("machine", all.size() == 1 ? words().machine(all.get(0).machineId()) : "").put("told", told);
    }

    /**
     * What another machine lends that somebody may use, and which cameras and microphones of theirs are there. The
     * machine itself is asked for those, and tells them to their owner alone.
     */
    private JsonNode devicesAt(Me me, String id) {
        var w = words();
        if (!program.house().service().table().isThere(id, now())) throw new IllegalArgumentException(w.machine(id) + " is not heard now, so what is lent there cannot be told");
        var o = object().put("at", w.machine(id));
        var lends = o.putArray("lends");
        for (var l : program.house().service().table().snapshot(now())) {
            if (!l.machineId().equals(id) || !l.offer().kind().equals(Offer.SERVICE) || !Devices.isOfTheHouse(l.offer().what()) || !mayEverUse(me.personId(), l)) continue;
            lends.addObject().put("name", Devices.nameOf(l.offer().what())).put("sort", Devices.sortOf(l.offer().what())).put("state", switch (l.offer().state()) { case LENT -> "in use"; case FREE -> "free"; default -> "not lent now"; });
        }
        for (var s : sensesAt(me, id, false)) {
            var x = told(s);
            x.remove("args");
            if (x.has("personsMachine")) x.set("machine", x.remove("personsMachine")); else x.remove("machine");
            lends.add(x.put("yours", true));
        }
        return o;
    }

    /**
     * What this machine lends, each free or in use, and what whoever asks has borrowed here. Who has a device is told
     * only to whoever manages it, and to root. A camera or a microphone is shown to whose it is, to root, and to
     * whoever may use it at this hour; to nobody else, whoever manages the machine. A program of the house does not sit at this machine: it is told only of
     * what it may use, and never whose a loan is.
     */
    private JsonNode devices(String user, Map<String, String> args) throws IOException {
        boolean root = user.equals(ROOT);
        if (!args.getOrDefault("machine", "").isEmpty() && !words().machineId(args.get("machine")).equals(this.program.house().key().id())) {
            if (root) throw new IllegalArgumentException("what another machine lends you ask as yourself, without sudo");
            return devicesAt(me(user), words().machineId(args.get("machine")));
        }
        boolean program = !root && isHouseProgram(user);
        var me = root ? "" : me(user).personId();
        var w = words();
        var o = object();
        var lends = o.putArray("lends");
        var lent = this.program.devices().lent();
        var shared = this.program.devices().settings();
        for (var d : shared) {
            var what = Devices.what(d);
            var thing = this.program.deviceThing(what);
            boolean sense = Senses.isSense(d.sort());
            if (sense && !root && !Senses.mayUse(list(), d, me, now())) continue;
            if (!sense && program && (thing.isEmpty() || !mayEverUse(me, thing.get()))) continue;
            var x = lends.addObject().put("name", d.name()).put("sort", d.sort());
            var l = lent.get(what);
            x.put("state", l != null ? "in use" : this.program.devices().kept(what) || !this.program.devices().isFree(what) ? "not lent now" : "free");
            boolean yours = sense && d.owner().equals(me);
            if (yours) x.put("yours", true);
            if (sense && root) x.put("whose", w.person(d.owner()));
            boolean manages = root || yours || !program && thing.isPresent() && list().may(me, thing.get(), Grant.MANAGE, now());
            if (l != null && manages) x.put("person", w.person(l.personId())).put("machine", w.machine(l.machineId())).put("until", w.day(l.until()));
        }
        var had = o.putArray("borrowed");
        for (var b : this.program.borrowed().of(root ? null : me)) {
            var x = had.addObject().put("name", Devices.nameOf(b.what())).put("sort", Devices.sortOf(b.what())).put("machine", w.machine(b.machineId())).put("until", w.day(b.until()));
            if (root) x.put("person", w.person(b.personId()));
            else if (b.way() != null) {
                // Where it takes what is sent to it: said to the account that is let in there. From another account of theirs they see that they have it.
                x.put(StreamCarrier.word(Devices.sortOf(b.what())), b.takes());
                if (b.account().equals(user)) x.put("way", b.way().toString());
            }
        }
        return o;
    }

    // ── space ─────────────────────────────────────────────────────────────

    /** Lend space on a disk of this machine, or stop that. What is kept there already stays, and can still be fetched by whose it is when it is lent again. */
    private JsonNode shareSpace(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var settings = program.home.settings();
        if (args.containsKey("not")) {
            program.home.keep(settings.withSpace(null));
            program.reopen();
            return text("no space is lent here any more" + (settings.space() == null ? "" : "; what people kept is still in " + settings.space().dir()));
        }
        var dir = Path.of(need(args, "in"));
        if (!dir.isAbsolute()) throw new IllegalArgumentException("say the whole path of the directory");
        try { Space.make(dir); } catch (IOException e) { throw new IllegalArgumentException("hermod cannot write in " + dir + ": " + e.getMessage()); }
        var at = need(args, "at");
        var onlyAddresses = at.replaceFirst(":[0-9]+$", "");
        if (!onlyAddresses.matches("[0-9.]+(,[0-9.]+){0,3}")) throw new IllegalArgumentException("say at which of its addresses it lends space, such as --at 10.0.0.2 or --at 10.0.0.2,100.64.0.2");
        int folders = !args.containsKey("folders") ? 0 : args.get("folders").matches("[0-9]{2,5}") ? Integer.parseInt(args.get("folders")) : Syncthing.PORT;
        var s = new Home.SharedSpace(dir.toString(), bytes(need(args, "up-to")), onlyAddresses, at.contains(":") ? Integer.parseInt(at.substring(at.lastIndexOf(':') + 1)) : Space.PORT, folders);
        if (args.containsKey("folders") && (folders < 1024 || folders > 65535 || folders == s.port())) throw new IllegalArgumentException("devices bring folders at a port from 1024 to 65535, and not at the one of the space");
        program.home.keep(settings.withSpace(s));
        program.reopen();
        program.foldersSettled();
        var problem = program.spaceProblem().isEmpty() ? program.foldersProblem() : program.spaceProblem();
        if (!problem.isEmpty()) {
            program.home.keep(settings);
            program.reopen();
            throw new IllegalArgumentException(problem);
        }
        return object().put("text", "lent from now on: up to " + amount(s.bytes()) + " in " + dir + (folders > 0 ? ", and people's own devices can bring their folders there" : "")).put("address", s.address()).put("port", s.port()).put("folders", folders);
    }

    /** Who keeps how much here. What it is, only they know. */
    private JsonNode kept() {
        var s = program.space().orElseThrow(() -> new IllegalArgumentException("this machine lends no space" + (program.spaceProblem().isEmpty() ? "" : " now: " + program.spaceProblem())));
        var o = object().put("free", s.free());
        var a = o.putArray("kept");
        var w = words();
        s.kept().forEach((person, bytes) -> {
            var x = a.addObject().put("id", person.substring(0, 8)).put("name", w.person(person)).put("bytes", bytes).put("size", amount(bytes));
            s.lastKept(person).ifPresent(t -> x.put("last", w.day(t)));
            x.put("may", list().mayKeep(person, program.spaceThing(), s.kept(), now()) > 0);
        });
        return o;
    }

    /** The same for somebody at another machine, if they manage what this one lends. */
    String keptFor(String personId) {
        var thing = program.spaceThing();
        if (thing == null) throw new IllegalArgumentException("this machine lends no space");
        if (!thing.ownerId().equals(personId) && !list().may(personId, thing, Grant.MANAGE, now())) throw new IllegalArgumentException("only somebody who manages what this machine lends is told that");
        return kept().toString();
    }

    /** Remove for ever what somebody keeps here: what they keep is theirs, and the disk is the machine's. */
    private JsonNode dropKept(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var s = program.space().orElseThrow(() -> new IllegalArgumentException("this machine lends no space"));
        var typed = need(args, "person");
        var w = words();
        var found = s.kept().keySet().stream().filter(p -> Names.isMeant(typed, p, w.person(p))).toList();
        if (found.size() != 1) throw new IllegalArgumentException("nobody of the name '" + typed + "' keeps anything here: hermod kept");
        if (list().mayKeep(found.get(0), program.spaceThing(), s.kept(), now()) > 0) throw new IllegalArgumentException("they may still keep things here; take that back first: hermod stop");
        s.drop(found.get(0));
        var shared = program.home.settings().space();
        if (program.folders().isPresent()) program.folders().get().dropAll(found.get(0));
        else if (shared != null) Folders.dropAll(Path.of(shared.dir()).resolve("folders"), program.home.state().resolve("folders").resolve("known.json"), found.get(0)); // folders that it carried once
        return text("gone");
    }

    private Path storageKey(String user) { return people().resolve(user + "-storage-key"); }

    private void keepStorageKey(String user, String key) throws IOException {
        keyFile(user);
        Files.deleteIfExists(storageKey(user));
        KeyFile.writePrivate(storageKey(user), key.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    /** A way to somebody's own place on a machine that lends space, and the key that locks what they keep there. To remove something takes their PIN: whatever runs under their name could ask for it too. */
    private JsonNode keepOpen(String user, Me me, Map<String, String> args) throws IOException {
        if (!Files.exists(storageKey(user))) throw new IllegalArgumentException("this machine does not have the key that locks your copies; it is made with your 24 words");
        boolean removes = args.containsKey("removes");
        if (removes) pins.need(user, args.get("pin"));
        var lenders = program.house().service().table().snapshot(now()).stream().filter(l -> l.offer().kind().equals(Offer.STORAGE) && l.offer().what().equals("space")).filter(l -> args.getOrDefault("machine", "").isEmpty() || l.machineId().equals(words().machineId(args.get("machine")))).toList();
        if (lenders.isEmpty()) throw new IllegalArgumentException(args.getOrDefault("machine", "").isEmpty() ? "no machine of the house lends space now" : args.get("machine") + " lends no space now");
        String why = null;
        for (var l : lenders.stream().sorted(java.util.Comparator.comparingLong((OfferTable.Listed x) -> -x.offer().size())).toList()) {
            boolean fetch = args.containsKey("fetch");
            try {
                var params = removes ? Map.of("removes", "yes") : Map.<String, String>of();
                var o = (ObjectNode) LocalSocket.JSON.readTree(fetch ? atMachine(me, l.machineId(), Offer.SERVICE, OwnWork.WHAT, OwnWork.FETCH, params) : atMachine(me, l.machineId(), Offer.STORAGE, "space", SpaceWork.OPEN, params));
                if (!fetch || o.path("kept").asLong() > 0) return o.put("machine", words().machine(l.machineId())).put("key", Files.readString(storageKey(user)).strip());
                why = "you keep nothing on " + words().machine(l.machineId());
            } catch (IllegalArgumentException e) {
                why = e.getMessage();
            }
        }
        throw new IllegalArgumentException(why);
    }

    /**
     * Somebody's folders on the machines that carry them, and what they say of them: that a device is theirs, or no more,
     * or that a folder is to go. To have a folder gone takes their PIN: it may be the only copy by then.
     */
    private JsonNode folders(String user, Me me, Map<String, String> args) throws IOException {
        var said = new HashMap<String, String>();
        for (var k : List.of("device", "forget", "drop", "again")) if (args.containsKey(k)) said.put(k, args.get(k));
        if (said.size() > 1) throw new IllegalArgumentException("one thing at a time");
        if (said.containsKey("drop")) pins.need(user, args.get("pin"));
        var lenders = program.house().service().table().snapshot(now()).stream().filter(l -> l.offer().kind().equals(Offer.STORAGE) && l.offer().what().equals("space")).filter(l -> args.getOrDefault("machine", "").isEmpty() || l.machineId().equals(words().machineId(args.get("machine")))).toList();
        if (lenders.isEmpty()) throw new IllegalArgumentException(args.getOrDefault("machine", "").isEmpty() ? "no machine of the house lends space now" : args.get("machine") + " lends no space now");
        var o = object();
        var machines = o.putArray("machines");
        String why = null;
        // Whatever is said goes to one machine: the one that was named, or the only one that carries folders for them.
        var answers = new java.util.ArrayList<ObjectNode>();
        for (var l : lenders) {
            try {
                answers.add(((ObjectNode) LocalSocket.JSON.readTree(atMachine(me, l.machineId(), Offer.STORAGE, "space", SpaceWork.FOLDERS, Map.of()))).put("machine", words().machine(l.machineId())).put("machineId", l.machineId()));
            } catch (IllegalArgumentException e) {
                why = words().machine(l.machineId()) + " " + e.getMessage().replaceFirst("^this machine ", "");
            }
        }
        if (answers.isEmpty()) throw new IllegalArgumentException(why);
        if (!said.isEmpty()) {
            if (answers.size() > 1) throw new IllegalArgumentException("say on which machine: " + String.join(", ", answers.stream().map(a -> a.path("machine").asText()).toList()));
            var id = answers.get(0).path("machineId").asText();
            answers.set(0, ((ObjectNode) LocalSocket.JSON.readTree(atMachine(me, id, Offer.STORAGE, "space", SpaceWork.FOLDERS, said))).put("machine", words().machine(id)));
        }
        for (var a : answers) { a.remove("machineId"); named(me, a); machines.add(a); }
        return o;
    }

    /** "500G" or "2T", as disks are sold: a thousand each time. */
    static long bytes(String s) {
        var m = java.util.regex.Pattern.compile("([0-9]{1,6}) *([GT])B?", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s.strip());
        if (!m.matches()) throw new IllegalArgumentException("an amount is written like 500G or 2T");
        return Long.parseLong(m.group(1)) * (m.group(2).equalsIgnoreCase("G") ? 1_000_000_000L : 1_000_000_000_000L);
    }

    static String amount(long bytes) {
        if (bytes >= 10_000_000_000_000L) return bytes / 1_000_000_000_000L + " TB";
        if (bytes >= 1_000_000_000L) return String.format(java.util.Locale.ROOT, bytes >= 10_000_000_000L ? "%.0f GB" : "%.1f GB", bytes / 1e9);
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6);
    }

    // ── using a model ─────────────────────────────────────────────────────

    private JsonNode models(Me me) {
        var o = object();
        program.asking.models(me.personId()).forEach(o.putArray("models")::add);
        return o;
    }

    private JsonNode ask(Me me, Map<String, String> args) { return ask(me, args, null); }

    /** @param pieces takes what is written of the answer as it comes, for whoever asked to read along; or nothing */
    private JsonNode ask(Me me, Map<String, String> args, java.util.function.Consumer<String> pieces) {
        var params = new HashMap<String, String>();
        params.put("prompt", need(args, "prompt"));
        if (!args.getOrDefault("system", "").isBlank()) params.put("system", args.get("system"));
        var a = program.asking.ask(me.personId(), me.key(), ModelWork.CHAT, args.getOrDefault("model", ""), params, Math.min(Program.MOST_TOKENS, Long.parseLong(args.getOrDefault("tokens", Long.toString(Asking.TOKENS)))),
            args.containsKey(org.wyrdsekai.hermod.Protocol.PIECES) ? pieces : null);
        if (a.no() != Asking.No.NONE) throw new IllegalArgumentException(a.why());
        return text(a.text());
    }

    /**
     * Say something to a program of the house, as oneself: words, or a message from the program's own page. It goes to
     * the machine where the program lives, at its door, and the program is told there who asks. What comes back is the
     * program's: words, and a page of its own if it has one.
     */
    private JsonNode say(Me me, Map<String, String> args) throws IOException { return say(me, args, null); }

    /** @param pieces takes what the program writes of its answer as it comes, when what is said says {@code pieces}; or nothing */
    private JsonNode say(Me me, Map<String, String> args, java.util.function.Consumer<String> pieces) throws IOException {
        var name = need(args, "program");
        var h = program.house();
        // It is asked on the machine where the house's list says that it lives, and nowhere else: another machine that offered something by its name would be asked nothing.
        var lives = words().houseProgram(name).map(RecordBody.Person::livesOn).orElse("");
        var to = h.service().table().snapshot(now()).stream().filter(l -> l.machineId().equals(lives) && Serving.programOf(l.offer()).filter(name::equalsIgnoreCase).isPresent()).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("no program '" + name + "' of the house is answering now"));
        var said = new HashMap<String, String>();
        for (var k : List.of("text", "frame")) if (!args.getOrDefault(k, "").isEmpty()) said.put(k, args.get(k));
        if (said.isEmpty()) throw new IllegalArgumentException("there is nothing said");
        boolean along = pieces != null && args.containsKey(org.wyrdsekai.hermod.Protocol.PIECES);
        if (along) said.put(org.wyrdsekai.hermod.Protocol.PIECES, "yes");
        var answer = (ObjectNode) LocalSocket.JSON.readTree(atMachine(me, to.machineId(), Offer.SERVICE, to.offer().what(), Serving.SAY, said, along ? pieces : null));
        return answer.put("program", Serving.programOf(to.offer()).orElse(name));
    }

    /** In what a machine says of somebody's folders: whose the folders are that were given to them, and to whom they have given their own. */
    private void named(Me me, ObjectNode m) {
        var w = words();
        for (var s : m.path("shared")) ((ObjectNode) s).put("of", w.person(s.path("of").asText()));
        for (var f : m.path("folders")) {
            var given = ((ObjectNode) f).putArray("given");
            var data = new Target.Data(Folders.dataName(f.path("folder").asText()));
            for (var r : list().records(now())) {
                if (!r.type().equals(RecordBody.GRANT) || !list().problemWith(r, now()).isEmpty()) continue;
                if (RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant g && g.ownerId().equals(me.personId()) && g.on().equals(data) && g.who() instanceof org.wyrdsekai.hermod.Who.Person p) {
                    given.addObject().put("name", w.person(p.id())).put("id", r.id().substring(0, 8)).put("until", w.day(r.signedAt().plusSeconds(r.validForSeconds())));
                }
            }
        }
    }

    // ── programs of the house ─────────────────────────────────────────────

    private Path houseProgramsFile() { return program.home.state().resolve("house-programs.json"); }

    /** The programs of the house that live on this machine, by the account that each runs in. */
    private synchronized Map<String, ObjectNode> houseProgramsHere() {
        var all = new TreeMap<String, ObjectNode>();
        try {
            if (Files.exists(houseProgramsFile())) LocalSocket.JSON.readTree(Files.readAllBytes(houseProgramsFile())).fields().forEachRemaining(e -> all.put(e.getKey(), (ObjectNode) e.getValue()));
        } catch (IOException e) { /* then there is none */ }
        return all;
    }

    /** Whether this account is a program's and nobody's: then whatever asks from it is that program. */
    boolean isHouseProgram(String user) { return houseProgramsHere().containsKey(user); }

    /** Give a program of the house its key on this machine, in its account. */
    private synchronized void settleProgram(String account, String name, SigningKey key, String storageKey) throws IOException {
        var all = houseProgramsHere();
        if (personOf(account).filter(id -> !id.equals(key.id())).isPresent() && !all.containsKey(account)) throw new IllegalArgumentException("the account '" + account + "' on this machine is somebody's already");
        Files.deleteIfExists(keyFile(account));
        KeyFile.write(keyFile(account), key);
        keepStorageKey(account, storageKey);
        program.home.keep(program.home.settings().withPerson(account, key.id()));
        all.values().removeIf(p -> p.path("name").asText().equalsIgnoreCase(name)); // under another account before
        all.put(account, object().put("name", name));
        Home.replace(houseProgramsFile(), LocalSocket.JSON.writeValueAsBytes(all));
    }

    /** What the house signed for on another machine, handed to this one: the program lives here. */
    private JsonNode takeProgram(String user, Map<String, String> args) throws IOException {
        needRoot(user);
        var given = LocalSocket.JSON.readTree(need(args, "given"));
        var b64 = java.util.Base64.getDecoder();
        var key = SigningKey.of(b64.decode(given.path("publicKey").asText()), b64.decode(given.path("privateKey").asText()));
        var known = list().person(key.id(), now());
        if (!known.good() || !known.body().livesOn().equals(program.house().key().id())) throw new IllegalArgumentException("the house has not said that this program lives on this machine; that takes a moment to get here, try again");
        settleProgram(given.path("account").asText(), known.body().name(), key, given.path("storageKey").asText());
        return text(known.body().name() + " lives here now, in the account '" + given.path("account").asText() + "'");
    }

    // ── the address for programs ──────────────────────────────────────────

    private Path keysFile() { return program.home.state().resolve("program-keys.json"); }

    /** Programs by the fingerprint of their key. The keys themselves are shown once and kept nowhere. */
    private Map<String, String> keys() {
        var all = new TreeMap<String, String>();
        try {
            if (Files.exists(keysFile())) LocalSocket.JSON.readTree(Files.readAllBytes(keysFile())).fields().forEachRemaining(e -> all.put(e.getKey(), e.getValue().asText()));
        } catch (IOException e) { /* then nobody has one */ }
        return all;
    }

    boolean hasKeys() { return !keys().isEmpty(); }

    private static String fingerprint(String key) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException("every Java has this", e); }
    }

    /** A new key for a program of this user; the one it had is good no more. */
    private synchronized JsonNode programKey(String user, Map<String, String> args) throws IOException {
        var name = programOf(user, need(args, "name"));
        if (personOf(name).isEmpty()) throw new IllegalArgumentException("there is no program '" + args.get("name") + "' of yours here: hermod program add " + args.get("name"));
        pins.need(user, args.get("pin"));
        return newKeyFor(name);
    }

    private synchronized JsonNode newKeyFor(String name) throws IOException {
        var b = new byte[24];
        new java.security.SecureRandom().nextBytes(b);
        var key = "hermod-" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        var all = keys();
        all.values().removeIf(name::equals);
        all.put(fingerprint(key), name);
        Files.deleteIfExists(keysFile());
        KeyFile.writePrivate(keysFile(), LocalSocket.JSON.writeValueAsBytes(all));
        program.openAddress();
        return object().put("key", key).put("port", program.addressPort());
    }

    @Override
    public java.util.Optional<String> whose(String key) { return key.isEmpty() ? java.util.Optional.empty() : java.util.Optional.ofNullable(keys().get(fingerprint(key))); }

    /** What a program asks of the house at the address: what it may ask at all, and never a new key for itself, which would end the one it asks with. */
    @Override
    public JsonNode house(String name, String what, Map<String, String> args) throws Address.Refused {
        if (what.equals("program-key") || args.containsKey("as")) throw new Address.Refused(404, "there is no such thing to ask");
        try {
            return fromProgram(name, what, args);
        } catch (IllegalArgumentException e) {
            boolean unknown = String.valueOf(e.getMessage()).equals("a program can look, ask and propose");
            throw new Address.Refused(unknown ? 404 : 403, unknown ? "there is no such thing for a program to ask: " + what : String.valueOf(e.getMessage()));
        } catch (IllegalStateException e) {
            throw new Address.Refused(503, String.valueOf(e.getMessage()));
        } catch (Exception e) {
            throw new Address.Refused(502, String.valueOf(e.getMessage()));
        }
    }

    @Override
    public List<String> models(String name) {
        try { return program.asking.models(me(name).personId(), ModelWork.OPENAI); } catch (IOException e) { return List.of(); } // what this address can ask, and so no phone's model
    }

    @Override
    public String chat(String name, JsonNode body, String text, java.util.function.Consumer<String> pieces) throws Address.Refused {
        long tokens = body.path("max_completion_tokens").asLong(body.path("max_tokens").asLong(Asking.TOKENS));
        if (tokens < 1) throw new Address.Refused(400, "max_tokens is less than one");
        Asking.Answer a;
        try {
            ModelWork.chosen(text); // what cannot be read there is said here
            var me = me(name);
            a = program.asking.ask(me.personId(), me.key(), ModelWork.OPENAI, body.path("model").asText(""), Map.of("body", text), Math.min(Program.MOST_TOKENS, tokens), pieces);
        } catch (IOException | IllegalArgumentException e) {
            throw new Address.Refused(400, e.getMessage());
        } catch (IllegalStateException e) {
            throw new Address.Refused(503, e.getMessage());
        }
        switch (a.no()) {
            case NONE -> { return a.text(); }
            case NOT_THERE -> throw new Address.Refused(404, a.why());
            case BUSY -> throw new Address.Refused(503, a.why());
            case LIMIT -> throw new Address.Refused(429, a.why());
            case TOO_LARGE -> throw new Address.Refused(413, a.why());
            default -> throw new Address.Refused(502, a.why());
        }
    }

    // ── what a program proposes ───────────────────────────────────────────

    private static final int MOST_PROPOSALS = 20;
    private static final Duration PROPOSAL_LASTS = Duration.ofDays(7);
    /**
     * What a program may propose, and what it says with each: a change to the house's list that a person could plan, or
     * something that a person does at a computer. Nothing else, and nothing that needs a secret of a machine.
     */
    private static final Map<String, List<String>> PROPOSES = Map.of(
        "allow", List.of("who", "what", "when", "for", "tokens", "from", "times"),
        "stop", List.of("id"),
        "group-add", List.of("group", "person"),
        "group-remove", List.of("group", "person"),
        "put-out", List.of("person"),
        "renew", List.of("within"),
        "invite", List.of("name", "groups", "for"),
        "update", List.of("machine", "all"),
        "restart", List.of("machine"));
    /** Those for which nothing is signed into the list: a person does them, where they could have typed them. */
    private static final List<String> NOT_FOR_THE_LIST = List.of("invite", "update", "restart");
    /** Those that are done at a computer and from no phone. */
    private static final List<String> AT_A_COMPUTER = List.of("renew", "update", "restart");
    /** Somebody who looks at what they could sign, and signs nothing by looking. */
    private static final Signs LOOKS = new Signs() {
        @Override public String id() { return ""; }
        @Override public byte[] sign(byte[] data) { throw new IllegalStateException("nothing is signed by looking"); }
    };

    private Path proposalsFile() { return program.home.state().resolve("proposals.json"); }

    /** Everything that was proposed in the last week: what still waits, and what became of the rest. */
    private synchronized List<ObjectNode> proposed() throws IOException {
        var all = new ArrayList<ObjectNode>();
        if (Files.exists(proposalsFile())) for (var p : LocalSocket.JSON.readTree(Files.readAllBytes(proposalsFile()))) if (now().isBefore(Instant.parse(p.path("at").asText()).plus(PROPOSAL_LASTS))) all.add((ObjectNode) p);
        return all;
    }

    /** What still waits for somebody. */
    private synchronized List<ObjectNode> waiting() throws IOException { return proposed().stream().filter(p -> !p.has("became")).toList(); }

    /** A proposal is done with. What became of it is kept for its week, for the program that made it; what it said is not. */
    private synchronized void became(int number, String what) throws IOException {
        var all = proposed();
        for (var p : all) {
            if (p.path("number").asInt() != number || p.has("became")) continue;
            p.put("became", what).put("since", now().toString());
            p.remove("args");
        }
        keepProposals(all);
    }

    /**
     * What became of what a program proposed in the last week: whether it still waits, was signed, was done, or
     * was put away. Not by whom: that is in the house's list where it is anybody's to know.
     */
    private synchronized JsonNode proposedBy(String name) throws IOException {
        var o = object();
        var a = o.putArray("proposed");
        for (var p : proposed()) {
            if (!p.path("program").asText().equals(name)) continue;
            var x = a.addObject().put("number", p.path("number").asInt()).put("change", p.path("change").asText("allow")).put("at", p.path("at").asText()).put("became", p.path("became").asText("waits"));
            if (p.has("since")) x.put("since", p.path("since").asText());
        }
        return o;
    }

    private synchronized void keepProposals(List<ObjectNode> all) throws IOException { Home.replace(proposalsFile(), LocalSocket.JSON.writeValueAsBytes(all)); }

    /**
     * A program proposes something. Nothing is changed by it: a person who could do it reads what it would be, in the
     * house's words and not the program's, and signs it or does it, or does not.
     */
    private synchronized JsonNode propose(String name, Map<String, String> args) throws IOException {
        var all = proposed();
        if (all.stream().filter(p -> p.path("program").asText().equals(name) && !p.has("became")).count() >= MOST_PROPOSALS) throw new IllegalArgumentException("there are " + MOST_PROPOSALS + " proposals of yours that nobody has answered");
        var change = args.getOrDefault("change", "allow");
        var takes = PROPOSES.get(change);
        if (takes == null) throw new IllegalArgumentException("a program can propose: " + String.join(", ", new java.util.TreeSet<>(PROPOSES.keySet())));
        var p = object().put("program", name).put("at", now().toString()).put("change", change);
        var a = p.putObject("args");
        for (var f : takes) if (args.containsKey(f)) a.put(f, args.get(f));
        // To one person and nobody else, if the program says so: what each person gives of their own is proposed to each.
        if (args.containsKey("to")) {
            if (name.contains(":")) throw new IllegalArgumentException("your proposals are for your own person");
            var to = words().personId(args.get("to"));
            if (!list().person(to, now()).body().livesOn().isEmpty()) throw new IllegalArgumentException("a proposal is for a person");
            p.put("to", to);
        }
        if (Senses.isData(args.getOrDefault("what", ""))) throw new IllegalArgumentException("a program names a camera or a microphone as people do: the machine, a slash and its name");
        wouldSay(p, null); // it must be something that can be said
        int n = 1;
        for (var old : all) n = Math.max(n, old.path("number").asInt() + 1);
        p.put("number", n);
        all.add(p);
        keepProposals(all);
        return ((ObjectNode) text(name.contains(":") ? "proposed. Your person sees it with 'hermod proposals', and decides; until then nothing has changed"
            : "proposed. Whoever could do that sees it, on their phone or with 'hermod proposals' at this machine, and decides; until then nothing has changed")).put("number", n);
    }

    private static Map<String, String> asked(JsonNode p) {
        var asked = new HashMap<String, String>();
        p.path("args").fields().forEachRemaining(e -> asked.put(e.getKey(), e.getValue().asText()));
        return asked;
    }

    /**
     * What a proposal would be, in the house's words: for somebody who looks at it, what they would sign or do, and
     * refused if they could not. For nobody, whether it can be said at all.
     */
    private String wouldSay(JsonNode p, Me viewer) throws IOException {
        var change = p.path("change").asText("allow");
        var asked = asked(p);
        var w = words();
        switch (change) {
            case "update": return "bring " + w.machine(w.machineId(need(asked, "machine"))) + " up to date" + (asked.containsKey("all") ? ", its kernel and drivers too" : "");
            case "restart": return "start " + w.machine(w.machineId(need(asked, "machine"))) + " again";
            case "invite": {
                var invited = Names.typed(need(asked, "name"));
                if (invited.length() > 40 || !Names.problem(invited).isEmpty()) throw new IllegalArgumentException("that is no name for somebody");
                needsAFreeName(invited, "");
                for (var g : asked.getOrDefault("groups", "").isBlank() ? new String[0] : asked.get("groups").split(" *, *")) new GroupName(list().houseId(), g);
                return "invite " + invited + (asked.getOrDefault("groups", "").isBlank() ? "" : " into " + asked.get("groups")) + (asked.containsKey("for") ? ", for " + Hand.span(duration(asked.get("for"))) : "");
            }
            case "allow": {
                if (!asked.containsKey("what") || !mayBeSense(asked, w)) break;
                // It may be a camera or a microphone, which only its owner can give, and of which only they are told whether
                // it is there. So the program is told nothing of that, and they are asked: what it is, they see when they look at it.
                if (!p.has("to")) throw new IllegalArgumentException(w.machine(w.machineId(asked.get("what").split("/", 2)[0])) + " is not heard to lend a device called '" + asked.get("what").split("/", 2)[1] + "'. If it is somebody's own camera or microphone, propose it to that person alone, with 'to'");
                if (viewer != null && !viewer.personId().equals(p.path("to").asText())) throw new IllegalArgumentException("that is not yours to give");
                if (!asked.containsKey("for")) throw new IllegalArgumentException("a camera or a microphone is not proposed without an end: say for how long, with 'for'");
                var at = asked.get("what").split("/", 2);
                var g = senseGrant(p.path("to").asText(), Senses.data("", "", "", "", "", ""), asked, w);
                return Words.capital(w.whom(g.who())) + " would have the use of " + at[1] + " of " + w.machine(w.machineId(at[0])) + ", if that is a camera or a microphone of yours"
                    + (g.when().isEmpty() ? "" : ", " + g.when().stream().map(Words::hours).collect(java.util.stream.Collectors.joining(" and "))) + ", for " + Hand.span(duration(asked.get("for")));
            }
            default: break;
        }
        if (viewer == null) { // whether it can be said at all
            switch (change) {
                case "allow" -> grant(null, asked, w);
                case "stop" -> { if (list().records(now()).stream().filter(r -> r.id().startsWith(need(asked, "id")) && asked.get("id").length() >= 6 && (r.type().equals(RecordBody.GRANT) || r.type().equals(RecordBody.MEMBERSHIP)) && (list().problemWith(r, now()).isEmpty() || list().isForAnotherName(r, now()))).count() != 1) throw new IllegalArgumentException("say which by the digits that 'hermod can' shows in front of it"); }
                case "group-add", "group-remove" -> { w.personId(need(asked, "person")); new GroupName(list().houseId(), need(asked, "group")); }
                case "put-out" -> { if (machineMeant(w, need(asked, "person")).isEmpty()) w.personId(asked.get("person")); }
                case "renew" -> duration(asked.getOrDefault("within", "31d"));
                default -> throw new IllegalArgumentException("a program cannot propose that");
            }
            return "";
        }
        asked.put("change", change);
        var d = drafted("", viewer, asked);
        tryOut(viewer, d.steps());
        if (d.steps().isEmpty() && d.late() == null) throw new IllegalArgumentException("there is nothing to sign for it now");
        // What the house's own key signs is for whoever manages the house: anybody else could say it and sign none of it.
        if (d.steps().stream().noneMatch(x -> x.by() == By.ME) && !list().may(viewer.personId(), new Thing.People(list().houseId()), Grant.MANAGE, now())) throw new IllegalArgumentException("that is for whoever manages the house");
        return String.join("; ", d.says());
    }

    /**
     * What waits for somebody here: what their own programs propose, and what a program of the house proposes that
     * they could sign or do.
     *
     * @param users  the accounts on this machine that are theirs; a program in one of them is theirs
     * @param viewer who they are in the house, or nothing if the house does not know them
     */
    private JsonNode proposals(List<String> users, Me viewer) throws IOException {
        var o = object();
        var a = o.putArray("proposals");
        for (var p : waiting()) {
            if (!isFor(p, users, viewer)) continue;
            var name = p.path("program").asText();
            var change = p.path("change").asText("allow");
            String says;
            try { says = viewer == null ? "" : wouldSay(p, viewer); } catch (IllegalArgumentException e) { says = "this cannot be done any more: " + e.getMessage(); }
            var x = a.addObject().put("number", p.path("number").asInt()).put("program", programName(name)).put("change", change).put("says", says);
            if (!name.contains(":")) x.put("house", true);
            // What a machine does for itself when it is asked can be said from a phone too, by whoever was given that.
            boolean itself = viewer != null && UPKEEP.contains(change) && doesForItself(viewer.personId(), p.path("args").path("machine").asText());
            if (AT_A_COMPUTER.contains(change) && !itself) x.put("where", "computer");
            x.set("args", p.path("args"));
        }
        return o;
    }

    private Me viewer(String user) throws IOException { return personOf(user).isPresent() ? me(user) : null; }

    private JsonNode proposals(String user) throws IOException { return proposals(List.of(user), viewer(user)); }

    /** What a program is called: one of the house by its name in the house, one of somebody's by the name they gave it. */
    private String programName(String program) {
        if (program.contains(":")) return program.substring(program.indexOf(':') + 1);
        return houseProgramsHere().containsKey(program) ? houseProgramsHere().get(program).path("name").asText() : program;
    }

    /** Somebody's own program proposes to them. A program of the house proposes to whoever could sign it or do it. */
    private boolean isFor(JsonNode p, List<String> users, Me viewer) {
        var program = p.path("program").asText();
        if (program.contains(":")) return users.contains(program.substring(0, program.indexOf(':')));
        if (viewer == null) return false;
        if (p.has("to") && !p.path("to").asText().equals(viewer.personId())) return false;
        var asked = asked(p);
        try {
            switch (p.path("change").asText("allow")) {
                case "update", "restart": { // whoever owns that machine, or manages what it lends, or was given that it does this for itself
                    var m = list().machine(words().machineId(need(asked, "machine")), now());
                    return m.body().ownerId().equals(viewer.personId()) || list().may(viewer.personId(), new Thing.OfferOf(m.body().ownerId(), m.record().id(), Offer.of(Offer.CARD, "")), Grant.MANAGE, now())
                        || doesForItself(viewer.personId(), asked.get("machine"));
                }
                case "invite": return list().may(viewer.personId(), new Thing.People(list().houseId()), Grant.MANAGE, now());
                default: wouldSay(p, viewer); return true;
            }
        } catch (IllegalArgumentException | IOException e) {
            return false;
        }
    }

    private ObjectNode proposal(String user, String number) throws IOException { return proposal(List.of(user), viewer(user), number); }

    private ObjectNode proposal(List<String> users, Me viewer, String number) throws IOException {
        return waiting().stream().filter(p -> isFor(p, users, viewer) && p.path("number").asText().equals(number)).findFirst().orElseThrow(() -> new IllegalArgumentException("there is no proposal " + number));
    }

    private void dropProposal(String user, String number, String how) throws IOException { dropProposal(List.of(user), viewer(user), number, how); }

    /** What whoever a proposal was for says became of it: {@code signed}, {@code done}, or nothing, which is put away. */
    private static String how(Map<String, String> args) { return args.containsKey("signed") ? "signed" : args.containsKey("done") ? "done" : ""; }

    /** Signed, it could not be signed again: it waits no more. */
    private synchronized void forget(String number) throws IOException { became(Integer.parseInt(number), "signed"); }

    /** @param how what whoever it was for says became of it: they signed it, as a phone does by itself; they did it, where nothing is signed for that; or nothing */
    private synchronized void dropProposal(List<String> users, Me viewer, String number, String how) throws IOException {
        became(proposal(users, viewer, number).path("number").asInt(), how.isEmpty() ? "put away" : how);
    }

    // ── what a machine does for itself when the house asks ───────────────

    private static final List<String> UPKEEP = List.of("update", "restart");

    /** Whether that machine brings itself up to date and starts again when asked, and this person may ask it. */
    private boolean doesForItself(String personId, String machine) {
        try {
            var id = words().machineId(machine);
            return program.house().service().table().snapshot(now()).stream().anyMatch(l -> l.machineId().equals(id) && l.offer().kind().equals(Offer.SERVICE) && l.offer().what().equals(UpkeepWork.WHAT) && mayEverUse(personId, l));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Ask a machine to bring itself up to date, or to start again: through its door, as whoever asks, by what they
     * were given. The machine decides, and its door writes down who asked.
     *
     * @param what {@code update} or {@code restart}
     */
    private JsonNode upkeep(Me me, String what, Map<String, String> args) {
        if (!UPKEEP.contains(what)) throw new IllegalArgumentException("a machine is asked to update or to restart");
        var w = words();
        var id = w.machineId(need(args, "machine"));
        var h = program.house();
        boolean there = id.equals(h.key().id()) || h.service().table().isThere(id, now());
        var offer = h.service().table().snapshot(now()).stream().filter(l -> l.machineId().equals(id) && l.offer().kind().equals(Offer.SERVICE) && l.offer().what().equals(UpkeepWork.WHAT)).findFirst();
        if (there && offer.isEmpty()) throw new IllegalArgumentException(w.machine(id) + " was not told to do that for itself. At a computer: hermod upkeep " + w.machine(id));
        // Whoever was given every service of the machine, or everything, is told what is missing: this takes a grant that names it.
        if (offer.isPresent() && !mayEverUse(me.personId(), offer.get()) && !list().allowances(me.personId(), offer.get().thing(), Grant.USE, now()).isEmpty())
            throw new IllegalArgumentException("that takes a grant of its own, which names it: hermod allow <who> " + w.machine(id) + "/upkeep");
        // Everything, the kernel and the drivers too, is said in one way and no other: nothing else is read as it.
        if (args.containsKey("all") && !(what.equals("update") && args.get("all").equals("yes"))) throw new IllegalArgumentException("all is said as all: yes, with update, or not at all");
        return text(atMachine(me, id, Offer.SERVICE, UpkeepWork.WHAT, what.equals("update") ? UpkeepWork.UPDATE : UpkeepWork.RESTART, args.containsKey("all") ? Map.of("all", "yes") : Map.of()));
    }

    /** Somebody who runs this machine says that it brings itself up to date and starts again when the house asks; or no more. */
    private JsonNode shareUpkeep(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        boolean does = !args.containsKey("not");
        program.home.keep(program.home.settings().withUpkeep(does));
        program.reopen();
        return text(does ? "this machine brings itself up to date and starts again when the house asks: for whoever was given that, and for nobody else"
            : "this machine does not bring itself up to date or start again for the house any more");
    }

    /** Change a setting that belongs to this machine, after the same local-manager check as its other settings. */
    private JsonNode config(String user, Map<String, String> args) throws IOException {
        needManager(user, args);
        var setting = need(args, "setting");
        if (!setting.equals("notices")) throw new IllegalArgumentException("this version knows only the setting 'notices'");
        var value = need(args, "value");
        if (!value.equals("on") && !value.equals("off")) throw new IllegalArgumentException("notices is on or off");
        program.home.keep(program.home.settings().withNotices(value.equals("on")));
        return text("signed release notices are " + value + " for the administrator's command line; the service never fetches them");
    }

    // ── putting a machine into the house ──────────────────────────────────

    private static final String ROOT = "root";

    private static void needRoot(String user) { if (!user.equals(ROOT)) throw new IllegalArgumentException("that is for root, and 'hermod install' does it"); }

    private JsonNode carriers() throws IOException {
        var o = object();
        var a = o.putArray("carriers");
        var hosts = program.home.settings().hosts();
        for (var c : list().carriers(now())) a.addObject().put("name", c.body().name()).put("at", String.join(",", c.body().carrierAt())).put("host", hosts.getOrDefault(c.body().name(), "")).put("here", c.record().id().equals(program.house().key().id())).put("id", c.record().id());
        return o;
    }

    /** The public halves of the keys of a machine that is to come into a house: it has just made them, and the others never leave it. */
    private JsonNode keys(String user, Map<String, String> args) throws IOException {
        needRoot(user);
        var files = program.home.machine();
        var b64 = java.util.Base64.getEncoder();
        var o = object().put("key", b64.encodeToString(files.machineKey().publicKey())).put("natsKey", new String(publicNatsKey(files)));
        o.put("house", program.hasHouse() ? list().houseId() : "");
        if (args.containsKey("carry")) o.put("cert", b64.encodeToString(ServerCertificate.loadOrCreate(program.home.state().resolve("carrier"), List.of(args.get("carry").split(","))).der()));
        if (args.containsKey("person")) { // the owner is to be known here too, with a key that is only here
            var file = keyFile(need(args, "user"));
            var key = KeyFile.loadOrCreate(file);
            var own = RecordBody.OwnKey.of(key, args.get("person"), need(args, "machine"));
            o.put("personKey", b64.encodeToString(own.key())).put("proof", b64.encodeToString(own.proof()));
            // Whether that is done already: the account here is that person's, and the house counts this key as theirs.
            o.put("known", program.hasHouse() && args.get("person").equals(program.home.settings().people().get(args.get("user")))
                && list().keyOf(args.get("person"), org.wyrdsekai.hermod.Keys.idOf(own.key()), now()).isPresent());
        }
        return o;
    }

    /** Take up the house that this machine was signed into. */
    private JsonNode joinHouse(String user, Map<String, String> args) throws IOException {
        needRoot(user);
        if (program.hasHouse()) throw new IllegalArgumentException("this machine belongs to a house already");
        var given = LocalSocket.JSON.readTree(need(args, "given"));
        var b64 = java.util.Base64.getDecoder();
        var settings = program.home.settings().ownedBy(given.path("owner").asText());
        if (given.has("user")) {
            settings = settings.withPerson(given.path("user").asText(), given.path("person").asText());
            pins.keep(given.path("user").asText(), b64.decode(given.path("pin").asText()));
            if (given.has("storageKey")) keepStorageKey(given.path("user").asText(), given.path("storageKey").asText());
        }
        program.home.keep(settings);
        program.home.machine().keep(b64.decode(given.path("houseKey").asText()), org.wyrdsekai.hermod.nats.RecordWire.decode(LocalSocket.JSON.writeValueAsBytes(given.path("records"))));
        program.open();
        if (!list().machine(program.house().key().id(), now()).good()) throw new IllegalArgumentException("the house does not know this machine");
        return text("this machine is in the house");
    }

    /** Take in what another machine knows of the house. Each record is checked like one that came over the network. */
    private JsonNode hear(String user, Map<String, String> args) throws IOException {
        needRoot(user);
        var all = LocalSocket.JSON.readTree(need(args, "given"));
        var given = org.wyrdsekai.hermod.nats.RecordWire.decode(LocalSocket.JSON.writeValueAsBytes(all.path("records")));
        var fresh = new ArrayList<HouseRecord>();
        for (int pass = 0; pass < 3; pass++) for (var r : given) if (list().add(r, now()).outcome() == HouseList.Outcome.KEPT) fresh.add(r);
        if (!fresh.isEmpty()) program.signed(fresh);
        var text = fresh.isEmpty() ? "it knew everything already" : "it has heard " + fresh.size() + (fresh.size() == 1 ? " thing" : " things") + " that it did not know";
        // Whoever installs it says afterwards that they are to be known here too: as when a machine first joins, with the
        // key that was made for them here and that the house has just been told is theirs.
        if (all.has("user")) {
            var account = all.path("user").asText();
            var person = all.path("person").asText();
            if (list().keyOf(person, KeyFile.load(keyFile(account)).id(), now()).isEmpty()) throw new IllegalArgumentException("the house does not count the key of '" + account + "' here as theirs");
            program.home.keep(program.home.settings().withPerson(account, person));
            pins.keep(account, java.util.Base64.getDecoder().decode(all.path("pin").asText()));
            if (all.has("storageKey")) keepStorageKey(account, all.path("storageKey").asText());
            text += "; and '" + account + "' is known here now";
        }
        return object().put("text", text);
    }

    /** Which updates wait, on every machine that is there and may be asked. */
    private JsonNode updates(Me me, boolean atKeyboard) {
        var o = object();
        var a = o.putArray("machines");
        var h = program.house();
        for (var m : list().machines(now())) {
            var id = m.record().id();
            boolean here = id.equals(h.key().id());
            if (!here && !h.service().table().isThere(id, now())) continue;
            try { a.addObject().put("name", m.body().name()).put("says", here && atKeyboard ? h.hand().updates() : atMachine(me, id, Hand.WHAT, Hand.UPDATES, Map.of())); }
            catch (IllegalArgumentException e) { a.remove(a.size() - 1); }
        }
        return o;
    }

    private static int days(String typed) {
        if (!typed.matches("[0-9]{1,2}") || Integer.parseInt(typed) < 1) throw new IllegalArgumentException("so many days, 92 at most");
        return Math.min(92, Integer.parseInt(typed));
    }

    /** What was used on this machine: of everybody for whoever manages what it lends, and else their own. */
    JsonNode usedFor(String personId, String days) throws IOException {
        var h = program.house();
        boolean all = list().may(personId, new Thing.OfferOf(h.settings().ownerId(), h.key().id(), Offer.of(Offer.CARD, "")), Grant.MANAGE, now()) || h.settings().ownerId().equals(personId);
        var a = LocalSocket.JSON.createArrayNode();
        for (var t : h.ledger().totals(list().today(now()).minusDays(days(days) - 1))) {
            if (!t.kind().equals(Offer.SERVICE) && (all || t.personId().equals(personId))) a.addObject().put("person", t.personId()).put("kind", t.kind()).put("day", t.day().toString()).put("requests", t.requests()).put("tokens", t.tokens());
        }
        // How long their room ran here, and how much of that with a card: seconds, as the machine saw it.
        var rooms = program.rooms().orElse(null);
        if (rooms != null) {
            for (var t : rooms.ran(list().today(now()).minusDays(days(days) - 1))) {
                if (all || t.person().equals(personId)) a.addObject().put("person", t.person()).put("kind", ROOM).put("day", t.day().toString()).put("seconds", t.seconds()).put("card", t.withCard());
            }
        }
        // For how long they had devices of this machine: by the sort, and never which it was.
        for (var t : program.devices().ran(list().today(now()).minusDays(days(days) - 1))) {
            // A camera or a microphone is a person's: who used it, and for how long, is told to them and to whoever used it, and to nobody who runs the house or the machine.
            boolean sense = Senses.isSense(t.sort()), yours = sense && t.owner().equals(personId);
            if (!(sense ? yours || t.person().equals(personId) : all || t.person().equals(personId))) continue;
            var x = a.addObject().put("person", t.person()).put("kind", DEVICE).put("day", t.day().toString()).put("sort", t.sort()).put("seconds", t.seconds()).put("documents", t.documents());
            if (yours) x.put("yours", true);
        }
        return a;
    }

    /** How a line about a room, or about a device, is told from the ones about models, in what a machine says was used. */
    private static final String ROOM = "room", DEVICE = "device";

    /** Who used how much of the house's models, whose room ran for how long, and for how long whoever had devices, over all machines that are there. */
    private JsonNode used(Me me, String days) throws IOException {
        record Sum(long[] n, java.util.TreeSet<String> on, String[] last, java.util.TreeSet<String> roomOn, TreeMap<String, long[]> devices) {
            static Sum none(String person) { return new Sum(new long[4], new java.util.TreeSet<>(), new String[]{""}, new java.util.TreeSet<>(), new TreeMap<>()); }
        }
        var sums = new TreeMap<String, Sum>();
        var h = program.house();
        for (var m : list().machines(now())) {
            var id = m.record().id();
            JsonNode said;
            try {
                if (id.equals(h.key().id())) said = usedFor(me.personId(), days);
                else if (h.service().table().isThere(id, now())) said = LocalSocket.JSON.readTree(atMachine(me, id, OwnWork.WHAT, OwnWork.USED, Map.of("days", Integer.toString(days(days)))));
                else continue;
            } catch (IllegalArgumentException e) { continue; } // one that does not say
            for (var l : said) {
                if (l.path("kind").asText().equals(ROOM)) {
                    var s = sums.computeIfAbsent(l.path("person").asText(), Sum::none);
                    s.n()[2] += Math.max(0, l.path("seconds").asLong());
                    s.n()[3] += Math.max(0, l.path("card").asLong());
                    s.roomOn().add(m.body().name());
                    continue;
                }
                if (l.path("kind").asText().equals(DEVICE)) {
                    if (!Devices.SORTS.contains(l.path("sort").asText())) continue; // a newer machine may lend what this one does not know
                    var n = sums.computeIfAbsent(l.path("person").asText(), Sum::none).devices().computeIfAbsent(l.path("sort").asText() + " " + (l.path("yours").asBoolean() ? "your " : "the ") + m.body().name(), k -> new long[2]);
                    n[0] += Math.max(0, l.path("seconds").asLong());
                    n[1] += Math.max(0, l.path("documents").asLong());
                    continue;
                }
                if (!l.path("kind").asText().equals(Offer.MODEL)) continue;
                var s = sums.computeIfAbsent(l.path("person").asText(), Sum::none);
                s.n()[0] += l.path("requests").asLong();
                s.n()[1] += l.path("tokens").asLong();
                s.on().add(m.body().name());
                if (l.path("day").asText().compareTo(s.last()[0]) > 0) s.last()[0] = l.path("day").asText();
            }
        }
        var o = object().put("days", days(days));
        var a = o.putArray("used");
        var w = words();
        sums.entrySet().stream().sorted(java.util.Comparator.comparingLong(e -> -e.getValue().n()[1])).forEach(e -> {
            var x = a.addObject().put("name", w.person(e.getKey())).put("me", e.getKey().equals(me.personId())).put("requests", e.getValue().n()[0]).put("tokens", e.getValue().n()[1]).put("last", e.getValue().last()[0]);
            e.getValue().on().forEach(x.putArray("on")::add);
            if (e.getValue().n()[2] > 0) {
                x.put("room", e.getValue().n()[2]).put("roomCard", e.getValue().n()[3]);
                e.getValue().roomOn().forEach(x.putArray("roomOn")::add);
            }
            if (!e.getValue().devices().isEmpty()) {
                var devices = x.putArray("devices");
                e.getValue().devices().forEach((k, n) -> {
                    var p = k.split(" ", 3); // the sort, whose, the machine
                    var x2 = devices.addObject().put("sort", p[0]).put("machine", p[2]).put("seconds", n[0]).put("documents", n[1]);
                    if (p[1].equals("your")) x2.put("yours", true);
                });
            }
        });
        return o;
    }

    /** Wake a machine, or anything else whose address somebody has said once. Every machine that is there helps: which of them is in its network, nobody knows. */
    private JsonNode wake(Me me, Map<String, String> args) throws IOException {
        var name = need(args, "machine");
        var settings = program.home.settings();
        var known = settings.wakes().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse("");
        if (args.containsKey("card")) {
            known = String.join(",", Waking.addresses(args.get("card")));
            program.home.keep(settings.withWaking(name, known));
        }
        if (known.isEmpty()) throw new IllegalArgumentException("the address of its network card is not known here: hermod wake " + name + " --card 02:00:5e:10:00:01");
        var by = new ArrayList<>(List.of(words().machine(program.house().key().id())));
        Hand.wake(known);
        var h = program.house();
        for (var m : list().machines(now())) {
            var id = m.record().id();
            if (id.equals(h.key().id()) || !h.service().table().isThere(id, now())) continue;
            try { atMachine(me, id, Hand.WHAT, Hand.WAKE, Map.of("addresses", known)); by.add(m.body().name()); } catch (IllegalArgumentException e) { /* one that may not be asked, or cannot */ }
        }
        return text("called from " + String.join(", ", by) + ". A machine takes a minute to wake, if it is set to");
    }

    /** The same for whoever does not sit at this machine: every machine is asked at its door, this one too, and those that may not be asked are passed over. */
    private JsonNode wakeByDoors(Me me, String name) throws IOException {
        var known = program.home.settings().wakes().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse("");
        if (known.isEmpty()) throw new IllegalArgumentException("the address of its network card is not known here; somebody says it once at this machine: hermod wake " + name + " --card 02:00:5e:10:00:01");
        var by = new ArrayList<String>();
        var h = program.house();
        for (var m : list().machines(now())) {
            var id = m.record().id();
            if (!id.equals(h.key().id()) && !h.service().table().isThere(id, now())) continue;
            try { atMachine(me, id, Hand.WHAT, Hand.WAKE, Map.of("addresses", known)); by.add(m.body().name()); } catch (IllegalArgumentException e) { /* one that may not be asked, or cannot */ }
        }
        if (by.isEmpty()) throw new IllegalArgumentException("no machine that is there may be asked by you to call it");
        return text("called from " + String.join(", ", by) + ". A machine takes a minute to wake, if it is set to");
    }

    // ── the house's list, for whoever may read it ─────────────────────────

    /** How long a question for the list is held when nothing has changed. Shorter where it is tried out. */
    Duration listHeld = Duration.ofSeconds(25);

    /**
     * The house's list as this machine has it: who is in the house and which keys are theirs, the groups, the machines,
     * and what was given to whom. For whoever was given it to read, or manages the people. Nobody's private data is
     * named, and nothing of what was used. With {@code since}, the mark of an earlier answer, the question is held
     * until something has changed or for a while.
     */
    private JsonNode theHouse(Me me, Map<String, String> args) throws IOException {
        long until = System.nanoTime() + (args.containsKey("since") ? listHeld.toNanos() : 0);
        while (true) {
            var people = new Thing.People(list().houseId());
            if (!list().may(me.personId(), people, Grant.READ, now()) && !list().may(me.personId(), people, Grant.MANAGE, now())) throw new IllegalArgumentException("nothing allows you to read the house's list");
            var o = houseNow();
            var mark = fingerprint(o.toString()).substring(0, 32);
            if (!mark.equals(args.get("since")) || System.nanoTime() >= until) {
                if (mark.equals(args.get("since"))) o = object().put("same", true);
                o.put("mark", mark).put("at", now().toString());
                // What this machine has is what it heard. When it last heard another says how far that can be relied on.
                var h = program.house();
                var heard = list().machines(now()).stream().map(m -> m.record().id()).filter(id -> !id.equals(h.key().id())).map(id -> h.service().table().lastHeard(id)).flatMap(java.util.Optional::stream).max(Instant::compareTo);
                if (heard.isPresent()) o.put("heard", heard.get().toString());
                return o;
            }
            try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
        }
    }

    private ObjectNode houseNow() {
        var w = words();
        var o = object();
        var house = list().house(now()).body();
        o.putObject("house").put("id", list().houseId()).put("name", house.name()).put("zone", house.zone().getId());
        var b64 = java.util.Base64.getEncoder();
        var records = list().records(now()).stream().filter(r -> list().problemWith(r, now()).isEmpty()).toList();
        var people = o.putArray("people");
        var houseGroups = w.groups();
        w.people().forEach((id, name) -> {
            var known = list().person(id, now());
            var x = people.addObject().put("id", id).put("name", Names.plain(name)).put("confirmed", list().confirmed(id, now()).good()).put("until", known.record().signedAt().plusSeconds(known.record().validForSeconds()).toString());
            if (!known.body().livesOn().isEmpty()) x.put("program", true).put("livesOn", known.body().livesOn()).put("ofTheHouse", known.record().signerId().equals(list().houseId()));
            var keys = x.putArray("keys");
            keys.addObject().put("id", id).put("key", b64.encodeToString(known.body().key())); // the one that their id is made from
            for (var r : records) {
                if (r.inNameOf().equals(id) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.OwnKey k && !org.wyrdsekai.hermod.Keys.idOf(k.key()).equals(id)) {
                    keys.addObject().put("id", org.wyrdsekai.hermod.Keys.idOf(k.key())).put("key", b64.encodeToString(k.key())).put("name", k.name()).put("until", r.signedAt().plusSeconds(r.validForSeconds()).toString());
                }
            }
            var in = x.putArray("groups");
            houseGroups.stream().filter(g -> list().isMember(id, new GroupName(list().houseId(), g), now())).forEach(in::add);
        });
        var groups = o.putArray("groups");
        var seen = new java.util.TreeMap<String, GroupName>();
        for (var r : records) if (RecordBody.read(r.type(), r.body()).orElse(null) instanceof Membership m) seen.put(m.group().ownerId() + "/" + m.group().name(), m.group());
        houseGroups.forEach(g -> seen.putIfAbsent(list().houseId() + "/" + g, new GroupName(list().houseId(), g)));
        seen.values().forEach(g -> {
            var x = groups.addObject().put("name", g.name()).put("of", g.ownerId());
            var members = x.putArray("members");
            w.people().keySet().stream().filter(id -> list().isMember(id, g, now())).forEach(members::add);
        });
        var machines = o.putArray("machines");
        for (var m : list().machines(now())) machines.addObject().put("id", m.record().id()).put("name", m.body().name()).put("of", m.body().ownerId()).put("carrier", m.body().carries());
        var grants = o.putArray("grants");
        for (var r : records) {
            if (!(RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant g)) continue;
            var until = r.signedAt().plusSeconds(r.validForSeconds());
            var x = grants.addObject().put("id", r.id()).put("of", g.ownerId()).put("by", r.inNameOf()).put("from", g.start().toString()).put("until", until.toString());
            var who = x.putObject("who");
            switch (g.who()) {
                case org.wyrdsekai.hermod.Who.Person p -> who.put("person", p.id());
                case org.wyrdsekai.hermod.Who.Group gr -> who.put("group", gr.name().name()).put("of", gr.name().ownerId());
                case org.wyrdsekai.hermod.Who.Everyone e -> who.put("everyone", true);
            }
            var on = x.putObject("on");
            boolean own = false; // somebody's own data: that it was given is in the list, and what it is called is theirs to say
            switch (g.on()) {
                case Target.Everything e -> on.put("everything", true);
                case Target.People p -> on.put("people", true);
                case Target.Members m -> on.put("group", m.name());
                case Target.Data d -> { on.put("data", true); own = true; }
                case Target.Offers f -> { on.put("offers", true); if (!f.kind().isEmpty()) on.put("kind", f.kind()); if (!f.what().isEmpty()) on.put("what", f.what()); if (!f.machineId().isEmpty()) on.put("machine", f.machineId()); if (!f.offerId().isEmpty()) on.put("offer", f.offerId()); }
            }
            g.may().forEach(x.putArray("may")::add);
            g.limits().forEach(l -> x.withArray("limits").add(l.toString()));
            g.when().forEach(h -> x.withArray("when").add(h.toString()));
            x.put("says", own ? Words.capital(w.whom(g.who())) + " may " + String.join(" and ", g.may()) + " something of " + w.person(g.ownerId()) + "'s own, until " + w.day(until) : w.sentence(r));
        }
        return o;
    }

    private void machineIn(String user, Map<String, String> args, Words w, List<String> says, List<Step> steps) {
        var b64 = java.util.Base64.getDecoder();
        var name = need(args, "name");
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,62}")) throw new IllegalArgumentException("a machine's name has letters, digits, dots and dashes");
        var id = org.wyrdsekai.hermod.Keys.idOf(b64.decode(need(args, "key")));
        if (list().isKeyRevoked(id)) throw new IllegalArgumentException("the house was told that this machine was lost, and its keys never count again. Take hermod off it first, there: sudo /bin/sh /opt/hermod/uninstall.sh");
        if (list().machines(now()).stream().anyMatch(m -> m.body().name().equalsIgnoreCase(name) && !m.record().id().equals(id))) throw new IllegalArgumentException("there is a machine '" + name + "' in the house already");
        // One that is in the house already is signed in again when something about it changes, such as whoever installed it
        // being made known there. What is not said then stays as it was: it still carries the messages if it did, and still
        // comes and goes if it did. Written from nothing, the one carrier of a house stopped being one (2026-12-21).
        var was = list().machines(now()).stream().filter(m -> m.record().id().equals(id)).map(m -> m.body()).findFirst().orElse(null);
        if (was == null || !was.name().equalsIgnoreCase(name)) needsToBeNobodysName(name, list(), now());
        var machine = new RecordBody.Machine(b64.decode(need(args, "key")), need(args, "natsKey"), name, list().houseId(), true, true, !args.containsKey("comes-and-goes") && (was == null || was.expected()), OFFERS, List.of());
        if (args.containsKey("at")) machine = machine.carrying(List.of(args.get("at").split(",")), b64.decode(need(args, "cert")));
        else if (was != null && was.carries()) machine = machine.carrying(was.carrierAt(), was.carrierCert());
        says.add(name + " will be a machine of the house" + (!machine.carries() ? "" : ", and carry messages for the others at " + String.join(", ", machine.carrierAt()) + (args.containsKey("at") ? "" : " as before")) + ", until " + w.day(now().plus(NewHouse.LASTS)));
        steps.add(new Step(machine, By.HOUSE));
        if (args.containsKey("personKey")) {
            says.add("you will be known on it, with a key that is only there and the same PIN");
            steps.add(new Step(new RecordBody.OwnKey(b64.decode(args.get("personKey")), name, b64.decode(need(args, "proof"))), By.OWNER));
        }
    }

    private JsonNode forNewMachine(String user, Map<String, String> args) throws IOException {
        var b64 = java.util.Base64.getEncoder();
        var o = theList().put("owner", list().houseId());
        if (args.containsKey("personKey")) o.put("user", need(args, "user")).put("person", me(user).personId()).put("pin", b64.encodeToString(pins.kept(user)));
        if (args.containsKey("personKey") && Files.exists(storageKey(user))) o.put("storageKey", Files.readString(storageKey(user)).strip());
        return o;
    }

    /**
     * What counts now only because a key signed it: people, places in groups and grants. When the key is lost all of it goes,
     * or whoever has the key could go on giving; so its person says what they had meant, and signs that again.
     */
    private static List<HouseRecord> signedWith(HouseList list, String keyId, Instant now) {
        return list.records(now).stream().filter(r -> r.signerId().equals(keyId) && AGAIN.contains(r.type()) && list.problemWith(r, now).isEmpty())
            .filter(r -> !(RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p) || list.person(r.id(), now).good()) // not a program that lived on it
            .sorted(java.util.Comparator.comparing((HouseRecord r) -> AGAIN.indexOf(r.type()))).toList();
    }

    private static final List<String> AGAIN = List.of(RecordBody.PERSON, RecordBody.MEMBERSHIP, RecordBody.GRANT);

    /** In numbered lines, without those that were left out by their number. */
    private static List<HouseRecord> chosen(List<HouseRecord> signed, Words w, Words owners, String without, List<String> says) {
        // Not a camera or a microphone: whoever has the key may have signed just that, and it is not to be one of many lines.
        var cameras = signed.stream().filter(Operations::givesASense).toList();
        var all = signed.stream().filter(r -> !givesASense(r)).toList();
        if (!cameras.isEmpty()) {
            says.add("signed there, and not signed again, because it is a camera or a microphone of yours. What you meant of it, give anew with hermod allow:");
            for (var r : cameras) says.add("  " + owners.sentence(r));
        }
        var out = List.of(without.split("[^0-9]+"));
        var kept = new ArrayList<HouseRecord>();
        if (!all.isEmpty()) says.add("signed there, and signed again from here. Look at each: whoever has it may have signed something too. To leave some out: --without 2,3");
        for (int i = 0; i < all.size(); i++) {
            boolean leave = out.contains(Integer.toString(i + 1));
            says.add(String.format("  %d. %s%s", i + 1, leave ? "(left out) " : "", w.sentence(all.get(i))));
            if (!leave) kept.add(all.get(i));
        }
        return kept;
    }

    /** Whether it gives somebody a camera or a microphone. */
    private static boolean givesASense(HouseRecord r) { return RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant g && g.on() instanceof Target.Data d && Senses.isData(d.name()); }

    private static Duration left(HouseRecord r, Instant now) { return Duration.ofSeconds(Math.max(60, Duration.between(now, r.signedAt().plusSeconds(r.validForSeconds())).toSeconds())); }

    private void machineOut(Me me, Words w, String typed, boolean lost, String without, List<String> says, List<Step> steps) {
        var id = w.machineId(typed);
        if (id.equals(program.house().key().id())) throw new IllegalArgumentException("this is the machine you are at; the others would not hear of it. Do it from another");
        var name = w.machine(id);
        var programs = list().records(now()).stream().filter(r -> RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p && p.livesOn().equals(id) && list().problemWith(r, now()).isEmpty()).map(r -> w.person(r.id())).distinct().toList();
        says.add(lost ? name + ", a machine, will never count again, nor anything that was signed on it" : name + ", a machine, will be out of the house, and can come in again later");
        if (!programs.isEmpty()) says.add("with it go the programs that live there: " + String.join(", ", programs));
        steps.add(new Step(lost ? Revocation.ofKey(id) : Revocation.ofRecord(RecordBody.MACHINE, id), By.HOUSE));
        if (lost) againAfterLosing(id, By.HOUSE, says, steps);
        var owners = list().records(now()).stream().filter(r -> RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.OwnKey k && k.name().equals(name) && list().problemWith(r, now()).isEmpty()).toList();
        for (var r : owners) {
            var key = org.wyrdsekai.hermod.Keys.idOf(((RecordBody.OwnKey) RecordBody.read(r.type(), r.body()).orElseThrow()).key());
            says.add("the key of " + w.person(r.inNameOf()) + " on it goes too");
            if (lost) {
                var again = chosen(signedWith(list(), key, now()), w, me.personId().equals(r.inNameOf()) ? wordsFor(me, !me.byPhone()) : w, without, says);
                steps.add(new Step(Revocation.ofKey(key), By.HOUSE));
                againAfterLosing(key, By.HOUSE, says, steps);
                again.forEach(a -> steps.add(new Step(RecordBody.read(a.type(), a.body()).orElseThrow(), By.ME, left(a, now()), null)));
            }
            else list().givingUp(r.inNameOf(), key, now()).forEach(v -> steps.add(new Step(v, By.OWNER)));
        }
    }

    // ── who somebody is ───────────────────────────────────────────────────

    private JsonNode pin(String user, Map<String, String> args) throws IOException {
        me(user);
        if (pins.has(user)) pins.need(user, args.get("old"));
        pins.set(user, args.get("pin"));
        return text("your PIN is set");
    }

    /** Somebody at this computer who is not in the house asks to be let in. Their key is made, and the words that bring it back are shown to them, once. */
    private synchronized JsonNode hello(String user, Map<String, String> args) throws IOException {
        program.house();
        var name = Names.typed(need(args, "name"));
        if (personOf(user).filter(id -> list().person(id, now()).good()).isPresent()) throw new IllegalArgumentException("the house knows you already");
        // Whoever was here before comes back as who they were: their copies on other machines are locked with that key.
        var before = personOf(user).filter(id -> list().hasHeardOf(id) && !list().isKeyRevoked(id));
        if (before.isPresent() && Files.exists(keyFile(user)) && KeyFile.load(keyFile(user)).id().equals(before.get())) {
            pins.need(user, args.get("pin"));
            needsAFreeName(name, before.get());
            waiting.put(user, new Waiting(user, name, KeyFile.load(keyFile(user)), "", madeHere(before.get()).isPresent()));
            return text("asked to come back, with the key and the words that you have. Now somebody who may let people in types on this machine: hermod let-in " + name);
        }
        try { needsAFreeName(name, ""); } catch (IllegalArgumentException taken) { throw new IllegalArgumentException(taken.getMessage() + (!Names.problem(name).isEmpty() || list().called(name, now()).isEmpty() ? "" : ". Or if that is you: hermod hello --paper")); }
        keyFile(user);
        pins.set(user, args.get("pin"));
        var secret = OwnerSecret.random();
        waiting.put(user, new Waiting(user, name, secret.personKey(), secret.storageKey(), true));
        var o = object().put("text", "asked. Now somebody who may let people in types on this machine: hermod let-in " + name);
        secret.asWords().forEach(o.putArray("words")::add);
        return o;
    }

    /** Somebody who is in the house already, at another computer or after a loss, with their 24 words: who they are, and the key of their copies. */
    private synchronized JsonNode withPaper(String user, Map<String, String> args) throws IOException {
        program.house();
        if (personOf(user).filter(id -> list().person(id, now()).good()).isPresent()) throw new IllegalArgumentException("the house knows you here already");
        var secret = OwnerSecret.fromWords(need(args, "words"));
        if (secret.houseKey().id().equals(list().houseId())) throw new IllegalArgumentException("these are the words of the house itself, and they do not belong on another computer. From the one with the key of the house: hermod install <this one> --me");
        var key = secret.personKey();
        if (!list().hasHeardOf(key.id()) || list().isKeyRevoked(key.id())) throw new IllegalArgumentException(list().isKeyRevoked(key.id()) ? "the house was told that these words were lost, and they never count again" : "the house does not know whoever these words belong to");
        var pin = need(args, "pin");
        if (pin.length() < Pins.SHORTEST) throw new IllegalArgumentException("the PIN needs " + Pins.SHORTEST + " digits or more");
        pins.set(user, pin);
        var known = list().person(key.id(), now());
        var name = known.good() ? known.body().name() : saidOf(key.id(), "").stream().map(Operations::nameIn).findFirst().orElse("somebody");
        var who = new Waiting(user, name, key, secret.storageKey(), false);
        if (known.good()) {
            settle(who);
            return text("welcome back, " + name);
        }
        waiting.put(user, who);
        return text("you are " + name + ", and not in the house now. Somebody who may let people in types on this machine: hermod let-in " + name);
    }

    private JsonNode create(String user, Map<String, String> args) throws IOException {
        if (program.hasHouse()) throw new IllegalArgumentException("this machine belongs to a house already");
        keyFile(user);
        var passphrase = need(args, "passphrase").toCharArray();
        var pin = need(args, "pin");
        if (pin.length() < Pins.SHORTEST) throw new IllegalArgumentException("the PIN needs " + Pins.SHORTEST + " digits or more");
        var name = Names.typed(need(args, "name"));
        if (!Names.problem(name).isEmpty()) throw new IllegalArgumentException(Names.problem(name));
        if (NameKey.same(name, need(args, "machine"))) throw new IllegalArgumentException("you and this machine cannot have the same name. Say another for the machine: --machine <name>");
        var files = program.home.machine();
        var secret = OwnerSecret.random();
        Files.deleteIfExists(ownerSecret()); // of a house that was begun and never finished: without its list it is the key to nothing
        LockedSecret.write(ownerSecret(), secret, passphrase);
        Files.deleteIfExists(keyFile(user));
        var here = KeyFile.create(keyFile(user));
        var key = files.machineKey();
        var machine = new RecordBody.Machine(key.publicKey(), new String(publicNatsKey(files)), need(args, "machine"), secret.houseKey().id(), true, true, false, OFFERS, List.of());
        var list = NewHouse.make(secret, need(args, "house"), ZoneId.of(args.getOrDefault("zone", ZoneId.systemDefault().getId())), name, here, machine, now());
        pins.set(user, pin);
        keepStorageKey(user, secret.storageKey());
        program.home.keep(program.home.settings().ownedBy(secret.houseKey().id()).withPerson(user, secret.personKey().id()));
        files.keep(secret.houseKey().publicKey(), list.records(now()));
        program.open();
        var o = object().put("text", "the house '" + args.get("house") + "' is made, with " + args.get("machine") + " and you in it");
        secret.asWords().forEach(o.putArray("words")::add);
        return o;
    }

    private ObjectNode theList() throws IOException {
        var o = object().put("houseKey", java.util.Base64.getEncoder().encodeToString(list().houseKey()));
        o.set("records", LocalSocket.JSON.readTree(org.wyrdsekai.hermod.nats.RecordWire.encode(list().records(now()))));
        return o;
    }

    /**
     * The machine with the key of the house is gone, and there is the paper. The house list comes from another machine, and
     * proves itself; the words bring back the keys; and this machine takes the place of the lost one.
     */
    private JsonNode restore(String user, Map<String, String> args) throws IOException {
        if (program.hasHouse()) throw new IllegalArgumentException("this machine belongs to a house already");
        var file = keyFile(user);
        var pin = args.getOrDefault("pin", "");
        if (pin.length() < Pins.SHORTEST && !args.containsKey("look")) throw new IllegalArgumentException("the PIN needs " + Pins.SHORTEST + " digits or more");
        var secret = OwnerSecret.fromWords(need(args, "words"));
        var house = secret.houseKey();
        var owner = secret.personKey();
        var given = LocalSocket.JSON.readTree(need(args, "given"));
        if (!java.util.Arrays.equals(java.util.Base64.getDecoder().decode(given.path("houseKey").asText()), house.publicKey())) throw new IllegalArgumentException("these are the words of another house");
        var list = new HouseList(house.publicKey());
        var records = org.wyrdsekai.hermod.nats.RecordWire.decode(LocalSocket.JSON.writeValueAsBytes(given.path("records")));
        for (int pass = 0; pass < 3; pass++) records.forEach(r -> list.add(r, now()));
        if (!list.house(now()).good()) throw new IllegalArgumentException("that is not the list of a house");
        var files = program.home.machine();
        var key = files.machineKey();
        var name = need(args, "machine");
        var lostOne = list.machines(now()).stream().filter(m -> m.body().name().equalsIgnoreCase(name) && !m.record().id().equals(key.id())).findFirst();
        try { needsToBeNobodysName(name, list, now()); } catch (IllegalArgumentException taken) {
            if (lostOne.isEmpty()) throw taken;
            throw new IllegalArgumentException(taken.getMessage() + ". The lost " + lostOne.get().body().name() + " is not taken out by that, and still counts. Afterwards: hermod put-out " + Names.DIGITS + lostOne.get().record().id().substring(0, 12) + " --lost");
        }
        var says = new ArrayList<String>();
        var again = new ArrayList<HouseRecord>();
        // Where none has the name nobody knows which one is lost, and it would go on counting without a word.
        var stay = new ArrayList<String>();
        if (lostOne.isEmpty()) for (var m : list.machines(now())) {
            if (m.record().id().equals(key.id())) continue;
            if (stay.isEmpty()) stay.add("no computer of the house is called " + name + ", so none is taken out by this. If one of these is the lost one, it still counts, with everything that was signed on it, until you take it out afterwards:");
            boolean yours = list.records(now()).stream().anyMatch(r -> r.inNameOf().equals(owner.id()) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.OwnKey k && k.name().equalsIgnoreCase(m.body().name()) && list.problemWith(r, now()).isEmpty());
            stay.add("  " + m.body().name() + (yours ? ", with a key of yours" : "") + ": hermod put-out " + Names.DIGITS + m.record().id().substring(0, 12) + " --lost");
        }
        says.addAll(stay);
        // The lost one may have the same name, and whoever has it may have what was on it.
        for (var m : list.machines(now())) {
            if (!m.body().name().equalsIgnoreCase(name) || m.record().id().equals(key.id())) continue;
            says.add("the lost " + m.body().name() + " will never count again");
            put(list, Revocation.ofKey(m.record().id()), house);
        }
        for (var r : list.records(now())) {
            if (!(RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.OwnKey k) || !k.name().equalsIgnoreCase(name) || !r.inNameOf().equals(owner.id())) continue;
            var lost = org.wyrdsekai.hermod.Keys.idOf(k.key());
            if (list.isKeyRevoked(lost)) continue;
            var takenBack = list.takenBackWith(lost, now());
            again.addAll(chosen(signedWith(list, lost, now()), new Words(list, now()), new Words(list, now()).to(owner.id(), Map.of()), args.getOrDefault("without", ""), says));
            put(list, Revocation.ofKey(lost), house);
            for (var v : takenBack) put(list, v, house);
        }
        if (args.containsKey("look")) return text(String.join("\n", says));
        LockedSecret.check(need(args, "passphrase").toCharArray());
        Files.deleteIfExists(file);
        var here = KeyFile.create(file);
        put(list, new RecordBody.Machine(key.publicKey(), new String(publicNatsKey(files)), name, house.id(), true, true, false, OFFERS, List.of()), house);
        put(list, RecordBody.OwnKey.of(here, owner.id(), name), owner);
        for (var r : again) {
            var added = list.add(list.next(RecordBody.read(r.type(), r.body()).orElseThrow(), owner.id(), here, left(r, now()), now()), now());
            if (added.outcome() == HouseList.Outcome.REFUSED) says.add("this could not be signed again: " + new Words(list, now()).sentence(r));
        }
        if (!list.person(owner.id(), now()).good()) throw new IllegalArgumentException("the owner of these words is not in the house any more");
        Files.deleteIfExists(ownerSecret());
        LockedSecret.write(ownerSecret(), secret, args.get("passphrase").toCharArray());
        pins.set(user, pin);
        keepStorageKey(user, secret.storageKey());
        program.home.keep(program.home.settings().ownedBy(house.id()).withPerson(user, owner.id()));
        files.keep(house.publicKey(), list.records(now()));
        program.open();
        return text("the house '" + list.house(now()).body().name() + "' goes on from " + name + (stay.isEmpty() ? "" : "\n" + String.join("\n", stay)));
    }

    private void put(HouseList list, RecordBody body, SigningKey by) {
        var added = list.add(list.next(body, by, NewHouse.LASTS, now()), now());
        if (added.outcome() == HouseList.Outcome.REFUSED) throw new IllegalArgumentException(added.reason());
    }

    static final List<String> OFFERS = List.of(Offer.MODEL, Offer.CARD, Offer.SERVICE, Offer.STORAGE);

    static char[] publicNatsKey(MachineDirectory files) throws IOException {
        try { return files.natsKey().getPublicKey(); } catch (java.security.GeneralSecurityException e) { throw new IOException("no key for the message server: " + e.getMessage()); }
    }

    // ── changing ──────────────────────────────────────────────────────────

    /** Say what a change would be. Nothing is signed. */
    private JsonNode plan(String user, Map<String, String> args) throws IOException { return plan(user, me(user), args); }

    /** What a change would say and what would be signed for it, before anybody is asked to sign. */
    private record Drafted(List<String> says, List<Step> steps, After after, Gives gives, Late late) {}

    private JsonNode plan(String user, Me me, Map<String, String> args) throws IOException {
        if (args.getOrDefault("change", "").equals("proposal")) { // of a program: the same as if a person had typed it
            var p = proposal(user, need(args, "number"));
            var change = p.path("change").asText("allow");
            if (NOT_FOR_THE_LIST.contains(change)) {
                // Nothing is signed for it: it is done at a computer, by the command, as whoever says yes.
                var o = object().put("does", change).put("number", p.path("number").asInt()).put("says", wouldSay(p, me));
                o.set("args", p.path("args"));
                return o;
            }
            var asked = new HashMap<String, String>(Map.of("change", change));
            p.path("args").fields().forEachRemaining(e -> asked.put(e.getKey(), e.getValue().asText()));
            var d = drafted(user, me, asked);
            var number = p.path("number").asText();
            return kept(user, me, d.says(), d.steps(), () -> { d.after().run(); forget(number); }, d.gives(), d.late()); // signed, it could not be signed again: it is put away without asking that
        }
        var d = drafted(user, me, args);
        return kept(user, me, d.says(), d.steps(), d.after(), d.gives(), d.late());
    }

    private Drafted drafted(String user, Me me, Map<String, String> args) throws IOException { return drafted(user, me, args, null); }

    /** Whose key has just answered a code that was shown to let them in, and who answered, as far as that is known. */
    private record Answered(String id, String by) {}

    /** @param answered nothing where no code was shown */
    private Drafted drafted(String user, Me me, Map<String, String> args, Answered answered) throws IOException {
        var w = words();
        var says = new ArrayList<String>();
        var steps = new ArrayList<Step>();
        After after = () -> { };
        Gives gives = () -> null;
        var late = new Late[1];
        switch (need(args, "change")) {
            case "let-in" -> {
                var comes = whoComes(me, need(args, "name"));
                if (comes.machine() != null) {
                    var m = comes.machine();
                    if (list().machines(now()).stream().anyMatch(x -> x.body().name().equalsIgnoreCase(m.name()))) throw new IllegalArgumentException("there is a machine '" + m.name() + "' in the house already");
                    needsToBeNobodysName(m.name(), list(), now());
                    says.add(m.name() + " will be a machine of the house again, until " + w.day(now().plus(NewHouse.LASTS)) + ": " + Hermod.digits(comes.id().substring(0, 16)));
                    steps.add(new Step(m, By.HOUSE));
                    break;
                }
                // Somebody else may have the name since they went, or since they asked.
                try { needsAFreeName(comes.name(), comes.id()); } catch (IllegalArgumentException taken) {
                    if (comes.waits() != null) throw taken;
                    throw new IllegalArgumentException(taken.getMessage() + ": they ask with it at their computer, hermod hello <name>, and are let in by that");
                }
                boolean again = list().hasHeardOf(comes.id()); // with the key they had, and so with what was given to them
                says.add(comes.name() + " will be in the house" + (again ? " again" : "") + ", until " + w.day(now().plus(NewHouse.LASTS)) + ": " + Hermod.digits(comes.id().substring(0, 16)));
                var by = new ArrayList<String>();
                var look = byTheHouse(comes.id(), comes.name(), args, answered, by);
                if (comes.waits() != null && look != Look.HERE) says.add("  They asked in the account '" + comes.waits().user() + "' on this machine"); // else it is for them to say
                if (!comes.also().isEmpty()) says.add("  Somebody who let them in before called them " + String.join(", ", comes.also()));
                if (again) hasAgain(comes.id(), comes.name(), w, says);
                says.addAll(by);
                if (look == null && !me.byPhone() && Files.exists(ownerSecret()) && madeHere(comes.id()).isPresent()) says.add("  For a camera or a microphone the house itself has to say that this is " + comes.name() + ": the same with --confirm does that at once, and takes its passphrase");
                steps.add(new Step(new RecordBody.Person(comes.key(), comes.name()), look == null ? By.ME : By.HOUSE, NewHouse.LASTS, null, look));
                for (var g : args.getOrDefault("groups", "").isBlank() ? new String[0] : args.get("groups").split(" *, *")) join(me, comes.id(), comes.name(), g, says, steps);
                if (comes.waits() != null) after = () -> settle(comes.waits());
            }
            case "program-add" -> {
                var name = need(args, "name");
                if (args.containsKey("house")) {
                    // A program of the house: let in by the house's own key, so that it stays when whoever added it
                    // goes, in an account of its own on its machine. Its key follows from the house's words.
                    programOf("x", name); // a name of the same form
                    var account = args.getOrDefault("account", name.toLowerCase(java.util.Locale.ROOT));
                    if (!account.matches("[a-z_][a-z0-9_-]{0,31}")) throw new IllegalArgumentException("the account that it runs in is a user name of its machine, in small letters: --account");
                    var machine = args.containsKey("machine") ? w.machineId(args.get("machine")) : program.house().key().id();
                    boolean here = machine.equals(program.house().key().id());
                    var was = list().records(now()).stream().filter(r -> r.type().equals(RecordBody.PERSON) && list().person(r.id(), now()).good()
                        && RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p && p.name().equalsIgnoreCase(name)).map(r -> list().person(r.id(), now())).findFirst().orElse(null);
                    if (was != null && (was.body().livesOn().isEmpty() || !was.record().signerId().equals(list().houseId())) || was == null && (w.groups().contains(name) || list().machines(now()).stream().anyMatch(m -> m.body().name().equalsIgnoreCase(name)))) {
                        throw new IllegalArgumentException("there is a '" + name + "' in the house already");
                    }
                    needsAFreeName(name, was == null ? "" : was.record().id(), name + "-2");
                    if (here && personOf(account).filter(id -> was == null || !id.equals(was.record().id())).isPresent()) throw new IllegalArgumentException("the account '" + account + "' on this machine is somebody's already");
                    // One that lived on a machine which is in the house no more counts no more, and is the same program when it comes again.
                    boolean before = was == null && list().records(now()).stream().anyMatch(r -> r.type().equals(RecordBody.PERSON) && r.signerId().equals(list().houseId()) && !list().isKeyRevoked(r.id())
                        && RecordBody.read(r.type(), r.body()).orElse(null) instanceof RecordBody.Person p && p.name().equalsIgnoreCase(name) && !p.livesOn().isEmpty());
                    if (before) says.add(name + ", a program of the house whose machine is in the house no more, will live on " + w.machine(machine) + " in the account '" + account + "' there, with everything that it might before");
                    else if (was == null) says.add(name + " will be in the house as a program of the house, on " + w.machine(machine) + " in the account '" + account + "' there, and may use nothing until somebody allows it");
                    else if (was.body().livesOn().equals(machine)) says.add(name + " is a program of the house on " + w.machine(machine) + " already. That machine is given its key again, for the account '" + account + "'");
                    else says.add(name + ", a program of the house, will live on " + w.machine(machine) + " from now on, in the account '" + account + "' there, with everything that it may. On " + w.machine(was.body().livesOn()) + " it counts no more");
                    says.add("Its key follows from the house's words, and so does what locks its copies");
                    var made = new SigningKey[1];
                    var locks = new String[1];
                    late[0] = secret -> {
                        made[0] = secret.programKey(name);
                        locks[0] = secret.programStorageKey(name);
                        if (was != null && !was.record().id().equals(made[0].id())) throw new IllegalArgumentException("there is a '" + name + "' in the house already, and it is not this house's program");
                        return List.of(new Step(new RecordBody.Person(made[0].publicKey(), was == null ? name : was.body().name(), machine), By.HOUSE));
                    };
                    after = () -> { if (here) settleProgram(account, name, made[0], locks[0]); };
                    gives = () -> {
                        if (here) return null; // it is handed to the machine that it lives on, and kept nowhere else
                        var b64 = java.util.Base64.getEncoder();
                        return object().put("account", account).put("name", name).put("machine", w.machine(machine))
                            .put("publicKey", b64.encodeToString(made[0].publicKey())).put("privateKey", b64.encodeToString(made[0].privateKey())).put("storageKey", locks[0]);
                    };
                    break;
                }
                var who = new Waiting(programOf(user, name), name, SigningKey.generate(), "", false);
                needsAFreeName(name, "", name + "-2");
                if (personOf(who.user()).filter(id -> list().person(id, now()).good()).isPresent()) throw new IllegalArgumentException("there is a '" + name + "' in the house already");
                says.add(name + " will be in the house as a program on " + w.machine(program.house().key().id()) + ", with a key of its own, and may use nothing until you allow it");
                steps.add(new Step(new RecordBody.Person(who.key().publicKey(), name, program.house().key().id()), By.ME));
                for (var g : args.getOrDefault("groups", "").isBlank() ? new String[0] : args.get("groups").split(" *, *")) join(me, who.key().id(), who.name(), g, says, steps);
                after = () -> settle(who);
            }
            case "machine-in" -> {
                machineIn(user, args, w, says, steps);
                var given = Map.copyOf(args);
                if (given.containsKey("host")) after = () -> program.home.keep(program.home.settings().withHost(given.get("name"), given.get("host")).withWaking(given.get("name"), given.getOrDefault("cards", "")));
                gives = () -> forNewMachine(user, given);
            }
            case "machine-out" -> {
                var name = w.machine(w.machineId(need(args, "machine")));
                machineOut(me, w, name, args.containsKey("lost"), args.getOrDefault("without", ""), says, steps);
                after = () -> program.home.keep(program.home.settings().withHost(name, "").withWaking(name, ""));
            }
            case "put-out" -> {
                var machine = machineMeant(w, need(args, "person"));
                if (!machine.isEmpty()) {
                    machineOut(me, w, machine, args.containsKey("lost"), args.getOrDefault("without", ""), says, steps);
                    break;
                }
                boolean lost = args.containsKey("lost");
                var gone = lost ? goneOf(w, args.get("person")) : "";
                if (!gone.isEmpty()) { // who is out can still be let in again: that ends too
                    says.add("the key of " + Names.plain(nameIn(saidOf(gone, me.personId()).get(0))) + ", who is out of the house (" + Hermod.digits(gone.substring(0, 16)) + "), will never count again, nor anything it signed");
                    steps.add(new Step(Revocation.ofKey(gone), By.HOUSE));
                    againAfterLosing(gone, By.HOUSE, says, steps);
                    break;
                }
                var id = w.personId(need(args, "person"));
                var r = list().person(id, now()).record();
                var whom = w.person(id) + (list().person(id, now()).body().livesOn().isEmpty() ? ", a person," : ", a program,");
                says.add(lost ? "the key of " + whom + " will never count again, nor anything it signed" : whom + " will be out of the house, and can be let in again later" + (r.signerId().equals(list().houseId()) ? ", by you" : ""));
                if (lost) {
                    steps.add(new Step(Revocation.ofKey(id), By.HOUSE));
                    againAfterLosing(id, By.HOUSE, says, steps);
                } else steps.add(new Step(Revocation.of(r), mineOr(me, r)));
                endsWith(id, says);
            }
            case "confirm" -> confirm(me, args, "", w, says, steps);
            case "rename" -> rename(me, args, w, says, steps);
            case "group-add" -> {
                needsToBeRead(w.personId(need(args, "person")), args);
                join(me, w.personId(args.get("person")), null, need(args, "group"), says, steps);
            }
            case "group-remove" -> {
                var id = w.personId(need(args, "person"));
                needsToBeRead(id, args);
                var group = new GroupName(list().houseId(), need(args, "group"));
                for (var r : list().records(now())) {
                    if (RecordBody.read(r.type(), r.body()).orElse(null) instanceof Membership m && m.personId().equals(id) && m.group().equals(group) && list().problemWith(r, now()).isEmpty()) steps.add(new Step(Revocation.of(r), mineOr(me, r)));
                }
                if (steps.isEmpty()) throw new IllegalArgumentException(w.person(id) + " is not in " + group.name());
                says.add(w.person(id) + " will not be in " + group.name() + " any more");
                if (managesSomething(group)) endsWith(id, says);
            }
            case "allow" -> {
                var sense = senseMeant(me, args, w);
                if (sense == null && args.containsKey("once")) throw new IllegalArgumentException("only somebody's own camera or microphone is given once");
                var g = sense == null ? readBy(grant(me, args, w), args) : senseGrant(me.personId(), sense.data(), args, w);
                if (sense != null && List.of("once", "for").stream().noneMatch(args::containsKey)) {
                    throw new IllegalArgumentException("nothing is given yet: say for how long somebody may " + Senses.verb(sense.sort()) + " your " + sense.sort() + ". For ten minutes from now: --once. For some days: --for 3d; and at set hours in them, if --when \"sat,sun 09:00-18:00\" is said too");
                }
                var lasts = args.containsKey("once") ? Senses.ONCE : args.containsKey("for") ? duration(args.get("for")) : NewHouse.LASTS;
                var at = now(); // once: asked twice, the clock may have gone on in between, and no record counts from later than it was signed
                says.add((sense == null ? w : w.to(me.personId(), Map.of(sense.data(), sense.word()))).sentence(HouseRecord.sign(g, list().houseId(), SigningKey.generate(), at, at, lasts))); // to be read out, and by nobody's key
                steps.add(new Step(g, By.ME, lasts, null));
            }
            case "stop" -> {
                var typed = need(args, "id");
                var found = list().records(now()).stream().filter(r -> r.id().startsWith(typed) && typed.length() >= 6 && (r.type().equals(RecordBody.GRANT) || r.type().equals(RecordBody.MEMBERSHIP)) && (list().problemWith(r, now()).isEmpty() || list().isForAnotherName(r, now()))).toList();
                if (found.size() != 1) throw new IllegalArgumentException("say which by the digits that 'hermod can' shows in front of it");
                // The list takes the house's word against it, and does not count it: better said than signed for nothing.
                if (RecordBody.read(found.get(0).type(), found.get(0).body()).orElse(null) instanceof Grant g && !g.ownerId().equals(list().houseId()) && !g.ownerId().equals(me.personId()) && !found.get(0).inNameOf().equals(me.personId())) {
                    throw new IllegalArgumentException("that is " + w.person(g.ownerId()) + "'s own, and only they can take it back");
                }
                says.add("this ends: " + wordsFor(me, !me.byPhone() || args.containsKey("senses")).sentence(found.get(0)));
                steps.add(new Step(Revocation.of(found.get(0)), mineOr(me, found.get(0))));
            }
            case "phone-remove" -> phoneOut(me, args, w, says, steps);
            case "renew" -> renew(me, duration(args.getOrDefault("within", "31d")), says, steps);
            default -> throw new IllegalArgumentException("this version knows no change of that name");
        }
        return new Drafted(says, steps, after, gives, late[0]);
    }

    ObjectNode kept(String user, Me me, List<String> says, List<Step> steps, After after, Gives gives) throws IOException { return kept(user, me, says, steps, after, gives, null); }

    /** Keep a change that was said, until it is signed. */
    private ObjectNode kept(String user, Me me, List<String> says, List<Step> steps, After after, Gives gives, Late late) throws IOException {
        // A camera rests on this look. A renewal makes nobody new, and a program of the house is named by the house itself.
        String theirs = "", theirName = "";
        for (var s : steps) {
            if (s.by() != By.HOUSE || s.renews() != null || !(s.body() instanceof RecordBody.Person p) || !p.livesOn().isEmpty()) continue;
            if (s.look() == null) throw new IllegalStateException("the house would confirm somebody whose key nobody has looked at");
            if (s.look() == Look.HERE) {
                if (!theirs.isEmpty()) throw new IllegalStateException("the house confirms one at a time by their PIN");
                theirs = madeHere(org.wyrdsekai.hermod.Keys.idOf(p.key())).orElseThrow(() -> new IllegalStateException("that key was not made here"));
                theirName = p.name();
            }
        }
        tryOut(me, steps);
        var plan = new Plan(user, me.personId(), List.copyOf(says), List.copyOf(steps), after, gives, now().plus(PLAN_LASTS), late, theirs);
        if (plan.needsHouse() && me.byPhone()) throw new IllegalArgumentException("that takes the passphrase of the house, at the machine that has its key");
        if (plan.needsHouse() && !Files.exists(ownerSecret())) throw new IllegalArgumentException("that takes the key of the house, which is kept on another machine");
        var o = object();
        synchronized (this) {
            plans.values().removeIf(p -> !now().isBefore(p.until()));
            var token = org.wyrdsekai.hermod.Keys.randomId();
            plans.put(token, plan);
            o.put("plan", token);
        }
        says.forEach(o.putArray("says")::add);
        if (!theirs.isEmpty()) o.put("theirs", Names.plain(theirName)); // and not in which account it is
        return o.put("needs", steps.isEmpty() && late == null ? "nothing" : plan.needsHouse() ? "passphrase" : "pin");
    }

    /** Whether the list would take what this person signs, on a copy: better refused now than after they typed their PIN. */
    private void tryOut(Me me, List<Step> steps) {
        if (steps.stream().noneMatch(s -> s.by() == By.ME)) return;
        if (me.byPhone()) { // it signs when its person says yes and not before
            for (var s : steps) {
                var problem = s.by() != By.ME ? "" : list().problemWithSaying(s.body(), me.personId(), now());
                if (!problem.isEmpty()) throw new IllegalArgumentException(problem.equals("its signer may not give this") ? "that is not yours to give" : problem);
            }
            return;
        }
        var copy = new HouseList(list().houseKey());
        list().records(now()).forEach(r -> copy.add(r, now()));
        for (var s : steps) {
            if (s.by() != By.ME) continue;
            var r = s.renews() == null ? copy.next(s.body(), me.personId(), me.key(), s.lasts(), now()) : copy.renew(s.renews(), s.body(), me.personId(), me.key(), s.lasts(), now());
            var added = copy.add(r, now());
            if (added.outcome() == HouseList.Outcome.REFUSED) throw new IllegalArgumentException(added.reason().equals("its signer may not give this") ? "that is not yours to give" : added.reason());
        }
    }

    /** What was given to somebody and not taken back waits for them. */
    private void hasAgain(String id, String name, Words w, List<String> says) {
        var had = list().records(now()).stream().filter(r -> list().problemWith(r, now()).isEmpty()).filter(r -> switch (RecordBody.read(r.type(), r.body()).orElse(null)) {
            case Membership m -> m.personId().equals(id) && NameKey.isOf(m.called(), name);
            case Grant g -> g.who() instanceof org.wyrdsekai.hermod.Who.Person p && p.id().equals(id) && NameKey.isOf(p.called(), name); // under another name than they had, it counts no more
            case null, default -> false;
        }).toList();
        if (!had.isEmpty()) says.add("and has again what was given to them and not taken back:");
        for (var r : had) {
            says.add("  " + (RecordBody.read(r.type(), r.body()).orElseThrow() instanceof Membership m ? name + " is in " + m.group().name() + ", until " + w.day(r.signedAt().plusSeconds(r.validForSeconds())) : name + " " + w.says(r)));
        }
    }

    /**
     * Somebody or a machine that can be let in.
     *
     * @param machine its record, for a machine that was in the house and is not now; else null
     * @param also    what others who let them in called them, where the house's own key says nothing of it
     * @param waits   what they asked at this computer; null for somebody who was in the house, is not now, and has not asked
     */
    private record Comes(String id, String name, byte[] key, RecordBody.Machine machine, List<String> also, Waiting waits) {
        private String says() { return Names.plain(name) + " (" + Hermod.digits(id.substring(0, 16)) + "), " + (machine != null ? "a machine that was in the house before" : waits != null ? "who asked in the account '" + waits.user() + "' on this machine" : "who was in the house before") + (also.isEmpty() ? "" : " and was called " + String.join(", ", also) + " too"); }
    }

    private static final int MOST_SHOWN = 10; // whoever lets people in could make it as long as they like

    /** What was said of somebody: by the house's own key alone where it said anything, else first by whoever is given here, and then the newest first. */
    private List<HouseRecord> saidOf(String id, String first) {
        var all = list().records(now()).stream().filter(r -> r.type().equals(RecordBody.PERSON) && r.id().equals(id)).toList();
        var house = all.stream().filter(r -> r.signerId().equals(list().houseId())).toList();
        return !house.isEmpty() ? house : all.stream().sorted(java.util.Comparator.comparing((HouseRecord r) -> !r.inNameOf().equals(first)).thenComparing(HouseRecord::signedAt, java.util.Comparator.reverseOrder())).toList();
    }

    private static String nameIn(HouseRecord person) { return ((RecordBody.Person) RecordBody.read(person.type(), person.body()).orElseThrow()).name(); }

    /** The one who is meant by what was typed. Never the first of several: another would come in with what was given to the one who was meant. */
    private synchronized Comes whoComes(Me me, String typed) {
        var fits = new java.util.LinkedHashMap<String, Comes>();
        var gone = new java.util.LinkedHashSet<String>();
        var programs = new java.util.HashSet<String>();
        for (var r : list().records(now())) {
            if (list().isKeyRevoked(r.id())) continue;
            switch (RecordBody.read(r.type(), r.body()).orElse(null)) {
                case RecordBody.Machine m when !list().machine(r.id(), now()).good() && Names.isMeant(typed, r.id(), m.name()) -> fits.put(r.id(), new Comes(r.id(), m.name(), m.key(), m, List.of(), null));
                case RecordBody.Person p when !list().person(r.id(), now()).good() -> {
                    if (!p.livesOn().isEmpty()) programs.add(r.id());
                    gone.add(r.id());
                }
                case null, default -> { }
            }
        }
        gone.removeAll(programs);
        for (var id : gone) {
            // By each name that they were called, or a manager could hide one of two behind a name of their own making.
            var said = saidOf(id, me.personId());
            var fit = said.stream().filter(r -> Names.isMeant(typed, id, nameIn(r))).findFirst();
            if (fit.isEmpty()) continue;
            var name = nameIn(fit.get());
            fits.put(id, new Comes(id, name, ((RecordBody.Person) RecordBody.read(fit.get().type(), fit.get().body()).orElseThrow()).key(), null, said.stream().map(Operations::nameIn).filter(n -> !n.equals(name)).map(Names::plain).distinct().toList(), null));
        }
        // Whoever was here before and asks now is one, by the name that they ask for.
        waiting.values().stream().filter(x -> Names.isMeant(typed, x.key().id(), x.name())).forEach(x -> fits.put(x.key().id(), new Comes(x.key().id(), x.name(), x.key().publicKey(), null,
            saidOf(x.key().id(), me.personId()).stream().map(Operations::nameIn).filter(n -> !n.equals(x.name())).map(Names::plain).distinct().toList(), x)));
        if (fits.isEmpty()) throw new IllegalArgumentException("nobody of the name '" + Names.plain(typed) + "' has asked on this machine: they type hermod hello " + (typed.startsWith(Names.DIGITS) ? "<name>" : Names.plain(typed)));
        if (fits.size() > 1) {
            int shown = Math.max(12, Math.min(64, Names.digits(typed).length() + 4));
            var first = fits.values().stream().limit(MOST_SHOWN).toList();
            throw new IllegalArgumentException("'" + Names.plain(typed) + "' fits " + fits.size() + ": " + first.stream().map(Comes::says).collect(java.util.stream.Collectors.joining("; ")) + (fits.size() > MOST_SHOWN ? "; and " + (fits.size() - MOST_SHOWN) + " more" : "")
                + ". Be sure which, and say it by the digits: " + first.stream().map(c -> "hermod let-in " + Names.DIGITS + c.id().substring(0, shown)).collect(java.util.stream.Collectors.joining(", or ")));
        }
        return fits.values().iterator().next();
    }

    /** Whether somebody whose key was made on this machine asks to be let in at it just now: then the account says who asks, and digits say nothing more. */
    private synchronized boolean asksHere(String personId) { return waiting.values().stream().anyMatch(x -> x.madeHere() && x.key().id().equals(personId)); }

    private Path madeHereFile(String user) { return keyFile(user).resolveSibling(user + "-made-here"); }

    /**
     * The account of this machine in which somebody's first key was made by this program and still is; nothing where it is not
     * here, or came from 24 words. Nobody is asked: the file beside the key is written where the key is made.
     */
    private java.util.Optional<String> madeHere(String personId) throws IOException {
        synchronized (this) {
            var waits = waiting.values().stream().filter(x -> x.madeHere() && x.key().id().equals(personId)).findFirst();
            if (waits.isPresent()) return waits.map(Waiting::user);
        }
        for (var e : program.home.settings().people().entrySet()) {
            try {
                if (e.getValue().equals(personId) && Files.exists(madeHereFile(e.getKey())) && Files.readString(madeHereFile(e.getKey())).equals(personId) && KeyFile.load(keyFile(e.getKey())).id().equals(personId)) return java.util.Optional.of(e.getKey());
            } catch (IOException | IllegalArgumentException unreadable) { /* then it is not known */ }
        }
        return java.util.Optional.empty();
    }

    private void settle(Waiting who) throws IOException {
        Files.deleteIfExists(keyFile(who.user())); // of somebody who was here before and is in the house no more
        KeyFile.write(keyFile(who.user()), who.key());
        if (!who.storageKey().isEmpty()) keepStorageKey(who.user(), who.storageKey());
        Files.deleteIfExists(madeHereFile(who.user()));
        if (who.madeHere()) KeyFile.writePrivate(madeHereFile(who.user()), who.key().id().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        program.home.keep(program.home.settings().withPerson(who.user(), who.key().id()));
        synchronized (this) { waiting.remove(who.user()); }
    }

    private void join(Me me, String personId, String name, String group, List<String> says, List<Step> steps) throws IOException {
        var g = new GroupName(list().houseId(), group);
        boolean managers = managesSomething(g); // a place there counts only by the word of the house itself
        says.add((name == null ? words().person(personId) : name) + " will be in " + group + (managers ? ", and can then give others the use of what is the house's" : ""));
        var known = list().person(personId, now());
        // A place there would count for nothing until the house has confirmed them, and then begin without a word.
        if (managers && name != null && steps.stream().noneMatch(s -> s.by() == By.HOUSE && s.body() instanceof RecordBody.Person p && org.wyrdsekai.hermod.Keys.idOf(p.key()).equals(personId))) {
            throw new IllegalArgumentException("whoever is in " + group + " manages what is the house's, so the house itself has to say who they are, and that takes the passphrase: the same with --confirm, or without " + group);
        }
        // Whoever manages what is the house's must have been let in by the house key, and an admin may have done it.
        if (managers && known.good() && !known.record().signerId().equals(list().houseId())) {
            if (me.byPhone()) throw new IllegalArgumentException("that takes the passphrase of the house, at the machine that has its key");
            if (madeHere(personId).isEmpty()) throw new IllegalArgumentException("whoever is in " + group + " manages what is the house's, and the house has not confirmed " + words().person(personId) + " yet. First: hermod confirm " + Names.DIGITS + personId.substring(0, 12));
            saidByTheHouse(personId, known.body().name(), Look.HERE, "", words(), says, steps);
        }
        steps.add(new Step(new Membership(g, personId, name == null ? known.body().name() : name), managers ? By.HOUSE : By.ME));
        if (!managers && !list().may(me.personId(), new Thing.Members(g), Grant.MANAGE, now())) throw new IllegalArgumentException("you may not say who is in " + group);
    }

    private boolean managesSomething(GroupName g) {
        return list().records(now()).stream().anyMatch(r -> RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant x && x.may().contains(Grant.MANAGE)
            && x.who().equals(new org.wyrdsekai.hermod.Who.Group(g)) && list().problemWith(r, now()).isEmpty());
    }

    /** Whoever gave something takes it back; the rest takes the key of the house. */
    private By mineOr(Me me, HouseRecord r) { return r.inNameOf().equals(me.personId()) && !r.type().equals(RecordBody.KEY) ? By.ME : By.HOUSE; }

    /** What somebody gave others of the house ends with their right to give it. */
    private void endsWith(String personId, List<String> says) {
        var w = words();
        var gave = list().records(now()).stream().filter(r -> r.inNameOf().equals(personId) && !r.type().equals(RecordBody.REVOCATION) && !r.type().equals(RecordBody.KEY) && list().problemWith(r, now()).isEmpty())
            .filter(r -> switch (RecordBody.read(r.type(), r.body()).orElse(null)) { case Grant g -> g.ownerId().equals(list().houseId()); case Membership m -> m.group().ownerId().equals(list().houseId()); case RecordBody.Person p -> true; case null, default -> false; }).toList();
        if (!gave.isEmpty()) says.add("this also ends what " + w.person(personId) + " gave:");
        gave.stream().limit(20).forEach(r -> says.add("  " + w.sentence(r)));
        if (gave.size() > 20) says.add("  and " + (gave.size() - 20) + " more");
    }

    /** What a key took back would come back when that key goes, so it is taken back again. */
    private void againAfterLosing(String keyId, By by, List<String> says, List<Step> steps) {
        var again = list().takenBackWith(keyId, now());
        again.forEach(v -> steps.add(new Step(v, by)));
        if (!again.isEmpty()) says.add("what it had taken back stays taken back (" + again.size() + ")");
    }

    /** @param me whose change it is; nobody when a program proposes it */
    private Grant grant(Me me, Map<String, String> args, Words w) {
        if (need(args, "what").startsWith("folder:")) {
            // A folder of one's own devices is one's private data, and its owner gives it, not the house. It is given
            // whole: the machine that carries it cannot read it, and so cannot hold anybody to reading only.
            if (me == null) throw new IllegalArgumentException("a folder is given by its owner, and by nobody for them");
            var folder = args.get("what").substring(7);
            if (!folder.matches("[0-9a-f]{8,32}")) throw new IllegalArgumentException("say which folder by the digits that 'hermod folders' shows behind it");
            for (var k : List.of("keep", "manage", "up-to", "tokens", "when", "from", "notice")) if (args.containsKey(k)) throw new IllegalArgumentException("a folder is given whole and from now: only for how long can be said with it");
            if (!(w.who(need(args, "who")) instanceof org.wyrdsekai.hermod.Who.Person p)) throw new IllegalArgumentException("a folder is given to one person: say whom");
            if (p.id().equals(me.personId())) throw new IllegalArgumentException("it is yours already");
            return Grant.of(me.personId(), p, new Target.Data(Folders.dataName(folder)), now(), Grant.READ, Grant.WRITE);
        }
        if (args.get("what").startsWith("phone:")) {
            // The model of somebody's phone is theirs, and they give the use of it, not the house: a question to it is
            // let in only for whoever its person named. The house's own grants for models still have to allow it too.
            if (me == null) throw new IllegalArgumentException("a phone's model is given by its person, and by nobody for them");
            var typed = args.get("what").substring(6);
            var found = keysOf(me.personId()).stream().filter(k -> !isMachine(k.name())).filter(k -> k.name().equalsIgnoreCase(typed) || typed.length() >= 6 && k.keyId().startsWith(typed)).toList();
            if (found.size() != 1) throw new IllegalArgumentException("you have no phone '" + typed + "': hermod phones");
            for (var k : List.of("keep", "manage", "up-to", "tokens", "when", "from", "notice")) if (args.containsKey(k)) throw new IllegalArgumentException("a phone's model is given from now: only for how long can be said with it");
            if (!(w.who(need(args, "who")) instanceof org.wyrdsekai.hermod.Who.Person p)) throw new IllegalArgumentException("a phone's model is given to one person: say whom");
            if (p.id().equals(me.personId())) throw new IllegalArgumentException("it is yours already");
            return Grant.of(me.personId(), p, new Target.Data(PhoneModels.dataName(found.get(0).keyId())), now(), Grant.READ);
        }
        if (args.get("what").equals(Told.DATA)) {
            // What a program may tell somebody, and ask them, is theirs to allow and nobody's for them: it is their
            // screen. How often in a day is counted on the machine where the program lives.
            for (var k : List.of("keep", "manage", "up-to", "tokens", "when", "from", "notice")) if (args.containsKey(k)) throw new IllegalArgumentException("leave to tell you things is given from now: only how often in a day and for how long can be said with it");
            if (!(w.who(need(args, "who")) instanceof org.wyrdsekai.hermod.Who.Person p) || list().person(p.id(), now()).body().livesOn().isEmpty()) throw new IllegalArgumentException("leave to tell you things is given to one program: say which");
            // A program proposes it to whoever reads it. While nobody reads it, it is only seen whether it can be said: the house stands in.
            var telling = Grant.of(me == null ? list().houseId() : me.personId(), p, new Target.Data(Told.DATA), now(), Grant.WRITE);
            if (!args.containsKey("times")) return telling;
            if (!args.get("times").matches("[1-9][0-9]{0,2}")) throw new IllegalArgumentException("how often in a day is a number from 1 to 999");
            return telling.limited("times-a-day " + args.get("times"));
        }
        if (args.containsKey("times")) throw new IllegalArgumentException("only what a program may tell you is counted in times a day");
        var on = w.target(need(args, "what"));
        if (on instanceof Target.People) {
            // To read the house's list is all that can be given of it here: who lets people in is whoever manages the house.
            for (var k : List.of("keep", "manage", "up-to", "tokens", "when", "notice")) if (args.containsKey(k)) throw new IllegalArgumentException("the house's list is read, from now or from a day on: only that and for how long can be said with it");
            var read = Grant.of(list().houseId(), w.who(need(args, "who")), on, now(), Grant.READ);
            return args.containsKey("from") ? read.from(now().plus(duration(args.get("from")))) : read;
        }
        if (args.containsKey("keep") && on instanceof Target.Offers o && o.kind().equals(Offer.SERVICE) && Devices.isDevice(o.what())) {
            throw new IllegalArgumentException("a device is not kept free for somebody: it is lent to one at a time, for as long as they asked, and taken back when somebody at that machine wants it");
        }
        // That storage may be written to is said beside its use, in the grant for that one device. Without it, it is for reading.
        boolean writes = args.containsKey("write");
        if (writes && !(on instanceof Target.Offers o && o.kind().equals(Offer.SERVICE) && Devices.isDevice(o.what()) && Devices.sortOf(o.what()).equals("storage"))) {
            throw new IllegalArgumentException("only storage that a machine lends is given to be written to, by its name: hermod allow Kim tank/stick --write");
        }
        if (writes) for (var k : List.of("manage", "tokens", "up-to")) if (args.containsKey(k)) throw new IllegalArgumentException("--write goes with --when, --from and --for, and not with --" + k);
        if (args.containsKey("keep")) on = oneOffer(on);
        var g = writes ? Grant.of(list().houseId(), w.who(need(args, "who")), on, now(), Grant.USE, Grant.WRITE) : Grant.of(list().houseId(), w.who(need(args, "who")), on, now(), args.containsKey("manage") ? Grant.MANAGE : Grant.USE);
        var limits = new ArrayList<String>();
        if (args.containsKey("up-to")) {
            if (!(on instanceof Target.Offers o) || o.machineId().isEmpty()) throw new IllegalArgumentException("an amount to keep is for one machine, such as tank/storage: no machine knows what the others keep");
            limits.add("bytes " + bytes(args.get("up-to")));
        }
        if (args.containsKey("tokens")) limits.add("tokens-a-day " + Long.parseLong(args.get("tokens").replaceAll("[.,_ ]", "")));
        if (!limits.isEmpty()) g = g.limited(limits.toArray(String[]::new));
        if (args.containsKey("when")) g = g.at(args.get("when").split(" *; *"));
        if (args.containsKey("from")) g = g.from(now().plus(duration(args.get("from"))));
        if (!args.containsKey("manage")) g = g.withNotice(args.containsKey("notice") ? duration(args.get("notice")) : org.wyrdsekai.hermod.Protocol.USUAL_NOTICE);
        return args.containsKey("keep") ? g.holding() : g;
    }

    /** Only one offer can be kept for somebody, so that one is looked for among what is announced now. */
    private Target oneOffer(Target t) {
        if (!(t instanceof Target.Offers o) || o.machineId().isEmpty()) throw new IllegalArgumentException("to keep something free, say of which machine, such as desk/cards");
        var found = program.house().service().table().snapshot(now()).stream().filter(l -> l.machineId().equals(o.machineId()) && !l.offer().what().equals(Hand.WHAT) && (o.kind().isEmpty() || o.kind().equals(l.offer().kind()))).toList();
        if (found.size() != 1) throw new IllegalArgumentException(found.isEmpty() ? "that machine lends nothing of the sort now" : "that machine lends " + found.size() + " of them, and only one can be kept");
        return Target.Offers.one(o.machineId(), found.get(0).offer().id());
    }

    static Duration duration(String s) {
        var m = java.util.regex.Pattern.compile("([0-9]{1,5}) *(m|h|d|minutes?|hours?|days?)").matcher(s.strip());
        if (!m.matches()) throw new IllegalArgumentException("a time is written like 30m, 2h or 3d");
        long n = Long.parseLong(m.group(1));
        return switch (m.group(2).charAt(0)) { case 'm' -> Duration.ofMinutes(n); case 'h' -> Duration.ofHours(n); default -> Duration.ofDays(n); };
    }

    /** Everything that lasts a year and ends soon, renewed in one go. A loan is meant to end. */
    private void renew(Me me, Duration within, List<String> says, List<Step> steps) {
        var w = words();
        var until = now().plus(within);
        var cameras = new ArrayList<HouseRecord>();
        var confirmed = new ArrayList<String>();
        for (var r : list().records(now())) {
            if (r.type().equals(RecordBody.REVOCATION) || r.type().equals(RecordBody.INVITATION) || r.validForSeconds() < Duration.ofDays(90).toSeconds()) continue;
            if (!list().problemWith(r, now()).isEmpty() || r.signedAt().plusSeconds(r.validForSeconds()).isAfter(until)) continue;
            var by = r.signerId().equals(list().houseId()) ? By.HOUSE : !r.inNameOf().equals(me.personId()) ? null : r.type().equals(RecordBody.KEY) ? By.OWNER : By.ME;
            if (by == null || renewedAlready(r, until)) continue;
            // Not one of many lines that are signed at once: that somebody goes on looking is said by itself, or it ends.
            if (givesASense(r)) { cameras.add(r); continue; }
            var body = RecordBody.read(r.type(), r.body()).orElseThrow();
            steps.add(new Step(body, by, NewHouse.LASTS, r));
            // Nobody new, and so nothing to compare; but whoever has the passphrase sees whom it goes on speaking for.
            if (by == By.HOUSE && body instanceof RecordBody.Person p && p.livesOn().isEmpty()) confirmed.add("  " + Names.plain(p.name()) + ": " + Hermod.digits(r.id().substring(0, 16)));
            else says.add(w.sentence(r));
        }
        if (steps.isEmpty()) says.add("nothing ends within " + within.toDays() + " days");
        else if (!says.isEmpty()) says.add(0, "a year more for:");
        if (!confirmed.isEmpty()) { says.add("the house itself goes on saying who these are, for a year more, by the same names and digits as before:"); says.addAll(confirmed); }
        if (!cameras.isEmpty()) {
            var mine = wordsFor(me, !me.byPhone());
            says.add("not renewed with the others, because it is a camera or a microphone of yours. To go on, give it anew with hermod allow; else it ends:");
            for (var r : cameras) says.add("  " + mine.sentence(r));
        }
    }

    private boolean renewedAlready(HouseRecord r, Instant until) {
        return list().records(now()).stream().anyMatch(n -> n.type().equals(r.type()) && n.inNameOf().equals(r.inNameOf()) && n.signedAt().isAfter(r.signedAt())
            && n.signedAt().plusSeconds(n.validForSeconds()).isAfter(until) && sameButForTime(n, r) && list().problemWith(n, now()).isEmpty());
    }

    private static boolean sameButForTime(HouseRecord a, HouseRecord b) {
        var x = new TreeMap<>(a.body());
        var y = new TreeMap<>(b.body());
        for (var f : List.of("renews", "start", "proof")) { x.remove(f); y.remove(f); }
        return x.equals(y);
    }

    /** Sign what was said. */
    /**
     * Somebody whose key was made on this computer shows at it that the key is theirs: which account is theirs, and their PIN for
     * it. The account is asked and never named, because whoever is called like them could have set the same PIN for another.
     * Whoever has not typed the passphrase never comes here, or anybody could try somebody's PIN; and these tries are counted
     * apart, so that nobody is kept from signing by them.
     */
    private void showsTheirs(Plan plan, Map<String, String> args) throws IOException {
        for (var s : plan.steps()) if (s.look() == Look.HERE && s.body() instanceof RecordBody.Person p && !madeHere(org.wyrdsekai.hermod.Keys.idOf(p.key())).equals(java.util.Optional.of(plan.theirs()))) throw new IllegalArgumentException("the key is another by now; say it again");
        pins.counted("shown to the house: " + plan.theirs(), () -> plan.theirs().equals(args.get("account").strip()) && pins.isPin(plan.theirs(), args.get("their-pin")), "that account and that PIN do not fit the key of the one whom the list of the house calls so. Nothing is signed");
    }

    private JsonNode sign(String user, Map<String, String> args) throws IOException { return sign(user, me(user), args); }

    private JsonNode sign(String user, Me me, Map<String, String> args) throws IOException {
        Plan plan;
        synchronized (this) { plan = plans.get(need(args, "plan")); }
        if (plan == null || !plan.user().equals(user) || !now().isBefore(plan.until())) throw new IllegalArgumentException("that was too long ago; say it again");
        if (!plan.theirs().isEmpty() && (args.getOrDefault("account", "").isBlank() || args.getOrDefault("their-pin", "").isEmpty())) throw new IllegalArgumentException("the one whom the house confirms types here which account is theirs, and their PIN for it");
        OwnerSecret[] secret = new OwnerSecret[1];
        if (plan.needsHouse()) {
            pins.counted("the passphrase, from " + user, () -> { // each account shuts out only itself
                try { secret[0] = LockedSecret.read(ownerSecret(), args.getOrDefault("passphrase", "").toCharArray()); return true; }
                catch (IOException e) { if (e.getMessage().contains("not the passphrase")) return false; throw e; }
            }, "that is not the passphrase");
            if (!plan.theirs().isEmpty()) showsTheirs(plan, args);
            nobodyElseAnswered(me, args.get("plan"));
        } else if (!me.byPhone()) {
            pins.need(user, args.get("pin"));
        } // a phone's signature is its person's yes
        var signed = new ArrayList<HouseRecord>();
        if (me.byPhone()) { // all of it before any of it counts: a phone may be gone after the first
            for (var s : plan.steps()) signed.add(list().next(s.body(), me.personId(), me.key(), s.lasts(), now()));
        }
        synchronized (this) { if (plans.remove(args.get("plan")) == null) throw new IllegalArgumentException("that is signed already"); }
        var done = new ArrayList<HouseRecord>();
        try {
            for (var r : signed) {
                var added = list().add(r, now());
                if (added.outcome() == HouseList.Outcome.REFUSED) throw new IllegalArgumentException((done.isEmpty() ? "" : "only a part was done: ") + added.reason());
                done.add(r);
            }
            var steps = new ArrayList<Step>(me.byPhone() ? List.<Step>of() : plan.steps());
            if (plan.late() != null) steps.addAll(plan.late().steps(secret[0]));
            for (var s : steps) {
                var key = switch (s.by()) { case ME -> me.key(); case OWNER -> secret[0].personKey(); case HOUSE -> secret[0].houseKey(); };
                var name = s.by() == By.ME ? me.personId() : key.id();
                var r = s.renews() == null ? list().next(s.body(), name, key, s.lasts(), now()) : list().renew(s.renews(), s.body(), name, key, s.lasts(), now());
                var added = list().add(r, now());
                if (added.outcome() == HouseList.Outcome.REFUSED) throw new IllegalArgumentException((done.isEmpty() ? "" : "only a part was done: ") + added.reason());
                done.add(r);
            }
        } finally {
            if (!done.isEmpty()) program.signed(done);
        }
        plan.after().run();
        var o = object().put("text", "done");
        // The computer cannot see which phone answered. The one device that can say whether it was theirs is the phone of the one who was meant.
        for (var s : plan.steps()) if (s.look() == Look.SCAN && s.body() instanceof RecordBody.Person p) {
            var name = Names.plain(p.name());
            // A phone is silent also when it is away, or when the machine with the page keeps the list from it. Nobody ends a key for that.
            o.put("text", name + "'s own phone or computer says 'confirmed by the house' when it has seen it. Until it has, look whether it is online, and give " + name + " no camera or microphone.\nOnly if it says that the house has confirmed another as " + name + ", and " + name + " has no other phone or computer that this could be, take that one back: hermod put-out "
                + Names.DIGITS + org.wyrdsekai.hermod.Keys.idOf(p.key()).substring(0, 12));
        }
        var given = plan.gives().what();
        if (given != null) o.set("given", given);
        return o;
    }
}
