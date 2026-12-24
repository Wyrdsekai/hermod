package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found in a real house on 2026-12-21. Its one machine that carried the messages was installed once more with
 * {@code --me}, so that whoever installed it would be known on it too. That signs the machine in again, and its entry
 * in the house's list was written from nothing: the address at which it carried was no longer in it, and from then on
 * the house had no machine to carry its messages and every machine said so. Now a machine that is in the house
 * already stays what it was in everything that is not said anew.
 */
class AMachineThatIsSignedInAgainStaysWhatItWasTest {

    @TempDir Path dir;

    private static JsonNode machine(Trial desk, String name) throws Exception {
        for (var m : desk.says("sam", "status").path("machines")) if (m.path("name").asText().equals(name)) return m;
        throw new AssertionError("no machine " + name);
    }

    private static List<String> carriers(Trial desk) throws Exception {
        var all = new ArrayList<String>();
        desk.says("sam", "carriers").path("carriers").forEach(c -> all.add(c.path("name").asText() + " at " + c.path("at").asText()));
        return all;
    }

    /** What 'hermod install tank ...' has signed at the desk: the machine in, with what is said of it. What was said before signing. */
    private static List<String> signedIn(Trial desk, Trial tank, String... more) throws Exception {
        var said = new ArrayList<>(List.of(more));
        boolean me = said.remove("me");
        var asked = new ArrayList<>(List.of("machine", "tank"));
        if (said.contains("at")) asked.addAll(List.of("carry", said.get(said.indexOf("at") + 1)));
        if (me) asked.addAll(List.of("person", desk.says("sam", "me").path("person").asText(), "user", "sam"));
        var keys = tank.says("root", "keys", asked.toArray(String[]::new));
        said.addAll(List.of("change", "machine-in", "name", "tank", "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", "tank"));
        if (keys.has("cert")) said.addAll(List.of("cert", keys.path("cert").asText()));
        if (me) said.addAll(List.of("personKey", keys.path("personKey").asText(), "proof", keys.path("proof").asText(), "user", "sam"));
        var plan = desk.says("sam", "plan", said.toArray(String[]::new));
        var given = desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString();
        tank.says("root", tank.says("root", "keys", "machine", "tank").path("house").asText().isEmpty() ? "join" : "hear", "given", given);
        var says = new ArrayList<String>();
        plan.path("says").forEach(s -> says.add(s.asText()));
        return says;
    }

    @Test
    void the_one_that_carries_the_messages_still_does_when_whoever_installed_it_is_made_known_on_it() throws Exception {
        var clock = new Trial.Shifting();
        try (var desk = new Trial(dir.resolve("desk"), clock); var tank = new Trial(dir.resolve("tank"), clock)) {
            desk.makeHouse();
            assertThat(signedIn(desk, tank, "at", "10.0.0.2:4222")).anyMatch(s -> s.startsWith("tank will be a machine of the house, and carry messages for the others at 10.0.0.2:4222, until"));
            assertThat(carriers(desk)).containsExactly("tank at 10.0.0.2:4222");

            var said = signedIn(desk, tank, "me");

            assertThat(said).as("and whoever signs is told that it stays so").anyMatch(s -> s.startsWith("tank will be a machine of the house, and carry messages for the others at 10.0.0.2:4222 as before, until"));
            assertThat(said).contains("you will be known on it, with a key that is only there and the same PIN");
            assertThat(carriers(desk)).as("the house still has its carrier").containsExactly("tank at 10.0.0.2:4222");
            assertThat(carriers(tank)).as("and the machine itself knows that it is one").containsExactly("tank at 10.0.0.2:4222");
            assertThat(machine(desk, "tank").path("carrier").asBoolean()).isTrue();
        }
    }

    @Test
    void a_laptop_that_comes_and_goes_still_does_and_one_that_is_given_a_new_address_carries_there() throws Exception {
        var clock = new Trial.Shifting();
        try (var desk = new Trial(dir.resolve("desk"), clock); var tank = new Trial(dir.resolve("tank"), clock)) {
            desk.makeHouse();
            signedIn(desk, tank, "comes-and-goes", "yes");
            assertThat(machine(desk, "tank").path("expected").asBoolean()).isFalse();
            assertThat(carriers(desk)).isEmpty();

            signedIn(desk, tank, "me");
            assertThat(machine(desk, "tank").path("expected").asBoolean()).as("its absence is still not worth a word").isFalse();
            assertThat(carriers(desk)).as("and nothing carries that did not").isEmpty();

            assertThat(signedIn(desk, tank, "at", "10.0.0.9:4222")).as("what is said anew is taken").anyMatch(s -> s.contains("carry messages for the others at 10.0.0.9:4222, until"));
            assertThat(carriers(desk)).containsExactly("tank at 10.0.0.9:4222");
        }
    }

    @Test
    void a_machine_that_is_new_to_the_house_is_what_is_said_of_it_and_no_more() throws Exception {
        var clock = new Trial.Shifting();
        try (var desk = new Trial(dir.resolve("desk"), clock); var tank = new Trial(dir.resolve("tank"), clock)) {
            desk.makeHouse();

            assertThat(signedIn(desk, tank)).anyMatch(s -> s.startsWith("tank will be a machine of the house, until"));

            assertThat(machine(desk, "tank").path("expected").asBoolean()).isTrue();
            assertThat(machine(desk, "tank").path("carrier").asBoolean()).isFalse();
        }
    }
}
