package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Limit;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;
import org.wyrdsekai.hermod.Window;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** The house list in plain sentences, and the names that people type. */
final class Words {

    private final HouseList list;
    private final Instant now;
    /** The offers that this machine has heard, for the devices that machines lend; asked only when one is named. */
    private final java.util.function.Supplier<List<org.wyrdsekai.hermod.OfferTable.Listed>> heard;

    /** A camera or a microphone, as its machine told it to whose it is. */
    record Sense(String machineId, String sort, String name, boolean gone) {}

    /** Whoever reads this, where a word of their own cameras and microphones may be in it; else empty. */
    private final String reader;
    /** And what of theirs there is, by the name of its private data. */
    private final Map<String, Sense> senses;

    Words(HouseList list, Instant now) { this(list, now, List::of); }

    Words(HouseList list, Instant now, java.util.function.Supplier<List<org.wyrdsekai.hermod.OfferTable.Listed>> heard) { this(list, now, heard, "", Map.of()); }

    private Words(HouseList list, Instant now, java.util.function.Supplier<List<org.wyrdsekai.hermod.OfferTable.Listed>> heard, String reader, Map<String, Sense> senses) {
        this.list = list;
        this.now = now;
        this.heard = heard;
        this.reader = reader;
        this.senses = Map.copyOf(senses);
    }

    /** The same, for the owner of these: what they gave of them is said to them by its name, and to nobody else. */
    Words to(String reader, Map<String, Sense> senses) { return new Words(list, now, heard, reader, senses); }

    private static RecordBody body(HouseRecord r) { return RecordBody.read(r.type(), r.body()).orElse(null); }

    /** Every person who counts, by id. */
    Map<String, String> people() {
        return list.records(now).stream().filter(r -> r.type().equals(RecordBody.PERSON)).map(HouseRecord::id).distinct()
            .filter(id -> list.person(id, now).good()).collect(Collectors.toMap(id -> id, id -> list.person(id, now).body().name(), (a, b) -> a, java.util.TreeMap::new));
    }

    /** The groups of the house that somebody is in or that a grant names. */
    List<String> groups() {
        return list.records(now).stream().map(Words::body).map(b -> switch (b) {
            case RecordBody.Membership m -> m.group();
            case Grant g when g.who() instanceof Who.Group w -> w.name();
            case null, default -> null;
        }).filter(g -> g != null && g.ownerId().equals(list.houseId())).map(GroupName::name).distinct().sorted().toList();
    }

    String person(String id) {
        if (id.equals(list.houseId())) return "the house";
        var p = list.person(id, now);
        return p.good() ? Names.plain(p.body().name()) : "somebody who is not in the house (" + Names.DIGITS + id.substring(0, 8) + ")";
    }

    /** What the house's list calls somebody, letter by letter, as it is signed and compared; {@link #person} is how it is shown. */
    String nameOf(String id) { return list.person(id, now).body().name(); }

    /** What somebody calls a phone of theirs, told by the first digits of its key; the digits, if the house knows it no more. */
    String phone(String personId, String digits) {
        for (var r : list.records(now)) {
            if (r.inNameOf().equals(personId) && body(r) instanceof RecordBody.OwnKey k && org.wyrdsekai.hermod.Keys.idOf(k.key()).startsWith(digits) && list.problemWith(r, now).isEmpty()) return "'" + k.name() + "'";
        }
        return digits.substring(0, Math.min(8, digits.length()));
    }

    String machine(String id) {
        var m = list.machine(id, now);
        return m.good() ? Names.plain(m.body().name()) : "a machine that is not in the house (" + id.substring(0, 8) + ")";
    }

    /**
     * The one person who is meant: by their name, or by the first digits of their id, written {@code id:3fa92c01}. Digits
     * alone are only a name: somebody can be called what another's id begins with.
     */
    String personId(String typed) {
        var all = people();
        var digits = Names.digits(typed);
        var found = all.entrySet().stream().filter(e -> Names.isMeant(typed, e.getKey(), e.getValue())).map(Map.Entry::getKey).toList();
        if (found.size() == 1) return found.get(0);
        if (found.size() > 1) throw new IllegalArgumentException("there are " + found.size() + (digits.isEmpty() ? " of the name '" + Names.plain(typed) + "'; say which by the first digits: " : " whose digits begin so; say more of them: ")
            + found.stream().map(i -> Names.DIGITS + i.substring(0, Math.max(8, Math.min(64, digits.length() + 4)))).collect(Collectors.joining(", ")));
        throw new IllegalArgumentException("there is no person '" + Names.plain(typed) + "' in the house" + (typed.matches("[0-9a-fA-F]{6,64}") ? "; the digits of somebody are written " + Names.DIGITS + typed.toLowerCase(Locale.ROOT) : ""));
    }

    String machineId(String typed) {
        return one(list.machines(now).stream().collect(Collectors.toMap(m -> m.record().id(), m -> m.body().name())), typed, "machine");
    }

    private static String one(Map<String, String> all, String typed, String what) {
        var found = all.entrySet().stream().filter(e -> e.getValue().equalsIgnoreCase(typed)).map(Map.Entry::getKey).toList();
        if (found.isEmpty() && typed.matches("[0-9a-f]{6,64}")) found = all.keySet().stream().filter(id -> id.startsWith(typed)).toList();
        if (found.isEmpty()) throw new IllegalArgumentException("there is no " + what + " '" + typed + "' in the house");
        if (found.size() > 1) throw new IllegalArgumentException("there are " + found.size() + " of the name '" + typed + "'; say which by the first digits: " + found.stream().map(i -> i.substring(0, 8)).collect(Collectors.joining(", ")));
        return found.get(0);
    }

    /** A person, a group of the house, or everyone. */
    Who who(String typed) {
        if (typed.equals("everyone")) return new Who.Everyone();
        boolean group = groups().contains(typed);
        boolean person = people().values().stream().anyMatch(typed::equalsIgnoreCase);
        if (group && person) throw new IllegalArgumentException("'" + typed + "' is a person and a group; say group:" + typed + " or person:" + typed);
        if (typed.startsWith("group:") || group) return new Who.Group(new GroupName(list.houseId(), typed.replaceFirst("^group:", "")));
        var id = personId(typed.replaceFirst("^person:", ""));
        if (!org.wyrdsekai.hermod.NameKey.isName(nameOf(id))) throw new IllegalArgumentException("'" + person(id) + "' is no name with a letter or a digit in it, and what is given to somebody says by name whom it is for. They need another first: hermod rename " + Names.DIGITS + id.substring(0, 12) + " <name>");
        return new Who.Person(id, nameOf(id));
    }

    /** The program of the house that goes by this name, as the house's list has it: with the machine that it lives on. */
    java.util.Optional<RecordBody.Person> houseProgram(String name) {
        return list.records(now).stream().filter(r -> r.type().equals(RecordBody.PERSON) && list.person(r.id(), now).good()).map(r -> list.person(r.id(), now).body())
            .filter(p -> !p.livesOn().isEmpty() && p.name().equalsIgnoreCase(name)).findFirst();
    }

    /**
     * {@code everything}, {@code models}, {@code cards}, a machine, or {@code machine/cards}; {@code list} for the house's
     * own list; {@code machine/reader} for a device that it lends.
     */
    Target target(String typed) {
        var kinds = Map.of("models", "model", "cards", "card", "storage", "storage", "services", "service");
        if (typed.equals("everything")) return new Target.Everything();
        if (typed.equals("list")) return new Target.People(); // to read it: who is in the house, and who may what
        // To talk with a program of the house, wherever it lives.
        if (typed.startsWith("program:")) {
            var name = typed.substring(8);
            var known = houseProgram(name).orElseThrow(() -> new IllegalArgumentException("there is no program '" + name + "' in the house"));
            return new Target.Offers(Offer.SERVICE, Serving.what(known.name()), "", "");
        }
        // That a machine brings itself up to date and starts again when asked: of every machine that was told to, or of one.
        if (typed.equals(UpkeepWork.WHAT)) return new Target.Offers(Offer.SERVICE, UpkeepWork.WHAT, "", "");
        if (kinds.containsKey(typed)) return Target.Offers.ofKind(kinds.get(typed));
        if (typed.equals("rooms")) return new Target.Offers(Offer.SERVICE, RoomWork.WHAT, "", "");
        var p = typed.split("/", 2);
        if (p.length == 2 && p[1].equals("rooms")) return new Target.Offers(Offer.SERVICE, RoomWork.WHAT, machineId(p[0]), "");
        // What a machine can be asked about itself: how it is, "mine" and giving back, what is kept on it, waking another from there.
        if (p.length == 2 && p[1].equals("hand")) return new Target.Offers(Offer.SERVICE, Hand.WHAT, machineId(p[0]), "");
        if (p.length == 2 && p[1].equals(UpkeepWork.WHAT)) return new Target.Offers(Offer.SERVICE, UpkeepWork.WHAT, machineId(p[0]), "");
        var kind = p.length == 2 ? kinds.get(p[1]) : "";
        if (kind == null) return device(machineId(p[0]), p[1]);
        return new Target.Offers(kind, "", machineId(p[0]), "");
    }

    /**
     * A device of a machine, by the name that it is lent under: the grant names the machine, the sort and the name. Only
     * one that this machine has heard it lend, so that nobody gives what is not there. What is lent later under the same
     * name and sort on that machine is opened by the same grant: it is the same offer.
     */
    static final String NOT_HEARD = " is not heard to lend a device called ";
    /** What whoever gives something of a machine is told while that machine is not heard: also for the seconds in which it starts again after it was told to lend something. */
    static final String NOT_HEARD_NOW = " is not heard now, so it cannot be asked what is called ";

    private Target device(String machineId, String name) {
        if (!Devices.isName(name)) throw new IllegalArgumentException("after the machine comes models, cards, storage, rooms, hand, upkeep, services, or the name of a device that it lends");
        var found = heard.get().stream().filter(l -> l.machineId().equals(machineId) && l.offer().kind().equals(Offer.SERVICE) && Devices.isOfTheHouse(l.offer().what()) && Devices.nameOf(l.offer().what()).equals(name)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException(machine(machineId) + NOT_HEARD + "'" + name + "'"));
        return new Target.Offers(Offer.SERVICE, found.offer().what(), machineId, "");
    }

    /** The house's own ways, that everybody has: a way in for a phone, and what is one's own. Nobody needs to read of them each time. */
    static boolean isPlumbing(String kind, String what) { return kind.equals(Offer.SERVICE) && List.of(PageWork.WHAT, OwnWork.WHAT).contains(what); }

    private static boolean isPlumbing(Grant g) { return g.on() instanceof Target.Offers o && isPlumbing(o.kind(), o.what()); }

    // ── sentences ──

    /** What a grant says, without whom it is for: "may use desk's cards on Saturdays, 18:00 to 23:00, until 3 January". */
    String says(HouseRecord r) {
        var g = (Grant) body(r);
        boolean phone = g.on() instanceof Target.Data d && d.name().startsWith("phone-"); // a model is asked, and not read
        if (g.on() instanceof Target.Offers o && o.kind().equals(Offer.SERVICE) && o.what().startsWith("program ") && g.may().equals(List.of(Grant.USE)) && g.when().isEmpty() && g.limits().isEmpty()) {
            return "may talk with " + o.what().substring(8) + ", a program of the house, until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
        }
        if (g.on() instanceof Target.Offers o && o.kind().equals(Offer.SERVICE) && o.what().equals(UpkeepWork.WHAT) && g.may().equals(List.of(Grant.USE)) && g.limits().isEmpty()) {
            return "may have " + (o.machineId().isEmpty() ? "any machine of the house that was told to" : machine(o.machineId())) + " bring itself up to date and start again"
                + (g.when().isEmpty() ? "" : ", " + g.when().stream().map(Words::hours).collect(Collectors.joining(" and "))) + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
        }
        if (g.on() instanceof Target.Data d && d.name().equals(Told.DATA) && g.may().equals(List.of(Grant.WRITE))) {
            var often = g.limits().stream().filter(l -> l.unit().equals(Limit.TIMES_A_DAY)).findFirst().map(l -> l.amount() == 1 ? ", once a day" : ", " + l.amount() + " times a day").orElse("");
            return "may tell " + person(g.ownerId()) + " things and ask them questions" + often + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
        }
        if (g.on() instanceof Target.Data d && Senses.isData(d.name()) && !g.may().contains(Grant.MANAGE)) {
            // What it is, its owner is told and nobody else: the house's list is on every machine, and shows to anybody who asks what was given.
            var it = g.ownerId().equals(reader) ? senses.get(d.name()) : null;
            return (it != null && g.may().equals(List.of(Grant.READ)) ? "may " + Senses.verb(it.sort()) + " your " + it.sort() + " " + it.name() + " of " + machine(it.machineId()) + (it.gone() ? " (which is lent there no more)" : "")
                : "may " + String.join(" and ", g.may()) + " something of " + person(g.ownerId()) + "'s own" + (g.ownerId().equals(reader) ? " (a camera or a microphone; its machine is not heard now, or has it no more)" : ""))
                + (g.when().isEmpty() ? "" : ", " + g.when().stream().map(Words::hours).collect(Collectors.joining(" and "))) + (g.start().isAfter(now.plusSeconds(60)) ? ", from " + day(g.start()) : "")
                + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
        }
        // What is on a stick is read or written, and a grant of the use of it is for reading: whoever signs it reads which.
        if (g.on() instanceof Target.Offers o && o.kind().equals(Offer.SERVICE) && Devices.isDevice(o.what()) && Devices.sortOf(o.what()).equals("storage") && g.may().contains(Grant.USE) && g.limits().isEmpty()) {
            return "may " + (g.may().contains(Grant.WRITE) ? "read what is on, and copy to, " : "read what is on ") + on(g) + (g.when().isEmpty() ? "" : ", " + g.when().stream().map(Words::hours).collect(Collectors.joining(" and ")))
                + (g.start().isAfter(now.plusSeconds(60)) ? ", from " + day(g.start()) : "") + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
        }
        if (g.on() instanceof Target.People && g.may().equals(List.of(Grant.READ))) return "may read the house's list: who is in the house, and who may what, until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
        var s = new StringBuilder("may ").append(g.may().contains(Grant.MANAGE) ? "give others the use of " : phone ? "ask the model on " : String.join(" and ", g.may()) + " ").append(on(g));
        if (!g.when().isEmpty()) s.append(", ").append(g.when().stream().map(Words::hours).collect(Collectors.joining(" and ")));
        if (!g.limits().isEmpty()) s.append(", ").append(g.limits().stream().map(Words::limit).collect(Collectors.joining(" and "))).append(g.together() ? " for all of them together" : g.who() instanceof Who.Person ? "" : " each");
        if (g.holds()) s.append(", and it is kept free for them");
        if (g.start().isAfter(now.plusSeconds(60))) s.append(", from ").append(day(g.start()));
        return s.append(", until ").append(day(r.signedAt().plusSeconds(r.validForSeconds()))).toString();
    }

    String whom(Who w) {
        return switch (w) {
            case Who.Person p -> person(p.id());
            case Who.Everyone e -> "everyone";
            case Who.Group g -> "whoever is in " + g.name().name();
        };
    }

    private String on(Grant g) {
        var whose = g.ownerId().equals(list.houseId()) ? "the house" : person(g.ownerId());
        return switch (g.on()) {
            case Target.Everything e -> "everything of " + whose;
            case Target.People p -> "a place in the house";
            case Target.Members m -> "a place in " + m.name();
            case Target.Data d -> Senses.isData(d.name()) ? "something of " + person(g.ownerId()) + "'s own" : person(g.ownerId()) + "'s " + (d.name().isEmpty() ? "private data" : d.name().startsWith("folder-") ? "folder " + d.name().substring(7) : d.name().startsWith("phone-") ? "phone " + phone(g.ownerId(), d.name().substring(6)) : d.name());
            case Target.Offers o -> {
                boolean room = o.kind().equals(Offer.SERVICE) && o.what().equals(RoomWork.WHAT);
                if (o.kind().equals(Offer.SERVICE) && o.what().equals(Hand.WHAT) && !o.machineId().isEmpty()) yield machine(o.machineId()) + "'s hand";
                if (o.kind().equals(Offer.SERVICE) && o.what().startsWith("program ")) yield "the program " + o.what().substring(8);
                if (o.kind().equals(Offer.SERVICE) && Devices.isDevice(o.what())) {
                    var kind = Devices.kind(Devices.sortOf(o.what())); // a camera is never given as if it were anything else
                    yield (o.machineId().isEmpty() ? "any device called " + Devices.nameOf(o.what()) + (whose.equals("the house") ? " of the house" : " of " + whose) : machine(o.machineId()) + "'s " + Devices.nameOf(o.what())) + ", " + kind;
                }
                var kind = room ? "rooms" : o.kind().isEmpty() ? "everything" : o.kind().equals("storage") ? "storage" : o.kind() + "s";
                var what = room || o.what().isEmpty() ? "" : " '" + o.what() + "'";
                yield !o.machineId().isEmpty() ? (o.kind().isEmpty() ? "all that " + machine(o.machineId()) + " lends" : machine(o.machineId()) + "'s " + kind + what) : (o.kind().isEmpty() ? "all that is lent" : "any " + kind.replaceFirst("s$", "") + what) + (whose.equals("the house") ? " of the house" : " of " + whose);
            }
        };
    }

    private static String limit(Limit l) {
        return switch (l.unit()) {
            case Limit.TOKENS_A_DAY -> String.format(Locale.ROOT, "%,d tokens a day", l.amount());
            case Limit.AT_ONCE -> l.amount() + " at once";
            case Limit.BYTES -> (l.amount() >= 10_000_000_000_000L ? l.amount() / 1_000_000_000_000L + " TB" : l.amount() / 1_000_000_000L + " GB") + " kept there";
            default -> l.amount() + " " + l.unit().replace('-', ' ');
        };
    }

    static String hours(Window w) {
        var names = List.of("Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays");
        var days = w.days().size() == 7 ? "every day" : "on " + w.days().stream().sorted().map(d -> names.get(d.getValue() - 1)).collect(Collectors.joining(", "));
        return days + (w.from() == null ? "" : ", " + w.from() + " to " + w.until());
    }

    String day(Instant t) {
        ZoneId zone = list.house(now).good() ? list.house(now).body().zone() : ZoneOffset.UTC;
        boolean soon = Duration.between(now, t).compareTo(Duration.ofDays(2)) < 0;
        return DateTimeFormatter.ofPattern(soon ? "EEEE HH:mm" : "d MMMM yyyy", Locale.ENGLISH).format(t.atZone(zone));
    }

    /** One record in a sentence. */
    String sentence(HouseRecord r) {
        return switch (body(r)) {
            case Grant g -> capital(whom(g.who())) + " " + says(r) + but(r, g);
            case RecordBody.Membership m -> person(m.personId()) + " is in " + m.group().name() + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds())) + otherwise(r, m.personId(), m.called());
            case RecordBody.Person p -> Names.plain(p.name()) + " is in the house, until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
            case RecordBody.Machine m -> m.name() + " is a machine of " + person(m.ownerId()) + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
            case RecordBody.OwnKey k -> person(r.inNameOf()) + " has a key on " + Names.plain(k.name()) + ", until " + day(r.signedAt().plusSeconds(r.validForSeconds()));
            case null, default -> "a record of type " + r.type();
        };
    }

    /** That something was given to somebody under another name than theirs now, and so counts no more; empty where it is as it should be. */
    private String otherwise(HouseRecord r, String id, String called) {
        return list.isForAnotherName(r, now) ? ". But it was given to '" + Names.plain(called) + "', and the house calls them " + person(id) + " now: it counts no more. If you mean them, give it anew" : "";
    }

    /**
     * Why a grant opens nothing though nobody took it back. Of a camera or a microphone that is said only to its owner:
     * nothing else has these rules, and the words would tell anybody else what was given.
     */
    private String but(HouseRecord r, Grant g) {
        if (!(g.who() instanceof Who.Person p) || !list.person(p.id(), now).good()) return "";
        var other = otherwise(r, p.id(), p.called());
        if (!other.isEmpty()) return other;
        if (!g.ownerId().equals(reader) || !(g.on() instanceof Target.Data d) || !Senses.isData(d.name()) || !g.may().equals(List.of(Grant.READ))) return "";
        if (!list.confirmed(p.id(), now).good()) return ". But it opens nothing yet: " + Senses.notConfirmed(this, p.id());
        return list.isConfirmedAlone(p.id(), now) ? "" : ". But the house has confirmed two of that name, so it opens nothing until one of them is called otherwise: hermod rename";
    }

    static String capital(String s) { return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1); }

    /** A line and the short id by which somebody can take it back. */
    record Line(String id, String text) {}

    /** Everything that a person may do, each with the grant it comes from. */
    List<Line> can(String personId) {
        var out = new ArrayList<Line>();
        if (!list.person(personId, now).good()) return out; // what they were given waits for them, and they may nothing
        for (var r : list.records(now)) {
            if (!(body(r) instanceof Grant g) || isPlumbing(g) || !list.problemWith(r, now).isEmpty() && !list.isForAnotherName(r, now)) continue;
            var name = person(personId);
            switch (g.who()) {
                case Who.Person p when p.id().equals(personId) -> out.add(new Line(r.id(), name + " " + says(r) + but(r, g)));
                case Who.Everyone e -> out.add(new Line(r.id(), name + " " + says(r) + ", because everyone may"));
                case Who.Group w when list.isMember(personId, w.name(), now) -> out.add(new Line(r.id(), name + " " + says(r) + ", because " + name + " is in " + w.name().name()));
                default -> { }
            }
        }
        return out;
    }

    /** What somebody gave others and can take back: grants of theirs, and places in groups. */
    List<Line> gave(String personId) {
        return list.records(now).stream().filter(r -> r.inNameOf().equals(personId) && (body(r) instanceof Grant || body(r) instanceof RecordBody.Membership) && (list.problemWith(r, now).isEmpty() || list.isForAnotherName(r, now)))
            .map(r -> new Line(r.id(), sentence(r))).toList();
    }

    /** Everything that lets somebody use what a machine lends. */
    List<Line> whoMayUse(String machineId) {
        var owner = list.machine(machineId, now).body().ownerId();
        return list.records(now).stream().filter(r -> body(r) instanceof Grant g && g.ownerId().equals(owner) && !isPlumbing(g) && (list.problemWith(r, now).isEmpty() || list.isForAnotherName(r, now))
            && switch (g.on()) { case Target.Everything e -> true; case Target.Offers o -> o.machineId().isEmpty() || o.machineId().equals(machineId); default -> false; })
            .map(r -> new Line(r.id(), sentence(r))).toList();
    }
}
