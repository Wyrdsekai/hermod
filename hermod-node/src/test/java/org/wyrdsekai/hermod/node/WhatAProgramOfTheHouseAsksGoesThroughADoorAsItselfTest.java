package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program of the house does not sit at its machine. Whatever it asks goes through a door as itself, also on its own
 * machine: it is let in by what it was given and by nothing else, and is refused again when that is taken back. What
 * takes somebody's PIN, it cannot do at all. It is given the house's list to read like anything else, and hears when
 * the list changes.
 */
class WhatAProgramOfTheHouseAsksGoesThroughADoorAsItselfTest {

    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPre";

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private PretendIncus pretend;

    @BeforeEach
    void aHouseWithAProgramOfItsOwn() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        desk.says("lee", "hello", "name", "Lee", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", "2468", "program-add", "name", "helper"); // a program of sam's own, in sam's account
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
    }

    @AfterEach
    void stop() {
        if (desk != null) desk.close();
        if (pretend != null) pretend.close();
    }

    private String given(String what) {
        return desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && r.toString().contains(what)).reduce((a, b) -> b).orElseThrow().id().substring(0, 8);
    }

    private long asked(String personId) throws Exception {
        return desk.program.house().ledger().totals(desk.program.house().list().today(clock.instant())).stream().filter(t -> t.personId().equals(personId)).mapToLong(FileLedger.Total::requests).sum();
    }

    @Test
    void it_looks_at_a_machine_and_keeps_its_card_only_with_that_machines_hand_and_no_longer_than_it_has_it() throws Exception {
        var id = desk.says("library", "me").path("person").asText();
        // On its own machine too: a person at the keyboard may look, a program is not at the keyboard.
        assertThat(desk.says("sam", "look").path("text").asText()).contains("disk");
        assertThatThrownBy(() -> desk.says("library", "look")).hasMessage("you may not ask that of desk");
        assertThatThrownBy(() -> desk.says("library", "mine", "minutes", "30")).hasMessage("you may not ask that of desk");
        assertThatThrownBy(() -> desk.says("library", "wake", "machine", "nas")).hasMessageContaining("is not known here");

        assertThat(desk.change("sam", "2468", "allow", "who", "library", "what", "desk/hand").get(0)).startsWith("Library may use desk's hand, until ");
        long before = asked(id);
        assertThat(desk.says("library", "look").path("text").asText()).contains("disk");
        assertThat(desk.says("library", "look", "machine", "desk").path("text").asText()).contains("disk");
        assertThat(desk.says("library", "mine", "minutes", "30").path("text").asText()).startsWith("yours for 30 minutes");
        assertThat(desk.cardOf("sam", "desk")).isNotEqualTo("free");
        assertThat(desk.says("library", "mine", "release", "yes").path("text").asText()).startsWith("released");
        assertThat(asked(id) - before).as("each of them is in the door's record, under its own name").isEqualTo(4);
        // What is kept on a machine is told to whoever manages what it lends, and the hand alone is not that.
        assertThatThrownBy(() -> desk.says("library", "kept")).hasMessageContaining("this machine lends no space");
        // To wake another machine: called from every machine whose hand it has. The address of the card is said by a person.
        desk.says("sam", "wake", "machine", "nas", "card", "02-00-5E-10-00-01");
        assertThat(desk.says("library", "wake", "machine", "nas").path("text").asText()).startsWith("called from desk");
        assertThatThrownBy(() -> desk.says("library", "wake", "machine", "nas", "card", "02-00-5E-10-00-02")).as("it names no card of its own").isInstanceOf(IllegalArgumentException.class);

        desk.change("sam", "2468", "stop", "id", given("hand"));
        assertThatThrownBy(() -> desk.says("library", "look")).as("taken back, it is refused again").hasMessage("you may not ask that of desk");
        assertThatThrownBy(() -> desk.says("library", "wake", "machine", "nas")).hasMessage("no machine that is there may be asked by you to call it");

        // A program in somebody's account stays where it was, whatever it is given.
        desk.change("sam", "2468", "allow", "who", "helper", "what", "desk/hand");
        for (var no : List.of("look", "mine", "kept", "wake", "used", "list", "folders", "room", "keep-open")) {
            assertThatThrownBy(() -> desk.says("sam", no, "as", "helper", "machine", "desk")).as(no).hasMessage("a program can look, ask and propose");
        }
    }

    @Test
    void it_has_a_room_with_the_grant_for_rooms_and_keeps_copies_with_the_grant_for_space_and_takes_nothing_away() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(PretendIncus.can());
        pretend = new PretendIncus(dir.resolve("incus"));
        desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "first", "22800", "net", "10.77.80.1", "pin", "2468");
        clock.pass(Duration.ofSeconds(40));
        assertThatThrownBy(() -> desk.says("library", "room", "key", KEY)).hasMessage("you may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "library", "what", "rooms");
        // It names the key for SSH itself: nothing else is in its account, so no PIN stands between.
        var room = desk.says("library", "room", "key", KEY).path("machines").get(0);
        assertThat(room.path("runs").asBoolean()).isTrue();
        assertThat(pretend.key(Rooms.name(desk.says("library", "me").path("person").asText()))).isEqualTo(KEY);
        assertThat(desk.says("library", "room", "close", "yes").path("machines").get(0).path("runs").asBoolean()).isFalse();
        // What takes somebody's PIN stays with a person.
        assertThatThrownBy(() -> desk.says("library", "room", "drop", "yes")).hasMessage("to take a room away takes somebody's PIN, and a program has none");
        assertThatThrownBy(() -> desk.says("library", "folders", "drop", "x")).hasMessage("to take a folder away takes somebody's PIN, and a program has none");
        assertThatThrownBy(() -> desk.says("library", "keep-open", "removes", "yes")).hasMessage("to remove copies takes somebody's PIN, and a program has none");
        // Sam's own program could be anything that runs in sam's account: it names no key.
        desk.change("sam", "2468", "allow", "who", "helper", "what", "rooms");
        assertThatThrownBy(() -> desk.says("sam", "room", "as", "helper", "key", KEY)).hasMessage("a program can look, ask and propose");

        // Copies: where a machine lends space, with the grant for it, and locked with what follows from the house's paper.
        assertThatThrownBy(() -> desk.says("library", "keep-open")).hasMessage("no machine of the house lends space now");
        desk.says("sam", "share-space", "in", dir.resolve("pool").toString(), "up-to", "1G", "at", "127.0.0.1:0", "pin", "2468");
        for (int i = 0; i < 100 && desk.program.space().isEmpty(); i++) Thread.sleep(50);
        clock.pass(Duration.ofSeconds(40));
        for (int i = 0; i < 100; i++) { try { desk.says("sam", "keep-open"); break; } catch (IllegalArgumentException e) { Thread.sleep(50); } }
        assertThatThrownBy(() -> desk.says("library", "keep-open")).as("no grant for space yet").isInstanceOf(IllegalArgumentException.class);
        desk.change("sam", "2468", "allow", "who", "library", "what", "desk/storage", "up-to", "1G");
        var way = desk.says("library", "keep-open");
        assertThat(way.path("machine").asText()).isEqualTo("desk");
        assertThat(way.path("url").asText()).startsWith("https://127.0.0.1:");
        assertThat(way.path("key").asText()).as("what locks its copies").isEqualTo(java.nio.file.Files.readString(desk.home.state().resolve("people/library-storage-key")).strip());
    }

    @Test
    void it_reads_the_houses_list_when_it_was_given_that_and_hears_when_the_list_changes() throws Exception {
        assertThatThrownBy(() -> desk.says("library", "list")).hasMessage("nothing allows you to read the house's list");
        assertThat(desk.change("sam", "2468", "allow", "who", "library", "what", "list").get(0)).startsWith("Library may read the house's list: who is in the house, and who may what, until ");
        assertThatThrownBy(() -> desk.change("sam", "2468", "allow", "who", "library", "what", "list", "tokens", "5")).hasMessageContaining("the house's list is read");
        desk.change("kid", "1111", "allow", "who", "Lee", "what", "folder:0123456789abcdef"); // something of Kim's own, given to Lee

        var list = desk.says("library", "list");
        assertThat(list.path("house").path("name").asText()).isEqualTo("home");
        var people = new ArrayList<String>();
        list.path("people").forEach(p -> people.add(p.path("name").asText() + (p.path("program").asBoolean() ? " (a program" + (p.path("ofTheHouse").asBoolean() ? " of the house)" : ")") : "")));
        assertThat(people).containsExactlyInAnyOrder("sam", "Kim", "Lee", "library (a program of the house)", "helper (a program)");
        JsonNode kim = null, sam = null;
        for (var p : list.path("people")) { if (p.path("name").asText().equals("Kim")) kim = p; if (p.path("name").asText().equals("sam")) sam = p; }
        assertThat(kim.path("id").asText()).isEqualTo(desk.says("kid", "me").path("person").asText());
        assertThat(kim.path("keys")).as("the key that her id is made from, to check what she signs").hasSize(1);
        assertThat(org.wyrdsekai.hermod.Keys.idOf(java.util.Base64.getDecoder().decode(kim.path("keys").get(0).path("key").asText()))).isEqualTo(kim.path("id").asText());
        assertThat(sam.path("keys")).as("the owner's own, and the one on this machine").hasSize(2);
        assertThat(sam.path("groups").toString()).contains("owners", "admins");
        var groups = new ArrayList<String>();
        list.path("groups").forEach(g -> groups.add(g.path("name").asText() + " " + g.path("members").size()));
        assertThat(groups).contains("owners 1", "admins 1");
        assertThat(list.path("machines")).hasSize(1);
        assertThat(list.path("machines").get(0).path("name").asText()).isEqualTo("desk");
        var says = new ArrayList<String>();
        list.path("grants").forEach(g -> says.add(g.path("says").asText().replaceFirst(", until .*", "")));
        assertThat(says).contains("Whoever is in owners may use everything of the house", "Library may read the house's list: who is in the house, and who may what",
            "Lee may read and write something of Kim's own");
        assertThat(list.toString()).as("that Kim gave Lee something is in the list; what it is called is Kim's to say").doesNotContain("0123456789abcdef").doesNotContain("folder");
        for (var g : list.path("grants")) if (g.path("on").path("people").asBoolean()) assertThat(g.path("who").path("person").asText()).isEqualTo(desk.says("library", "me").path("person").asText());

        // Asked again with the mark of that answer, it is held until something has changed.
        desk.ask.listHeld = Duration.ofSeconds(20);
        var mark = list.path("mark").asText();
        var waits = CompletableFuture.supplyAsync(() -> { try { return desk.says("library", "list", "since", mark); } catch (Exception e) { throw new IllegalStateException(e); } });
        Thread.sleep(1200);
        assertThat(waits).isNotDone();
        desk.change("sam", "2468", "put-out", "person", "Lee");
        var news = waits.get(10, TimeUnit.SECONDS);
        assertThat(news.path("people").findValuesAsText("name")).doesNotContain("Lee").contains("Kim");
        assertThat(news.path("mark").asText()).isNotEqualTo(mark);
        // And when nothing has, it is told so after a while.
        desk.ask.listHeld = Duration.ofMillis(700);
        var same = desk.says("library", "list", "since", news.path("mark").asText());
        assertThat(same.path("same").asBoolean()).isTrue();
        assertThat(same.has("people")).isFalse();

        // Whoever manages the people of the house reads its list too; nobody else, and no program of somebody's.
        assertThatThrownBy(() -> desk.says("kid", "list")).isInstanceOf(IllegalArgumentException.class);
        desk.change("sam", "2468", "stop", "id", given("people"));
        assertThatThrownBy(() -> desk.says("library", "list")).as("taken back").hasMessage("nothing allows you to read the house's list");
    }

    @Test
    void at_the_address_it_asks_the_same_by_name_with_its_key() throws Exception {
        var key = desk.says("library", "program-key").path("key").asText();
        var http = HttpClient.newHttpClient();
        var at = "http://127.0.0.1:" + desk.program.addressPort() + "/v1/house/";
        java.util.function.BiFunction<String, String, HttpResponse<String>> asks = (what, body) -> {
            try { return http.send(HttpRequest.newBuilder(URI.create(at + what)).header("Authorization", "Bearer " + key).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()); }
            catch (Exception e) { throw new IllegalStateException(e); }
        };
        assertThat(asks.apply("me", "").statusCode()).isEqualTo(200);
        assertThat(LocalSocket.JSON.readTree(asks.apply("me", "").body()).path("person").asText()).isEqualTo(desk.says("library", "me").path("person").asText());
        var refused = asks.apply("list", "{}");
        assertThat(refused.statusCode()).as("not given").isEqualTo(403);
        assertThat(refused.body()).contains("nothing allows you to read the house's list");
        desk.change("sam", "2468", "allow", "who", "library", "what", "list");
        var list = asks.apply("list", "{}");
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(LocalSocket.JSON.readTree(list.body()).path("people").findValuesAsText("name")).contains("Kim", "library");
        assertThat(asks.apply("look", "{\"machine\": \"desk\"}").statusCode()).as("the hand of the desk was not given").isEqualTo(403);
        assertThat(asks.apply("page", "{\"at\": \"127.0.0.1:0\"}").statusCode()).as("what only a person asks is not there").isEqualTo(404);
        assertThat(asks.apply("program-key", "").statusCode()).as("a key does not make itself a new one").isEqualTo(404);
        assertThat(asks.apply("me", "{\"as\": \"helper\"}").statusCode()).as("and is nobody else").isEqualTo(404);
        assertThat(asks.apply("list", "not json").statusCode()).isEqualTo(400);
        assertThat(asks.apply("list", "{\"since\": [1]}").statusCode()).isEqualTo(400);
        assertThat(http.send(HttpRequest.newBuilder(URI.create(at + "me")).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).as("without a key").isEqualTo(401);
        // Sam's own program asks its three things there too, and no more.
        var helpers = desk.says("sam", "program-key", "name", "helper", "pin", "2468").path("key").asText();
        var asHelper = http.send(HttpRequest.newBuilder(URI.create(at + "status")).header("Authorization", "Bearer " + helpers).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(asHelper.statusCode()).isEqualTo(200);
        assertThat(http.send(HttpRequest.newBuilder(URI.create(at + "list")).header("Authorization", "Bearer " + helpers).POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
    }
}
