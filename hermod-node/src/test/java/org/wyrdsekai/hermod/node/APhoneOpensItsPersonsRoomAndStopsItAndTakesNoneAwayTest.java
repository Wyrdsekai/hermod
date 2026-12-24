package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.phone.HttpsTransport;
import org.wyrdsekai.hermod.phone.JdkKeys;
import org.wyrdsekai.hermod.phone.Pairing;
import org.wyrdsekai.hermod.phone.Phone;
import org.wyrdsekai.hermod.phone.Refused;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * From a phone somebody opens their room with a key for SSH that they give there, sees where it is and how to come in,
 * and stops it. The phone signs in place of the PIN. A room is not taken away from a phone, whatever PIN it sends.
 */
class APhoneOpensItsPersonsRoomAndStopsItAndTakesNoneAwayTest {

    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPre";

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private PretendIncus pretend;
    private Trial desk;
    private String sams;

    @BeforeEach
    void aHouseThatGivesRoomsAndHasAPage() throws Exception {
        Assumptions.assumeTrue(PretendIncus.can());
        pretend = new PretendIncus(dir.resolve("incus"));
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "first", "22800", "net", "10.77.80.1", "pin", "2468");
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        sams = Rooms.name(desk.says("sam", "me").path("person").asText());
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach
    void stop() {
        if (desk != null) desk.close();
        if (pretend != null) pretend.close();
    }

    private PretendPhone phoneOf(String user, String passphraseOrPin) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says(user, "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), user + "'s phone");
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), passphraseOrPin);
        return phone;
    }

    @Test
    void a_phone_opens_the_room_with_the_key_it_gives_and_says_how_to_come_in() throws Exception {
        var phone = phoneOf("sam", Trial.PASSPHRASE);
        var none = phone.says("room").path("machines").get(0);
        assertThat(none.path("room").asBoolean()).isFalse();
        assertThat(none.path("free").asInt()).isEqualTo(2);
        assertThat(pretend.has(sams)).as("looking opens nothing").isFalse();

        var room = phone.says("room", "machine", "desk", "key", KEY + " sam@laptop").path("machines").get(0);
        assertThat(room.path("machine").asText()).isEqualTo("desk");
        assertThat(room.path("runs").asBoolean()).isTrue();
        assertThat(room.path("address").asText()).isEqualTo("10.0.0.5");
        assertThat(room.path("port").asInt()).isEqualTo(22800);
        assertThat(room.path("user").asText()).isEqualTo("guest");
        assertThat(room.path("cpus").asInt()).isEqualTo(2);
        assertThat(pretend.key(sams)).as("the key that the phone gave opens it").isEqualTo(KEY);
        assertThat(phone.says("room").path("machines").get(0).path("runs").asBoolean()).isTrue();
    }

    @Test
    void the_phone_signs_in_place_of_the_pin_and_at_the_keyboard_the_pin_is_still_asked() throws Exception {
        var phone = phoneOf("sam", Trial.PASSPHRASE);
        assertThatThrownBy(() -> desk.says("sam", "room", "key", KEY)).hasMessage("that is not your PIN");
        assertThat(pretend.has(sams)).isFalse();
        phone.says("room", "key", KEY, "pin", "0000"); // a PIN that a phone sends is not looked at, right or wrong
        assertThat(pretend.runs(sams)).isTrue();
    }

    @Test
    void what_is_no_key_for_ssh_opens_nothing_and_the_phone_is_told_so() throws Exception {
        var phone = phoneOf("sam", Trial.PASSPHRASE);
        assertThatThrownBy(() -> phone.says("room", "key", "open sesame")).hasMessageContaining("that is not a public key for SSH");
        assertThatThrownBy(() -> phone.says("room", "card", "")).hasMessageContaining("the card comes with opening the room: say your key too");
        assertThat(pretend.has(sams)).isFalse();
    }

    @Test
    void a_phone_stops_the_room_and_what_is_in_it_stays_and_starts_it_again() throws Exception {
        var phone = phoneOf("sam", Trial.PASSPHRASE);
        phone.says("room", "key", KEY);
        assertThat(pretend.runs(sams)).isTrue();

        var after = phone.says("room", "close", "yes").path("machines").get(0);
        assertThat(after.path("room").asBoolean()).isTrue();
        assertThat(after.path("runs").asBoolean()).isFalse();
        assertThat(pretend.runs(sams)).isFalse();
        assertThat(pretend.has(sams)).as("stopped, and not gone").isTrue();

        assertThat(phone.says("room", "key", KEY).path("machines").get(0).path("runs").asBoolean()).isTrue();
        assertThat(pretend.runs(sams)).isTrue();
    }

    @Test
    void a_room_is_not_taken_away_from_a_phone_whatever_pin_it_sends() throws Exception {
        var phone = phoneOf("sam", Trial.PASSPHRASE);
        phone.says("room", "key", KEY);
        assertThatThrownBy(() -> phone.says("room", "drop", "yes")).hasMessageContaining("that is done at a computer: hermod room --drop");
        assertThatThrownBy(() -> phone.says("room", "drop", "yes", "pin", "2468")).as("the right PIN, from a phone").hasMessageContaining("that is done at a computer: hermod room --drop");
        assertThatThrownBy(() -> phone.says("room", "key", KEY, "drop", "yes")).hasMessageContaining("that is done at a computer: hermod room --drop");
        assertThat(pretend.has(sams)).isTrue();
        assertThat(pretend.runs(sams)).isTrue();
    }

    @Test
    void the_phone_of_somebody_who_may_have_no_room_opens_none_and_touches_nobody_elses() throws Exception {
        desk.says("sam", "room", "key", KEY, "pin", "2468");
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        var kims = phoneOf("kid", "1111");
        var theirs = Rooms.name(desk.says("kid", "me").path("person").asText());
        assertThatThrownBy(() -> kims.says("room")).hasMessageContaining("you may not ask that of desk");
        assertThatThrownBy(() -> kims.says("room", "key", KEY)).hasMessageContaining("you may not ask that of desk");
        assertThatThrownBy(() -> kims.says("room", "close", "yes")).hasMessageContaining("you may not ask that of desk");
        assertThat(pretend.has(theirs)).isFalse();
        assertThat(pretend.runs(sams)).isTrue();

        desk.change("sam", "2468", "allow", "who", "Kim", "what", "rooms");
        assertThat(kims.says("room").path("machines").get(0).path("room").asBoolean()).as("they may have one now, and have none: sam's is not shown as theirs").isFalse();
        assertThatThrownBy(() -> kims.says("room", "close", "yes")).hasMessageContaining("you have no room here");
        assertThat(kims.says("room", "key", KEY).path("machines").get(0).path("port").asInt()).as("their own, at the next door").isEqualTo(22801);
        assertThat(pretend.runs(theirs)).isTrue();
        kims.says("room", "close", "yes");
        assertThat(pretend.runs(theirs)).isFalse();
        assertThat(pretend.runs(sams)).as("and their phone stops nobody else's").isTrue();
    }

    /** The library that the apps are made of reads each request before it signs it, and signs these. */
    @Test
    void the_library_for_phones_signs_for_opening_the_room_with_the_key_it_gave_and_for_stopping_it() throws Exception {
        var base = "https://127.0.0.1:" + desk.program.pagePort();
        var https = new HttpsTransport(base, HttpsTransport.Companion.authority(HttpsTransport.Companion.atFirstSight(base)));
        var shown = desk.says("sam", "pair");
        var key = JdkKeys.INSTANCE.fresh();
        var who = Pairing.INSTANCE.answer(https, Pairing.INSTANCE.look(https, shown.path("url").asText()), key, "sam's phone");
        var p = desk.says("sam", "paired", "pairing", shown.path("pairing").asText());
        desk.says("sam", "sign", "plan", p.path("plan").asText(), "passphrase", Trial.PASSPHRASE);
        var chance = new SecureRandom();
        var phone = new Phone(who, key, https, () -> clock.instant().toEpochMilli(), n -> { var b = new byte[n]; chance.nextBytes(b); return b; }, ms -> kotlin.Unit.INSTANCE, q -> null);

        var giving = new org.wyrdsekai.hermod.phone.Giving(phone, org.wyrdsekai.hermod.phone.JdkChecks.INSTANCE, new AppsHouse.Paper());
        assertThat(LocalSocket.JSON.readTree(giving.call("room", Map.of("machine", "desk"))).path("machines").get(0).path("room").asBoolean()).isFalse();
        var room = LocalSocket.JSON.readTree(giving.call("room", Map.of("machine", "desk", "key", KEY + " sam@laptop"))).path("machines").get(0);
        assertThat(room.path("runs").asBoolean()).isTrue();
        assertThat(room.path("port").asInt()).isEqualTo(22800);
        assertThat(pretend.key(sams)).isEqualTo(KEY);
        var after = LocalSocket.JSON.readTree(giving.call("room", Map.of("machine", "desk", "close", "yes"))).path("machines").get(0);
        assertThat(after.path("runs").asBoolean()).isFalse();
        assertThat(pretend.runs(sams)).isFalse();
        assertThatThrownBy(() -> giving.call("room", Map.of("machine", "desk", "drop", "yes"))).isInstanceOf(Refused.class).hasMessageContaining("that is done at a computer: hermod room --drop");
        assertThat(pretend.has(sams)).isTrue();
    }
}
