package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.exc.InvalidDefinitionException;
import org.wyrdsekai.hermod.nats.RecordWire;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * Whether this hermod can read what the one before it keeps on this machine. An install asks a newer hermod this before it
 * stops the older one. It reads and changes nothing, takes no lock, and makes nothing that is not there, for the older one
 * is at work.
 *
 * <p>Two things are asked, and they are not the same. <b>What the service cannot start without</b> has to be read, whatever
 * is the matter with it: the settings, the house, the machine's two keys, the ids of its offers, and what somebody said is
 * theirs. {@link Program#open} fails on each of them. <b>Everything else</b> the service lives with when it is broken, today
 * as well: it says so in its log and goes on without rooms, without folders, or with a door log that begins anew. A file
 * like that must not keep every newer hermod, with its mended faults, from the machine. But where it is the <i>program</i>
 * that lacks the kind, as a native one does that was not told of it, that is refused for them too.</p>
 *
 * <p>What it says is which part, and what sort of fault. Never what stands in it: a parser quotes what it could not read.</p>
 */
final class KeptHere {

    private KeptHere() {}

    interface Reads { void read() throws Exception; }

    /** @throws IOException with what keeps the service from starting here */
    static void read(Home home, Instant now) throws IOException {
        var files = home.machine();
        var dir = files.dir();
        boolean house = files.hasHouse(); // without one the service only waits to be given one, and reads none of this
        part("the settings", house, () -> LocalSocket.JSON.writeValueAsBytes(home.settings()));
        part("the house", house, () -> { if (house) RecordWire.encode(files.houseList(now).records(now)); });
        part("the key of this machine", house, () -> { if (Files.exists(dir.resolve("machine-key.json"))) KeyFile.load(dir.resolve("machine-key.json")); });
        part("its key for the message server", house, () -> { if (Files.exists(dir.resolve("nats-key"))) files.natsKey(); });
        part("the ids of what it offers", house, () -> { if (Files.exists(dir.resolve("offers.json"))) LocalSocket.JSON.readTree(Files.readAllBytes(dir.resolve("offers.json"))); });
        part("what somebody said is theirs", house, () -> { home.mine(); home.forLoans(); });

        part("what its door wrote down", false, () -> FileLedger.readable(dir.resolve("door.log")));
        part("the rooms", false, () -> known(home.state().resolve("rooms.json"), Rooms.Known.class));
        part("the folders of people's devices", false, () -> known(home.state().resolve("folders").resolve("known.json"), Folders.Known.class));
        part("the certificate of its message server", false, () -> ServerCertificate.readable(home.state().resolve("carrier")));
    }

    private static void known(Path file, Class<?> kind) throws IOException {
        if (Files.exists(file)) LocalSocket.JSON.writeValueAsBytes(LocalSocket.JSON.readValue(file.toFile(), kind));
    }

    /** @param needed whether the service does not start without it */
    static void part(String what, boolean needed, Reads reads) throws IOException {
        try {
            reads.read();
        } catch (InvalidDefinitionException e) {
            throw new IOException(what + ": this hermod does not know the kind " + (e.getType() == null ? "of it" : e.getType().getRawClass().getSimpleName()), e);
        } catch (LinkageError e) {
            throw new IOException(what + ": this hermod lacks a part (" + e.getClass().getSimpleName() + ")", e);
        } catch (Exception e) {
            if (needed) throw new IOException(what + ": it cannot be read (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
