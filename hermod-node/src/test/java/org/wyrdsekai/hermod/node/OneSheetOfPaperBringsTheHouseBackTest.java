package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.PrivateData;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Thing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The owner's secret, as words and behind a passphrase, and the house that is made from it. */
class OneSheetOfPaperBringsTheHouseBackTest {

    @TempDir Path dir;
    private final Instant now = Instant.parse("2026-12-17T12:00:00Z");

    private static String words(String hex) { return String.join(" ", OwnerSecret.of(HexFormat.of().parseHex(hex)).asWords()); }

    /** The values that the list's authors publish. */
    @Test
    void the_words_are_those_that_everybody_else_uses() {
        assertThat(words("00".repeat(32))).isEqualTo("abandon ".repeat(23) + "art");
        assertThat(words("066dca1a2bb7e8a1db2832148ce9933eea0f3ac9548d793112d9a95c9407efad"))
            .isEqualTo("all hour make first leader extend hole alien behind guard gospel lava path output census museum junior mass reopen famous sing advance salt reform");
        assertThat(words("f585c11aec520db57dd353c69554b21a89b20fb0650966fa0a9d6f74fd989d8f"))
            .isEqualTo("void come effort suffer camp survey warrior heavy shoot primary clutch crush open amazing screen patrol group space point ten exist slush involve unfold");
    }

    /** Should this ever fail, a later version would make other keys from the same paper, and the houses of today could not be brought back. */
    @Test
    void the_same_words_give_the_same_two_keys_in_every_version() {
        var s = OwnerSecret.of(HexFormat.of().parseHex("066dca1a2bb7e8a1db2832148ce9933eea0f3ac9548d793112d9a95c9407efad"));
        assertThat(s.houseKey().id()).isEqualTo("dd54f7c3e217f684b6aa48dee3070f3a3df86d1d64a4de5e01cefa858f056f74");
        assertThat(s.personKey().id()).isEqualTo("b76f9470d5a1bc4fa7c1a78bcfd7ed6f06458903ceeac03f5bd0d67e77f7ff69");
    }

    @Test
    void words_are_read_however_they_were_written_down_and_a_mistake_is_noticed() {
        var s = OwnerSecret.random();
        var w = s.asWords();
        var typed = new StringBuilder();
        for (int i = 0; i < 24; i++) typed.append(i + 1).append(". ").append(w.get(i).toUpperCase()).append(i % 4 == 3 ? "\n" : ",  ");
        assertThat(OwnerSecret.fromWords(typed.toString()).houseKey().id()).isEqualTo(s.houseKey().id());
        assertThatThrownBy(() -> OwnerSecret.fromWords(String.join(" ", w.subList(0, 23)))).hasMessage("there are 24 words, and these are 23");
        assertThatThrownBy(() -> OwnerSecret.fromWords(String.join(" ", w).replaceFirst("^\\w+", "hermod"))).hasMessage("word 1 is not one of the list");
        int noticed = 0; // one changed word is noticed 255 times out of 256
        for (int i = 0; i < 24; i++) {
            var wrong = new java.util.ArrayList<>(w);
            wrong.set(i, w.get(i).equals("zoo") ? "abandon" : "zoo");
            try { OwnerSecret.fromWords(String.join(" ", wrong)); } catch (IllegalArgumentException e) { noticed++; }
        }
        assertThat(noticed).isGreaterThan(20);
    }

    @Test
    void behind_the_passphrase_it_is_unreadable_and_only_the_right_one_opens_it() throws Exception {
        var s = OwnerSecret.random();
        var file = dir.resolve("owner-secret.json");
        assertThatThrownBy(() -> LockedSecret.write(file, s, "too short".toCharArray())).hasMessageContaining("12 characters");
        assertThat(file).doesNotExist();
        LockedSecret.write(file, s, "correct horse battery".toCharArray());
        assertThat(LockedSecret.read(file, "correct horse battery".toCharArray()).houseKey().id()).isEqualTo(s.houseKey().id());
        assertThatThrownBy(() -> LockedSecret.read(file, "correct horse batterz".toCharArray())).isInstanceOf(IOException.class).hasMessage("that is not the passphrase");
        var text = Files.readString(file);
        assertThat(text).doesNotContain(java.util.Base64.getEncoder().encodeToString(s.root()), HexFormat.of().formatHex(s.root())).doesNotContain(s.asWords().get(0) + " " + s.asWords().get(1));
        assertThat(Files.getPosixFilePermissions(file)).hasSize(2);
        Files.writeString(file, text.replaceFirst("\"rounds\" : \\d+", "\"rounds\" : 1000"));
        assertThatThrownBy(() -> LockedSecret.read(file, "correct horse battery".toCharArray())).as("nobody makes it quicker to try").isInstanceOf(IOException.class);
        assertThat(s.toString()).isEqualTo("OwnerSecret");
    }

    private HouseList house(OwnerSecret s, SigningKey here, SigningKey machine) throws IOException {
        return NewHouse.make(s, "home", ZoneOffset.UTC, "owner", here, machine(machine, s, "desk"), now);
    }

    private static RecordBody.Machine machine(SigningKey k, OwnerSecret s, String name) {
        return new RecordBody.Machine(k.publicKey(), "", name, s.houseKey().id(), true, true, false, List.of(Offer.MODEL, Offer.CARD), List.of());
    }

    @Test
    void a_new_house_lets_its_owner_do_everything_and_everybody_else_nothing() throws Exception {
        var s = OwnerSecret.random();
        var here = SigningKey.generate();
        var box = SigningKey.generate();
        var list = house(s, here, box);
        var house = s.houseKey().id();
        var owner = s.personKey().id();
        var model = new Thing.OfferOf(house, box.id(), Offer.of(Offer.MODEL, "m"));
        var card = new Thing.OfferOf(house, box.id(), Offer.of(Offer.CARD, "48 GB"));
        assertThat(list.may(owner, card, Grant.USE, now)).isTrue();
        assertThat(list.may(owner, new Thing.People(house), Grant.MANAGE, now)).isTrue();

        // From day to day with the key on this machine, as an admin: somebody is let in, and put in the household.
        var kid = SigningKey.generate();
        add(list, new RecordBody.Person(kid.publicKey(), "kid"), owner, here);
        assertThat(list.may(kid.id(), model, Grant.USE, now)).isFalse();
        add(list, new RecordBody.Membership(new GroupName(house, NewHouse.HOUSEHOLD), kid.id(), "kid"), owner, here);
        assertThat(list.may(kid.id(), model, Grant.USE, now)).isTrue();
        assertThat(list.may(kid.id(), card, Grant.USE, now)).as("models only").isFalse();
        assertThat(list.allowances(kid.id(), model, Grant.USE, now)).hasSize(1).allMatch(a -> a.grant().limits().toString().contains("200000"));
        assertThat(list.may(owner, new Thing.Data(new PrivateData(kid.id(), "photos")), Grant.READ, now)).as("their own is theirs").isFalse();
        // But no admin is made without the house key, with which alone machines are let in.
        add(list, new RecordBody.Membership(new GroupName(house, NewHouse.ADMINS), kid.id(), "kid"), owner, here);
        assertThat(list.may(kid.id(), new Thing.People(house), Grant.MANAGE, now)).as("nobody passes managing on").isFalse();
    }

    private void add(HouseList list, RecordBody body, String inNameOf, SigningKey by) {
        assertThat(list.add(list.next(body, inNameOf, by, Duration.ofDays(30), now), now).reason()).isEmpty();
    }

    /** The machine it was made on is gone, and with it the file. There is the paper, and a copy of the list on another machine. */
    @Test
    void the_paper_is_enough_to_go_on() throws Exception {
        var s = OwnerSecret.random();
        var paper = String.join(" ", s.asWords());
        var lost = SigningKey.generate();
        var stolen = SigningKey.generate();
        var list = house(s, lost, stolen);
        var again = OwnerSecret.fromWords(paper);
        var house = again.houseKey();
        var owner = again.personKey();
        for (var gone : List.of(stolen.id(), lost.id())) assertThat(list.add(list.next(RecordBody.Revocation.ofKey(gone), house, Duration.ZERO, now), now).reason()).isEmpty();
        var fresh = SigningKey.generate();
        var freshMachine = SigningKey.generate();
        assertThat(list.add(list.next(machine(freshMachine, again, "new desk"), house, NewHouse.LASTS, now), now).reason()).isEmpty();
        assertThat(list.add(list.next(RecordBody.OwnKey.of(fresh, owner.id(), "new desk"), owner, NewHouse.LASTS, now), now).reason()).isEmpty();
        assertThat(list.keyOf(owner.id(), fresh.id(), now)).isPresent();
        assertThat(list.keyOf(owner.id(), lost.id(), now)).isEmpty();
        assertThat(list.machine(freshMachine.id(), now).good()).isTrue();
        assertThat(list.machine(stolen.id(), now).good()).isFalse();
    }
}
