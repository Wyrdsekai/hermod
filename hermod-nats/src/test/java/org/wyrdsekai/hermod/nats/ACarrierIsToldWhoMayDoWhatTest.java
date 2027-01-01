package org.wyrdsekai.hermod.nats;

import io.nats.client.NKey;
import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What is written for a carrier's message server. That the server then keeps to it is tested with a real one, in hermod-node. */
class ACarrierIsToldWhoMayDoWhatTest {

    private final SmallHouse house = new SmallHouse();
    private final Instant now = Instant.now();

    private String natsKey() throws Exception { return new String(NKey.createUser(new SecureRandom()).getPublicKey()); }

    private RecordBody.Machine machine(SigningKey k, String natsKey) {
        return new RecordBody.Machine(k.publicKey(), natsKey, "m", house.list.houseId(), true, true, true, List.of(Offer.MODEL), List.of());
    }

    private String settings() { return Carriers.serverSettings(house.list, house.box.id(), "/d/server.crt", "/d/server.key", "/d/carriers.crt", now.plusSeconds(1)); }

    @Test
    void only_machines_that_count_and_have_a_key_for_it_are_named() throws Exception {
        var desk = natsKey();
        var box = natsKey();
        house.add(machine(house.box, box).carrying(List.of("10.0.0.2:4222"), new byte[]{1, 2, 3}), house.key);
        house.add(machine(house.desk, desk), house.key);
        var other = SigningKey.generate();
        house.add(machine(other, "\"}] } # not a key at all"), house.key);
        assertThat(settings()).contains(desk, box, "listen: \"10.0.0.2:4222\"", "listen: \"10.0.0.2:6222\"", "max_payload: " + Carriers.LARGEST_MESSAGE).doesNotContain("not a key", other.id());
        house.add(RecordBody.Revocation.ofRecord(RecordBody.MACHINE, house.desk.id()), house.key);
        assertThat(settings()).contains(box).doesNotContain(desk, house.desk.id());
    }

    @Test
    void each_may_speak_only_as_itself() throws Exception {
        house.add(machine(house.box, natsKey()).carrying(List.of("10.0.0.2:4222"), new byte[]{1}), house.key);
        house.add(machine(house.desk, natsKey()), house.key);
        var h = "hermod3." + house.list.houseId() + ".";
        var line = settings().lines().filter(l -> l.contains("announce." + house.desk.id())).findFirst().orElseThrow();
        var publish = line.substring(line.indexOf("publish:"), line.indexOf("subscribe:"));
        var subscribe = line.substring(line.indexOf("subscribe:"));
        assertThat(publish).contains(h + "announce." + house.desk.id(), h + "news." + house.desk.id()).doesNotContain("announce.*", "news.*", "reply");
        assertThat(subscribe).contains(h + "door." + house.desk.id(), h + "reply." + house.desk.id() + ".>").doesNotContain("door.*", "cancel.*", "reply.*", house.box.id());
    }

    @Test
    void the_carriers_know_each_other_and_a_machine_that_is_none_is_told_nothing() throws Exception {
        assertThatThrownBy(this::settings).hasMessageContaining("no carrier");
        house.add(machine(house.box, natsKey()).carrying(List.of("10.0.0.2:4222"), new byte[]{1, 2}), house.key);
        assertThat(settings()).contains("routes: []");
        house.add(machine(house.desk, natsKey()).carrying(List.of("[fd00::7]:4222", "desk.home:4222"), new byte[]{3, 4}), house.key);
        assertThat(settings()).contains("routes: [\"nats-route://[fd00::7]:6222\"]");
        assertThat(Carriers.certificates(house.list, now.plusSeconds(1)).split("BEGIN CERTIFICATE")).hasSize(3);
        assertThat(house.list.carriers(now.plusSeconds(1))).hasSize(2);
    }

    @Test
    void a_message_server_has_an_address_and_a_certificate_or_it_is_none() {
        var m = machine(house.box, "");
        assertThat(m.carries()).isFalse();
        assertThatThrownBy(() -> m.carrying(List.of("10.0.0.2:4222"), new byte[0])).hasMessageContaining("both");
        assertThatThrownBy(() -> m.carrying(List.of(), new byte[]{1})).hasMessageContaining("both");
        for (var bad : List.of("10.0.0.2", "a b:4222", "x\" }:4222", "host:", ":4222", "host:123456", "nats://host:4222", "host:4222\n")) {
            assertThatThrownBy(() -> m.carrying(List.of(bad), new byte[]{1})).as(bad).hasMessageContaining("not an address");
        }
    }

    @Test
    void an_exchange_survives_the_wire_and_junk_is_no_exchange() throws Exception {
        HouseRecord r = house.add(machine(house.desk, natsKey()), house.key);
        var said = new ListWire.Say(List.of(r.mark()), List.of(r), true);
        assertThat(ListWire.decode(ListWire.encode(said))).isEqualTo(said);
        for (var junk : List.of("null", "{}", "[]", "{\"have\":null,\"give\":[],\"more\":false}", "{\"have\":[null],\"give\":[]}", "x")) {
            assertThatThrownBy(() -> ListWire.decode(junk.getBytes())).as(junk).isInstanceOf(java.io.IOException.class);
        }
    }
}
