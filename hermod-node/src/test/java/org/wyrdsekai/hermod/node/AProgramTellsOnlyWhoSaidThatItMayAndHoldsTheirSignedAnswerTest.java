package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program tells a person something, or asks them, only if that person has said that it may: nobody says it for them,
 * and it is told no more often in a day than they said. What it tells waits until they look. A question is answered
 * with their key: the program holds bytes and a signature that it checks, by means of its own, against the key that
 * the house's list names for them, and the bytes hold exactly the words that were shown. Nothing in the house changes
 * by it.
 */
class AProgramTellsOnlyWhoSaidThatItMayAndHoldsTheirSignedAnswerTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private String kim;

    @BeforeEach
    void aHouseWithAPageAndAProgramOfItsOwn() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
        }
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "keeper", "house", "yes", "account", "keeps");
        desk.change("sam", "2468", "program-add", "name", "helper");
        desk.change("sam", "2468", "allow", "who", "library", "what", "list");
        kim = desk.says("kid", "me").path("person").asText();
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    private List<String> waiting(JsonNode told) {
        var all = new ArrayList<String>();
        told.path("told").forEach(t -> all.add(t.path("program").asText() + (t.has("answers") ? " asks: " : " says: ") + t.path("text").asText() + (t.has("answers") ? " " + t.path("answers") : "") + (t.has("opens") ? " (opens: " + t.path("opens").asText() + ")" : "")));
        return all;
    }

    private PretendPhone phoneOf(String user, String pin, String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says(user, "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), name);
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), pin);
        return phone;
    }

    /** The bytes of an answer, as the protocol's paper lays them out: made here by hand, and not by the code that is tested. */
    private static byte[] laidOut(String house, String program, String person, String key, String id, String words, String answers, String chosen, long at) throws Exception {
        var out = new ByteArrayOutputStream();
        var d = new DataOutputStream(out);
        for (var s : List.of("hermod/3", "answer", house, program, person, key, id, words, answers, chosen)) {
            var b = s.getBytes(StandardCharsets.UTF_8);
            d.writeInt(b.length);
            d.write(b);
        }
        d.writeLong(at);
        return out.toByteArray();
    }

    /** As a program would check an answer: with the key that the house's list names for that person, and nothing of Hermod's. */
    private boolean checks(JsonNode answer) throws Exception {
        for (var p : desk.says("library", "list").path("people")) {
            if (!p.path("id").asText().equals(answer.path("person").asText())) continue;
            for (var k : p.path("keys")) {
                if (!k.path("id").asText().equals(answer.path("key").asText())) continue;
                var s = Signature.getInstance("Ed25519");
                s.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(k.path("key").asText()))));
                s.update(Base64.getDecoder().decode(answer.path("signed").asText()));
                return s.verify(Base64.getDecoder().decode(answer.path("signature").asText()));
            }
        }
        return false;
    }

    @Test
    void it_tells_only_who_said_that_it_may_and_no_more_often_in_a_day_than_they_said() throws Exception {
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "last night's copy failed")).hasMessage("they have not said that you may tell them things");
        // Nobody says it for another: what the head of the house gives here is leave to tell the head of the house.
        assertThat(desk.change("sam", "2468", "allow", "who", "library", "what", "notices").get(0)).startsWith("Library may tell sam things and ask them questions, until ");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "last night's copy failed")).hasMessage("they have not said that you may tell them things");
        assertThat(desk.change("kid", "1111", "allow", "who", "library", "what", "notices", "times", "2").get(0)).startsWith("Library may tell Kim things and ask them questions, 2 times a day, until ");
        assertThat(desk.can("library")).anyMatch(l -> l.contains("may tell Kim things and ask them questions, 2 times a day"));

        var first = desk.says("library", "tell", "to", "Kim", "text", "last night's copy failed", "opens", "copies");
        assertThat(first.path("told").get(0).path("person").asText()).isEqualTo(kim);
        var id = first.path("told").get(0).path("id").asText();
        assertThat(desk.says("library", "told", "id", id).path("waiting").asBoolean()).isTrue();
        // It waits for Kim, at a computer and on a phone, and for nobody else.
        assertThat(waiting(desk.says("kid", "told"))).containsExactly("library says: last night's copy failed (opens: copies)");
        var phone = phoneOf("kid", "1111", "Kim's phone");
        assertThat(waiting(phone.says("told"))).containsExactly("library says: last night's copy failed (opens: copies)");
        assertThat(phone.says("told").path("told").get(0).path("machine").asText()).isEqualTo("desk");
        assertThat(waiting(desk.says("lee", "told"))).isEmpty();
        assertThat(waiting(desk.says("sam", "told"))).isEmpty();

        // As often in a day as Kim said, and then no more until the next day of the house.
        desk.says("library", "tell", "to", "Kim", "text", "the morning's brief");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "one more")).hasMessage("they were told as often today as they allow");
        // Another program was given nothing by Kim, and tells Kim nothing.
        assertThatThrownBy(() -> desk.says("keeps", "tell", "to", "Kim", "text", "hello")).hasMessage("they have not said that you may tell them things");
        assertThatThrownBy(() -> desk.says("sam", "tell", "as", "helper", "to", "sam", "text", "hello")).hasMessage("they have not said that you may tell them things");
        // And only the program that told asks what became of it.
        assertThatThrownBy(() -> desk.says("keeps", "told", "id", id)).hasMessage("you told nobody anything by that id, or it is more than a week ago");

        // Kim puts one away, from the phone: it is gone for Kim, the program is told so, and its words are kept no longer.
        phone.says("told-done", "machine", "desk", "id", id);
        assertThat(waiting(desk.says("kid", "told"))).containsExactly("library says: the morning's brief");
        assertThat(desk.says("library", "told", "id", id).path("done").asBoolean()).isTrue();
        assertThat(java.nio.file.Files.readString(desk.home.state().resolve("told.json"))).doesNotContain("last night's copy failed").contains("the morning's brief");
        assertThatThrownBy(() -> desk.says("lee", "told-done", "id", desk.says("kid", "told").path("told").get(0).path("id").asText().substring(0, 8))).hasMessage("say which by the digits that 'hermod told' shows in front of it");

        // To a group: those of it who gave leave, and why not the others.
        clock.pass(Duration.ofDays(1));
        for (var who : List.of("Kim", "Lee")) desk.change("sam", "2468", "group-add", "group", "friends", "person", who);
        assertThat(desk.says("library", "tell", "to", "admins", "text", "the roof leaks").path("told")).as("sam is in it, and gave leave for himself").hasSize(1);
        var group = desk.says("library", "tell", "to", "friends", "text", "the roof leaks");
        assertThat(group.path("told")).hasSize(1);
        assertThat(group.path("told").get(0).path("person").asText()).isEqualTo(kim);
        assertThat(group.path("not").get(0).path("why").asText()).isEqualTo("they have not said that you may tell them things");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "everyone", "text", "hello")).hasMessage("say whom: a person, or a group");

        // What is told is plain words, and a few of them.
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "x".repeat(501))).hasMessage("what is told may have 500 letters");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "left\u202Ethgir")).hasMessage("what is told is plain words");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "a bell\u0007")).hasMessage("what is told is plain words");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "  ")).hasMessage("'text' is missing");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "now?", "answers", "yes")).hasMessage("a question has two to four answers");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "now?", "answers", "yes, no, later, never, perhaps")).hasMessage("a question has two to four answers");
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "now?", "answers", "yes, Yes")).hasMessage("each answer is there once");

        // Kim takes the leave back, and is told nothing more.
        var grant = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && r.inNameOf().equals(kim)).reduce((a, b) -> b).orElseThrow().id().substring(0, 8);
        desk.change("kid", "1111", "stop", "id", grant);
        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "hello")).hasMessage("they have not said that you may tell them things");
    }

    @Test
    void a_question_is_answered_with_the_persons_key_for_exactly_the_words_that_were_shown() throws Exception {
        desk.change("kid", "1111", "allow", "who", "library", "what", "notices");
        var house = desk.program.house().list().houseId();
        var library = desk.says("library", "me").path("person").asText();
        long records = desk.program.house().list().records(clock.instant()).size();
        var words = "pay the electricity bill, 84 dollars?";
        var id = desk.says("library", "tell", "to", "Kim", "text", words, "answers", "yes, no, ask me later").path("told").get(0).path("id").asText();
        assertThat(waiting(desk.says("kid", "told"))).containsExactly("library asks: pay the electricity bill, 84 dollars? [\"yes\",\"no\",\"ask me later\"]");

        // At a computer: with the PIN, and one of the answers that were offered.
        assertThatThrownBy(() -> desk.says("kid", "answer", "id", id.substring(0, 8), "chosen", "perhaps", "pin", "1111")).hasMessage("the answers are: yes, no, ask me later");
        assertThatThrownBy(() -> desk.says("kid", "answer", "id", id.substring(0, 8), "chosen", "yes", "pin", "0000")).hasMessageContaining("PIN");
        assertThatThrownBy(() -> desk.says("lee", "answer", "id", id.substring(0, 8), "chosen", "yes", "pin", "3333")).hasMessage("say which by the digits that 'hermod told' shows in front of it");
        assertThat(desk.says("library", "told", "id", id).path("waiting").asBoolean()).isTrue();
        assertThat(desk.says("kid", "answer", "id", id.substring(0, 8), "chosen", "YES", "pin", "1111").path("text").asText()).isEqualTo("answered 'yes', signed by your key here, and handed to library");

        var answer = desk.says("library", "told", "id", id);
        assertThat(answer.path("answered").asBoolean()).isTrue();
        assertThat(answer.path("answer").asText()).isEqualTo("yes");
        assertThat(answer.path("person").asText()).isEqualTo(kim);
        assertThat(answer.path("key").asText()).as("Kim's key on this computer").isEqualTo(kim);
        assertThat(checks(answer)).as("the program checks it against the key that the list names for Kim").isTrue();
        assertThat(Base64.getDecoder().decode(answer.path("signed").asText())).as("and what was signed is the question as it was shown, word for word, with the answers and the one chosen")
            .isEqualTo(laidOut(house, library, kim, kim, id, words, "yes\nno\nask me later", "yes", answer.path("at").asLong()));
        assertThat(waiting(desk.says("kid", "told"))).as("answered, it waits no more").isEmpty();
        assertThatThrownBy(() -> desk.says("kid", "answer", "id", id.substring(0, 8), "chosen", "no", "pin", "1111")).hasMessage("say which by the digits that 'hermod told' shows in front of it");
        assertThat(desk.program.house().list().records(clock.instant()).size()).as("nothing in the house's list changed by it").isEqualTo(records);

        // On a phone: the phone signs what it showed, and the machine with the page only carries it.
        var phone = phoneOf("kid", "1111", "Kim's phone");
        var second = desk.says("library", "tell", "to", "Kim", "text", "send the letter to the school?", "answers", "yes, no").path("told").get(0).path("id").asText();
        var shown = phone.says("told").path("told").get(0);
        assertThat(shown.path("text").asText()).isEqualTo("send the letter to the school?");
        long at = clock.instant().toEpochMilli();
        java.util.function.BiFunction<String, String, String> signs = (w, chosen) -> {
            try { return Base64.getEncoder().encodeToString(phone.key.sign(laidOut(house, shown.path("programId").asText(), kim, phone.key.id(), second, w, "yes\nno", chosen, at))); } catch (Exception e) { throw new IllegalStateException(e); }
        };
        // A signature over other words, or over another answer than the one said, is no answer.
        assertThatThrownBy(() -> phone.says("answer", "machine", "desk", "id", second, "chosen", "yes", "at", Long.toString(at), "signature", signs.apply("send the letter to the bank?", "yes"))).hasMessage("what was signed is not this question with that answer");
        assertThatThrownBy(() -> phone.says("answer", "machine", "desk", "id", second, "chosen", "yes", "at", Long.toString(at), "signature", signs.apply("send the letter to the school?", "no"))).hasMessage("what was signed is not this question with that answer");
        assertThatThrownBy(() -> phone.says("answer", "machine", "desk", "id", second, "chosen", "later", "at", Long.toString(at), "signature", signs.apply("send the letter to the school?", "later"))).hasMessage("that is not one of the answers");
        assertThatThrownBy(() -> phone.says("answer", "machine", "desk", "id", second, "chosen", "no", "at", Long.toString(at - 600_000), "signature", signs.apply("send the letter to the school?", "no"))).hasMessage("the answer was not signed now: is the clock right?");
        // Another person's phone cannot answer it, whatever it signs.
        var lees = phoneOf("lee", "3333", "Lee's phone");
        assertThatThrownBy(() -> lees.says("answer", "machine", "desk", "id", second, "chosen", "no", "at", Long.toString(at), "signature", Base64.getEncoder().encodeToString(lees.key.sign(new byte[1])))).hasMessage("nothing of that id waits for you here");
        assertThat(desk.says("library", "told", "id", second).path("waiting").asBoolean()).isTrue();

        phone.says("answer", "machine", "desk", "id", second, "chosen", "no", "at", Long.toString(at), "signature", signs.apply("send the letter to the school?", "no"));
        var no = desk.says("library", "told", "id", second);
        assertThat(no.path("answer").asText()).isEqualTo("no");
        assertThat(no.path("key").asText()).as("the phone's key").isEqualTo(phone.key.id());
        assertThat(checks(no)).isTrue();
        assertThat(Base64.getDecoder().decode(no.path("signed").asText())).isEqualTo(laidOut(house, library, kim, phone.key.id(), second, "send the letter to the school?", "yes\nno", "no", at));
        assertThat(desk.program.house().list().records(clock.instant()).size()).isEqualTo(records + 2); // the two phones, and nothing for the answers

        // A question that is put away is not answered: the program is told that much.
        var third = desk.says("library", "tell", "to", "Kim", "text", "another?", "answers", "yes, no").path("told").get(0).path("id").asText();
        desk.says("kid", "told-done", "id", third.substring(0, 8));
        assertThat(desk.says("library", "told", "id", third).path("done").asBoolean()).isTrue();
        assertThat(desk.says("library", "told", "id", third).has("answer")).isFalse();
    }

    @Test
    void the_leave_is_proposed_to_one_person_and_only_they_see_it_and_sign_it() throws Exception {
        desk.says("library", "propose", "change", "allow", "who", "library", "what", "notices", "times", "3", "to", "Kim");
        assertThat(desk.says("kid", "proposals").path("proposals").get(0).path("says").asText()).startsWith("Library may tell Kim things and ask them questions, 3 times a day, until ");
        assertThat(desk.says("lee", "proposals").path("proposals")).as("it is Kim's to give, and is put before nobody else").isEmpty();
        assertThat(desk.says("sam", "proposals").path("proposals")).isEmpty();
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "allow", "who", "library", "what", "notices", "to", "Nobody")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "allow", "who", "library", "what", "notices", "to", "keeper")).hasMessage("a proposal is for a person");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "allow", "who", "Lee", "what", "notices")).hasMessage("leave to tell you things is given to one program: say which");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "allow", "who", "library", "what", "models", "times", "3")).hasMessage("only what a program may tell you is counted in times a day");

        assertThatThrownBy(() -> desk.says("library", "tell", "to", "Kim", "text", "hello")).hasMessage("they have not said that you may tell them things");
        desk.change("kid", "1111", "proposal", "number", desk.says("kid", "proposals").path("proposals").get(0).path("number").asText());
        assertThat(desk.says("library", "tell", "to", "Kim", "text", "hello").path("told")).hasSize(1);
        assertThat(desk.says("kid", "proposals").path("proposals")).isEmpty();

        // Somebody's own program asks its person the same way, and is given it the same way.
        desk.says("sam", "propose", "as", "helper", "change", "allow", "who", "helper", "what", "notices");
        assertThat(desk.says("sam", "proposals").path("proposals").get(0).path("says").asText()).startsWith("Helper may tell sam things and ask them questions, until ");
        desk.change("sam", "2468", "proposal", "number", desk.says("sam", "proposals").path("proposals").get(0).path("number").asText());
        assertThat(desk.says("sam", "tell", "as", "helper", "to", "sam", "text", "done").path("told")).hasSize(1);
        assertThat(waiting(desk.says("sam", "told"))).containsExactly("helper says: done");
    }
}
