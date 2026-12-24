package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.OwnKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Lines of the house's list, whole and with their signatures, for a phone that will not take this machine's word for whom
 * a name stands for, or for what somebody gave. A phone has no copy of the list. One thing is asked for at a time, by
 * somebody who can say which: a person by the name that they go by, or by their whole id, written {@code id:} and its digits; a machine likewise; what this
 * phone's person gave by its first digits; and the places in a group that they gave somebody; and whom
 * the house itself has confirmed by a name. With a person come the
 * lines that theirs rests on, down to the house's own: one way in which it does, and not all that there are.
 */
final class ShownToAPhone {

    private ShownToAPhone() {}

    /**
     * @param me      whose phone asks
     * @param scanned whether that person's phone scanned a picture for confirming by which the house asked for this name
     */
    static JsonNode records(HouseList list, Words words, Instant now, String me, Map<String, String> asked, java.util.function.BiPredicate<String, String> scanned) {
        var all = new ArrayList<HouseRecord>();
        all.add(list.house(now).record());
        if (asked.containsKey("group")) {
            var group = new GroupName(list.houseId(), asked.get("group"));
            var who = personId(words, asked.getOrDefault("person", ""));
            list.records(now).stream().filter(r -> r.inNameOf().equals(me) && list.problemWith(r, now).isEmpty() && isPlace(r, group, who)).forEach(all::add);
        } else if (asked.containsKey("person")) {
            var p = list.person(personId(words, asked.get("person")), now).record();
            all.add(p);
            if (!p.signerId().equals(list.houseId())) all.addAll(letIn(list, now, p));
        } else if (asked.containsKey("confirmed")) { // so that a phone finds out where the house confirmed another key by its person's name
            var name = asked.get("confirmed");
            if (!org.wyrdsekai.hermod.NameKey.same(name, words.nameOf(me)) && !scanned.test(me, name)) throw new IllegalArgumentException("that is told to whoever is called so, and to a phone by which the house asked for that name");
            for (var id : list.confirmedAs(name, now)) if (list.confirmed(id, now).body().livesOn().isEmpty()) all.add(list.confirmed(id, now).record());
        } else if (asked.containsKey("machine")) {
            var meant = asked.get("machine");
            all.add(list.machines(now).stream().filter(m -> m.record().id().equals(meant) || m.body().name().equalsIgnoreCase(meant)).findFirst().orElseThrow(() -> new IllegalArgumentException("there is no machine '" + meant + "' in the house")).record());
        } else {
            var typed = asked.getOrDefault("gave", "");
            var found = words.gave(me).stream().filter(l -> typed.length() >= 6 && l.id().startsWith(typed)).toList();
            if (found.size() != 1) throw new IllegalArgumentException("that is nothing that you gave, or it has ended");
            list.records(now).stream().filter(r -> r.id().equals(found.get(0).id())).forEach(all::add);
        }
        var o = LocalSocket.JSON.createObjectNode();
        var a = o.putArray("records");
        var b64 = Base64.getEncoder();
        for (var r : all) a.addObject().put("signed", b64.encodeToString(r.signedBytes())).put("signature", b64.encodeToString(r.signature()));
        return o;
    }

    /** By a name, or by all the digits of an id. Not by some of them: those would tell whose they are to whoever tries. */
    private static String personId(Words words, String meant) {
        if (meant.strip().toLowerCase(java.util.Locale.ROOT).startsWith(Names.DIGITS) && Names.digits(meant).length() != 64) throw new IllegalArgumentException("there is no person '" + Names.plain(meant) + "' in the house");
        return words.personId(meant);
    }

    /** What its signer read them to be called is not looked at here: where that is not their name now, the list says so of the record. */
    private static boolean isPlace(HouseRecord r, GroupName group, String personId) {
        return RecordBody.read(r.type(), r.body()).orElse(null) instanceof Membership m && m.group().equals(group) && m.personId().equals(personId);
    }

    /**
     * By what somebody could let this person in: that they are in the house, the key that they signed with, and that the
     * house gave them this, or gave it to a group and put them in it. Of several such ways the first that was there in
     * time and allows as much; empty where none is, and then the phone believes nothing.
     */
    private static List<HouseRecord> letIn(HouseList list, Instant now, HouseRecord p) {
        var manager = p.inNameOf();
        var in = list.person(manager, now);
        if (!in.good()) return List.of();
        var way = new ArrayList<>(List.of(in.record()));
        var before = list.records(now).stream().filter(r -> !r.since().isAfter(p.signedAt()) && list.problemWith(r, now).isEmpty()).toList();
        if (!p.signerId().equals(manager)) before.stream().filter(r -> r.inNameOf().equals(manager) && RecordBody.read(r.type(), r.body()).orElse(null) instanceof OwnKey k && Keys.idOf(k.key()).equals(p.signerId())).findFirst().ifPresent(way::add);
        for (var r : before) {
            if (!(RecordBody.read(r.type(), r.body()).orElse(null) instanceof Grant g) || !r.signerId().equals(list.houseId()) || !g.may().equals(List.of(Grant.MANAGE)) || !(g.on() instanceof Target.People || g.on() instanceof Target.Everything)
                || g.start().isAfter(p.signedAt()) || !g.longest().isZero() && p.validForSeconds() > g.longest().toSeconds()) continue;
            if (g.who() instanceof Who.Person w && w.id().equals(manager)) { way.add(r); return way; }
            if (!(g.who() instanceof Who.Group w)) continue;
            var place = before.stream().filter(m -> m.signerId().equals(list.houseId()) && isPlace(m, w.name(), manager)).findFirst();
            if (place.isPresent()) { way.add(r); way.add(place.get()); return way; }
        }
        return way;
    }
}
