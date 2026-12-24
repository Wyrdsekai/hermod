package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.phone.Confirming;
import org.wyrdsekai.hermod.phone.Identity;
import org.wyrdsekai.hermod.phone.NotSigned;
import org.wyrdsekai.hermod.phone.Pairing;
import org.wyrdsekai.hermod.phone.Refused;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.wyrdsekai.hermod.node.AppsHouse.b64;
import static org.wyrdsekai.hermod.node.AppsHouse.json;

/**
 * The library of the apps and the real house: whoever joins by the picture of {@code hermod invite --confirm} is confirmed from
 * the beginning, and {@code hermod confirm} is answered by the phone with which somebody joined, and by no other.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AnAppAnswersThePictureOfTheHouseTest {

    @TempDir Path dir;
    private AppsHouse h;

    @BeforeEach void aHouse() throws Exception { h = new AppsHouse(dir); }
    @AfterEach void stop() { if (h != null) h.close(); }

    private JsonNode look(String what, JsonNode shown) throws Exception { return h.desk.says("sam", what, "pairing", shown.path("pairing").asText()); }

    private void signed(JsonNode plan, String with, String typed) throws Exception { h.desk.says("sam", "sign", "plan", plan.path("plan").asText(), with, typed); }

    /** Robin joins with a phone, by an invitation that sam's PIN signs. */
    private AppsHouse.App robin() throws Exception {
        var shown = h.desk.says("sam", "pair", "invite", "yes", "name", "Robin");
        var robin = h.answers(shown.path("url").asText(), "Robin");
        signed(look("paired", shown), "pin", "2468");
        return robin;
    }

    private void answers(AppsHouse.App by, Identity as, JsonNode shown) throws Exception {
        Confirming.INSTANCE.answer(h.page(), Pairing.INSTANCE.look(h.page(), shown.path("url").asText()), as, by.key());
    }

    /** As the apps do it: the library notes the picture, and says what a refusal can mean. */
    private String answers(AppsHouse.App by, JsonNode shown) throws Exception { return by.giving().answers(h.page(), Pairing.INSTANCE.look(h.page(), shown.path("url").asText())); }

    private static String first(AppsHouse.App of) { return Confirming.INSTANCE.standing(of.phone().getIdentity(), of.key().getSpki(), of.giving().looks(false)); }
    private static String after(AppsHouse.App of) { return Confirming.INSTANCE.says(of.giving().looks(true)); }

    private String today() { return java.time.format.DateTimeFormatter.ofPattern("d MMMM uuuu", java.util.Locale.ENGLISH).format(h.clock.instant().atZone(java.time.ZoneOffset.UTC)); }

    private boolean isConfirmed(AppsHouse.App who) { return who.giving().looks(false).isConfirmed(); }

    /** The house's own key says that some key is somebody's, by this name. */
    private org.wyrdsekai.hermod.SigningKey houseSays(String name) throws Exception {
        var key = org.wyrdsekai.hermod.SigningKey.generate();
        houseSays(key.publicKey(), name);
        return key;
    }

    private void houseSays(byte[] key, String name) throws Exception {
        var list = h.desk.program.house().list();
        var houses = LockedSecret.read(h.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray()).houseKey();
        assertThat(list.add(list.next(new RecordBody.Person(key, name), houses, Duration.ofDays(300), h.clock.instant()), h.clock.instant()).reason()).isEmpty();
    }

    @Test
    void whoever_joins_by_the_houses_own_picture_is_confirmed_from_the_beginning() throws Exception {
        var shown = h.desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Robin", "groups", "household");
        var url = shown.path("url").asText();
        assertThat(url).startsWith("hermod:invite:").contains("/" + h.house + "#");
        assertThat(Pairing.INSTANCE.base(url)).as("the app finds the page by it").isEqualTo("https://127.0.0.1:0");
        assertThatThrownBy(() -> Pairing.INSTANCE.typed(url)).isInstanceOf(IllegalArgumentException.class);
        var robin = h.answers(url, "Robin");
        assertThat(robin.phone().isKnown()).isFalse();
        signed(look("paired", shown), "passphrase", Trial.PASSPHRASE);
        assertThat(robin.phone().isKnown()).isTrue();
        assertThat(first(robin)).isEqualTo("Confirmed by the house, as Robin, on " + today() + ".");
    }

    @Test
    void the_phone_with_which_somebody_joined_answers_and_reads_for_itself_that_it_is_confirmed() throws Exception {
        var robin = robin();
        var me = robin.phone().getIdentity();
        assertThat(isConfirmed(robin)).as("let in by sam, and no more").isFalse();
        var shown = h.desk.says("sam", "confirm", "person", "Robin");
        Confirming.INSTANCE.check(shown.path("url").asText(), me);
        var asking = Confirming.INSTANCE.asking(Pairing.INSTANCE.look(h.page(), shown.path("url").asText()), me, robin.key().getSpki());
        assertThat(asking.getSays()).endsWith("asks whether this phone is Robin's own.");
        assertThat(look("confirmed", shown).path("answered").asBoolean()).as("nothing before the yes").isFalse();
        answers(robin, me, shown);
        answers(robin, me, shown); // as an app does that did not hear whether it arrived: by one key it is one answer
        assertThat(isConfirmed(robin)).as("an answer is not a confirming").isFalse();
        var plan = look("confirmed", shown);
        assertThat(plan.path("says").toString()).doesNotContain("igits");
        signed(plan, "passphrase", Trial.PASSPHRASE);
        assertThat(first(robin)).isEqualTo("Confirmed by the house, as Robin, on " + today() + ".");
    }

    /** It says so in every place where it could. The phone reads the house's line, about the key that it signs with itself. */
    @Test
    void that_all_is_well_the_machine_with_the_page_can_say_as_often_as_it_likes() throws Exception {
        var robin = robin();
        h.lie = a -> { if (a.path("data") instanceof ObjectNode d) d.put("confirmed", true); return a; };
        assertThat(json(robin.phone().call("me", Map.of())).path("confirmed").asBoolean()).isTrue();
        assertThat(isConfirmed(robin)).isFalse();
        // The line of somebody whom the house did confirm, and one about Robin that sam signed as if it were the house.
        var kims = robin.phone().call("record", Map.of("person", "Kim"));
        h.lies("record", a -> a.set("data", json(kims)));
        assertThat(isConfirmed(robin)).as("Kim's").isFalse();
        var sams = KeyFile.load(h.desk.home.state().resolve("people/sam-key.json"));
        var oneMoment1 = h.clock.instant(); // read once: when a record is signed and from when it counts are one moment
        var forged = HouseRecord.sign(new RecordBody.Person(robin.key().getSpki(), "Robin"), h.house, h.house, AppsHouse.named(h.house), oneMoment1, oneMoment1, Duration.ofDays(9));
        h.lies("record", a -> { var all = (com.fasterxml.jackson.databind.node.ArrayNode) json(kims).path("records"); all.remove(1); all.addObject().put("signed", b64(forged.signedBytes())).put("signature", b64(sams.sign(forged.signedBytes()))); return a.set("data", PretendPhone.object().set("records", all)); });
        assertThat(isConfirmed(robin)).as("a forged one").isFalse();
        h.lie = a -> a;
        // Lee is confirmed, and this phone is one that was added to Lee's: it says nothing of it.
        h.confirm("Lee");
        var lees = h.phoneOf("lee", "3333");
        assertThat(isConfirmed(lees)).isFalse();
    }

    /** Another key by Robin's very name is said with its day; kept back, or signed by anybody else, it is as if nothing were known. */
    @Test
    void that_the_house_confirmed_another_by_this_name_is_seen_and_that_nothing_is_shown_is_no_alarm() throws Exception {
        var robin = robin();
        assertThat(robin.giving().looks(false).isSettled()).isFalse();
        h.clock.pass(Duration.ofDays(1));
        var sly = houseSays("Robin");
        assertThat(first(robin)).isEqualTo("On " + today() + " the house confirmed another phone or computer as Robin. If that one is your own and you still have it, all is well. If you lost it, or never had another, tell whoever has the passphrase of the house.");
        assertThat(robin.giving().looks(false).isSettled()).as("no picture was answered here: it asks").isFalse();
        h.lies("record", a -> { if (h.askedWith.contains("confirmed")) ((ArrayNode) a.path("data").path("records")).remove(1); return a; });
        assertThat(first(robin)).startsWith("This phone has not seen that the house has confirmed you");
        var oneMoment2 = h.clock.instant(); // read once: when a record is signed and from when it counts are one moment
        var forged = HouseRecord.sign(new RecordBody.Person(sly.publicKey(), "Robin"), h.house, h.house, AppsHouse.named(h.house), oneMoment2, oneMoment2, Duration.ofDays(9));
        h.lies("record", a -> { if (h.askedWith.contains("confirmed")) { var all = (ArrayNode) a.path("data").path("records"); all.remove(1); all.addObject().put("signed", b64(forged.signedBytes())).put("signature", b64(sly.sign(forged.signedBytes()))); } return a; });
        assertThat(robin.giving().looks(false).isSettled()).isFalse();
        // Nonsense takes nothing away but the answer: the first screen is there all the same.
        for (var odd : List.<UnaryOperator<ObjectNode>>of(a -> a.put("data", 5), a -> a.putNull("data"), a -> { a.putArray("data"); return a; }, a -> { a.putObject("data").put("records", "x"); return a; }, a -> PretendPhone.object().put("talk", 5))) {
            for (var of : List.of("person", "confirmed")) {
                h.lie = a -> h.asked.equals("record") && h.askedWith.contains("\"" + of + "\"") ? odd.apply(a) : a;
                assertThat(robin.giving().looks(false).isSettled()).isFalse();
            }
        }
    }

    /** A name that is only like Robin's can be an honest person's: nobody is sent to take anything back. */
    @Test
    void somebody_whose_name_is_only_like_this_one_gets_the_milder_sentence() throws Exception {
        var robin = robin();
        h.clock.pass(Duration.ofDays(1));
        houseSays("Robln");
        assertThat(robin.giving().looks(false).isSettled()).as("another name altogether").isFalse();
        houseSays("Rob1n");
        assertThat(robin.giving().looks(false).isSettled()).as("the figure one is an l, and no i").isFalse();
        houseSays("R0bin");
        assertThat(first(robin)).isEqualTo("On " + today() + " the house confirmed somebody as R0bin, whose name looks like yours. If that is not somebody you know, tell whoever looks after the house.");
    }

    /** Robin lost a phone and was invited anew. The line of the lost one is shown alone, without what took it back. It could be anybody's: only Robin knows whether there was another phone. */
    @Test
    void of_a_line_from_before_this_phone_its_person_is_asked_and_not_told() throws Exception {
        houseSays("Robin");
        var then = today();
        h.clock.pass(Duration.ofDays(3));
        var list = h.desk.program.house().list();
        var before = list.confirmedAs("Robin", h.clock.instant()).getFirst();
        var kept = list.confirmed(before, h.clock.instant()).record();
        var line = PretendPhone.object().put("signed", b64(kept.signedBytes())).put("signature", b64(kept.signature()));
        h.desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Robin");
        var robin = robin();
        h.lies("record", a -> { if (h.askedWith.contains("confirmed")) ((ArrayNode) a.path("data").path("records")).add(line); return a; }); // the old line, which the house has taken back
        assertThat(first(robin)).isEqualTo("On " + then + " the house confirmed another phone or computer as Robin. If that one is your own and you still have it, all is well. If you lost it, or never had another, tell whoever has the passphrase of the house.");
        assertThat(after(robin)).as("and right after an answer it says nothing at all").startsWith("This phone has not seen yet");
    }

    /**
     * The false yes: the house confirmed this phone once and took that back, somebody else answers a picture first, and the
     * machine with the page shows this phone its old line.
     */
    @Test
    void a_line_from_after_the_answer_counts_with_five_minutes_for_the_clocks_and_an_older_one_does_not() throws Exception {
        var robin = robin();
        var shown = h.desk.says("sam", "confirm", "person", "Robin");
        houseSays(robin.key().getSpki(), "Robin");
        var then = today();
        h.clock.pass(Duration.ofSeconds(290));
        assertThat(answers(robin, shown)).isEmpty();
        assertThat(robin.giving().looks(true).isConfirmed()).as("clocks differ").isTrue();
        assertThat(robin.paper().text).as("and the picture is done with").doesNotContain("picture");
        h.clock.pass(Duration.ofSeconds(20));
        robin.paper().text = robin.paper().text.replaceFirst("^\\{", "{\"picture\":{\"name\":\"Robin\",\"at\":" + h.clock.instant().toEpochMilli() + "},");
        robin = h.app(robin.phone().getIdentity(), robin.key(), robin.paper());
        assertThat(robin.giving().looks(true).isConfirmed()).isFalse();
        for (var says : List.of(after(robin), first(robin))) assertThat(says).startsWith("The house had confirmed this phone before, as Robin, on " + then + ".");
        // Sly, whom the house confirms now, is what it says before that; and by a new line of its own it is confirmed again.
        var sly = houseSays("Robin");
        assertThat(after(robin)).startsWith("On " + today() + " the house confirmed another phone or computer as Robin. If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now.");
        assertThat(sly.id()).isNotEqualTo(robin.phone().getIdentity().getPerson());
        h.clock.pass(Duration.ofSeconds(1));
        houseSays(robin.key().getSpki(), "Robin.");
        assertThat(robin.giving().looks(true).isConfirmed()).isTrue();
    }

    /**
     * The code is still open: Robin's answer is taken as Sly's was, and nothing is said to Robin of another. The machine with the
     * page has spoiled it on the way, so the computer finds only Sly's, and the house confirms Sly. Robin's phone has the name in
     * the picture, looks on, and comes to its warning by the line that the house signed.
     */
    @Test
    void a_phone_that_comes_second_while_the_code_is_open_is_told_nothing_and_finds_the_line_for_the_other() throws Exception {
        var robin = robin();
        var url = h.desk.says("sam", "pair", "invite", "yes", "name", "Sly");
        var sly = h.answers(url.path("url").asText(), "Sly");
        signed(look("paired", url), "pin", "2468");
        var shown = h.desk.says("sam", "confirm", "person", "Sly"); // as a list says it in which Sly has the name that was meant
        assertThat(answers(sly, shown)).isEmpty();
        assertThat(first(robin)).startsWith("This phone has not seen that");
        assertThatThrownBy(() -> robin.phone().call("record", Map.of("confirmed", "Sly"))).isInstanceOf(Refused.class).hasMessage("that is told to whoever is called so, and to a phone by which the house asked for that name");
        h.changesWhatIsSent = q -> q.has("seal") ? q.put("seal", b64(new byte[32])) : q;
        assertThat(answers(robin, shown)).as("taken, and no word of another").isEmpty();
        h.changesWhatIsSent = q -> q;
        assertThat(robin.giving().looks(true).isSettled()).as("nobody has typed it yet").isFalse();
        signed(look("confirmed", shown), "passphrase", Trial.PASSPHRASE);
        assertThat(after(robin)).startsWith("On " + today() + " the house confirmed another phone or computer as Sly. If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now.");
        var next = h.app(robin.phone().getIdentity(), robin.key(), robin.paper());
        h.clock.pass(Duration.ofDays(2));
        assertThat(first(next)).as("and two days later, after a new start, on the first screen").contains("the house confirmed another phone or computer as Sly. If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now.");
        h.clock.pass(Duration.ofDays(6));
        assertThat(next.giving().looks(false).isSettled()).as("the machine with the page tells it for a week").isFalse();
        assertThat(sly.giving().looks(false).isConfirmed()).isTrue();
    }

    /**
     * The usual order of things: Sly answered, the computer has read it and closed the picture, and then Robin scans it. Robin's
     * phone is told that another was first, and may ask for that name. Its answer is kept all the same: where the passphrase is
     * not typed yet, nothing is signed any more, and where it was, Robin's phone comes to its warning by the line for Sly.
     */
    @Test
    void a_phone_that_comes_after_the_computer_has_looked_is_told_that_another_was_first_and_looks_on() throws Exception {
        var robin = robin();
        var url = h.desk.says("sam", "pair", "invite", "yes", "name", "Sly");
        var sly = h.answers(url.path("url").asText(), "Sly");
        signed(look("paired", url), "pin", "2468");
        assertThatThrownBy(() -> Pairing.INSTANCE.look(h.page(), url.path("url").asText())).as("the invitation, before any words are written down").isInstanceOf(Refused.class).hasMessage("another phone has used this QR code already");
        var shown = h.desk.says("sam", "confirm", "person", "Sly");
        answers(sly, shown);
        var plan = look("confirmed", shown); // closed
        h.clock.pass(Duration.ofMinutes(9));
        assertThat(Confirming.INSTANCE.asking(Pairing.INSTANCE.look(h.page(), shown.path("url").asText()), robin.phone().getIdentity(), robin.key().getSpki()).isAnswerable()).isTrue();
        assertThat(answers(robin, shown)).startsWith("Another phone or computer may have answered this picture before yours.").contains("another phone has used this QR code already");
        assertThatThrownBy(() -> look("confirmed", shown)).as("the computer hears nothing of it").hasMessage("that picture is good no more; show a new one");
        assertThatThrownBy(() -> signed(plan, "passphrase", Trial.PASSPHRASE)).hasMessageStartingWith("two different keys answered this code, and nothing is signed").hasMessageContaining("that of 'Sly'").hasMessageContaining("that of 'Robin'");
        for (var phone : List.of(robin, sly)) assertThat(after(phone)).startsWith("This phone has not seen yet that the house has confirmed it.");
        // The next one, and Robin comes only when it is signed.
        h.settle();
        var next = h.desk.says("sam", "confirm", "person", "Sly");
        answers(sly, next);
        signed(look("confirmed", next), "passphrase", Trial.PASSPHRASE);
        assertThat(answers(robin, next)).startsWith("Another phone or computer may have answered this picture before yours.");
        assertThat(after(robin)).startsWith("On " + today() + " the house confirmed another phone or computer as Sly. If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now.");
        h.clock.pass(Duration.ofMinutes(2));
        assertThatThrownBy(() -> Pairing.INSTANCE.look(h.page(), shown.path("url").asText())).as("after its ten minutes it is not known").isInstanceOf(Refused.class).hasMessageStartingWith("Another phone or computer may have answered this picture before yours.").hasMessageContaining("The picture can also have run out");
    }

    /** Both answers arrive while the code is open: the computer signs nothing, and neither phone says that anybody was confirmed. */
    @Test
    void where_two_phones_answer_an_open_code_nothing_is_signed_and_both_say_that_they_have_seen_nothing() throws Exception {
        var robin = robin();
        var url = h.desk.says("sam", "pair", "invite", "yes", "name", "Sly");
        var sly = h.answers(url.path("url").asText(), "Sly");
        signed(look("paired", url), "pin", "2468");
        var shown = h.desk.says("sam", "confirm", "person", "Robin");
        assertThat(answers(sly, shown)).isEmpty();
        assertThat(answers(robin, shown)).isEmpty();
        assertThatThrownBy(() -> look("confirmed", shown)).hasMessageStartingWith("two different keys answered this code, and nothing is signed");
        for (var phone : List.of(robin, sly)) assertThat(after(phone)).startsWith("This phone has not seen yet that the house has confirmed it.");
        assertThat(answers(robin, shown)).as("and now it is over").startsWith("Another phone or computer may have answered this picture before yours.");
    }

    /** Lines that would push another's out, or be written for a key that nobody showed. */
    @Test
    void who_scanned_a_picture_is_kept_only_for_whoever_signed_for_it_and_nobody_fills_anothers_place() throws Exception {
        var clock = h.clock;
        var pairings = new Pairings(clock);
        var kim = org.wyrdsekai.hermod.SigningKey.generate();
        java.util.function.BiFunction<org.wyrdsekai.hermod.SigningKey, String, Pairings.Answer> right = (key, id) -> new Pairings.Answer(key.publicKey(), "", new byte[32], key.sign(Pairings.toConfirm(h.house, key.id(), id, "here")), "here");
        java.util.function.BiConsumer<String, Pairings.Answer> sends = (id, a) -> { pairings.scanned(id, a, h.house); try { pairings.answer(id, a); } catch (IllegalArgumentException late) { /* another was first */ } };
        java.util.function.BiFunction<String, String, String> shows = (who, name) -> { var id = Pairings.idToConfirm(Pairings.newCode()); pairings.open(id, who, "confirm", name); return id; };
        var sams = shows.apply("sam", "Kim");
        var signed = right.apply(kim, sams);
        for (var wrong : List.of(new Pairings.Answer(kim.publicKey(), "", signed.seal(), new byte[64], "here"), new Pairings.Answer(kim.publicKey(), "", signed.seal(), signed.proof(), "words"), right.apply(kim, Pairings.idToConfirm(Pairings.newCode())), new Pairings.Answer(kim.publicKey(), "", signed.seal(), signed.proof(), ""))) {
            sends.accept(sams, wrong);
            assertThat(pairings.hasScanned(kim.id(), "Kim")).isFalse();
        }
        sends.accept(sams, signed);
        assertThat(pairings.hasScanned(kim.id(), "Kim")).isTrue();
        // Lee fills pictures of Lee's own: Lee's lines go for it, and Kim's stays.
        var lees = new java.util.ArrayList<org.wyrdsekai.hermod.SigningKey>();
        for (int n = 0; n < 3; n++) {
            var id = shows.apply("lee", "Kim");
            for (int k = 0; k < 12; k++) { var key = org.wyrdsekai.hermod.SigningKey.generate(); sends.accept(id, right.apply(key, id)); if (pairings.hasScanned(key.id(), "Kim")) lees.add(key); }
        }
        assertThat(lees).as("ten for each picture").hasSize(30);
        assertThat(lees.stream().filter(k -> pairings.hasScanned(k.id(), "Kim"))).as("and twenty for all of one person's").hasSize(20);
        assertThat(pairings.hasScanned(kim.id(), "Kim")).isTrue();
    }

    /** What is said of a line from after the answer is said of no other, on whichever screen; and an older one is asked about on the first screen alone. */
    @Test
    void only_a_line_from_after_the_answer_says_that_another_was_confirmed_now() throws Exception {
        var robin = robin();
        houseSays("Robin");
        h.clock.pass(Duration.ofMinutes(6));
        h.settle();
        var shown = h.desk.says("sam", "confirm", "person", "id:" + robin.phone().getIdentity().getPerson(), "name", "Robin B.");
        assertThat(answers(robin, shown)).isEmpty();
        assertThat(after(robin)).startsWith("This phone has not seen yet");
        assertThat(first(robin)).contains("If that one is your own and you still have it, all is well.");
        h.clock.pass(Duration.ofSeconds(1));
        houseSays("Robin");
        for (var says : List.of(after(robin), first(robin))) assertThat(says).endsWith(" the house confirmed another phone or computer as Robin. If that one is your own, all is well. If it is not, tell whoever has the passphrase of the house now.");
    }

    /** Whom somebody put out is let in again by such a picture: their phone still has its house and its key, and answers though the house does not know it. */
    @Test
    void a_phone_that_was_put_out_answers_a_confirming_picture_and_is_back() throws Exception {
        var robin = robin();
        h.desk.change("sam", "2468", "put-out", "person", "Robin");
        assertThat(robin.phone().isKnown()).isFalse();
        var shown = h.desk.says("sam", "let-in", "name", "Robin", "confirm", "yes");
        Confirming.INSTANCE.check(shown.path("url").asText(), robin.phone().getIdentity());
        // Its clock is looked at all the same: the house says that first, and then nothing is answered or written down.
        h.phonesAre = Duration.ofDays(-7);
        assertThatThrownBy(() -> answers(robin, shown)).isInstanceOf(Refused.class).hasMessageContaining("the clock of this phone is wrong");
        assertThat(robin.paper().text).doesNotContain("picture");
        h.phonesAre = Duration.ZERO;
        assertThat(answers(robin, shown)).isEmpty();
        assertThat(robin.paper().text).contains("\"picture\"");
        assertThat(robin.giving().looks(true).isSettled()).as("not known yet, it has seen nothing").isFalse();
        signed(look("confirmed", shown), "passphrase", Trial.PASSPHRASE);
        assertThat(robin.phone().isKnown()).isTrue();
        assertThat(after(robin)).startsWith("Confirmed by the house, as Robin, on " + today() + ".");
    }

    /** A moment that is written down by a wrong clock would let old lines count, or good ones not. So the house is asked first, which refuses such a phone. */
    @Test
    void a_phone_whose_clock_is_wrong_answers_nothing_and_writes_nothing_down() throws Exception {
        var robin = robin();
        var shown = h.desk.says("sam", "confirm", "person", "Robin");
        for (var wrong : List.of(Duration.ofDays(-7), Duration.ofMinutes(-3), Duration.ofMinutes(3))) {
            h.phonesAre = wrong;
            assertThatThrownBy(() -> answers(robin, shown)).as(wrong.toString()).isInstanceOf(Refused.class).hasMessageContaining("the clock of this phone is wrong");
            assertThat(robin.paper().text).doesNotContain("picture");
        }
        assertThat(look("confirmed", shown).path("answered").asBoolean()).isFalse();
        h.phonesAre = Duration.ZERO;
        assertThat(answers(robin, shown)).isEmpty();
        assertThat(robin.paper().text).contains("\"picture\"");
    }

    /** Whom the house has confirmed by a name is told to whoever has that name, and to a phone that scanned a picture with it. Programs are left out. */
    @Test
    void whom_the_house_confirmed_is_told_to_nobody_who_only_asks() throws Exception {
        var robin = robin();
        for (var name : List.of("Kim", "K1m", "library", "sam", "")) assertThatThrownBy(() -> robin.phone().call("record", Map.of("confirmed", name))).as(name).isInstanceOf(Refused.class).hasMessageStartingWith("that is told to whoever is called so");
        for (var own : List.of("Robin", "R0bin")) assertThat(json(robin.phone().call("record", Map.of("confirmed", own))).path("records")).as(own).hasSize(1);
        var list = h.desk.program.house().list();
        var houses = LockedSecret.read(h.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray()).houseKey();
        assertThat(list.add(list.next(new RecordBody.Person(org.wyrdsekai.hermod.SigningKey.generate().publicKey(), "Robin", h.desk.program.house().key().id()), houses, Duration.ofDays(9), h.clock.instant()), h.clock.instant()).reason()).isEmpty();
        assertThat(json(robin.phone().call("record", Map.of("confirmed", "Robin"))).path("records")).as("a program").hasSize(1);
        houseSays("Robin");
        assertThat(json(robin.phone().call("record", Map.of("confirmed", "Robin"))).path("records")).hasSize(2);
    }

    /** Somebody new whose answer is refused is not in the house, and cannot look: the refusal, or the wait, is the only sign. */
    @Test
    void an_invitation_that_another_phone_used_first_is_said_to_be_that_and_the_phone_waits_all_the_same() throws Exception {
        var shown = h.desk.says("sam", "pair", "invite", "yes", "confirm", "yes", "name", "Robin");
        var first = h.answers(shown.path("url").asText(), "Robin");
        var slot = Pairing.INSTANCE.look(h.page(), shown.path("url").asText());
        var words = org.wyrdsekai.hermod.phone.Words.INSTANCE.list(h.words());
        var made = org.wyrdsekai.hermod.phone.NewPerson.Companion.make(n -> { var b = new byte[n]; new java.security.SecureRandom().nextBytes(b); return b; }, org.wyrdsekai.hermod.phone.JdkKeys.INSTANCE, words);
        assertThatThrownBy(() -> Pairing.INSTANCE.answer(h.page(), slot, made)).isInstanceOfSatisfying(Refused.class, no -> assertThat(Confirming.INSTANCE.invitationRefused(no)).startsWith("Another phone may have used this invitation before yours. If you did not do that yourself, tell whoever invited you not to sign for it."));
        var me = Pairing.INSTANCE.wouldBe(slot, made);
        assertThat(me.getHouse()).isEqualTo(h.house);
        var waits = h.app(me, made.getKey());
        signed(look("paired", shown), "passphrase", Trial.PASSPHRASE);
        assertThat(waits.phone().isKnown()).isFalse();
        assertThat(first.phone().isKnown()).isTrue();
    }

    @Test
    void a_further_phone_does_not_answer_and_the_computer_goes_on_waiting() throws Exception {
        var robin = robin();
        var pair = json(robin.phone().call("pair", Map.of()));
        var tablet = h.answers(pair.path("url").asText(), "a tablet");
        var plan = robin.giving().paired(Map.of(), robin.phone().call("paired", Map.of("pairing", pair.path("pairing").asText())));
        plan.looked();
        robin.giving().sign(plan);
        var shown = h.desk.says("sam", "confirm", "person", "Robin");
        assertThatThrownBy(() -> answers(tablet, tablet.phone().getIdentity(), shown)).isInstanceOf(NotSigned.class).hasMessageContaining("the phone with which Robin joined");
        assertThat(look("confirmed", shown).path("answered").asBoolean()).isFalse();
        answers(robin, robin.phone().getIdentity(), shown);
        assertThat(look("confirmed", shown).path("answered").asBoolean()).as("the right one still can").isTrue();
    }

    /** The word is under the seal and under the signature: the machine with the page cannot make the other of it. */
    @Test
    void a_phone_that_came_back_by_words_says_so_and_nobody_in_between_can_change_it() throws Exception {
        var robin = robin();
        var i = robin.phone().getIdentity();
        var back = new Identity(i.getPerson(), i.getKey(), i.getHouse(), i.getMachine(), true, true);
        var shown = h.desk.says("sam", "confirm", "person", "Robin");
        answers(robin, back, shown);
        assertThatThrownBy(() -> look("confirmed", shown)).hasMessageContaining("24 words");
        var again = h.desk.says("sam", "confirm", "person", "Robin");
        h.changesWhatIsSent = q -> q.has("made") ? q.put("made", "here") : q;
        answers(robin, back, again);
        var note = look("confirmed", again);
        assertThat(note.path("answered").asBoolean(true)).isFalse();
        assertThat(note.path("note").asText()).contains("something that is no answer to this code");
        assertThat(isConfirmed(robin)).isFalse();
    }
}
