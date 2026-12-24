package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** When every machine that carries messages has been replaced, the others know none of the new ones. 'hermod install' tells them. */
class AMachineThatHearsNobodyCanBeToldByHandTest {

    @TempDir Path dir;

    @Test
    void what_it_is_told_is_checked_like_anything_it_hears() throws Exception {
        var clock = new Trial.Shifting();
        try (var desk = new Trial(dir.resolve("desk"), clock); var tank = new Trial(dir.resolve("tank"), clock); var other = new Trial(dir.resolve("other"), clock)) {
            desk.makeHouse();
            var keys = tank.says("root", "keys", "machine", "tank");
            var plan = desk.says("sam", "plan", "change", "machine-in", "name", "tank", "key", keys.path("key").asText(), "natsKey", keys.path("natsKey").asText(), "host", "tank");
            tank.says("root", "join", "given", desk.says("sam", "sign", "plan", plan.path("plan").asText(), "passphrase", Trial.PASSPHRASE).path("given").toString());
            desk.says("kid", "hello", "name", "Kim", "pin", "1111");
            desk.change("sam", "2468", "let-in", "name", "Kim");
            assertThat(tank.says("root", "people").toString()).doesNotContain("Kim");
            assertThatThrownBy(() -> desk.says("kid", "news")).as("who is in the house and may what is not for everybody to carry off").hasMessageContaining("whoever manages the house");
            var news = desk.says("sam", "news").toString();
            assertThatThrownBy(() -> tank.says("sam", "hear", "given", news)).hasMessageContaining("for root");
            assertThat(tank.says("root", "hear", "given", news).path("text").asText()).isEqualTo("it has heard 1 thing that it did not know");
            assertThat(tank.says("root", "people").toString()).contains("Kim");
            assertThat(tank.says("root", "hear", "given", news).path("text").asText()).isEqualTo("it knew everything already");
            other.makeHouse();
            assertThat(tank.says("root", "hear", "given", other.says("sam", "news").toString()).path("text").asText()).as("of another house").isEqualTo("it knew everything already");
            tank.restart();
            assertThat(tank.says("root", "people").toString()).as("and it is written down").contains("Kim");
        }
    }
}
