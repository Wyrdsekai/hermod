package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A machine of a house, desk, with a camera of Kim's under the name eye and a microphone of Kim's under the name ear. Sam
 * runs the house and the machine; Kim (kid) and Lee are in it; library is a program of the house, and helper one in Lee's
 * account. The helper as root, the protected way and what lets an account at a socket are stand-ins: no camera and no
 * microphone is opened, and nothing is started as root.
 */
final class SenseDesk implements AutoCloseable {

    /** What root's helper says that they are. */
    static final String CAMERA = "pci-0000:00:14.0-usb-0:3:1.0/046d:0825/ABC123/0", OTHER_CAMERA = "pci-0000:00:14.0-usb-0:4:1.0/046d:0825/-/0", MICROPHONE = "pci-0000:00:14.0-usb-0:3:1.2/046d:0825/ABC123/0";

    final Trial.Shifting clock = inTheMorning();
    final Trial desk;
    final PretendWay way = new PretendWay();
    /** What the helper as root was asked, in turn; and what it answers when it is asked to lend. */
    final List<String> helper = Collections.synchronizedList(new ArrayList<>());
    volatile String lends;
    final String sam, kim, lee, library, account;

    SenseDesk(Path dir) throws Exception {
        desk = new Trial(dir, clock);
        lends = java.nio.file.Files.writeString(dir.resolve("in"), "").toString(); // in the place of the socket at which the device answers
        desk.program.addressPort = 0;
        desk.makeHouse();
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
            desk.change("sam", Trial.PASSPHRASE, "confirm", "person", who.get(1)); // or no camera could be theirs, or be given to them
        }
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", "2468", "program-add", "name", "helper");
        sam = id("sam");
        kim = id("kid");
        lee = id("lee");
        library = id("library");
        account = desk.says("sam", "me", "as", "helper").path("person").asText();
        standIns(desk, way);
        desk.program.devicesHelper = line -> { helper.add(line); return line.startsWith("sense-lend ") ? lends : "ok"; };
        share("eye", "camera", CAMERA, "Kim");
        share("ear", "microphone", MICROPHONE, "Kim");
        clock.pass(Duration.ofSeconds(40)); // a door that began anew takes nothing in its first half minute
    }

    /**
     * A clock on which it is nine in the morning, UTC, of the day that comes next, whenever the tests run: how often somebody
     * may ask is counted by the day, and hours are given by the clock, so what a test finds must not hang on when it is run.
     */
    static Trial.Shifting inTheMorning() {
        var clock = new Trial.Shifting();
        var now = clock.instant();
        clock.pass(Duration.between(now, now.atZone(java.time.ZoneOffset.UTC).toLocalDate().plusDays(1).atTime(9, 0).toInstant(java.time.ZoneOffset.UTC)));
        return clock;
    }

    static void standIns(Trial t, PretendWay way) {
        way.makesSockets = true;
        t.program.pipes = way.pipes();
        t.program.letIn = new LetIn(Path.of("/bin/sh"), command -> true);
    }

    private String id(String user) throws Exception { return desk.says(user, "me").path("person").asText(); }

    String share(String name, String sort, String which, String whose, String... more) throws Exception {
        var a = new ArrayList<>(List.of("name", name, "sort", sort, "which", which, "whose", whose, "at", "10.0.0.5"));
        a.addAll(List.of(more));
        return desk.says("root", "share-device", a.toArray(String[]::new)).path("text").asText();
    }

    Home.SharedDevice eye() { return desk.program.devices().settings().stream().filter(d -> d.name().equals("eye")).findFirst().orElseThrow(); }

    /** The key that somebody has on this machine. */
    SigningKey key(String user) throws Exception { return KeyFile.load(desk.home.state().resolve("people").resolve(user + "-key.json")); }

    /** Something that a person signs for the house's list by other means than the command: whether the list takes it, or why not. */
    String signs(String user, String personId, RecordBody body, Duration lasts) throws Exception { return takes(list().next(body, personId, key(user), lasts, clock.instant())); }

    String takes(HouseRecord r) { return list().add(r, clock.instant()).reason(); }

    org.wyrdsekai.hermod.HouseList list() { return desk.program.house().list(); }

    /** Somebody borrows it, with their PIN. */
    JsonNode use(String user, String name, String pin) throws Exception { return desk.says(user, "use", "name", name, "sort", name.equals("ear") ? "microphone" : "camera", "machine", "desk", "pin", pin); }

    /** Whether somebody gets it: then it is given back at once. Anything but the one refusal is a fault. */
    boolean gets(String user, String name, String pin) throws Exception {
        try {
            use(user, name, pin);
        } catch (IllegalArgumentException e) {
            if (e.getMessage().equals(Senses.NOT_YOURS)) return false;
            throw e;
        }
        desk.says(user, "use", "name", name, "machine", "desk", "stop", "yes");
        return true;
    }

    void look() {
        desk.program.devices().look();
        desk.program.borrowed().look();
    }

    /** Time passes, and what looks every few seconds looks: the borrowing end asks for its loans meanwhile, as it does. */
    void pass(Duration d) {
        for (var left = d; left.isPositive(); left = left.minusSeconds(40)) {
            clock.pass(left.compareTo(Duration.ofSeconds(40)) > 0 ? Duration.ofSeconds(40) : left);
            desk.program.house().service().speak();
            desk.program.borrowed().look();
            desk.program.devices().look();
        }
    }

    @Override
    public void close() {
        desk.close();
        way.close();
    }
}
