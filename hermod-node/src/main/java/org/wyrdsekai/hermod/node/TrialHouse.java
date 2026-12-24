package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * A house to try things with: a directory for each machine, every one of them approved, and one owner with a key on
 * each, who may use everything. It lasts a week. The keys of the house and of the owner sign all of it and are then
 * forgotten, so nothing can be added or revoked: make another. Not for machines you rely on.
 */
final class TrialHouse {

    private static final Duration LASTS = Duration.ofDays(7);

    private TrialHouse() {}

    static void create(Path dir, List<String> machines, Instant now) throws IOException {
        if (machines.isEmpty()) throw new IOException("name at least one machine");
        for (var name : machines) {
            if (!name.matches("[A-Za-z0-9_-]+")) throw new IOException("'" + name + "' will not do as the name of a directory");
            if (Files.exists(dir.resolve(name))) throw new IOException(dir.resolve(name) + " is there already");
        }
        var house = SigningKey.generate();
        var list = new HouseList(house.publicKey());
        add(list, new RecordBody.House(house.publicKey(), "trial", ZoneId.systemDefault()), house, now);
        var owner = SigningKey.generate();
        add(list, new RecordBody.Person(owner.publicKey(), "owner"), house, now);
        add(list, RecordBody.Grant.of(house.id(), new Who.Person(owner.id(), "owner"), new Target.Everything(), now, RecordBody.Grant.USE), house, now);
        for (var name : machines) {
            var files = new MachineDirectory(dir.resolve(name));
            var key = files.machineKey();
            add(list, new RecordBody.Machine(key.publicKey(), "", name, house.id(), true, true, false, List.of(Offer.MODEL), List.of()), house, now);
            add(list, RecordBody.OwnKey.of(KeyFile.create(files.personKeyFile()), owner.id(), name), owner, now);
        }
        for (var name : machines) new MachineDirectory(dir.resolve(name)).keep(house.publicKey(), list.records(now));
    }

    private static void add(HouseList list, RecordBody body, SigningKey signer, Instant now) throws IOException {
        HouseRecord r = list.next(body, signer, LASTS, now);
        var added = list.add(r, now);
        if (added.outcome() != HouseList.Outcome.KEPT) throw new IOException("the list refused a " + r.type() + " record: " + added.reason());
    }
}
