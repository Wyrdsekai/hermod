package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The rules for rooms, with a part that only remembers what it was told. The real one, Incus, is tried on a real machine. */
class ARoomIsSomebodysOwnForAsLongAsTheyMayHaveItTest {

    private static final String KIM = "ab".repeat(32);
    private static final String LEE = "cd".repeat(32);
    private static final String SAM = "ef".repeat(32);
    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPretend";

    /** Does what it is told, and nothing by itself. */
    private static final class Told implements Rooms.Part {
        final Map<String, Rooms.There> rooms = new TreeMap<>();
        final Map<String, String> keys = new HashMap<>();
        final Map<String, String> places = new HashMap<>();
        /** Which cards are in which room, by their ids. */
        final Map<String, Map<String, String>> cards = new HashMap<>();
        final List<String> did = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile String fails = "";
        volatile boolean other;
        volatile CountDownLatch hangs;
        private void told(String what) throws IOException {
            did.add(what);
            if (!fails.isEmpty() && what.startsWith(fails)) throw new IOException("it does not do that now");
        }
        @Override public void ready() throws IOException { if (other) throw new IOException("this is another one than was tried"); }
        @Override public synchronized Map<String, Rooms.There> rooms() { return new TreeMap<>(rooms); }
        @Override public synchronized void make(String name, int cpus, long megabytes, String address, boolean forCard) throws IOException {
            told("make " + name + " " + cpus + " " + megabytes + (forCard ? " for a card" : ""));
            rooms.put(name, new Rooms.There(true, Set.of()));
            places.put(name, address);
        }
        @Override public void key(String name, String key) throws IOException {
            if (hangs != null) { try { hangs.await(); } catch (InterruptedException e) { throw new IOException(e); } }
            told("key " + name);
            keys.put(name, key);
        }
        @Override public String itsKey(String name) { return "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIRoomsOwnKeyRoomsOwnKeyRoomsOwnKeyRoomsOwnKey0"; }
        @Override public synchronized void cards(String name, Map<String, String> wanted) throws IOException {
            told("cards " + name + " " + new TreeSet<>(wanted.values()));
            boolean out = !wanted.keySet().containsAll(rooms.get(name).cards());
            if (out && rooms.get(name).runs()) did.add("anew " + name); // or what had the card in its hands would keep it
            rooms.put(name, new Rooms.There(rooms.get(name).runs(), Set.copyOf(wanted.keySet())));
            cards.put(name, Map.copyOf(wanted));
        }
        @Override public synchronized void start(String name) throws IOException { told("start " + name); rooms.put(name, new Rooms.There(true, rooms.get(name).cards())); }
        @Override public synchronized void stop(String name) throws IOException { told("stop " + name); rooms.put(name, new Rooms.There(false, rooms.get(name).cards())); }
        @Override public synchronized void drop(String name) throws IOException { told("drop " + name); rooms.remove(name); }
    }

    @TempDir Path dir;
    private final Told part = new Told();
    private final Trial.Shifting clock = new Trial.Shifting();
    private final Set<String> may = new HashSet<>(Set.of(KIM, LEE, SAM));
    private final Map<String, List<String>> theirCards = new HashMap<>(Map.of(KIM, List.of("GPU-1")));
    private Rooms rooms;

    private Home.SharedRooms numbers(int most, boolean card) { return new Home.SharedRooms(most, 2, 4096, 20, "10.0.0.5", 22800, card, "10.77.80.1", ""); }

    private Rooms made(boolean card) throws IOException {
        return new Rooms(part, dir.resolve("rooms.json"), numbers(2, card), new Rooms.Rights() {
            @Override public boolean may(String person) { return may.contains(person); }
            @Override public List<String> cards(String person) { return theirCards.getOrDefault(person, List.of()); }
        }, clock);
    }

    @BeforeEach void start() throws IOException { rooms = made(true); }

    @Test
    void only_a_public_key_for_ssh_opens_a_room_and_nothing_that_was_written_beside_it_is_kept() {
        assertThat(Rooms.key(KEY + " kim@laptop\n")).isEqualTo(KEY);
        assertThat(Rooms.key("ssh-rsa " + "A".repeat(372) + "==")).startsWith("ssh-rsa AAAA");
        for (var no : List.of("", "command=\"cat /etc/shadow\" " + KEY, KEY + "\nssh-ed25519 " + "B".repeat(68), "-----BEGIN OPENSSH PRIVATE KEY-----", "ssh-ed25519 short", KEY.replace(' ', '\t'), "ssh-dss " + "A".repeat(80))) {
            assertThatThrownBy(() -> Rooms.key(no)).as(no).hasMessageContaining("not a public key for SSH");
        }
        assertThatThrownBy(() -> rooms.open(KIM, "let me in", false)).hasMessageContaining("not a public key");
        assertThat(part.rooms).isEmpty();
    }

    @Test
    void somebody_has_one_room_at_a_place_of_its_own_and_a_machine_gives_no_more_than_it_said() throws Exception {
        var kims = rooms.open(KIM, KEY + " kim@laptop", false);
        assertThat(kims.path("runs").asBoolean()).isTrue();
        assertThat(kims.path("address").asText() + ":" + kims.path("port").asInt()).isEqualTo("10.0.0.5:22800");
        assertThat(part.places).as("its place on the rooms' network is the one that the first door leads to").containsEntry(Rooms.name(KIM), "10.77.80.11");
        assertThat(part.did).contains("make " + Rooms.name(KIM) + " 2 4096 for a card");
        assertThat(part.keys).containsEntry(Rooms.name(KIM), KEY);
        assertThat(kims.path("key").asText()).as("they are told the key of what answers at their door, to compare").startsWith("SHA256:").hasSize(50);
        // Its name follows from whose it is, and nobody else's id gives the same: so much of it that none can be found that does.
        assertThat(Rooms.name(KIM)).matches("r[0-9a-f]{32}");
        for (int from = 0; from + 6 <= KIM.length(); from++) assertThat(Rooms.name(KIM)).doesNotContain(KIM.substring(from, from + 6));

        var other = KEY.replace("Pretend", "Another");
        assertThat(rooms.open(KIM, other, false).path("port").asInt()).as("asked again, it is the same room, and the new key opens it").isEqualTo(22800);
        assertThat(part.rooms).hasSize(1);
        assertThat(part.keys).containsEntry(Rooms.name(KIM), other);

        assertThat(rooms.open(LEE, KEY, false).path("port").asInt()).isEqualTo(22801);
        assertThat(part.places).containsEntry(Rooms.name(LEE), "10.77.80.12");
        assertThatThrownBy(() -> rooms.open(SAM, KEY, false)).hasMessageContaining("all 2 rooms of this machine are taken");
        assertThat(rooms.of(SAM).path("room").asBoolean()).isFalse();
        assertThat(rooms.of(LEE).toString()).as("nobody is told of another's room").doesNotContain("22800");
        assertThat(rooms.whose()).containsValues(KIM, LEE).hasSize(2);

        assertThatThrownBy(() -> rooms.drop(SAM)).hasMessageContaining("you have no room here");
        rooms.drop(LEE);
        assertThat(part.rooms).containsOnlyKeys(Rooms.name(KIM));
        assertThat(rooms.open(SAM, KEY, false).path("port").asInt()).as("and the place that was given back is given again").isEqualTo(22801);

        // The owner of the machine takes one away by the name of the room, whoever's it is.
        rooms.dropByName(Rooms.name(KIM));
        assertThat(part.rooms).containsOnlyKeys(Rooms.name(SAM));
        assertThat(rooms.of(KIM).path("room").asBoolean()).isFalse();
        assertThatThrownBy(() -> rooms.dropByName("default; rm -rf /")).hasMessageContaining("no room's name");
    }

    @Test
    void a_room_whose_owner_may_no_longer_have_one_is_stopped_at_once_and_what_is_in_it_stays_for_two_weeks() throws Exception {
        rooms.open(KIM, KEY, false);
        may.remove(KIM);
        assertThat(rooms.look()).isEmpty();
        assertThat(part.rooms.get(Rooms.name(KIM)).runs()).isFalse();
        assertThat(part.did).contains("stop " + Rooms.name(KIM)).doesNotContain("drop " + Rooms.name(KIM));
        assertThatThrownBy(() -> rooms.open(KIM, KEY, false)).hasMessageContaining("you may not have a room here");
        assertThat(part.rooms.get(Rooms.name(KIM)).runs()).isFalse();
        assertThat(made(true).of(KIM).path("room").asBoolean()).as("it is still theirs after a new start of the program").isTrue();
        assertThat(rooms.all().path("rooms").get(0).path("ended").asText()).as("the owner of the machine sees since when").isNotEmpty();

        may.add(KIM);
        assertThat(rooms.open(KIM, KEY, false).path("runs").asBoolean()).as("given a room again, they find theirs as it was").isTrue();
        assertThat(part.did).contains("start " + Rooms.name(KIM));
        assertThat(part.did.stream().filter(d -> d.startsWith("make")).count()).isEqualTo(1);
        assertThat(rooms.all().path("rooms").get(0).path("ended").asText()).isEmpty();

        may.remove(KIM);
        rooms.look();
        clock.pass(Rooms.KEPT_FOR.minus(Duration.ofHours(1)));
        rooms.look();
        assertThat(part.rooms).as("not yet").containsKey(Rooms.name(KIM));
        clock.pass(Duration.ofHours(2));
        rooms.look();
        assertThat(part.rooms).as("two weeks after, it is taken away, and its place is free for another").isEmpty();
        assertThat(rooms.of(KIM).path("room").asBoolean()).isFalse();
        assertThat(rooms.of(LEE).path("free").asInt()).isEqualTo(2);
    }

    @Test
    void a_room_is_stopped_even_if_its_card_cannot_be_taken_out_and_the_owner_of_the_machine_is_told() throws Exception {
        rooms.open(KIM, KEY, true);
        assertThat(part.rooms.get(Rooms.name(KIM)).cards()).hasSize(1);
        may.remove(KIM);
        part.fails = "cards";
        assertThat(rooms.look()).isEqualTo("a card that should be out of a room is not");
        assertThat(part.rooms.get(Rooms.name(KIM)).runs()).as("it does not run, whatever became of the card").isFalse();
        part.fails = "stop";
        may.add(KIM);
        rooms.open(KIM, KEY, false);
        may.remove(KIM);
        assertThat(rooms.look()).isEqualTo("a room that should be stopped is not");
        part.fails = "";
        assertThat(rooms.look()).as("and it is tried again at each look").isEmpty();
        assertThat(part.rooms.get(Rooms.name(KIM)).runs()).isFalse();
    }

    @Test
    void a_card_is_in_a_room_only_while_its_person_may_have_that_card_and_taken_out_the_room_starts_anew() throws Exception {
        assertThatThrownBy(() -> rooms.open(LEE, KEY, true)).hasMessageContaining("you may not have this machine's card now");
        assertThat(part.rooms).as("and no room is made for a wish that is refused").isEmpty();
        assertThat(rooms.open(KIM, KEY, true).path("card").asBoolean()).isTrue();
        rooms.look();
        assertThat(part.cards.get(Rooms.name(KIM))).as("the card that they may have, and not every card of the machine").containsValue("GPU-1").hasSize(1);
        assertThat(part.did).doesNotContain("anew " + Rooms.name(KIM));

        theirCards.put(KIM, List.of("GPU-2")); // somebody said "mine now" for the first; the second is no concern of this room
        rooms.look();
        assertThat(part.rooms.get(Rooms.name(KIM)).cards()).as("the card is taken out").isEmpty();
        assertThat(part.did).as("and the room is started anew: a program that had the card in its hands would keep it otherwise").contains("anew " + Rooms.name(KIM));
        assertThat(part.rooms.get(Rooms.name(KIM)).runs()).isTrue();
        part.did.clear();
        rooms.look();
        assertThat(part.did).as("and then it is left alone").isEmpty();

        theirCards.put(KIM, List.of("GPU-1", "GPU-2"));
        rooms.open(KIM, KEY, true);
        assertThat(part.cards.get(Rooms.name(KIM))).containsValues("GPU-1", "GPU-2");
        theirCards.put(KIM, List.of("GPU-2"));
        rooms.look();
        assertThat(part.cards.get(Rooms.name(KIM))).as("only the one that they may no longer have goes").containsValue("GPU-2").hasSize(1);

        rooms.open(KIM, KEY, false);
        assertThat(part.rooms.get(Rooms.name(KIM)).cards()).as("asked for without it, it gives it back").isEmpty();
        rooms.open(KIM, KEY, true);
        rooms.close(KIM);
        assertThat(part.rooms.get(Rooms.name(KIM)).cards()).as("a room that is stopped holds no card").isEmpty();

        var without = made(false);
        assertThatThrownBy(() -> without.open(KIM, KEY, true)).hasMessageContaining("lends no card to rooms");
    }

    @Test
    void a_room_that_nobody_here_knows_of_is_stopped_and_never_taken_away_and_one_look_that_shows_nothing_forgets_no_room() throws Exception {
        // One that stands there under somebody's name, with the card, and that this never made: what was written down was lost.
        var name = Rooms.name(KIM);
        part.rooms.put(name, new Rooms.There(true, Set.of("card0")));
        assertThat(rooms.look()).isEmpty();
        assertThat(part.rooms.get(name).runs()).isFalse();
        assertThat(part.did).contains("stop " + name).noneMatch(d -> d.startsWith("drop"));
        assertThat(rooms.all().path("strangers").get(0).asText()).isEqualTo(name);
        assertThatThrownBy(() -> rooms.open(KIM, KEY, false)).as("whoever's name it has does not get it by asking, and loses nothing by asking").hasMessageContaining("lost track of");
        assertThat(part.rooms).containsKey(name);
        assertThat(part.did).noneMatch(d -> d.startsWith("drop"));
        rooms.dropByName(name); // the owner of the machine decides
        assertThat(rooms.open(KIM, KEY, false).path("runs").asBoolean()).isTrue();

        // What makes the rooms answers once with nothing. Their rooms are still theirs when it answers again.
        var kept = new TreeMap<>(part.rooms);
        part.rooms.clear();
        rooms.look();
        rooms.look();
        part.rooms.putAll(kept);
        rooms.look();
        assertThat(rooms.of(KIM).path("room").asBoolean()).isTrue();
        assertThat(part.rooms.get(name).runs()).as("and it was not stopped as one that nobody knows").isTrue();
        part.rooms.clear(); // really gone: somebody took it away at the machine itself
        for (int i = 0; i < 3; i++) rooms.look();
        assertThat(rooms.of(KIM).path("room").asBoolean()).isFalse();
    }

    @Test
    void somebody_who_holds_up_their_own_room_holds_up_nobody_elses() throws Exception {
        rooms.open(LEE, KEY, false);
        part.hangs = new CountDownLatch(1); // what answers in kim's room does not: it is theirs to break
        var kims = CompletableFuture.supplyAsync(() -> { try { return rooms.open(KIM, KEY, false).toString(); } catch (Exception e) { return "no: " + e.getMessage(); } });
        for (int i = 0; i < 100 && !part.rooms.containsKey(Rooms.name(KIM)); i++) Thread.sleep(20);
        may.remove(LEE);
        var looked = CompletableFuture.supplyAsync(() -> { try { return rooms.look(); } catch (IOException e) { return "no: " + e.getMessage(); } });
        try {
            assertThat(looked.get(3, TimeUnit.SECONDS)).as("the look does not wait for it").isEmpty();
        } catch (java.util.concurrent.TimeoutException e) {
            part.hangs.countDown(); // or this test would wait with it for ever
            throw new AssertionError("the look waited for a room that its own person holds up");
        }
        assertThat(part.rooms.get(Rooms.name(LEE)).runs()).as("and lee's room, which lee may no longer have, is stopped meanwhile").isFalse();
        assertThat(part.rooms.get(Rooms.name(KIM)).runs()).as("the one that is just being made is not taken for one that nobody knows").isTrue();
        assertThatThrownBy(() -> rooms.open(KIM, KEY, false)).hasMessageContaining("being worked on");
        part.hangs.countDown();
        assertThat(kims.get(5, TimeUnit.SECONDS)).contains("\"runs\":true");
    }

    @Test
    void a_room_that_cannot_be_finished_is_not_left_standing_and_none_is_made_with_another_incus_than_was_tried() throws Exception {
        part.fails = "key";
        assertThatThrownBy(() -> rooms.open(KIM, KEY, false)).isInstanceOf(IOException.class);
        assertThat(part.rooms).isEmpty();
        assertThat(rooms.of(KIM).path("room").asBoolean()).isFalse();
        part.fails = "";
        assertThat(rooms.open(KIM, KEY, false).path("port").asInt()).isEqualTo(22800);

        part.other = true;
        var anew = made(true);
        assertThatThrownBy(anew::look).hasMessageContaining("another one than was tried");
        assertThatThrownBy(() -> anew.open(LEE, KEY, false)).hasMessage("no rooms are given here now; whoever runs the machine can see why");
        assertThat(part.rooms).containsOnlyKeys(Rooms.name(KIM));
    }

    @Test
    void a_room_is_whose_the_record_says_and_not_whose_its_name_would_make_it() throws Exception {
        // Two ids that gave one name have never been found, and the name is long so that none will be. If two did, the
        // second person would not come into the first one's room: what was written down when it was made says whose it is.
        java.nio.file.Files.writeString(dir.resolve("rooms.json"), "{\"rooms\":{\"" + Rooms.name(KIM) + "\":{\"person\":\"" + LEE + "\",\"slot\":0,\"since\":\"2026-01-01T00:00:00Z\",\"ended\":\"\"}}}");
        part.rooms.put(Rooms.name(KIM), new Rooms.There(true, Set.of()));
        var read = made(true);
        assertThatThrownBy(() -> read.open(KIM, KEY, false)).hasMessage("that room is somebody else's");
        assertThat(part.keys).as("and their key opens nothing").isEmpty();
        assertThat(read.of(KIM).path("room").asBoolean()).isFalse();
        assertThatThrownBy(() -> read.drop(KIM)).hasMessageContaining("you have no room here");
        assertThatThrownBy(() -> read.close(KIM)).hasMessageContaining("you have no room here");
        assertThat(part.rooms).containsKey(Rooms.name(KIM));
    }

    @Test
    void with_fewer_rooms_than_before_one_beyond_them_has_no_door_and_says_so() throws Exception {
        rooms.open(KIM, KEY, false);
        rooms.open(LEE, KEY, false);
        rooms.settings(numbers(1, true));
        assertThat(rooms.of(LEE).path("door").asBoolean()).isFalse();
        assertThat(rooms.of(KIM).path("door").asBoolean()).isTrue();
        assertThatThrownBy(() -> rooms.open(LEE, KEY, false)).hasMessageContaining("gives fewer rooms than it did");
        assertThatThrownBy(() -> rooms.open(SAM, KEY, false)).hasMessageContaining("the one room of this machine is taken");
        // It is the rooms that are counted, and not the places: one that stands beyond the doors is still one of them.
        rooms.settings(numbers(3, true));
        rooms.open(SAM, KEY, false);
        rooms.drop(KIM);
        rooms.settings(numbers(2, true));
        assertThatThrownBy(() -> rooms.open(KIM, KEY, false)).as("lee's and sam's are two, though the first place is free").hasMessageContaining("all 2 rooms of this machine are taken");
        rooms.stopAll();
        assertThat(part.rooms.values()).as("when no rooms are given any more, all of them are stopped").noneMatch(Rooms.There::runs);
    }
}
