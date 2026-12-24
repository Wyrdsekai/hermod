package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Announcement;

import java.nio.file.Path;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Two machines of one house: tank with a camera of Kim's, where nobody but root has an account, and desk, where Kim, Lee
 * and sam are, and which serves the page for phones. Kim gives the camera at desk and on the phone, sees there who asks
 * for it at tank, and nobody else is told anything of it. In the place of a message server each machine is handed what
 * the other announces, its records, and its door.
 */
@Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ACameraIsGivenAndAskedForFromAnotherMachineOfTheHouseTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = SenseDesk.inTheMorning();
    private final PretendWay way = new PretendWay();
    private final List<String> helper = java.util.Collections.synchronizedList(new ArrayList<>());
    private Trial desk, tank;
    /** Whether the two hear each other. */
    private volatile boolean heard = true;

    @BeforeEach
    void twoMachines() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        tank = new Trial(dir.resolve("tank"), clock);
        for (var t : List.of(desk, tank)) { t.program.addressPort = 0; SenseDesk.standIns(t, way); }
        var in = java.nio.file.Files.writeString(dir.resolve("in"), "").toString(); // in the place of the socket at which the camera answers
        tank.program.devicesHelper = line -> { helper.add(line); return line.startsWith("sense-lend ") ? in : "ok"; };
        desk.makeHouse();
        var keys = tank.says("root", "keys", "machine", "tank");
        var plan = desk.says("sam", "plan", "change", "machine-in", "name", "tank", "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", "tank");
        tank.says("root", "join", "given", desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString());
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
            desk.change("sam", Trial.PASSPHRASE, "confirm", "person", who.get(1)); // or no camera could be theirs, or be given to them
        }
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        together();
        tank.says("root", "share-device", "name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "whose", "Kim", "at", "10.0.0.9");
        desk.program.doors = id -> tank.program.house().service().door();
        tank.program.doors = id -> desk.program.house().service().door();
        clock.pass(Duration.ofSeconds(40)); // a door that began anew takes nothing in its first half minute
        together();
    }

    @AfterEach
    void stop() {
        if (desk != null) desk.close();
        if (tank != null) tank.close();
        way.close();
    }

    /** Each hears what the other knows and offers, as the messages between them would bring it. */
    private void together() {
        var now = clock.instant();
        for (var both : List.of(List.of(desk, tank), List.of(tank, desk))) {
            var from = both.get(0).program.house();
            var to = both.get(1).program.house();
            for (int pass = 0; pass < 3; pass++) from.list().records(now).forEach(r -> to.list().add(r, now));
            from.service().speak();
            if (heard) {
                var offers = from.service().table().snapshot(now).stream().filter(l -> l.machineId().equals(from.key().id())).map(l -> l.offer()).toList();
                to.service().table().hear(Announcement.sign(from.list().houseId(), from.key(), now.truncatedTo(ChronoUnit.MILLIS), List.of(), offers, false), now);
            }
        }
    }

    /** Time passes at both, and each looks as it does every few seconds. */
    private void pass(Duration d) {
        for (var left = d; left.isPositive(); left = left.minusSeconds(40)) {
            clock.pass(left.compareTo(Duration.ofSeconds(40)) > 0 ? Duration.ofSeconds(40) : left);
            together();
            desk.program.borrowed().look();
            tank.program.devices().look();
        }
    }

    private List<String> change(String user, String pin, String change, String... args) throws Exception {
        var said = desk.change(user, pin, change, args);
        together();
        return said;
    }

    private boolean gets(String user, String pin) throws Exception {
        try { desk.says(user, "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", pin); }
        catch (IllegalArgumentException e) { assertThat(e).hasMessage(Senses.NOT_YOURS); return false; }
        desk.says(user, "use", "name", "eye", "machine", "tank", "stop", "yes");
        assertThat(tank.program.devices().lent()).as("given back there too").isEmpty();
        return true;
    }

    @Test
    void its_owner_gives_it_from_another_machine_and_there_it_opens_at_once() throws Exception {
        assertThat(gets("kid", "1111")).as("Kim has it from desk, with no account at tank").isTrue();
        assertThat(gets("lee", "3333")).isFalse();
        assertThat(change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "when", "daily all-day", "for", "3d").get(0)).startsWith("Lee may see through your camera eye of tank, every day, until ");
        assertThat(gets("lee", "3333")).isTrue();
        assertThat(helper).contains("sense-lend eye " + SenseDesk.CAMERA, "sense-back eye");
        // Taken back at desk, it ends at tank within a look; and desk hears of that when it asks.
        desk.says("lee", "use", "name", "eye", "machine", "tank", "pin", "3333", "for", "60");
        var id = desk.says("kid", "can", "person", "Lee").path("lines").get(0).path("id").asText();
        assertThat(change("kid", "1111", "stop", "id", id).get(0)).startsWith("this ends: Lee may see through your camera eye of tank");
        tank.program.devices().look();
        assertThat(tank.program.devices().lent()).isEmpty();
        clock.pass(Borrowed.ASKS_EVERY.plusSeconds(1));
        together();
        desk.program.borrowed().look();
        assertThat(desk.program.borrowed().of(null)).as("nothing of it is heard, and it is over here all the same").isEmpty();
        assertThat(way.anyRuns()).isFalse();
    }

    @Test
    void its_owner_sees_from_there_what_is_theirs_and_who_has_it_and_nobody_else_does() throws Exception {
        change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "for", "3d");
        assertThat(Hermod.devices(desk.says("kid", "devices", "machine", "tank"))).isEqualTo("eye, your camera: free\n");
        desk.says("lee", "use", "name", "eye", "machine", "tank", "pin", "3333");
        assertThat(Hermod.devices(desk.says("kid", "devices", "machine", "tank"))).startsWith("eye, your camera: in use, to Lee at desk until ");
        for (var other : List.of("sam", "lee")) assertThat(Hermod.devices(desk.says(other, "devices", "machine", "tank"))).as(other).isEqualTo("tank lends no device that you may use, and none of yours is there\n");
        // At tank's door too: whoever asks is told of their own, and of nothing for another.
        for (var other : List.of("sam", "lee")) assertThat(tank.program.senses().asked(desk.says(other, "me").path("person").asText(), desk.program.house().key().id(), Map.of("mine", "", "name", "eye")).path("senses")).as(other).isEmpty();
        assertThatThrownBy(() -> desk.change("sam", "2468", "allow", "who", "Lee", "what", "tank/eye")).hasMessage("tank is not heard to lend a device called 'eye'");
        for (var line : List.of(Hermod.status(desk.says("kid", "status")), Hermod.status(desk.says("sam", "status")))) assertThat(line).doesNotContain("camera").doesNotContain("eye");
        assertThat(Hermod.status(tank.says("root", "status"))).contains("A camera of this machine is being used through Hermod. To end it: hermod mine");
    }

    @Test
    void who_asks_at_tank_is_shown_to_its_owner_at_desk_and_a_yes_there_is_for_ten_minutes() throws Exception {
        assertThat(gets("lee", "3333")).isFalse();
        assertThat(Hermod.asks(desk.says("kid", "asks"))).startsWith("Lee, at desk, asks to see through your camera eye of tank (0 minutes ago)\n  to say yes, for ten minutes: hermod allow Lee tank/eye --once\n");
        for (var other : List.of("sam", "lee")) assertThat(desk.says(other, "asks").path("asks")).as(other).isEmpty();
        assertThat(desk.says("sam", "proposals").toString()).doesNotContain("eye");
        change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "once", "yes");
        assertThat(desk.says("kid", "asks").path("asks")).isEmpty();
        desk.says("lee", "use", "name", "eye", "machine", "tank", "pin", "3333", "for", "60");
        pass(Duration.ofMinutes(9));
        assertThat(tank.program.devices().lent()).isNotEmpty();
        pass(Duration.ofMinutes(1));
        assertThat(tank.program.devices().lent()).isEmpty();
    }

    @Test
    void where_tank_is_not_heard_that_is_said_and_nothing_is_guessed() throws Exception {
        change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "for", "3d");
        heard = false;
        assertThat(desk.can("kid", "person", "Lee").toString()).as("what desk has learned it need not ask again").contains("Lee may see through your camera eye of tank");
        desk.program.operations.known.clear();
        clock.pass(Duration.ofMinutes(5));
        together();
        assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye")).hasMessage("tank is not heard now, so it cannot be asked what is called 'eye' there; try again when it is on");
        assertThatThrownBy(() -> desk.says("kid", "devices", "machine", "tank")).hasMessage("tank is not heard now, so what is lent there cannot be told");
        assertThat(desk.can("kid", "person", "Lee").toString()).contains("Lee may read something of Kim's own (a camera or a microphone; its machine is not heard now, or has it no more), until ");
        assertThat(desk.says("kid", "asks").path("asks")).isEmpty();
    }

    @Test
    void a_machine_cannot_have_a_yes_to_another_machines_camera_signed_for_its_own() throws Exception {
        var eye = tank.program.devices().settings().get(0);
        var tanks = tank.program.house().key().id();
        var desks = desk.program.house().key().id();
        // All that is said of it belongs together. A machine that names the data of tank's camera and calls it one of its own is not believed.
        var right = Map.of("what", eye.data(), "called", "eye", "at", tanks, "sort", "camera", "seed", eye.seed());
        for (var wrong : List.of(Map.of("seed", eye.seed() + "0"), Map.of("seed", ""), Map.of("at", desks), Map.of("called", "door"), Map.of("sort", "microphone"), Map.of("seed", "0".repeat(32)), Map.of("what", "thing-0123456789abcdef0123456789"))) {
            var a = new java.util.HashMap<>(right);
            a.putAll(wrong);
            a.put("who", "Lee");
            assertThatThrownBy(() -> desk.change("kid", "1111", "allow", a.entrySet().stream().flatMap(e -> java.util.stream.Stream.of(e.getKey(), e.getValue())).toArray(String[]::new))).as(wrong.toString()).hasMessageContaining("does not hold together");
        }
        // A seed has one form: a free text in its place would leave more to be tried until a name fits.
        for (var odd : List.of("x", "0".repeat(33), "A".repeat(32))) {
            var data = Senses.data(tank.program.house().list().houseId(), tanks, eye.owner(), "camera", "eye", odd);
            assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "Lee", "for", "3d", "what", data, "called", "eye", "at", tanks, "sort", "camera", "seed", odd)).as(odd).hasMessageContaining("does not hold together");
        }
        assertThatThrownBy(() -> desk.change("kid", "1111", "allow", "who", "Lee", "what", eye.data())).as("nor its data alone").hasMessageContaining("does not hold together");
    }

    @Test
    void somebody_else_at_the_borrowing_computer_hears_what_everybody_hears_and_its_owner_hears_of_them() throws Exception {
        desk.says("kid", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "1111");
        assertThat(gets("lee", "3333")).as("not that it is in use, here where Kim has it").isFalse();
        assertThat(desk.says("kid", "asks").path("asks")).hasSize(1);
        assertThat(desk.says("kid", "devices").path("borrowed")).as("and Kim has it still").hasSize(1);
        change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "for", "3d");
        assertThatThrownBy(() -> desk.says("lee", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "3333")).as("whoever may have it is told").hasMessage("it is in use");
        assertThat(desk.says("lee", "devices").path("borrowed")).isEmpty();
        assertThat(desk.program.borrowed().of(null)).hasSize(1);
        desk.says("root", "use", "name", "eye", "stop", "yes");
        assertThat(desk.program.borrowed().of(null)).as("root ends anybody's").isEmpty();
        assertThat(tank.program.devices().lent()).isEmpty();
    }

    @Test
    void a_machine_that_is_heard_and_does_not_answer_holds_up_nobody() throws Exception {
        var phone = phoneOf("kid", "1111", "Kim's phone");
        change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "for", "3d");
        desk.program.operations.known.clear();
        var knocks = new java.util.concurrent.atomic.AtomicInteger();
        var answers = new java.util.concurrent.CountDownLatch(1);
        var real = desk.program.doors;
        desk.program.doors = id -> e -> {
            knocks.incrementAndGet();
            try { answers.await(40, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException over) { Thread.currentThread().interrupt(); }
            return real.apply(id).knock(e);
        };
        try {
            for (var ask : List.<java.util.concurrent.Callable<JsonNode>>of(() -> desk.says("kid", "asks"), () -> desk.says("kid", "can", "person", "Lee"))) {
                long began = System.nanoTime();
                var said = ask.call();
                if (said.has("asks")) assertThat(Hermod.asks(said)).as("and which one did not answer is said").contains("Gave no answer that could be used, so what waits there is not known: tank\n");
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(6));
            }
            int before = knocks.get();
            long began = System.nanoTime();
            for (int i = 0; i < 5; i++) desk.says("kid", "asks");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("and it is not asked the same again meanwhile").isLessThan(Duration.ofSeconds(2));
            assertThat(knocks.get()).isEqualTo(before);
            began = System.nanoTime();
            var page = phone.says("proposals");
            assertThat(page.path("proposals")).isEmpty();
            assertThat(page.path("silent").toString()).isEqualTo("[\"tank\"]");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).as("nor the first page of a phone").isLessThan(Duration.ofSeconds(15));
            assertThat(phone.says("status").path("house").asText()).as("which goes on being answered").isEqualTo("home");
        } finally {
            answers.countDown();
        }
        assertThat(DevicesRig.soon(() -> desk.can("kid", "person", "Lee").toString().contains("your camera eye of tank"))).as("and is asked again once it has answered").isTrue();
    }

    @Test
    void whoever_borrows_it_hears_nothing_of_why_roots_helper_refused() throws Exception {
        tank.program.devicesHelper = line -> line.startsWith("sense-lend ") ? "hermod: what sends from a camera or a microphone cannot be closed off on this machine, so none is lent. It could reach the network" : "ok";
        assertThatThrownBy(() -> desk.says("kid", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "1111", "for", "60"))
            .satisfies(e -> assertThat(String.valueOf(e.getMessage())).isNotBlank().doesNotContain("closed off").doesNotContain("network"));
    }

    @Test
    void one_question_that_is_never_answered_ends_no_loan() throws Exception {
        desk.says("kid", "use", "name", "eye", "machine", "tank", "sort", "camera", "pin", "1111", "for", "60");
        var lost = new java.util.concurrent.CountDownLatch(1);
        var knocks = new java.util.concurrent.atomic.AtomicInteger();
        var real = desk.program.doors;
        desk.program.doors = id -> e -> {
            if (knocks.getAndIncrement() == 0) try { lost.await(50, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException over) { Thread.currentThread().interrupt(); }
            return real.apply(id).knock(e);
        };
        try {
            clock.pass(Borrowed.ASKS_EVERY.plusSeconds(1));
            together();
            var waits = Thread.ofVirtual().start(() -> desk.program.borrowed().look()); // it waits for the answer for a while, as it does by itself
            assertThat(DevicesRig.soon(() -> knocks.get() == 1)).isTrue();
            clock.pass(Borrowed.GIVES_UP.plusSeconds(1));
            together();
            desk.program.borrowed().look();
            assertThat(knocks.get()).as("asked again, though the first has no answer yet").isGreaterThanOrEqualTo(2);
            clock.pass(Devices.UNHEARD.minusSeconds(30));
            tank.program.devices().look();
            assertThat(tank.program.devices().lent()).as("tank has heard that it is still wanted").isNotEmpty();
            lost.countDown();
            waits.join(Duration.ofSeconds(30));
        } finally {
            lost.countDown();
        }
    }

    @Test
    void nothing_that_a_machine_says_of_who_asks_is_shown_as_it_came() throws Exception {
        assertThat(gets("lee", "3333")).isFalse();
        var kim = new Operations.Me(desk.says("kid", "me").path("person").asText(), KeyFile.load(desk.home.state().resolve("people/kid-key.json")));
        var tanks = tank.program.house().key().id();
        var raw = tank.program.senses().waitingFor(kim.personId()).get(0);
        assertThat(raw.toString()).as("no word in it is for a person").doesNotContain("Lee").doesNotContain("says");
        assertThat(desk.program.operations.asking(kim, tanks, raw).path("typed").asText()).isEqualTo("Lee");
        for (var no : List.<java.util.function.Consumer<com.fasterxml.jackson.databind.node.ObjectNode>>of(x -> x.put("person", "$(reboot)"), x -> x.put("person", "0".repeat(64)), x -> x.put("person", (kim.personId().startsWith("a") ? "b" : "a") + kim.personId().substring(1)), x -> x.put("from", "tank"), x -> x.put("at", 0), x -> x.put("at", Long.MAX_VALUE),
            x -> x.put("number", 5), x -> x.put("number", "1000000;x"), x -> ((com.fasterxml.jackson.databind.node.ObjectNode) x.path("args")).put("called", "door"), x -> ((com.fasterxml.jackson.databind.node.ObjectNode) x.path("args")).put("called", "eye\u001b[2J"), x -> ((com.fasterxml.jackson.databind.node.ObjectNode) x.path("args")).put("sort", "screen"),
            x -> ((com.fasterxml.jackson.databind.node.ObjectNode) x.path("args")).put("seed", "x"), x -> x.remove("args"))) {
            var x = raw.deepCopy();
            no.accept(x);
            assertThat(desk.program.operations.asking(kim, tanks, x)).as(x.toString()).isNull();
        }
        assertThat(desk.program.operations.asking(kim, desk.program.house().key().id(), raw)).as("nor by another machine for tank's").isNull();
        var more = raw.deepCopy().put("program", "somebody\u001b[2J").put("says", "free money").put("typed", "$(reboot)");
        assertThat(desk.program.operations.asking(kim, tanks, more).toString()).doesNotContain("somebody").doesNotContain("free money").doesNotContain("reboot");

        // Somebody whose name a shell would read as something else is named by digits, in a line that is there to be copied.
        // Nobody is given such a name here; a record can say any.
        desk.says("eve", "hello", "name", "Eve", "pin", "4444");
        change("sam", "2468", "let-in", "name", "Eve");
        var eve = desk.says("eve", "me").path("person").asText();
        var secret = LockedSecret.read(desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        var list = desk.program.house().list();
        assertThat(list.add(list.next(new org.wyrdsekai.hermod.RecordBody.Person(list.person(eve, clock.instant()).body().key(), "$(reboot) `x` \"y"), secret.houseKey(), Duration.ofDays(1), clock.instant()), clock.instant()).reason()).isEmpty();
        together();
        assertThat(gets("eve", "4444")).isFalse();
        var shown = Hermod.asks(desk.says("kid", "asks"));
        assertThat(shown).contains("hermod allow id:" + eve.substring(0, 12) + " tank/eye --once\n");
        assertThat(shown.lines().filter(l -> l.contains("hermod allow"))).hasSize(2).allMatch(l -> l.matches("  to say yes, for ten minutes: hermod allow [A-Za-z0-9_.:-]+ [A-Za-z0-9_.-]+/[a-z0-9-]+ --once"));
        assertThat(change("kid", "1111", "allow", "who", "id:" + eve.substring(0, 12), "what", "tank/eye", "once", "yes").get(0)).endsWith(change("kid", "1111", "allow", "who", "Lee", "what", "tank/eye", "once", "yes").get(0).substring(3));
    }

    // ── on a phone ──

    private PretendPhone phoneOf(String user, String pin, String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says(user, "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), name);
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), pin);
        together();
        return phone;
    }

    private static String[] flat(JsonNode args, String... more) {
        var all = new ArrayList<>(List.of(more));
        args.properties().forEach(e -> { all.add(e.getKey()); all.add(e.getValue().asText()); });
        return all.toArray(String[]::new);
    }

    @Test
    void its_owner_gives_it_from_their_phone_and_answers_there_who_asks() throws Exception {
        var phone = phoneOf("kid", "1111", "Kim's phone");
        var lees = phoneOf("lee", "3333", "Lee's phone");
        assertThat(lees.says("senses").path("senses")).isEmpty();
        var mine = phone.says("senses").path("senses");
        assertThat(mine).hasSize(1);
        assertThat(mine.toString()).as("to look is not to fetch what a grant says").doesNotContain("seed");
        assertThat(mine.get(0).path("machine").asText() + " " + mine.get(0).path("name").asText() + " " + mine.get(0).path("state").asText()).isEqualTo("tank eye free");
        assertThat(phone.change("allow", flat(phone.says("senses", "give", "yes").path("senses").get(0).path("args"), "who", "Lee", "for", "3d", "senses", "yes"))).singleElement().asString().startsWith("Lee may see through your camera eye of tank, until ");
        together();
        assertThat(gets("lee", "3333")).isTrue();
        var gave = phone.says("gave", "senses", "yes").path("lines");
        assertThat(gave.get(0).path("text").asText()).startsWith("Lee may see through your camera eye of tank, until ");
        assertThat(phone.change("stop", "id", gave.get(0).path("id").asText(), "senses", "yes").get(0)).startsWith("this ends: Lee may see through your camera eye of tank");
        together();

        assertThat(gets("lee", "3333")).isFalse();
        assertThat(lees.says("proposals").path("proposals")).isEmpty();
        var asks = phone.says("proposals").path("proposals");
        assertThat(asks).hasSize(1);
        assertThatThrownBy(() -> lees.says("decline", "machine", "tank", "number", asks.get(0).path("number").asText())).as("nobody else puts away what waits for Kim").hasMessageContaining("there is no proposal");
        assertThatThrownBy(() -> phone.change("allow", "who", "Lee", "what", "tank/eye")).as("nor does a phone give for no time said").hasMessageStartingWith("nothing is given yet");
        assertThat(asks.get(0).path("program").asText() + " asks " + asks.get(0).path("says").asText()).isEqualTo("Lee asks to see through your camera eye of tank for ten minutes. Asked at desk, 0 minutes ago");
        assertThat(asks.get(0).path("asking").asBoolean()).isTrue();
        phone.change("allow", flat(asks.get(0).path("args")));
        phone.says("decline", "machine", asks.get(0).path("machine").asText(), "number", asks.get(0).path("number").asText(), "signed", "yes");
        together();
        assertThat(phone.says("proposals").path("proposals")).isEmpty();
        assertThat(gets("lee", "3333")).isTrue();
        clock.pass(Duration.ofMinutes(10));
        together();
        assertThat(gets("lee", "3333")).isFalse();
    }
}
