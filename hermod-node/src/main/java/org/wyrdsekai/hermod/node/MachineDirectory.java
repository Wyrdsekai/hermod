package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nats.client.NKey;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.nats.RecordWire;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The files one machine keeps: its own key, the house's public key and list, the ids of its offers, and what its door
 * wrote down.
 *
 * @param dir the directory
 */
public record MachineDirectory(Path dir) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * This machine's key, made the first time.
     *
     * @return the key
     * @throws IOException if it cannot be read or made
     */
    public SigningKey machineKey() throws IOException { return KeyFile.loadOrCreate(dir.resolve("machine-key.json")); }

    /** Its key for the message server, made the first time. Not its machine key, because the server chooses what this one signs. */
    NKey natsKey() throws IOException {
        var file = dir.resolve("nats-key");
        try {
            if (!Files.exists(file)) KeyFile.writePrivate(file, new String(NKey.createUser(new SecureRandom()).getSeed()).getBytes());
            KeyFile.needPrivate(file);
            return NKey.fromSeed(Files.readString(file).trim().toCharArray());
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException(file + " does not hold a key");
        }
    }

    boolean hasHouse() { return Files.exists(dir.resolve("house-key.pub")) && Files.exists(dir.resolve("house.json")); }

    /**
     * The key of the person who uses this machine.
     *
     * @return the key
     * @throws IOException if there is none
     */
    public SigningKey personKey() throws IOException { return KeyFile.load(dir.resolve("person-key.json")); }

    Path personKeyFile() { return dir.resolve("person-key.json"); }

    /**
     * The house list. The house's public key in the file is believed; every record is checked against it.
     *
     * @param now the current time
     * @return the list
     * @throws IOException if there is none, or if it is not this house's
     */
    public HouseList houseList(Instant now) throws IOException {
        var key = dir.resolve("house-key.pub");
        var file = dir.resolve("house.json");
        if (!Files.exists(key) || !Files.exists(file)) throw new IOException(dir + " belongs to no house yet: it has no house-key.pub and house.json");
        var list = new HouseList(Base64.getDecoder().decode(Files.readString(key).trim()));
        var records = RecordWire.decode(Files.readAllBytes(file));
        // Who counted when it was written may count no more, and then another order would be right. So it is read until nothing
        // more is taken. What is refused then is too old, or was never this house's.
        boolean more = true;
        for (int pass = 0; more && pass < 5; pass++) {
            more = false;
            for (var r : records) more |= list.add(r, now).outcome() == HouseList.Outcome.KEPT;
        }
        if (!list.house(now).good()) throw new IOException(file + " is not the list of the house whose key is beside it");
        return list;
    }

    /**
     * Keep a house list.
     *
     * @param houseKey the house's public key
     * @param records  its records
     * @throws IOException if it cannot be written
     */
    public void keep(byte[] houseKey, List<HouseRecord> records) throws IOException {
        Home.replace(dir.resolve("house-key.pub"), (Base64.getEncoder().encodeToString(houseKey) + "\n").getBytes());
        Home.replace(dir.resolve("house.json"), RecordWire.encode(records));
    }

    /**
     * An offer of this machine. Its id is made once and kept, so that a loan can name it after a restart.
     *
     * @param kind its kind
     * @param what what it is
     * @return the offer
     * @throws IOException if the file cannot be read or written
     */
    public Offer offer(String kind, String what) throws IOException { return offer(kind, what, what); }

    /**
     * The same, of something that has a name of its own: two cards of one sort are two offers.
     *
     * @param kind  its kind
     * @param what  what it is
     * @param which what tells it from others of the sort, which nobody else is told
     * @return the offer
     * @throws IOException if the file cannot be read or written
     */
    Offer offer(String kind, String what, String which) throws IOException {
        var file = dir.resolve("offers.json");
        var ids = new java.util.TreeMap<String, String>();
        if (Files.exists(file)) JSON.readTree(Files.readAllBytes(file)).fields().forEachRemaining(e -> ids.put(e.getKey(), e.getValue().asText()));
        var name = kind + " " + which;
        var fresh = Offer.of(kind, what);
        if (!ids.containsKey(name)) {
            ids.put(name, fresh.id());
            Home.replace(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes((Map<String, String>) ids));
        }
        return new Offer(ids.get(name), kind, what, fresh.size(), fresh.state(), fresh.residency());
    }

    /**
     * What this machine's door writes down.
     *
     * @param now the current time
     * @return the ledger
     * @throws IOException if it cannot be read or made
     */
    public FileLedger ledger(Instant now) throws IOException { return FileLedger.open(dir.resolve("door.log"), now); }
}
