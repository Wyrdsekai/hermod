package org.wyrdsekai.hermod.nats;

import io.nats.client.NKey;
import io.nats.client.Options;
import io.nats.client.support.NatsUri;
import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A carrier with a home address and an outside address (such as Tailscale): primary addresses of all carriers come
 * before secondary ones, and the address that last worked is tried first on a drop so a roaming machine reconnects
 * without waiting on unreachable home addresses.
 */
class ACarrierWithSeveralAddressesPrefersHomeAndSticksToWhatWorksTest {

    private final SmallHouse house = new SmallHouse();
    private final Instant now = Instant.now();

    private String natsKey() throws Exception { return new String(NKey.createUser(new SecureRandom()).getPublicKey()); }

    private RecordBody.Machine machine(SigningKey k, String name, String natsKey) {
        return new RecordBody.Machine(k.publicKey(), natsKey, name, house.list.houseId(), true, true, true, List.of(Offer.MODEL), List.of());
    }

    @Test
    void primary_addresses_come_before_secondary_ones_and_working_address_is_retried_first() throws Exception {
        house.add(machine(house.box, "north", natsKey()).carrying(List.of("10.0.0.2:4222", "100.64.0.2:4222"), new byte[]{1}), house.key);
        house.add(machine(house.desk, "south", natsKey()).carrying(List.of("10.0.0.3:4222", "100.64.0.3:4222"), new byte[]{2}), house.key);
        var clock = Clock.fixed(now.plusSeconds(1), ZoneOffset.UTC);
        var opts = Carriers.options(house.list, house.desk.id(), NKey.createUser(new SecureRandom()), clock).build();
        var pool = opts.getServerPool();
        pool.initialize(opts);

        assertThat(pool.getServerList()).containsExactly(
            "tls://10.0.0.2:4222", "tls://10.0.0.3:4222",
            "tls://100.64.0.2:4222", "tls://100.64.0.3:4222");

        // Away from home: once 100.64.0.2 works, a drop retries it first instead of cycling back through dead home IPs.
        var outside = new NatsUri("tls://100.64.0.2:4222");
        pool.connectSucceeded(outside);
        assertThat(pool.peekNextServer()).isEqualTo(outside);
        assertThat(pool.nextServer()).isEqualTo(outside);

        // If that address actually stops answering (e.g. moved back home or that carrier is down), it moves on cleanly.
        pool.connectFailed(outside);
        assertThat(pool.nextServer()).isEqualTo(new NatsUri("tls://100.64.0.3:4222"));
        assertThat(pool.nextServer()).isEqualTo(new NatsUri("tls://10.0.0.2:4222"));
    }

    @Test
    void cluster_routes_and_listen_stay_on_primary_address_even_with_second_address() throws Exception {
        house.add(machine(house.box, "north", natsKey()).carrying(List.of("10.0.0.2:4222", "100.64.0.2:4222"), new byte[]{1}), house.key);
        house.add(machine(house.desk, "south", natsKey()).carrying(List.of("10.0.0.3:4222", "100.64.0.3:4222"), new byte[]{2}), house.key);
        var conf = Carriers.serverSettings(house.list, house.box.id(), "/d/server.crt", "/d/server.key", "/d/carriers.crt", now.plusSeconds(1));
        assertThat(conf)
            .contains("listen: \"10.0.0.2:4222\"")
            .contains("listen: \"10.0.0.2:6222\"")
            .contains("routes: [\"nats-route://10.0.0.3:6222\"]")
            .doesNotContain("100.64.0.2")
            .doesNotContain("100.64.0.3");
    }
}
