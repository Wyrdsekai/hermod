package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import kotlin.Unit;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.phone.Giving;
import org.wyrdsekai.hermod.phone.HttpsTransport;
import org.wyrdsekai.hermod.phone.JdkChecks;
import org.wyrdsekai.hermod.phone.JdkKeys;
import org.wyrdsekai.hermod.phone.Identity;
import org.wyrdsekai.hermod.phone.NewPerson;
import org.wyrdsekai.hermod.phone.PhoneKey;
import org.wyrdsekai.hermod.phone.Words;
import org.wyrdsekai.hermod.phone.Pairing;
import org.wyrdsekai.hermod.phone.Phone;
import org.wyrdsekai.hermod.phone.Reply;
import org.wyrdsekai.hermod.phone.Transport;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A house of two machines, tank with a camera of Kim's and desk, which serves the page, for phones with the library of the
 * apps. What the machine with the page answers can be changed on its way to a phone, and so it lies as a test wants it to.
 */
final class AppsHouse implements AutoCloseable {

    final Trial.Shifting clock = SenseDesk.inTheMorning(); // of one day: what is said names it
    private final PretendWay way = new PretendWay();
    private final SecureRandom chance = new SecureRandom();
    final Trial desk, tank;
    final String kim, lee, sam, house;
    /** What a phone asked last, and what the machine with the page makes of an answer before the phone has it. */
    volatile String asked = "", askedWith = "";
    volatile UnaryOperator<ObjectNode> lie = a -> a;
    /** What it asks to have signed when a phone says `sign`, in the place of what the real one would: one after the other. */
    volatile List<byte[]> instead;
    private int next;
    /** What happens while a phone waits. */
    volatile Runnable whenPaused = () -> { };
    /** How often a signature under a line for the house's list left a phone. */
    volatile int linesSigned;
    private volatile boolean aLine;
    private final javax.net.ssl.SSLSocketFactory authority;

    AppsHouse(Path dir) throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        tank = new Trial(dir.resolve("tank"), clock);
        for (var t : List.of(desk, tank)) { t.program.addressPort = 0; SenseDesk.standIns(t, way); }
        var in = java.nio.file.Files.writeString(dir.resolve("in"), "").toString(); // in the place of the socket at which the camera answers
        tank.program.devicesHelper = line -> line.startsWith("sense-lend ") ? in : "ok";
        desk.makeHouse();
        var keys = tank.says("root", "keys", "machine", "tank");
        var plan = desk.says("sam", "plan", "change", "machine-in", "name", "tank", "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", "tank");
        tank.says("root", "join", "given", desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString());
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1)); // with sam's own key, and not the house's
        }
        confirm("Kim"); // or no camera could be theirs. Lee was only let in
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        together();
        tank.says("root", "share-device", "name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "whose", "Kim", "at", "10.0.0.9");
        for (var t : List.of(desk, tank)) t.program.doors = id -> (id.equals(desk.program.house().key().id()) ? desk : tank).program.house().service().door();
        settle();
        kim = id("kid"); lee = id("lee"); sam = id("sam");
        house = desk.program.house().list().houseId();
        authority = HttpsTransport.Companion.authority(HttpsTransport.Companion.atFirstSight(base()));
    }

    /** The house's own key says who somebody is, as whoever has its passphrase does once they have compared the digits. */
    void confirm(String person) throws Exception { desk.change("sam", Trial.PASSPHRASE, "confirm", "person", person); }

    /** Somebody more, whom sam lets in and the house has not confirmed. */
    String lets(String user, String name) throws Exception {
        desk.says(user, "hello", "name", name, "pin", "5555");
        desk.change("sam", "2468", "let-in", "name", name);
        together();
        return id(user);
    }

    String id(String user) throws Exception { return desk.says(user, "me").path("person").asText(); }

    /** A door that began anew takes nothing in its first half minute. */
    void settle() { clock.pass(Duration.ofSeconds(40)); together(); }

    /** Where the page is: elsewhere, once the machine opened its doors anew. */
    String base() { return "https://127.0.0.1:" + desk.program.pagePort(); }

    /** By how much the clocks of the phones are wrong. */
    volatile Duration phonesAre = Duration.ZERO;

    /** What a phone sends, as the machine with the page would pass it on. */
    volatile UnaryOperator<ObjectNode> changesWhatIsSent = q -> q;

    /** The word list, as a phone fetches it. */
    String words() throws Exception { return new HttpsTransport(base(), authority).words(); }

    /** The way of a phone to the page. */
    Transport page() { return by(); }

    private Transport by() {
        return (path, sent) -> {
            var q = changesWhatIsSent.apply((ObjectNode) json(sent));
            var json = q.toString();
            if (path.equals("/call")) { asked = q.path("what").asText(); askedWith = q.path("args").asText(); next = 0; }
            if (q.has("signature") && path.equals("/talk") && aLine) linesSigned++;
            aLine = false;
            var other = instead;
            var r = other != null && asked.equals("sign") ? new Reply(200, (next < other.size() ? PretendPhone.object().put("sign", b64(other.get(next++))).put("talk", "0") : PretendPhone.object().set("data", PretendPhone.object().put("text", "done"))).toString())
                : new HttpsTransport(base(), authority).post(path, json);
            var a = lie.apply((ObjectNode) json(r.getBody()));
            if (a.has("sign") && new String(Base64.getDecoder().decode(a.path("sign").asText()), java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("record", 16)) aLine = true;
            return new Reply(r.getStatus(), a.toString());
        };
    }

    /** What the phone is told in answer to this question is changed. */
    void lies(String what, UnaryOperator<ObjectNode> how) { lie = a -> asked.equals(what) && a.has("data") ? how.apply(a) : a; }

    /** A phone, and what it knows by itself. */
    record App(Phone phone, Giving giving, Paper paper, PhoneKey key) {}

    static final class Paper implements org.wyrdsekai.hermod.phone.Keeps {
        String text = "";
        @Override public String kept() { return text; }
        @Override public void keep(String t) { text = t; }
    }

    App app(Identity who, PhoneKey key) { return app(who, key, new Paper()); }

    App app(Identity who, PhoneKey key, Paper paper) {
        var phone = new Phone(who, key, by(), () -> clock.instant().plus(phonesAre).toEpochMilli(), this::random, ms -> { whenPaused.run(); return Unit.INSTANCE; }, q -> null);
        return new App(phone, new Giving(phone, JdkChecks.INSTANCE, paper), paper, key);
    }

    private byte[] random(int n) { var b = new byte[n]; chance.nextBytes(b); return b; }

    /** A further phone of somebody, signed for at the computer. */
    App phoneOf(String user, String pin) throws Exception {
        var shown = desk.says(user, "pair");
        var key = JdkKeys.INSTANCE.fresh();
        var who = Pairing.INSTANCE.answer(by(), Pairing.INSTANCE.look(by(), shown.path("url").asText()), key, user + "'s phone");
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), pin);
        together();
        return app(who, key);
    }

    /** Somebody answers the picture that another phone shows, and is not signed for yet. */
    App answers(String link, String name) throws Exception {
        var slot = Pairing.INSTANCE.look(by(), link);
        if (slot.getKind().equals("phone")) { var key = JdkKeys.INSTANCE.fresh(); return app(Pairing.INSTANCE.answer(by(), slot, key, name), key); }
        var words = Words.INSTANCE.list(new HttpsTransport(base(), authority).words());
        var made = NewPerson.Companion.make(this::random, JdkKeys.INSTANCE, words);
        return app(Pairing.INSTANCE.answer(by(), slot, made), made.getKey());
    }

    static JsonNode json(String s) { try { return LocalSocket.JSON.readTree(s); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); } }

    static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }

    /** Each hears what the other knows and offers, as the messages between them would bring it. */
    void together() {
        var now = clock.instant();
        for (var both : List.of(List.of(desk, tank), List.of(tank, desk))) {
            var from = both.get(0).program.house();
            var to = both.get(1).program.house();
            for (int pass = 0; pass < 3; pass++) from.list().records(now).forEach(r -> to.list().add(r, now));
            from.service().speak();
            var offers = from.service().table().snapshot(now).stream().filter(l -> l.machineId().equals(from.key().id())).map(l -> l.offer()).toList();
            to.service().table().hear(Announcement.sign(from.list().houseId(), from.key(), now.truncatedTo(ChronoUnit.MILLIS), List.of(), offers, false), now);
        }
    }

    boolean leeGetsIt() throws Exception {
        together();
        try { desk.says("lee", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "3333"); }
        catch (IllegalArgumentException e) { assertThat(e).hasMessage(Senses.NOT_YOURS); return false; }
        desk.says("lee", "use", "name", "eye", "machine", "tank", "stop", "yes");
        return true;
    }

    /** The lines that count and that this person signed, newest last. */
    List<HouseRecord> signedBy(String person, String type) { return desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals(type) && r.inNameOf().equals(person) && desk.program.house().list().problemWith(r, clock.instant()).isEmpty()).sorted(java.util.Comparator.comparing(HouseRecord::signedAt)).toList(); }

    /** Something that signs nothing, and goes by this id. */
    static org.wyrdsekai.hermod.Signs named(String id) {
        return new org.wyrdsekai.hermod.Signs() {
            @Override public String id() { return id; }
            @Override public byte[] sign(byte[] data) { return new byte[64]; }
        };
    }

    /** A line as the house writes it for this phone to sign. */
    byte[] line(App by, RecordBody body, Duration lasts, Instant at) {
        var who = by.phone().getIdentity();
        return HouseRecord.sign(body, house, who.getPerson(), named(who.getKey()), at.truncatedTo(ChronoUnit.MILLIS), at.truncatedTo(ChronoUnit.MILLIS), lasts).signedBytes();
    }

    @Override
    public void close() {
        desk.close();
        tank.close();
        way.close();
    }
}
