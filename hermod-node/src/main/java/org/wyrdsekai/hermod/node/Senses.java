package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Thing;
import org.wyrdsekai.hermod.Who;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The cameras and the microphones of this machine. Each belongs to one person and not to the house: it is private data of
 * theirs, under a name that says nothing, and nobody but that person gives the use of it. It is not announced. Whoever
 * wants one asks this machine by its name, at the offer {@code own} that everybody has; and whoever may not have it is
 * told the same whether it is there or not.
 *
 * <p>The house's list would let in more than is meant here: a grant on everything of the owner's or on all their data,
 * one to a group or to everybody, one given by somebody who manages their data for them, and one that is outside its
 * hours now. So each thing that the list says is looked at here once more ({@link #mayUse}).</p>
 *
 * <p>Somebody who asks and may not is kept for ten minutes as an asking, which their owner finds wherever they look. That
 * is all that happens: nobody is told no, and not answering is no. An asking is kept in memory alone, because who wanted
 * to look at whom is nothing for a disk.</p>
 */
final class Senses {

    /** What a machine is asked about a camera or a microphone of its own. */
    static final String TASK = "hermod.sense";
    static final List<String> SORTS = List.of("camera", "microphone");
    /** For how long one is lent when nobody says, in minutes. */
    static final int MINUTES = 10;
    /** What everybody is told who does not get it: whether it is there or not, and whether its owner was told or not. */
    static final String NOT_YOURS = "that is not yours to use now. If it is somebody's own camera or microphone, they may have been told that you ask: try again when they have said yes";
    /** For so long an asking waits; and a yes to one that was asked for once lasts as long. */
    static final Duration ONCE = Duration.ofMinutes(10);
    /** So often in a day somebody's asking for one device is told to its owner. */
    static final int ASKS_A_DAY = 3;
    /** Askings are shown among what programs propose, and are told from those by their numbers. */
    static final int FIRST_ASKING = 1_000_000;
    private static final String DATA = "thing-";
    /** How many digits of the sum stand behind that: as many as a name of private data has room for. */
    private static final int DIGITS = 26;
    /** What a camera or a microphone is, as root's helper worked it out when it was set up ({@code devices.sh add}): where it is plugged in, its maker and product, its serial number; and not the number that the system gives it today. */
    static final Pattern WHICH = Pattern.compile("[A-Za-z0-9:._+-]{1,100}/([0-9a-f]{4}:[0-9a-f]{4}|-)/[A-Za-z0-9:._+-]{1,100}/[0-9]{1,2}(\\.[0-9]{1,2})?");
    /** In the place of one that is not here: whoever asks for it is given as much work as for one that is. */
    private static final Home.SharedDevice NOBODYS = new Home.SharedDevice("", "camera", "", "", 0, "", DATA + "0".repeat(DIGITS), "", false);

    /** An asking that waits: who, from which machine, for what of whose. */
    private record Asking(int number, String personId, String machineId, Home.SharedDevice device, Instant at) {}

    private record Told(LocalDate day, int times) {}

    private final Devices devices;
    private final Supplier<HouseList> list;
    private final Supplier<Instant> now;
    private final Supplier<String> machineId;
    /** By who asks and the data of what they ask for. */
    private final Map<String, Asking> askings = new TreeMap<>();
    private final Map<String, Told> told = new TreeMap<>();
    private final SecureRandom random = new SecureRandom();

    Senses(Devices devices, Supplier<HouseList> list, Supplier<Instant> now, Supplier<String> machineId) {
        this.devices = devices;
        this.list = list;
        this.now = now;
        this.machineId = machineId;
    }

    static boolean isSense(String sort) { return sort != null && SORTS.contains(sort); } // settings that were written by hand may leave it out

    /** Whether private data of this name stands for a camera or a microphone. */
    static boolean isData(String name) { return name != null && name.matches(DATA + "[0-9a-f]{" + DIGITS + "}"); }

    static boolean isSeed(String seed) { return seed != null && seed.matches("[0-9a-f]{32}"); }

    /**
     * The name of the private data that stands for one. The house's list is copied to every machine and shows it, so it
     * says nothing by itself. But it is worked out from all that it stands for and from a number that only the machine
     * and the owner know, so that whoever is told both can see that they belong together: a machine that asks for a yes to
     * a camera of its own cannot name the data of another machine's.
     *
     * @param seed 32 hex digits, made when it is set up
     */
    static String data(String houseId, String machineId, String ownerId, String sort, String name, String seed) {
        var out = new ByteArrayOutputStream();
        try (var d = new DataOutputStream(out)) {
            for (var s : List.of("hermod", "thing", houseId, machineId, ownerId, sort, name, seed)) {
                var b = s.getBytes(StandardCharsets.UTF_8);
                d.writeInt(b.length); // each with its length, so that no two of them can be read as others
                d.write(b);
            }
            return DATA + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.toByteArray())).substring(0, DIGITS);
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What is particular to these two in the settings; the rest is checked as of every device ({@link Devices#check}). */
    static void check(Home.SharedDevice d, List<Home.SharedDevice> others) {
        if (!WHICH.matcher(d.which()).matches()) throw new IllegalArgumentException("a " + d.sort() + " is known by what it is, as root's helper says it when it is set up: hermod lend <machine> " + d.sort());
        if (!d.owner().matches("[0-9a-f]{64}")) throw new IllegalArgumentException("a camera or a microphone is somebody's own: say whose, with --whose");
        if (!isData(d.data()) || !isSeed(d.seed())) throw new IllegalArgumentException("what stands for that " + d.sort() + " in the house's list is not there; set it up anew");
        for (var o : others) {
            if (!o.sort().equals(d.sort())) continue;
            if (o.owner().equals(d.owner())) throw new IllegalArgumentException("one " + d.sort() + " for each person on a machine: theirs is " + o.name() + " here; stop that first");
            // It is one person's. Were it another's too, each of them would give what the other did not.
            if (o.which().equals(d.which())) throw new IllegalArgumentException("that " + d.sort() + " is lent already, under the name " + o.name() + "; stop that first");
        }
    }

    /**
     * Whether somebody may have it at this moment: it is theirs; or its owner themself, and nobody for them, gave
     * exactly this and to exactly them, whom the house's own key has let in under the name that the grant says and nobody
     * else under the same, to read, it is
     * open at this hour, and its time is not over. The house's list lets a
     * grant count for two minutes longer, because clocks differ; ten minutes in front of a camera are ten. A program that lives in somebody's account
     * may never, whatever it was given: it cannot be told from whatever else runs there.
     */
    static boolean mayUse(HouseList list, Home.SharedDevice d, String personId, Instant now) {
        var who = list.person(personId, now);
        if (!who.good() || isOfAnAccount(list, personId, now)) return false;
        if (personId.equals(d.owner())) return true;
        // Its owner read a name, and nobody reads an id. What somebody is called is a manager's to say, but for whom the
        // house's own key has let in: only of these is it certain who has a name, and only one of them may have it.
        if (!list.isConfirmedAlone(personId, now)) return false;
        var on = new Target.Data(d.data());
        return list.allowances(personId, new Thing.Data(new PrivateData(d.owner(), d.data())), Grant.READ, now).stream()
            .anyMatch(a -> a.open() && a.via() == null && a.grant().ownerId().equals(d.owner()) && a.grant().on().equals(on) && a.grant().who() instanceof Who.Person p && p.id().equals(personId)
                && list.records(now).stream().anyMatch(r -> r.id().equals(a.grantId()) && now.isBefore(r.signedAt().plusSeconds(r.validForSeconds()))));
    }

    /** Why somebody whom the house's own key has not let in is given no camera, and what is done about it. For its owner, and for whoever sets one up. */
    static String notConfirmed(Words w, String personId) {
        return "the house itself has not confirmed " + w.person(personId) + ", and a camera or a microphone is given to nobody else. At the computer with the key of the house: hermod confirm " + Names.DIGITS + personId.substring(0, 12);
    }

    /** Whether this is a program that lives in a person's account. One of the house has its record signed by the house's own key. */
    static boolean isOfAnAccount(HouseList list, String personId, Instant now) {
        var p = list.person(personId, now);
        return p.good() && !p.body().livesOn().isEmpty() && !p.record().signerId().equals(list.houseId());
    }

    private List<Home.SharedDevice> here() { return devices.settings().stream().filter(d -> isSense(d.sort())).toList(); }

    // ── at the door ──

    /**
     * What somebody asks of a camera or a microphone here: with {@code mine}, which of theirs there are; else, of the one
     * that they name, to have it, to give it back, or how it is.
     *
     * @throws IllegalArgumentException with {@link #NOT_YOURS} for everybody who may not have it, there or not
     */
    ObjectNode asked(String personId, String machineId, Map<String, String> params) throws IOException {
        if (params.containsKey("mine")) return LocalSocket.JSON.createObjectNode().set("senses", mine(personId, params.containsKey("seeds"), params.containsKey("who")));
        boolean open = params.containsKey("open");
        var asks = new TreeMap<>(params);
        if (open) {
            // What is wrong with what was asked is said before anything is looked for, and so says nothing of what is there.
            if (asks.getOrDefault("for", "").isBlank()) asks.put("for", Integer.toString(MINUTES));
            Devices.minutes(asks.get("for"));
            LoanKeys.read(asks.get("certificate"));
        }
        var l = list.get();
        Home.SharedDevice it = null;
        boolean may = false;
        for (var d : here()) { // each is looked at, whichever is asked for: a name that is here takes no longer than one that is not
            boolean theirs = mayUse(l, d, personId, now.get());
            if (d.name().equals(params.get("name"))) { it = d; may = theirs; }
        }
        // Whoever has it may give it back, and hear how it is, also in the moment in which they may no more.
        if (it != null && !may && !open) {
            var out = devices.lent().get(Devices.what(it));
            may = out != null && out.personId().equals(personId);
        }
        if (!may) {
            if (open) keep(l, it == null ? NOBODYS : it, personId, machineId);
            throw new IllegalArgumentException(NOT_YOURS);
        }
        try {
            return devices.asked(Devices.what(it), personId, machineId, asks).put("sort", it.sort());
        } catch (IOException wrong) { // what only its owner can change, only they are told: to anybody else it would say what kind of machine it is on
            if (personId.equals(it.owner()) && wrong.getCause() instanceof SenseCarrier.ForItsOwner why) throw new IllegalArgumentException(why.getMessage(), why);
            throw wrong;
        }
    }

    /**
     * What somebody has here, for them alone. Whoever carries the messages of the house can read the answer, so it holds
     * no more than was asked for.
     *
     * @param seeds with the number that a grant of it is checked by
     * @param who   with who has it now
     */
    ArrayNode mine(String personId, boolean seeds, boolean who) {
        var a = LocalSocket.JSON.createArrayNode();
        if (!list.get().person(personId, now.get()).good()) return a;
        var lent = devices.lent();
        for (var d : here()) {
            if (!d.owner().equals(personId)) continue;
            var x = a.addObject().put("name", d.name()).put("sort", d.sort()).put("data", d.data()).put("state", stateOf(d));
            if (seeds) x.put("seed", d.seed());
            var out = lent.get(Devices.what(d));
            if (who && out != null) x.put("person", out.personId()).put("machine", out.machineId()).put("until", out.until().toEpochMilli());
        }
        return a;
    }

    private String stateOf(Home.SharedDevice d) {
        var what = Devices.what(d);
        return devices.lent().containsKey(what) ? "in use" : devices.kept(what) || !devices.isFree(what) ? "not lent now" : "free";
    }

    // ── askings ──

    /**
     * Keep that somebody asks, for the owner of the device. The same is done for a name that is not here, for a program,
     * and where the owner wants to hear of nobody, up to the last step.
     */
    private synchronized void keep(HouseList l, Home.SharedDevice d, String personId, String machineId) {
        var who = l.person(personId, now.get());
        // A program has its proposal for this, and one in an account may not have it at all.
        boolean told = d != NOBODYS && !d.quiet() && who.good() && who.body().livesOn().isEmpty();
        tidy();
        var key = personId + " " + d.data();
        var today = l.today(now.get());
        var before = this.told.get(key);
        int times = before == null || !before.day().equals(today) ? 0 : before.times();
        // A number that says nothing of when, and that is not given again when the service has started anew: a page that was left open puts away what it showed, or nothing.
        int number = FIRST_ASKING + random.nextInt(900_000_000);
        var asking = new Asking(number, personId, machineId, d, now.get());
        if (!told || times >= ASKS_A_DAY || askings.containsKey(key)) return;
        this.told.put(key, new Told(today, times + 1));
        askings.put(key, asking);
    }

    /** What is too old, and what was asked of a device that is not here any more or is another by now. */
    private void tidy() {
        var here = here();
        askings.values().removeIf(a -> !now.get().isBefore(a.at().plus(ONCE)) || here.stream().noneMatch(d -> d.data().equals(a.device().data()) && !d.quiet()));
        var today = list.get().today(now.get());
        told.values().removeIf(t -> t.day().isBefore(today));
    }

    /**
     * Who asks for something of this person's here and waits for a yes. No word of it is for a person to read: the machine
     * at which they look checks it and says it in words of its own ({@code Operations.asking}).
     */
    synchronized List<ObjectNode> waitingFor(String ownerId) {
        var l = list.get();
        var all = new ArrayList<ObjectNode>();
        if (!l.person(ownerId, now.get()).good()) return all;
        tidy();
        for (var a : askings.values().stream().sorted(Comparator.comparing(Asking::at)).toList()) {
            var d = a.device();
            if (!d.owner().equals(ownerId) || !l.person(a.personId(), now.get()).good() || mayUse(l, d, a.personId(), now.get())) continue; // and who may by now waits for nothing
            var x = LocalSocket.JSON.createObjectNode().put("number", a.number()).put("asking", true).put("person", a.personId()).put("from", a.machineId()).put("at", a.at().toEpochMilli());
            // With its seed: the apps of phones hand on what comes with an asking, and ask nothing more for it.
            x.putObject("args").put("what", d.data()).put("called", d.name()).put("sort", d.sort()).put("seed", d.seed());
            all.add(x);
        }
        return all;
    }

    static boolean isAsking(String number) { return number.matches("[0-9]{7,9}") && Integer.parseInt(number) >= FIRST_ASKING; }

    /** Its owner has answered it, or looks at it no more. Whoever asked is told nothing. */
    synchronized void putAway(String ownerId, String number) {
        if (!askings.values().removeIf(a -> a.device().owner().equals(ownerId) && Integer.toString(a.number()).equals(number))) throw new IllegalArgumentException("there is no proposal " + number);
    }

    /** What whoever is given it does: "see through" a camera, "hear through" a microphone. */
    static String verb(String sort) { return sort.equals("camera") ? "see through" : "hear through"; }
}
