package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.Protocol;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * The first records of a house: itself, its owner, the machine it was made on, and the groups it starts with. After that
 * daily life is putting people in groups.
 */
final class NewHouse {

    static final Duration LASTS = Duration.ofDays(365);
    /** Use everything of the house. */
    static final String OWNERS = "owners";
    /** Manage everything of the house: let people in, lend, take back what they gave. */
    static final String ADMINS = "admins";
    /** Use every model, up to an amount a day each. */
    static final String HOUSEHOLD = "household";
    static final long TOKENS_A_DAY = 200_000;

    private NewHouse() {}

    /**
     * Make it.
     *
     * @param secret    the owner's secret
     * @param name      what the house is called
     * @param zone      its time zone
     * @param ownerName what the owner is called
     * @param ownerHere the owner's key on this machine
     * @param machine   this machine
     * @param now       the current time
     * @return the house list
     * @throws IOException if the list does not take one of them
     */
    static HouseList make(OwnerSecret secret, String name, ZoneId zone, String ownerName, SigningKey ownerHere, RecordBody.Machine machine, Instant now) throws IOException {
        var house = secret.houseKey();
        var owner = secret.personKey();
        var list = new HouseList(house.publicKey());
        add(list, new RecordBody.House(house.publicKey(), name, zone), house, now);
        add(list, machine, house, now);
        add(list, new RecordBody.Person(owner.publicKey(), ownerName), house, now);
        add(list, RecordBody.OwnKey.of(ownerHere, owner.id(), machine.name()), owner, now);
        add(list, Grant.of(house.id(), group(house, OWNERS), new Target.Everything(), now, Grant.USE).withNotice(Protocol.USUAL_NOTICE), house, now);
        add(list, Grant.of(house.id(), group(house, ADMINS), new Target.Everything(), now, Grant.MANAGE), house, now);
        add(list, Grant.of(house.id(), group(house, HOUSEHOLD), Target.Offers.ofKind(Offer.MODEL), now, Grant.USE).limited("tokens-a-day " + TOKENS_A_DAY).withNotice(Protocol.USUAL_NOTICE), house, now);
        // The way in for a phone, and what is one's own anyhow. Whoever asks is told nothing of anybody else.
        for (var own : List.of(PageWork.WHAT, OwnWork.WHAT)) add(list, Grant.of(house.id(), new Who.Everyone(), new Target.Offers(Offer.SERVICE, own, "", ""), now, Grant.USE), house, now);
        // An admin too, so that the house key and its passphrase can stay away for all but machines and admins.
        for (var g : List.of(OWNERS, ADMINS)) add(list, new Membership(new GroupName(house.id(), g), owner.id(), ownerName), house, now);
        return list;
    }

    private static Who group(SigningKey house, String name) { return new Who.Group(new GroupName(house.id(), name)); }

    private static void add(HouseList list, RecordBody body, SigningKey signer, Instant now) throws IOException {
        var r = list.next(body, signer, LASTS, now);
        var added = list.add(r, now);
        if (added.outcome() != HouseList.Outcome.KEPT) throw new IOException("the list refused a " + r.type() + " record: " + added.reason());
    }
}
