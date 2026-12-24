package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A whole program with a house list, and a program in the place of Incus: who may have a room is what the list says, at each look. */
class RoomsGoByTheHouseListAndByWhoIsAtTheMachineTest {

    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPretend";

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private PretendIncus pretend;
    private Trial desk;
    private String kims;

    @BeforeEach
    void aHouseThatGivesRooms() throws Exception {
        Assumptions.assumeTrue(PretendIncus.can());
        pretend = new PretendIncus(dir.resolve("incus"));
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "share", "card", "0", "pin", "2468");
        assertThat(desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "first", "22800", "net", "10.77.80.1", "card", "", "pin", "2468").path("text").asText())
            .isEqualTo("up to 2 rooms from now on, each with 2 processors, 2 GB of memory and 4 GB of disk, and the card for whoever may use it");
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        kims = Rooms.name(desk.says("kid", "me").path("person").asText());
        clock.pass(java.time.Duration.ofSeconds(40)); // a door that has just started takes nothing for half a minute
    }

    @AfterEach
    void stop() {
        if (desk != null) desk.close();
        if (pretend != null) pretend.close();
    }

    private void look() throws Exception { desk.program.rooms().orElseThrow().look(); }

    private String grant(String what) {
        return desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant") && r.toString().contains(what)).reduce((a, b) -> b).orElseThrow().id().substring(0, 8);
    }

    @Test
    void a_room_is_theirs_from_the_moment_they_are_given_one_until_that_is_taken_back() throws Exception {
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY, "pin", "1111")).hasMessage("you may not ask that of desk");
        var before = desk.program.house().list().records(clock.instant()).size();
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "rooms");
        assertThat(desk.program.house().list().records(clock.instant()).size()).isGreaterThan(before);

        // Whatever runs under their name on this computer could ask for a room with a key of its own. It takes their PIN.
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY)).hasMessage("that is not your PIN");
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY, "pin", "2468")).hasMessage("that is not your PIN");
        assertThat(pretend.has(kims)).isFalse();
        var room = desk.says("kid", "room", "key", KEY, "pin", "1111").path("machines").get(0);
        assertThat(room.path("runs").asBoolean()).isTrue();
        assertThat(room.path("port").asInt()).isEqualTo(22800);
        assertThat(pretend.key(kims)).isEqualTo(KEY);

        // Whose rooms there are is for whoever runs the machine.
        assertThatThrownBy(() -> desk.says("kid", "rooms", "pin", "1111")).isInstanceOf(IllegalArgumentException.class);
        var all = desk.says("sam", "rooms", "pin", "2468");
        assertThat(all.path("rooms")).hasSize(1);
        assertThat(all.path("rooms").get(0).path("name").asText()).isEqualTo("Kim");
        assertThat(all.toString()).as("and the person's id is not what is shown").doesNotContain(desk.says("kid", "me").path("person").asText());

        desk.change("sam", "2468", "stop", "id", grant("rooms"));
        look();
        assertThat(pretend.runs(kims)).as("taken back, the room is stopped at the next look").isFalse();
        assertThat(pretend.has(kims)).as("and what is in it stays").isTrue();
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY, "pin", "1111")).hasMessage("you may not ask that of desk");

        // The owner of the machine takes it away, by the person's name.
        desk.says("sam", "rooms", "drop", "Kim", "pin", "2468");
        assertThat(pretend.has(kims)).isFalse();
    }

    @Test
    void the_card_leaves_a_room_when_somebody_at_the_machine_says_mine_and_when_its_use_is_taken_back() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "rooms");
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY, "card", "", "pin", "1111")).hasMessageContaining("you may not have this machine's card now");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "cards");
        assertThat(desk.says("kid", "room", "key", KEY, "card", "", "pin", "1111").path("machines").get(0).path("card").asBoolean()).isTrue();
        assertThat(pretend.cards(kims)).as("the card that is shared, by its place in the machine").containsExactly("0000:01:00.0");
        look();
        assertThat(pretend.cards(kims)).hasSize(1);

        pretend.forget();
        desk.says("sam", "mine");
        look();
        assertThat(pretend.cards(kims)).as("mine now: it is out of the room").isEmpty();
        assertThat(pretend.said()).as("and the room was started anew, so that nothing in it keeps the card").containsSubsequence("stop " + kims + " --force", "start " + kims);
        assertThat(pretend.runs(kims)).isTrue();
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY, "card", "", "pin", "1111")).hasMessageContaining("you may not have this machine's card now");

        desk.says("sam", "mine", "release", "");
        assertThat(desk.says("kid", "room", "key", KEY, "card", "", "pin", "1111").path("machines").get(0).path("card").asBoolean()).isTrue();
        desk.change("sam", "2468", "stop", "id", grant("card"));
        look();
        assertThat(pretend.cards(kims)).as("its use taken back: out again, and the room is still theirs").isEmpty();
        assertThat(pretend.runs(kims)).isTrue();
    }

    @Test
    void when_a_machine_gives_rooms_no_more_every_room_is_stopped_first() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "rooms");
        desk.says("kid", "room", "key", KEY, "pin", "1111");
        assertThat(pretend.runs(kims)).isTrue();
        pretend.fails("stop");
        assertThatThrownBy(() -> desk.says("sam", "share-rooms", "not", "", "pin", "2468")).hasMessageContaining("not every room could be stopped, so rooms are still given here");
        assertThat(desk.program.rooms()).as("or nobody would look after one that still runs").isPresent();
        pretend.fails(null);
        assertThat(desk.says("sam", "share-rooms", "not", "", "pin", "2468").path("text").asText()).isEqualTo("no rooms are given here any more; every room was stopped, and what is in them is still there");
        assertThat(pretend.runs(kims)).isFalse();
        assertThat(desk.program.rooms()).isEmpty();
        assertThatThrownBy(() -> desk.says("kid", "room", "key", KEY, "pin", "1111")).hasMessageContaining("gives rooms now");
    }

    @Test
    void a_machine_with_a_second_address_says_a_second_way_in_for_whoever_is_not_at_home() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "rooms");
        desk.says("kid", "room", "key", KEY, "pin", "1111");
        // Set up with one address, there is one way in.
        assertThat(Hermod.room(desk.says("kid", "room"))).contains("  to come in:  ssh -p 22800 guest@10.0.0.5\n").doesNotContain("not at home");

        // Set up again with a second one: the same port at that address, said to the room's person beside the first.
        assertThat(desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "elsewhere", "100.64.0.5", "first", "22800", "net", "10.77.80.1", "card", "", "pin", "2468").path("text").asText())
            .isEqualTo("up to 2 rooms from now on, each with 2 processors, 2 GB of memory and 4 GB of disk, and the card for whoever may use it; whoever is not at home comes in at 100.64.0.5");
        var said = desk.says("kid", "room");
        assertThat(said.path("machines").get(0).path("outside").asText()).isEqualTo("100.64.0.5");
        assertThat(Hermod.room(said)).contains("  to come in:  ssh -p 22800 guest@10.0.0.5\n  not at home: ssh -p 22800 guest@100.64.0.5\n");

        // A second address is another address, and nothing else.
        for (var no : List.of("10.0.0.5", "tank.example", "100.64.0.5,100.64.0.6")) {
            assertThatThrownBy(() -> desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "elsewhere", no, "first", "22800", "net", "10.77.80.1", "pin", "2468"))
                .as(no).hasMessageContaining("the second address is another one of this machine");
        }
        assertThat(desk.says("kid", "room").path("machines").get(0).path("outside").asText()).as("what was refused changed nothing").isEqualTo("100.64.0.5");
    }

    @Test
    void no_rooms_are_given_with_another_incus_than_the_one_that_was_tried() throws Exception {
        desk.says("sam", "share-rooms", "not", "", "pin", "2468");
        java.nio.file.Files.writeString(pretend.dir.resolve("version"), "7.8");
        assertThatThrownBy(() -> desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "first", "22800", "net", "10.77.80.1", "pin", "2468"))
            .hasMessageContaining("made for Incus 6.0.x and 7.0.x and tried with them, and this machine has 7.8");
        assertThat(desk.program.rooms()).isEmpty();
    }

    @Test
    void how_long_a_room_ran_is_said_to_its_person_and_to_whoever_runs_the_machine_and_to_nobody_else() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "rooms");
        desk.says("kid", "room", "key", KEY, "pin", "1111");
        look(); // from here on it is seen
        for (int i = 0; i < 12; i++) { clock.pass(Rooms.LOOKS_EVERY); look(); }

        var hers = desk.says("kid", "used").path("used");
        assertThat(hers).hasSize(1);
        assertThat(hers.get(0).path("name").asText()).isEqualTo("Kim");
        assertThat(hers.get(0).path("me").asBoolean()).isTrue();
        assertThat(hers.get(0).path("room").asLong()).isEqualTo(60);
        assertThat(hers.get(0).path("roomCard").asLong()).isZero();
        assertThat(hers.get(0).path("roomOn")).extracting(n -> n.asText()).containsExactly("desk");
        assertThat(Hermod.used(desk.says("kid", "used"))).isEqualTo("Kim: a room on desk for 1 min\n");

        assertThat(desk.says("sam", "used").path("used")).as("whoever runs the machine sees everybody's").extracting(n -> n.path("name").asText() + " " + n.path("room").asLong()).containsExactly("Kim 60");

        desk.says("lee", "hello", "name", "Lee", "pin", "3333");
        desk.change("sam", "2468", "let-in", "name", "Lee");
        assertThat(desk.says("lee", "used").path("used")).as("and nobody else does").isEmpty();
    }

    @Test
    void how_long_is_said_as_a_clock_would() {
        assertThat(Hermod.lasted(0)).isEqualTo("less than a minute");
        assertThat(Hermod.lasted(59)).isEqualTo("less than a minute");
        assertThat(Hermod.lasted(60)).isEqualTo("1 min");
        assertThat(Hermod.lasted(3_600)).isEqualTo("1 h");
        assertThat(Hermod.lasted(12_000)).isEqualTo("3 h 20 min");
        var both = LocalSocket.JSON.createObjectNode();
        var x = both.putArray("used").addObject().put("name", "Kim").put("tokens", 1500).put("requests", 3).put("last", "2026-12-19").put("room", 12_000).put("roomCard", 3_600);
        x.putArray("on").add("desk");
        x.putArray("roomOn").add("tank");
        assertThat(Hermod.used(both)).isEqualTo("Kim: 1,500 tokens in 3 requests, on desk; the last on 2026-12-19; and a room on tank for 3 h 20 min, 1 h of it with a card\n");
    }
}
