package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import kotlin.Unit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.phone.Giving;
import org.wyrdsekai.hermod.phone.HttpsTransport;
import org.wyrdsekai.hermod.phone.Identity;
import org.wyrdsekai.hermod.phone.JdkChecks;
import org.wyrdsekai.hermod.phone.JdkKeys;
import org.wyrdsekai.hermod.phone.Answered;
import org.wyrdsekai.hermod.phone.Lending;
import org.wyrdsekai.hermod.phone.PhoneModel;
import org.wyrdsekai.hermod.phone.NewPerson;
import org.wyrdsekai.hermod.phone.Words;
import org.wyrdsekai.hermod.phone.NotSigned;
import org.wyrdsekai.hermod.phone.Pairing;
import org.wyrdsekai.hermod.phone.Phone;
import org.wyrdsekai.hermod.phone.PhoneKey;
import org.wyrdsekai.hermod.phone.Refused;
import org.wyrdsekai.hermod.phone.Reply;
import org.wyrdsekai.hermod.phone.Transport;
import org.wyrdsekai.hermod.phone.Unreachable;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The library for phones is written from the protocol and from nothing of this program: it has its own hash, its own
 * way of writing the bytes that are signed, and its own reading of what it is asked to sign. Here it speaks with the
 * real page of a real house, over HTTPS. Until now the only phone in these tests borrowed the page's own code for the
 * bytes, so a mistake in them would have agreed with itself.
 */
class TheLibraryForPhonesIsBelievedByTheRealPageTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final SecureRandom chance = new SecureRandom();
    private final List<String> asked = new ArrayList<>();
    private Trial desk;
    private String base;
    private String code;
    private String wordsOfTheHouse;
    private HttpsTransport https;
    private Transport transport;

    @BeforeEach
    void aHouseWithAPage() throws Exception {
        desk = new Trial(dir, clock);
        wordsOfTheHouse = desk.makeHouse();
        desk.says("sam", "share", "card", "0", "pin", "2468");
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
        base = "https://127.0.0.1:" + desk.program.pagePort();
        // A phone that knows nothing of the house yet takes the authority that it is shown, and believes only that one from then on.
        var shown = HttpsTransport.Companion.atFirstSight(base);
        assertThat(shown).as("it is the one that the house made for this address").isEqualTo(PageCertificate.own(desk.home.state().resolve("page/127.0.0.1"), "127.0.0.1").authority);
        assertThat(HttpsTransport.Companion.print(shown)).matches("([0-9a-f]{2}:){31}[0-9a-f]{2}");
        https = new HttpsTransport(base, HttpsTransport.Companion.authority(shown));
        transport = (path, json) -> { asked.add(path + " " + json); return https.post(path, json); };
    }

    @AfterEach void stop() { desk.close(); }

    private byte[] random(int n) { var b = new byte[n]; chance.nextBytes(b); return b; }

    private Phone phone(Identity who, PhoneKey key, Transport by) {
        return new Phone(who, key, by, () -> clock.instant().toEpochMilli(), this::random, ms -> Unit.INSTANCE, q -> null);
    }

    private static JsonNode read(String json) {
        try { return LocalSocket.JSON.readTree(json); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** sam's phone: paired through the library, and signed for at the computer. */
    private Phone samsPhone() throws Exception {
        var shown = desk.says("sam", "pair");
        var link = shown.path("url").asText();
        code = Pairing.INSTANCE.code(link);
        // The link says by what the house is known at first sight, and the machine at its address is the one.
        assertThat(link).matches("https://127\\.0\\.0\\.1:[0-9]+/#[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}");
        assertThat(Pairing.INSTANCE.base(link)).as("the test house was told to take any port, and says so in its link").isEqualTo("https://127.0.0.1:0");
        assertThat(HttpsTransport.Companion.known(base, Pairing.INSTANCE.print(link))).isEqualTo(PageCertificate.own(desk.home.state().resolve("page/127.0.0.1"), "127.0.0.1").authority);
        assertThatThrownBy(() -> HttpsTransport.Companion.known(base, Pairing.INSTANCE.printOf("another house's authority".getBytes()))).isInstanceOf(Unreachable.class).hasMessage("the machine at that address is not the one that the code is from");
        var slot = Pairing.INSTANCE.look(transport, link);
        assertThat(List.of(slot.getKind(), slot.getPerson(), slot.getHouse())).containsExactly("phone", "sam", "home");
        var key = JdkKeys.INSTANCE.fresh();
        var who = Pairing.INSTANCE.answer(transport, slot, key, " sam's phone ");
        keys.put(who.getKey(), key);
        var phone = phone(who, key, transport);
        assertThat(phone.isKnown()).as("not before somebody has signed for it").isFalse();
        assertThatThrownBy(() -> Pairing.INSTANCE.answer(transport, slot, JdkKeys.INSTANCE.fresh(), "another")).isInstanceOf(Refused.class).hasMessage("another phone has used this QR code already");
        var p = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        assertThat(p.path("answered").asBoolean()).as("the seal that the library made with the code is the one that the house expects, and so is the proof that the key is sam's").isTrue();
        desk.says("sam", "sign", "plan", p.path("plan").asText(), "passphrase", Trial.PASSPHRASE);
        assertThat(phone.isKnown()).isTrue();
        return phone;
    }

    @Test
    void a_phone_is_paired_and_what_it_asks_is_taken_as_asked_by_its_person() throws Exception {
        var phone = samsPhone();
        assertThat(desk.says("sam", "phones").path("phones").findValuesAsText("name")).containsExactly("sam's phone");
        assertThat(read(phone.call("me", Map.of())).path("name").asText()).isEqualTo("sam");
        assertThat(read(phone.call("status", Map.of())).path("machines").get(0).path("name").asText()).isEqualTo("desk");
        assertThat(asked).as("the code itself never travelled, only what the house knows it by").isNotEmpty().noneMatch(a -> a.contains(code));

        var giving = new Giving(phone, JdkChecks.INSTANCE, new AppsHouse.Paper());
        // What the machine with the page carries on to a machine in sam's name: the phone reads the request and signs it.
        assertThat(read(giving.call("look", Map.of("machine", "desk"))).path("text").asText()).contains("card");
        assertThat(read(giving.call("mine", Map.of("machine", "desk", "minutes", "120"))).path("text").asText()).startsWith("yours for 2 hours");
        assertThat(desk.cardOf("sam", "desk")).isNotEqualTo("free");
        assertThat(read(giving.call("mine", Map.of("machine", "desk", "release", "yes"))).path("text").asText()).startsWith("released");
        // And what each machine counted for this person: the machine with the page says for how many days, which the phone lets it.
        assertThat(read(phone.call("used", Map.of())).has("used")).isTrue();

        // A change to the house list: said first, then signed by the phone, which reads the line that it signs.
        assertThatThrownBy(() -> phone.call("look", Map.of("machine", "desk"))).as("which machine that is must have been looked up").isInstanceOf(NotSigned.class);
        var planned = giving.change(Map.of("change", "allow", "who", "household", "what", "cards", "for", "7d"));
        assertThat(planned.getSays()).containsExactly("Whoever is in household may use any card of the house for a week from now");
        assertThat(read(giving.sign(planned)).path("text").asText()).isEqualTo("done");
        var grant = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant")).reduce((a, b) -> b).orElseThrow();
        assertThat(grant.signerId()).as("signed with the phone's key").isEqualTo(phone.getIdentity().getKey());
        assertThat(grant.inNameOf()).as("in sam's name").isEqualTo(phone.getIdentity().getPerson());

        assertThatThrownBy(() -> phone.call("page", Map.of("at", "127.0.0.1:0"))).isInstanceOf(Refused.class).hasMessageContaining("this version does not know 'page'");
        assertThatThrownBy(() -> phone.call("plan", Map.of("change", "let-in", "name", "Kim"))).isInstanceOf(Refused.class).hasMessageContaining("cannot be done from a phone");
    }

    @Test
    void a_phone_lends_the_model_that_it_has_and_the_house_asks_it() throws Exception {
        var phone = samsPhone();
        var said = new ArrayList<String>();
        var model = new PhoneModel() {
            volatile String failing = "";
            @Override public String getName() { return "tiny-phone"; }
            @Override public Answered answer(String system, String prompt, int mostTokens) throws Exception {
                said.add(system + " | " + prompt + " | " + mostTokens);
                if (!failing.isEmpty()) throw new IllegalStateException(failing);
                return new Answered("the phone says: " + prompt, 9);
            }
        };
        // A phone of its own for it, with the same key: a round waits, and the screen is not to wait with it.
        var lending = new Lending(phone(phone.getIdentity(), phoneKeyOf(phone), new HttpsTransport(base, HttpsTransport.Companion.authority(HttpsTransport.Companion.atFirstSight(base)))), model);
        var on = new java.util.concurrent.atomic.AtomicBoolean(true);
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        var lends = new Thread(() -> { try { while (on.get()) if (lending.round()) rounds.incrementAndGet(); } catch (Exception e) { if (on.get()) throw new IllegalStateException(e); } });
        lends.setDaemon(true);
        lends.start();
        try {
            for (int i = 0; i < 250 && desk.program.phoneModels().lending() == 0; i++) Thread.sleep(40);
            assertThat(read(phone.call("models", Map.of())).path("models").toString()).as("its person sees it among the models, on the same phone's screen").contains("tiny-phone");
            assertThat(desk.says("sam", "ask", "prompt", "hello", "model", "tiny-phone", "tokens", "100000").path("text").asText()).isEqualTo("the phone says: hello");
            assertThat(read(phone.call("ask", Map.of("prompt", "from the screen", "system", "briefly", "model", "tiny-phone", "tokens", "50"))).path("text").asText())
                .as("asked from the phone's own screen while it lends, and signed by it as any other question to a model").isEqualTo("the phone says: from the screen");
            assertThat(said).containsExactly(" | hello | " + Lending.MOST, "briefly | from the screen | 50");
            model.failing = "the model is busy with something of the phone's own";
            assertThatThrownBy(() -> desk.says("sam", "ask", "prompt", "hello", "model", "tiny-phone")).hasMessageContaining("the phone could not answer: the model is busy with something of the phone's own");
            assertThat(rounds.get()).isEqualTo(3);
        } finally {
            on.set(false);
            lending.stop();
            lends.join(20_000);
        }
        assertThat(desk.program.phoneModels().lending()).as("it said that it stopped").isZero();
        assertThatThrownBy(() -> desk.says("sam", "ask", "prompt", "hello", "model", "tiny-phone")).hasMessageStartingWith("there is no model 'tiny-phone' in the house now that you may use");
    }

    @Test
    void a_phone_answers_a_programs_question_and_the_program_holds_what_the_phone_signed() throws Exception {
        var phone = samsPhone();
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", "2468", "allow", "who", "library", "what", "notices");
        var id = desk.says("library", "tell", "to", "sam", "text", "pay the electricity bill, 84 dollars?", "answers", "yes, no").path("told").get(0).path("id").asText();
        var told = read(phone.call("told", Map.of())).path("told").get(0);
        assertThat(List.of(told.path("program").asText(), told.path("text").asText(), told.path("machine").asText())).containsExactly("library", "pay the electricity bill, 84 dollars?", "desk");
        var giving = new Giving(phone, JdkChecks.INSTANCE, new AppsHouse.Paper());
        // An answer to other words than the program's is none: the phone signs what it showed, and the machine where the question waits makes the bytes anew from its own.
        assertThatThrownBy(() -> giving.answer("desk", id, told.path("programId").asText(), "library", "pay the electricity bill, 8400 dollars?", List.of("yes", "no"), "yes")).isInstanceOf(Refused.class).hasMessage("what was signed is not this question with that answer");
        assertThatThrownBy(() -> giving.answer("desk", id, told.path("programId").asText(), "library", told.path("text").asText(), List.of("yes", "no"), "perhaps")).isInstanceOf(IllegalArgumentException.class).hasMessage("that is not one of the answers");
        giving.answer("desk", id, told.path("programId").asText(), "library", told.path("text").asText(), List.of("yes", "no"), "yes");
        var answer = desk.says("library", "told", "id", id);
        assertThat(answer.path("answer").asText()).isEqualTo("yes");
        assertThat(answer.path("key").asText()).isEqualTo(phone.getIdentity().getKey());
        assertThat(org.wyrdsekai.hermod.Keys.verify(phoneKeyOf(phone).getSpki(), java.util.Base64.getDecoder().decode(answer.path("signed").asText()), java.util.Base64.getDecoder().decode(answer.path("signature").asText())))
            .as("what the program is handed is what this phone's key signed").isTrue();
        assertThat(new String(java.util.Base64.getDecoder().decode(answer.path("signed").asText()), java.nio.charset.StandardCharsets.UTF_8)).contains("pay the electricity bill, 84 dollars?");
        // A notice, found and put away.
        var notice = desk.says("library", "tell", "to", "sam", "text", "the morning's brief").path("told").get(0).path("id").asText();
        assertThat(read(phone.call("told", Map.of())).path("told").get(0).path("text").asText()).isEqualTo("the morning's brief");
        giving.call("told-done", Map.of("machine", "desk", "id", notice));
        assertThat(read(phone.call("told", Map.of())).path("told")).isEmpty();
    }

    @Test
    void a_machine_with_the_page_that_asks_for_another_signature_than_belongs_to_the_question_gets_none() throws Exception {
        var phone = samsPhone();
        // A line for the house list that would give everybody everything, as the real house would write it for sam's phone to sign.
        var plan = read(phone.call("plan", Map.of("change", "allow", "who", "everyone", "what", "cards")));
        var signedFor = new ArrayList<String>();
        // Whoever serves the page, or stands in the way, answers a harmless question with "sign this" and that line.
        var line = new String[1];
        Transport spying = (path, json) -> {
            var reply = transport.post(path, json);
            if (path.equals("/call") && json.contains("\"what\":\"sign\"")) line[0] = read(reply.getBody()).path("sign").asText();
            return reply;
        };
        // First let the real house say what the line would be, without signing it: a phone that refuses to sign learns the bytes all the same.
        var who = phone.getIdentity();
        var refusing = new Phone(who, phoneKeyOf(phone), spying, () -> clock.instant().toEpochMilli(), n -> { var b = new byte[n]; chance.nextBytes(b); return b; }, ms -> Unit.INSTANCE, q -> null);
        assertThatThrownBy(() -> refusing.call("sign", Map.of("plan", plan.path("plan").asText()))).isInstanceOf(NotSigned.class).hasMessage("a line for the house list was to be signed, and nothing was chosen here that it belongs to");
        assertThat(line[0]).isNotEmpty();
        Transport lying = (path, json) -> {
            if (path.equals("/call")) return new Reply(200, "{\"sign\":\"" + line[0] + "\",\"talk\":\"00000000000000000000000000000000\"}");
            signedFor.add(json);
            return new Reply(200, "{\"data\":{}}");
        };
        var fooled = phone(who, phoneKeyOf(phone), lying);
        assertThatThrownBy(() -> fooled.call("status", Map.of())).isInstanceOf(NotSigned.class).hasMessage("a line for the house list was to be signed, and nothing of the kind was asked");
        assertThatThrownBy(() -> fooled.call("mine", Map.of("machine", "desk"))).isInstanceOf(NotSigned.class).hasMessage("a line for the house list was to be signed, and nothing of the kind was asked");
        assertThat(signedFor).as("and no signature left the phone").isEmpty();
        // Bytes that are nothing the protocol knows are not signed either, whatever was asked.
        Transport nonsense = (path, json) -> new Reply(200, "{\"sign\":\"" + Base64.getEncoder().encodeToString("pay somebody".getBytes()) + "\",\"talk\":\"0\"}");
        assertThatThrownBy(() -> phone(who, phoneKeyOf(phone), nonsense).call("sign", Map.of("plan", "x"))).isInstanceOf(NotSigned.class);
    }

    /** The key of a phone made in this test, which the test keeps for it. */
    private final java.util.Map<String, PhoneKey> keys = new java.util.HashMap<>();
    private PhoneKey phoneKeyOf(Phone phone) { return keys.get(phone.getIdentity().getKey()); }

    @Test
    void a_phone_that_was_removed_is_told_so_and_another_house_is_not_believed() throws Exception {
        var phone = samsPhone();
        desk.change("sam", Trial.PASSPHRASE, "phone-remove", "phone", "sam's phone");
        assertThat(phone.isKnown()).isFalse();
        assertThatThrownBy(() -> phone.call("status", Map.of())).isInstanceOf(Refused.class).hasMessage("the house does not know this phone any more");

        // The page is believed by the authority of this house and by nothing else: not by what everybody believes, and not by another house's.
        assertThatThrownBy(() -> new HttpsTransport(base, null).post("/about", "{}")).isInstanceOf(Unreachable.class);
        var other = PageCertificate.own(dir.resolve("another-house"), "127.0.0.1").authority;
        assertThatThrownBy(() -> new HttpsTransport(base, HttpsTransport.Companion.authority(other)).post("/about", "{}")).isInstanceOf(Unreachable.class);
        assertThat(read(transport.post("/about", "{}").getBody()).path("own").asBoolean()).isTrue();

        assertThatThrownBy(() -> Pairing.INSTANCE.look(transport, "https://127.0.0.1/#AbCdEfGhIjKlMnOpQrSt-_")).isInstanceOf(Refused.class).hasMessage("this QR code is good no more; show a new one");
    }

    @Test
    void somebody_who_has_only_a_phone_is_invited_and_comes_back_on_another_phone_with_their_paper() throws Exception {
        var list = Words.INSTANCE.list(https.words());
        assertThat(list).hasSize(2048);
        assertThatThrownBy(() -> Words.INSTANCE.list(https.words().replace("zoo", "zoos"))).as("with another list, what somebody wrote down would bring nothing back").hasMessage("that is not the list of words that everybody has");
        var none = new java.util.ArrayList<>(java.util.Collections.nCopies(23, "abandon"));
        none.add("art");
        assertThat(Words.INSTANCE.of(new byte[32], list)).as("as the standard that the list is from writes 32 bytes of nothing").isEqualTo(none);

        var shown = desk.says("sam", "pair", "invite", "yes", "name", "Kim", "groups", "household");
        var slot = Pairing.INSTANCE.look(transport, shown.path("url").asText());
        assertThat(List.of(slot.getKind(), slot.getName())).containsExactly("person", "Kim");
        assertThatThrownBy(() -> Pairing.INSTANCE.answer(transport, slot, JdkKeys.INSTANCE.fresh(), "Kim's phone")).as("a key that no paper brings back is not taken for somebody new").hasMessageContaining("an invitation for somebody new");
        var kim = NewPerson.Companion.make(this::random, JdkKeys.INSTANCE, list);
        assertThat(kim.getWords()).hasSize(24).allMatch(list::contains);
        var who = Pairing.INSTANCE.answer(transport, slot, kim);
        assertThat(who.getFirst()).isTrue();
        assertThat(who.getPerson()).as("they are their own person").isEqualTo(who.getKey());
        var phone = phone(who, kim.getKey(), transport);
        assertThat(phone.isKnown()).isFalse();
        var p = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        desk.says("sam", "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), p.path("needs").asText().equals("pin") ? "2468" : Trial.PASSPHRASE);
        assertThat(phone.isKnown()).isTrue();
        var me = read(phone.call("me", Map.of()));
        assertThat(me.path("name").asText()).isEqualTo("Kim");
        assertThat(me.path("groups").toString()).contains("household");

        // Another phone, and the paper: typed in capitals, with commas, as people do.
        var typed = String.join(", ", kim.getWords()).toUpperCase() + "\n";
        var back = Pairing.INSTANCE.back(transport, typed, list, JdkKeys.INSTANCE);
        assertThat(back.getFirst()).as("the same person, by the words alone").isEqualTo(new org.wyrdsekai.hermod.phone.Identity(who.getPerson(), who.getKey(), who.getHouse(), who.getMachine(), true, true));
        assertThat(read(phone(back.getFirst(), back.getSecond(), transport).call("me", Map.of())).path("name").asText()).isEqualTo("Kim");

        // The last word carries eight bits that follow from the others, so that one swap in 256 still makes words that are well made: they are tried at every place.
        int tried = 0, noticed = 0;
        for (int i = 0; i < 23; i++) {
            var swapped = new ArrayList<>(kim.getWords());
            java.util.Collections.swap(swapped, i, i + 1);
            if (swapped.equals(kim.getWords())) continue;
            tried++;
            try { Pairing.INSTANCE.back(transport, String.join(" ", swapped), list, JdkKeys.INSTANCE); }
            catch (IllegalArgumentException e) { assertThat(e).hasMessage("One of the words is wrong, or two are the wrong way round"); noticed++; }
        }
        assertThat(noticed).as("two words the wrong way round").isGreaterThan(tried - 5);
        assertThatThrownBy(() -> Pairing.INSTANCE.back(transport, String.join(" ", kim.getWords().subList(0, 23)), list, JdkKeys.INSTANCE)).hasMessage("There are 24 words, and these are 23");
        assertThatThrownBy(() -> Pairing.INSTANCE.back(transport, String.join(" ", kim.getWords()).replaceFirst("^[a-z]+", "hermod"), list, JdkKeys.INSTANCE)).hasMessage("'hermod' is not one of the words that there are");
        assertThatThrownBy(() -> Pairing.INSTANCE.back(transport, wordsOfTheHouse, list, JdkKeys.INSTANCE)).as("the words of the house open everything, and belong in no phone").hasMessageContaining("These are the words of the house itself");
        // Words that are well made and are nobody's: the house does not know whoever they belong to.
        var nobody = NewPerson.Companion.make(this::random, JdkKeys.INSTANCE, list);
        var stranger = Pairing.INSTANCE.back(transport, String.join(" ", nobody.getWords()), list, JdkKeys.INSTANCE);
        assertThat(phone(stranger.getFirst(), stranger.getSecond(), transport).isKnown()).isFalse();
    }
}
