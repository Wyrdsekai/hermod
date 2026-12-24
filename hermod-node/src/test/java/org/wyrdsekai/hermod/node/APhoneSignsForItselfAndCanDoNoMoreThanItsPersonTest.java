package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.SigningKey;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A machine with the page, sam who made the house, and phones that speak to it as the page in a browser does. */
class APhoneSignsForItselfAndCanDoNoMoreThanItsPersonTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;

    @BeforeEach
    void start() throws Exception {
        desk = new Trial(dir, clock);
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach void stop() { desk.close(); }

    private static String code(JsonNode shown) { return shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""); }

    /** sam's phone, signed for with the passphrase. */
    private PretendPhone samsPhone(String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says("sam", "pair");
        assertThat(desk.says("sam", "paired", "pairing", shown.path("pairing").asText()).path("answered").asBoolean()).isFalse();
        phone.scan(code(shown), name);
        var p = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        assertThat(p.path("needs").asText()).isEqualTo("passphrase");
        assertThatThrownBy(() -> phone.says("status")).as("not before somebody has signed for it").hasMessageContaining("does not know this phone");
        desk.says("sam", "sign", "plan", p.path("plan").asText(), "passphrase", Trial.PASSPHRASE);
        return phone;
    }

    /** Somebody who has only a phone, let in from another phone. */
    private PretendPhone invited(PretendPhone by, String name, String groups) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = by.says("pair", "invite", "yes", "name", name, "groups", groups);
        phone.scan(code(shown), name);
        by.sign(by.says("paired", "pairing", shown.path("pairing").asText()));
        return phone;
    }

    private static List<String> lines(JsonNode l) {
        var all = new ArrayList<String>();
        l.path("lines").forEach(x -> all.add(x.path("text").asText()));
        return all;
    }

    @Test
    void what_is_said_yes_to_on_a_phone_is_signed_by_the_phone() throws Exception {
        var phone = samsPhone("sam's phone");
        assertThat(phone.says("me").path("name").asText()).isEqualTo("sam");
        assertThat(phone.says("me").path("confirmed").asBoolean()).as("the house itself made sam one of it").isTrue();
        assertThat(phone.says("me").path("lends").asBoolean()).isTrue();
        assertThat(phone.change("allow", "who", "household", "what", "cards", "for", "7d")).singleElement().asString().startsWith("Whoever is in household may use any card of the house, until ");
        assertThat(lines(phone.says("gave"))).singleElement().asString().startsWith("Whoever is in household may use any card");
        var given = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.signerId().equals(phone.key.id())).toList();
        assertThat(given).singleElement().satisfies(r -> assertThat(r.inNameOf()).isEqualTo(phone.person));
        assertThat(phone.signed).as("one signature for one change").hasSize(1);
        phone.change("stop", "id", given.get(0).id().substring(0, 8));
        assertThat(lines(phone.says("gave"))).isEmpty();
    }

    @Test
    void nobody_else_speaks_for_a_phone() throws Exception {
        var phone = samsPhone("sam's phone");
        var good = phone.question("status", Map.of());
        assertThat(phone.goOn(phone.post("/call", good)).path("house").asText()).isEqualTo("home");
        assertThatThrownBy(() -> phone.post("/call", good)).as("what was sent once, sent again").hasMessageContaining("asked before");
        assertThatThrownBy(() -> phone.post("/call", phone.question("status", Map.of()).put("what", "phones"))).as("something else under the same signature").hasMessageContaining("not signed by this phone");
        assertThatThrownBy(() -> phone.post("/call", phone.question("plan", Map.of("change", "allow")).put("args", "{\"change\":\"stop\"}"))).hasMessageContaining("not signed by this phone");
        var late = phone.question("status", Map.of());
        clock.pass(Duration.ofMinutes(3));
        assertThatThrownBy(() -> phone.post("/call", late)).hasMessageContaining("two minutes");
        var machine = phone.machine;
        phone.machine = SigningKey.generate().id();
        assertThatThrownBy(() -> phone.says("status")).as("meant for another machine").hasMessageContaining("not signed by this phone");
        phone.machine = machine;
        var other = new PretendPhone(desk, clock);
        other.person = phone.person;
        other.house = phone.house;
        other.machine = phone.machine;
        assertThatThrownBy(() -> other.says("status")).hasMessageContaining("does not know this phone");
        var r = phone.http.send(HttpRequest.newBuilder(URI.create(phone.base + "/call")).header("Content-Type", "text/plain").POST(HttpRequest.BodyPublishers.ofString(phone.question("status", Map.of()).toString())).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as("what a page of another site can send").isEqualTo(400);
    }

    @Test
    void a_change_waits_for_the_signature_and_a_wrong_one_changes_nothing() throws Exception {
        var phone = samsPhone("sam's phone");
        var plan = phone.says("plan", "change", "allow", "who", "household", "what", "cards").path("plan").asText();
        var asked = phone.post("/call", phone.question("sign", Map.of("plan", plan)));
        assertThat(asked.has("sign")).isTrue();
        assertThat(phone.post("/talk", PretendPhone.object().put("talk", asked.path("talk").asText())).path("sign").asText()).as("a phone that was away asks again").isEqualTo(asked.path("sign").asText());
        var wrong = java.util.Base64.getEncoder().encodeToString(SigningKey.generate().sign(java.util.Base64.getDecoder().decode(asked.path("sign").asText())));
        assertThat(phone.post("/talk", PretendPhone.object().put("talk", asked.path("talk").asText()).put("signature", wrong)).path("sign").asText()).as("it is asked for again").isEqualTo(asked.path("sign").asText());
        assertThat(lines(phone.says("gave"))).isEmpty();
    }

    /** Found on a real house: five phones paired one after another, and the sixth was told to wait ten minutes. */
    @Test
    void a_pairing_that_is_signed_for_is_done_with_and_makes_room_for_the_next() throws Exception {
        for (int i = 1; i <= 7; i++) samsPhone("sam's phone " + i);
        assertThat(desk.says("sam", "phones").path("phones")).hasSize(7);
        // What is still open does count: codes that were shown and that no phone has answered. One person has five of those at most.
        for (int i = 0; i < 5; i++) desk.says("sam", "pair");
        assertThatThrownBy(() -> desk.says("sam", "pair")).hasMessage("too many are being paired just now");
    }

    @Test
    void only_whoever_opened_a_pairing_ends_it() {
        var pairings = new Pairings(clock);
        var id = "ab".repeat(32);
        pairings.open(id, "sam", "phone", "");
        pairings.close(id, "kim", "");
        assertThat(pairings.slot(id)).as("somebody else cannot take a code away that is being shown").isNotNull();
        pairings.close(id, "sam", "");
        assertThat(pairings.slot(id)).isNull();
        pairings.close(id, "sam", ""); // and once more changes nothing
    }

    @Test
    void only_the_phone_that_saw_the_picture_is_taken_in() throws Exception {
        var shown = desk.says("sam", "pair");
        var code = code(shown);
        var id = Pairings.idOf(code);
        var thief = new PretendPhone(desk, clock);
        thief.person = thief.post("/pairing", PretendPhone.object().put("id", id)).path("personId").asText();
        thief.answer(id, Pairings.newCode(), "sam's phone"); // knows the place, and not what is in the picture
        assertThatThrownBy(() -> desk.says("sam", "paired", "pairing", shown.path("pairing").asText())).hasMessageContaining("not made by the phone that saw this QR code");
        var late = new PretendPhone(desk, clock);
        assertThatThrownBy(() -> late.scan(code, "another")).hasMessageContaining("another phone has used");
        var next = desk.says("sam", "pair");
        clock.pass(Duration.ofMinutes(11));
        assertThatThrownBy(() -> late.scan(code(next), "too late")).hasMessageContaining("good no more");
        assertThat(desk.says("sam", "phones").path("phones")).isEmpty();
    }

    @Test
    void somebody_with_only_a_phone_is_invited_and_has_what_their_groups_have() throws Exception {
        var sam = samsPhone("sam's phone");
        var kim = invited(sam, "Kim", "household");
        assertThat(lines(kim.says("can"))).singleElement().asString().startsWith("Kim may use any model of the house, 200,000 tokens a day each");
        assertThat(kim.says("me").path("letsIn").asBoolean()).isFalse();
        assertThatThrownBy(() -> kim.change("allow", "who", "Kim", "what", "cards")).hasMessage("that is not yours to give");
        assertThatThrownBy(() -> kim.change("group-add", "group", "friends", "person", "Kim")).hasMessageContaining("may not say who is in");
        assertThatThrownBy(() -> kim.says("pair", "invite", "yes", "name", "Lee")).hasMessageContaining("may not let people in");
        assertThatThrownBy(() -> kim.says("mine", "machine", "desk")).hasMessageContaining("may not ask that of desk");
        assertThat(kim.says("status").toString()).as("what they may not use they do not see").doesNotContain("Test Card");
        // Their phone holds the key that they are made from, so it can take in another phone of theirs.
        var tablet = new PretendPhone(desk, clock);
        var shown = kim.says("pair");
        tablet.scan(code(shown), "Kim's tablet");
        assertThatThrownBy(() -> sam.says("paired", "pairing", shown.path("pairing").asText())).as("somebody else's picture").hasMessageContaining("good no more");
        kim.sign(kim.says("paired", "pairing", shown.path("pairing").asText()));
        assertThat(tablet.says("me").path("name").asText()).isEqualTo("Kim");
        assertThatThrownBy(() -> tablet.says("pair")).as("but that one no further").hasMessageContaining("first key");
    }

    /** Found in review: it came back as somebody new, and with it the groups and the phones of whoever had been put out. */
    @Test
    void whoever_was_put_out_does_not_come_back_under_another_name() throws Exception {
        var sam = samsPhone("sam's phone");
        var kim = invited(sam, "Kim", "household");
        sam.change("group-add", "group", "friends", "person", "Kim");
        sam.change("put-out", "person", "Kim");
        assertThatThrownBy(() -> kim.says("status")).hasMessageContaining("does not know this phone");
        var shown = sam.says("pair", "invite", "yes", "name", "Lee", "groups", "household");
        kim.scan(code(shown), "Lee");
        assertThatThrownBy(() -> sam.says("paired", "pairing", shown.path("pairing").asText())).hasMessageContaining("nobody new");
        var said = desk.change("sam", "2468", "let-in", "name", "Kim").toString();
        assertThat(said).as("and when they are meant to come back, it is said with what").contains("Kim will be in the house again", "Kim is in friends", "Kim is in household");
        assertThat(kim.says("me").path("groups").toString()).isEqualTo("[\"friends\",\"household\"]");
    }

    @Test
    void a_key_is_taken_only_from_whoever_has_it() throws Exception {
        var sam = samsPhone("sam's phone");
        var shown = sam.says("pair", "invite", "yes", "name", "Lee");
        var thief = new PretendPhone(desk, clock);
        thief.person = sam.person; // the proof is for somebody else
        thief.answer(Pairings.idOf(code(shown)), code(shown), "Lee");
        assertThatThrownBy(() -> sam.says("paired", "pairing", shown.path("pairing").asText())).hasMessageContaining("not shown that its key is its own");
        assertThatThrownBy(() -> sam.says("pair", "invite", "yes", "name", "Lee", "groups", "household,admins")).as("said before anybody writes down 24 words").hasMessageContaining("that takes the passphrase");
    }

    /** Found in review: the answer to a signature was lost, the phone sent it again, and half of the change was done. */
    @Test
    void a_signature_that_comes_twice_spoils_nothing_and_a_change_is_made_whole_or_not_at_all() throws Exception {
        var sam = samsPhone("sam's phone");
        var lee = new PretendPhone(desk, clock);
        var shown = sam.says("pair", "invite", "yes", "name", "Lee", "groups", "household");
        lee.scan(code(shown), "Lee");
        var plan = sam.says("paired", "pairing", shown.path("pairing").asText()).path("plan").asText();
        var first = sam.post("/call", sam.question("sign", Map.of("plan", plan)));
        var answer = PretendPhone.object().put("talk", first.path("talk").asText()).put("signature", java.util.Base64.getEncoder().encodeToString(sam.key.sign(java.util.Base64.getDecoder().decode(first.path("sign").asText()))));
        var second = sam.post("/talk", answer);
        assertThat(second.path("sign").asText()).isNotEqualTo(first.path("sign").asText());
        assertThatThrownBy(() -> lee.says("me")).as("one of two is signed, and nothing counts yet").hasMessageContaining("does not know this phone");
        assertThat(sam.post("/talk", answer).path("sign").asText()).isEqualTo(second.path("sign").asText());
        sam.goOn(second);
        assertThat(lee.says("me").path("groups").toString()).isEqualTo("[\"household\"]");
    }

    /** Found in review: the phone answered in the ninth minute, sam signed in the eleventh, and the phone had thrown its key away. */
    @Test
    void a_phone_that_answered_late_is_waited_for_also_when_the_machine_begins_again() throws Exception {
        var shown = desk.says("sam", "pair");
        clock.pass(Duration.ofMinutes(9));
        var phone = new PretendPhone(desk, clock);
        phone.scan(code(shown), "sam's phone");
        desk.says("sam", "share", "card", "0", "pin", "2468"); // which begins anew
        clock.pass(Duration.ofMinutes(3));
        desk.program.house().service().speak();
        var p = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        desk.says("sam", "sign", "plan", p.path("plan").asText(), "passphrase", Trial.PASSPHRASE);
        var again = new PretendPhone(desk, clock);
        again.key = phone.key;
        again.person = phone.person;
        again.house = phone.house;
        again.machine = phone.machine;
        assertThat(again.says("me").path("name").asText()).isEqualTo("sam");
    }

    @Test
    void somebody_from_outside_comes_for_some_days_and_sees_only_what_is_for_them() throws Exception {
        desk.says("sam", "page", "at", "127.0.0.1,127.0.0.2:0", "pin", "2468");
        desk.says("sam", "share", "card", "0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        var sam = samsPhone("sam's phone");
        var shown = sam.says("pair", "invite", "yes", "name", "Lee", "groups", "friends", "for", "3d", "outside", "yes");
        assertThat(shown.path("url").asText()).startsWith("https://127.0.0.2");
        var lee = new PretendPhone(desk, clock);
        lee.scan(code(shown), "Lee");
        var p = sam.says("paired", "pairing", shown.path("pairing").asText());
        assertThat(p.path("says").toString()).contains("Lee will be in the house, until " + new Words(desk.program.house().list(), clock.instant()).day(clock.instant().plus(Duration.ofDays(3))));
        sam.sign(p);
        assertThat(lee.says("status").path("machines")).isEmpty();
        assertThatThrownBy(() -> lee.says("people")).hasMessageContaining("for whoever lends or lets people in");
        sam.change("allow", "who", "Lee", "what", "cards", "for", "2d");
        assertThat(lee.says("status").path("machines").findValuesAsText("name")).containsExactly("desk");
        clock.pass(Duration.ofDays(3).plusMinutes(5));
        assertThatThrownBy(() -> lee.says("status")).hasMessageContaining("does not know this phone");
        desk.program.house().service().speak();
        assertThatThrownBy(() -> sam.says("pair", "invite", "yes", "name", "Max", "for", "900d")).hasMessageContaining("from ten minutes to a year");
    }

    @Test
    void who_waits_at_a_computer_is_not_told_to_phones() throws Exception {
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        assertThat(samsPhone("sam's phone").says("people").toString()).contains("sam").doesNotContain("Kim", "waiting");
    }

    @Test
    void a_certificate_that_is_renewed_is_vouched_for_by_the_same_authority() throws Exception {
        var at = desk.home.state().resolve("page/127.0.0.1");
        var before = PageCertificate.own(at, "127.0.0.1");
        var store = java.security.KeyStore.getInstance("PKCS12");
        var pass = Files.readString(at.resolve("page.p12.key")).strip();
        try (var in = Files.newInputStream(at.resolve("page.p12"))) { store.load(in, pass.toCharArray()); }
        var tool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        // One that ends in a month takes the place of the one that is there.
        var script = "set -e; s='" + at.resolve("page.p12") + "'; k=\"'" + tool + "' -keystore '$s' -storepass " + pass + "\"; eval \"$k -delete -alias page\"; eval \"$k -genkeypair -alias page -keyalg EC -groupname secp256r1 -validity 30 -dname 'CN=Page at 127.0.0.1'\"";
        assertThat(Ends.code(new ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start(), 30)).isZero();
        var after = PageCertificate.own(at, "127.0.0.1");
        assertThat(after.authority).isEqualTo(before.authority);
        assertThat(after.fingerprint()).isNotEqualTo(before.fingerprint());
        vouches(at, "ip:127.0.0.1", List.of("dns:bank.example"));
    }

    @Test
    void what_takes_the_passphrase_is_not_done_from_a_phone() throws Exception {
        var sam = samsPhone("sam's phone");
        var kim = invited(sam, "Kim", "household");
        for (int i = 0; i < 6; i++) assertThatThrownBy(() -> sam.change("group-add", "group", "admins", "person", "Kim")).hasMessageContaining("takes the passphrase");
        assertThatThrownBy(() -> sam.change("put-out", "person", "Kim", "lost", "yes")).hasMessageContaining("takes the passphrase");
        for (var c : List.of("machine-in", "machine-out", "program-add", "let-in", "renew", "phone-remove")) assertThatThrownBy(() -> sam.change(c, "name", "x")).hasMessageContaining("cannot be done from a phone");
        desk.confirmedBy(kim.key, Trial.PASSPHRASE, "confirm", "person", "Kim"); // their key is on their phone, and whoever manages is somebody whom the house has confirmed
        assertThat(desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim").toString()).as("and it was not counted as guessing").contains("Kim will be in admins");
    }

    @Test
    void a_phone_that_is_given_up_is_out_and_what_was_meant_is_signed_again() throws Exception {
        var phone = samsPhone("sam's phone");
        var second = samsPhone("sam's phone");
        assertThat(desk.says("sam", "phones").path("phones").findValuesAsText("name")).containsExactlyInAnyOrder("sam's phone", "sam's phone 2");
        second.change("allow", "who", "household", "what", "cards");
        second.change("allow", "who", "everyone", "what", "cards");
        var out = desk.change("sam", Trial.PASSPHRASE, "phone-remove", "phone", "sam's phone 2", "without", "2");
        assertThat(out.toString()).contains("will not be sam's any more", "1. ", "2. (left out)");
        assertThatThrownBy(() -> second.says("status")).hasMessageContaining("does not know this phone");
        assertThat(lines(phone.says("gave"))).hasSize(1);
        desk.change("sam", Trial.PASSPHRASE, "phone-remove", "phone", "sam's phone", "lost", "yes");
        assertThatThrownBy(() -> phone.says("status")).hasMessageContaining("does not know this phone");
        assertThat(desk.program.house().list().isKeyRevoked(phone.key.id())).isTrue();
    }

    @Test
    void what_a_phone_took_back_stays_taken_back_when_the_phone_goes() throws Exception {
        for (var how : List.of("", "lost")) {
            var phone = samsPhone("phone " + how);
            desk.change("sam", "2468", "allow", "who", "household", "what", "cards");
            var id = phone.says("gave").path("lines").get(0).path("id").asText();
            phone.change("stop", "id", id);
            if (how.isEmpty()) desk.change("sam", Trial.PASSPHRASE, "phone-remove", "phone", "phone");
            else desk.change("sam", Trial.PASSPHRASE, "phone-remove", "phone", "phone lost", "lost", "yes");
            assertThat(desk.program.house().list().records(clock.instant()).stream().filter(r -> r.id().startsWith(id)).findFirst().map(r -> desk.program.house().list().problemWith(r, clock.instant())).orElse("gone")).as(how).isNotEmpty();
        }
    }

    @Test
    void what_an_agent_proposes_waits_on_the_phone_of_its_person_only() throws Exception {
        var sam = samsPhone("sam's phone");
        var kim = invited(sam, "Kim", "household");
        desk.change("sam", "2468", "program-add", "name", "library");
        desk.says("sam", "propose", "as", "library", "who", "library", "what", "models", "tokens", "5000");
        assertThat(kim.says("proposals").path("proposals")).isEmpty();
        assertThatThrownBy(() -> kim.says("decline", "machine", "desk", "number", "1")).hasMessageContaining("no proposal 1");
        var p = sam.says("proposals").path("proposals").get(0);
        assertThat(p.path("says").asText()).startsWith("Library may use any model of the house, 5,000 tokens a day");
        sam.change("allow", "who", p.path("args").path("who").asText(), "what", p.path("args").path("what").asText(), "tokens", p.path("args").path("tokens").asText());
        sam.says("decline", "machine", p.path("machine").asText(), "number", p.path("number").asText());
        assertThat(sam.says("proposals").path("proposals")).isEmpty();
        assertThat(lines(sam.says("gave")).toString()).contains("Library may use any model");
    }

    @Test
    void a_phone_says_which_name_it_read_and_signs_nothing_for_somebody_whom_the_house_calls_otherwise() throws Exception {
        var sam = samsPhone("sam's phone");
        invited(sam, "Kim", "household");
        invited(sam, "Lee", "household");
        var people = new java.util.HashMap<String, String>();
        sam.says("people").path("people").forEach(p -> people.put(p.path("name").asText(), p.path("digits").asText()));
        assertThat(people.get("Kim")).matches("[0-9a-f]{16}");
        assertThatThrownBy(() -> sam.change("allow", "who", "person:id:" + people.get("Lee"), "named", "Kim", "what", "cards")).hasMessage("whom you read as 'Kim' is called 'Lee' in the house's list. Look again whom you mean");
        sam.change("allow", "who", "person:id:" + people.get("Lee"), "named", "Lee", "what", "cards");
        assertThat(sam.signed.get(sam.signed.size() - 1)).as("the name is under the signature").contains("called").contains("Lee");
        // A place in a group too.
        assertThatThrownBy(() -> sam.change("group-add", "group", "friends", "person", "id:" + people.get("Lee"), "named", "Kim")).hasMessageStartingWith("whom you read as 'Kim' is called 'Lee'");
        assertThatThrownBy(() -> sam.change("group-remove", "group", "household", "person", "id:" + people.get("Lee"), "named", "Kim")).hasMessageStartingWith("whom you read as 'Kim' is called 'Lee'");
        sam.change("group-add", "group", "friends", "person", "id:" + people.get("Lee"), "named", "Lee");
        assertThat(sam.signed.get(sam.signed.size() - 1)).contains("membership").contains("called").contains("Lee");
    }

    @Test
    void mine_is_said_from_a_phone_through_the_door_of_the_machine() throws Exception {
        desk.says("sam", "share", "card", "0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        var sam = samsPhone("sam's phone");
        assertThat(sam.says("mine", "machine", "desk", "minutes", "120").path("text").asText()).startsWith("yours for 2 hours");
        assertThat(sam.says("status").path("machines").get(0).path("hand").asBoolean()).isTrue();
        assertThat(sam.says("mine", "machine", "desk", "release", "yes").path("text").asText()).startsWith("released").doesNotContain("But");
        // What somebody at the machine itself said holds for its cameras, and whoever releases it from elsewhere hears so: also where it lends none.
        desk.says("robin", "mine", "minutes", "60");
        assertThat(sam.says("mine", "machine", "desk", "release", "yes").path("text").asText()).startsWith("released").contains("But somebody at that machine itself said that it is theirs, and that holds for a camera or a microphone, if it lends one, until the same account or root releases it there");
        assertThat(sam.says("mine", "machine", "desk", "minutes", "5").path("text").asText()).doesNotContain("But");
        desk.says("robin", "mine", "release", "yes");
        assertThat(sam.says("mine", "machine", "desk", "release", "yes").path("text").asText()).doesNotContain("But");
        assertThat(sam.says("look", "machine", "desk").path("text").asText()).contains("card");
    }

    @Test
    void connections_that_say_nothing_do_not_keep_a_phone_out() throws Exception {
        var held = new ArrayList<java.net.Socket>();
        try {
            var phone = samsPhone("sam's phone");
            phone.says("me"); // so it is no stranger
            for (int from = 2; from < 12; from++) for (int i = 0; i < 100; i++) { // ten devices, each with more than anybody needs
                java.net.Socket s;
                // On a busy machine the page hangs up on one of these before it is even connected ("Broken pipe"):
                // that is the page taking no more from there, which is what this test is about, and no failure.
                try { s = new java.net.Socket("127.0.0.1", desk.program.pagePort(), java.net.InetAddress.getByName("127.0.0." + from), 0); } catch (java.io.IOException takesNoMore) { continue; }
                held.add(s);
                try { s.getOutputStream().write(0x16); } catch (java.io.IOException hungUp) { /* it has enough */ }
            }
            var again = new PretendPhone(desk, clock); // on new connections
            again.key = phone.key;
            again.person = phone.person;
            again.house = phone.house;
            again.machine = phone.machine;
            assertThat(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try { return again.says("me").path("name").asText(); } catch (Exception e) { throw new IllegalStateException(e); }
            }).get(20, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("sam"); // not kept out; on a machine that runs many tests at a time five seconds were too few
        } finally {
            for (var s : held) s.close();
        }
    }

    /** Found in review: whoever asks and does not read, or sends a letter every few seconds, held a connection for ever. */
    @Test
    void nobody_holds_a_connection_by_reading_or_writing_slowly() throws Exception {
        var tls = javax.net.ssl.SSLContext.getInstance("TLS");
        tls.init(null, new javax.net.ssl.TrustManager[]{new javax.net.ssl.X509ExtendedTrustManager() {
            @Override public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a, java.net.Socket s) { }
            @Override public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a, java.net.Socket s) { }
            @Override public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a, javax.net.ssl.SSLEngine e) { }
            @Override public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a, javax.net.ssl.SSLEngine e) { }
            @Override public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) { }
            @Override public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a) { }
            @Override public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
        }}, null);
        try (var s = tls.getSocketFactory().createSocket("127.0.0.1", desk.program.pagePort())) {
            var out = s.getOutputStream();
            long begun = System.nanoTime();
            assertThatThrownBy(() -> {
                for (var c : ("GET / HTTP/1.1\r\nX: " + "x".repeat(60)).toCharArray()) {
                    out.write(c);
                    out.flush();
                    Thread.sleep(500);
                }
            }).isInstanceOf(java.io.IOException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - begun)).isLessThan(Duration.ofSeconds(16));
        }
    }

    @Test
    void the_house_goes_on_when_the_page_cannot_be_served() throws Exception {
        try (var taken = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            assertThatThrownBy(() -> desk.says("sam", "page", "at", "127.0.0.1:" + taken.getLocalPort(), "pin", "2468")).hasMessageContaining("nothing can listen");
            assertThat(desk.program.pagePort()).as("the one there was").isPositive();
            desk.program.home.keep(desk.program.home.settings().withPage(new Home.ServedPage("127.0.0.1", taken.getLocalPort(), null, null, null)));
            desk.restart();
            assertThat(desk.says("sam", "status").path("house").asText()).isEqualTo("home");
            assertThat(desk.program.pageProblem()).contains("nothing can listen");
        }
        assertThatThrownBy(() -> desk.says("kid", "page", "not", "yes")).as("not for everybody to say").hasMessageContaining("does not know you");
        desk.says("sam", "page", "not", "yes", "pin", "2468");
        assertThatThrownBy(() -> desk.says("sam", "pair")).hasMessageContaining("no machine serves the page");
    }

    @Test
    void the_certificate_of_the_page_can_vouch_for_its_own_address_and_nothing_else() throws Exception {
        vouches(desk.home.state().resolve("page/127.0.0.1"), "ip:127.0.0.1", List.of("ip:127.0.0.2", "ip:::1", "dns:bank.example", "dns:localhost"));
    }

    @Test
    void and_one_for_a_name_for_that_name_only() throws Exception {
        PageCertificate.own(dir.resolve("named"), "hermod.home.arpa");
        vouches(dir.resolve("named"), "dns:hermod.home.arpa", List.of("ip:127.0.0.1", "ip:::1", "dns:bank.example", "dns:home.arpa"));
    }

    private void vouches(Path at, String own, List<String> others) throws Exception {
        var store = java.security.KeyStore.getInstance("PKCS12");
        var pass = Files.readString(at.resolve("page.p12.key")).strip();
        try (var in = Files.newInputStream(at.resolve("page.p12"))) { store.load(in, pass.toCharArray()); }
        var authority = (java.security.cert.X509Certificate) store.getCertificate("authority");
        assertThat(authority.getBasicConstraints()).as("it makes no other authorities").isZero();
        assertThat(accepted(authority, (java.security.cert.X509Certificate) store.getCertificate("page"))).isTrue();
        // Whoever stole its key signs for another address and for a bank.
        var copy = dir.resolve("stolen.p12");
        Files.copy(at.resolve("page.p12"), copy);
        for (var name : others) assertThat(accepted(authority, forged(copy, pass, name))).as(name).isFalse();
        assertThat(accepted(authority, forged(copy, pass, own))).as("the forging itself works").isTrue();
        assertThat(Files.getPosixFilePermissions(at.resolve("page.p12"))).hasSize(2);
    }

    private static boolean accepted(java.security.cert.X509Certificate authority, java.security.cert.X509Certificate leaf) throws Exception {
        var p = new java.security.cert.PKIXParameters(java.util.Set.of(new java.security.cert.TrustAnchor(authority, null)));
        p.setRevocationEnabled(false);
        try { // Java looks at the limits of what is in the chain, and not at those of what it trusts; so it is put in both
            java.security.cert.CertPathValidator.getInstance("PKIX").validate(java.security.cert.CertificateFactory.getInstance("X.509").generateCertPath(List.of(leaf, authority)), p);
            return true;
        } catch (java.security.cert.CertPathValidatorException e) {
            return false;
        }
    }

    private java.security.cert.X509Certificate forged(Path store, String pass, String name) throws Exception {
        var tool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        var out = Files.createTempFile(dir, "leaf", ".pem");
        var script = "set -e; t='" + tool + "'; s='" + store + "'; \"$t\" -delete -alias x -keystore \"$s\" -storepass " + pass + " >/dev/null 2>&1 || true; "
            + "\"$t\" -genkeypair -alias x -keyalg EC -groupname secp256r1 -dname 'CN=no name' -keystore \"$s\" -storepass " + pass + " 2>/dev/null; "
            + "\"$t\" -certreq -alias x -keystore \"$s\" -storepass " + pass + " 2>/dev/null | \"$t\" -gencert -alias authority -ext san=" + name + " -ext eku=serverAuth -rfc -keystore \"$s\" -storepass " + pass + " 2>/dev/null > '" + out + "'";
        assertThat(Ends.code(new ProcessBuilder("sh", "-c", script).start(), 30)).isZero();
        try (var in = Files.newInputStream(out)) { return (java.security.cert.X509Certificate) java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(in); }
    }

    @Test
    void the_link_says_by_what_the_house_is_known_at_the_address_that_it_leads_to() throws Exception {
        // A phone that knows nothing of the house yet can only believe what it is shown. What it is shown comes from the
        // screen of somebody of the house, so the link says there which authority the page has at that address.
        try (var probe = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.2"))) { /* this machine has a second address to itself */ }
        catch (java.io.IOException none) { org.junit.jupiter.api.Assumptions.abort("no second address to serve at"); }
        int port;
        try (var s = new java.net.ServerSocket(0)) { port = s.getLocalPort(); }
        desk.says("sam", "page", "at", "127.0.0.1,127.0.0.2:" + port, "pin", "2468");
        clock.pass(Duration.ofMinutes(1));
        var home = desk.says("sam", "pair").path("url").asText();
        var outside = desk.says("sam", "pair", "outside", "yes").path("url").asText();
        var first = Pairings.print(PageCertificate.own(desk.home.state().resolve("page/127.0.0.1"), "127.0.0.1").authority);
        var second = Pairings.print(PageCertificate.own(desk.home.state().resolve("page/127.0.0.2"), "127.0.0.2").authority);
        assertThat(first).hasSize(43).isNotEqualTo(second);
        assertThat(home).matches("https://127\\.0\\.0\\.1:" + port + "/#[A-Za-z0-9_-]{22}\\." + java.util.regex.Pattern.quote(first));
        assertThat(outside).as("each address has an authority of its own, and the link names the one of the address that it leads to").matches("https://127\\.0\\.0\\.2:" + port + "/#[A-Za-z0-9_-]{22}\\." + java.util.regex.Pattern.quote(second));
        // A phone that takes the whole end of the link for the code is one that does not know of this yet: the page takes what stands before the dot.
        var phone = new PretendPhone(desk, clock);
        phone.scan(code(desk.says("sam", "pair")), "sam's phone");
    }
}
