package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * A machine of a house, desk, that lends a USB device under the name reader, and whose people borrow it by asking its
 * own door, as they would ask the door of another machine. Sam runs the house; Kim and Lee are in it. What carries the
 * device and the protected way are stand-ins.
 */
final class LendingDesk implements AutoCloseable {

    final Trial.Shifting clock = new Trial.Shifting();
    final Trial desk;
    final PretendCarrier carrier = new PretendCarrier();
    final PretendWay way = new PretendWay();
    final org.wyrdsekai.hermod.SigningKey houseKey;
    final String kim;
    final String lee;

    LendingDesk(Path dir) throws Exception {
        desk = new Trial(dir, clock);
        desk.program.addressPort = 0;
        houseKey = OwnerSecret.fromWords(desk.makeHouse()).houseKey();
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        desk.says("lee", "hello", "name", "Lee", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        kim = desk.says("kid", "me").path("person").asText();
        lee = desk.says("lee", "me").path("person").asText();
        standIns();
        share("reader", "usb", "22900");
    }

    /** The stand-ins, also after a restart: they are the program's, and a restart makes a new one. */
    void standIns() {
        desk.program.carriers.put("usb", carrier);
        desk.program.pipes = way.pipes();
    }

    /** Lend one more device, and wait out the half minute in which a door that began anew takes nothing. */
    String share(String name, String sort, String port) throws Exception {
        var said = desk.says("root", "share-device", "name", name, "sort", sort, "which", sort.equals("usb") ? "1d6b:0002" : "queue_1", "at", "10.0.0.5", "port", port).path("text").asText();
        clock.pass(Duration.ofSeconds(40));
        return said;
    }

    String machineId() { return desk.program.house().key().id(); }

    /** Time passes, and the machine says again what it offers, as it does by itself every little while. */
    void pass(Duration d) {
        clock.pass(d);
        desk.program.house().service().speak();
    }

    /** Somebody borrows reader, with their PIN, and what else is said. */
    JsonNode use(String user, String pin, String... more) throws Exception {
        var a = new ArrayList<>(List.of("name", "reader", "pin", pin));
        a.addAll(List.of(more));
        return desk.says(user, "use", a.toArray(String[]::new));
    }

    void allow(String who, String what, String... more) throws Exception {
        var a = new ArrayList<>(List.of("who", who, "what", what));
        a.addAll(List.of(more));
        desk.change("sam", "2468", "allow", a.toArray(String[]::new));
    }

    /** The id by which the grant that says this can be taken back. */
    String grant(String what) {
        return desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && r.toString().contains(what)).reduce((a, b) -> b).orElseThrow().id().substring(0, 8);
    }

    /** Both ends look, as they do every few seconds. */
    void look() {
        desk.program.devices().look();
        desk.program.borrowed().look();
    }

    Path lending() { return desk.home.state().resolve("lending"); }

    Path borrowing() { return desk.home.state().resolve("borrowing"); }

    /** Whether nothing is in a directory, or it is not there. */
    static boolean empty(Path dir) throws IOException {
        if (!Files.exists(dir)) return true;
        try (var all = Files.list(dir)) { return all.findAny().isEmpty(); }
    }

    @Override
    public void close() {
        desk.close();
        way.close();
    }
}
