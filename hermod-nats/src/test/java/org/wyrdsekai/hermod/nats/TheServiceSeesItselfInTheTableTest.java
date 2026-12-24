package org.wyrdsekai.hermod.nats;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.DoorLedger;
import org.wyrdsekai.hermod.GossipTransport;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.Task;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Pins the wiring of the service: it sees itself, with or without a message server, and answers honestly when it runs nothing. */
class TheServiceSeesItselfInTheTableTest {

    private final SmallHouse house = new SmallHouse();

    @Test
    void heartbeatPutsThisDeviceInItsOwnView() throws Exception {
        GossipTransport dead = new GossipTransport() {
            @Override public void publish(Announcement a) { throw new IllegalStateException("no message server"); }
            @Override public void subscribe(Consumer<Announcement> s) {}
        };
        try (var svc = new HermodService(dead, house.list, house.box, house.list.houseId(), List.of(house.offer), null, new DoorLedger.InMemory(), Clock.systemUTC())) {
            svc.start();
            Thread.sleep(200);
            var snap = svc.table().snapshot(Instant.now());
            assertEquals(1, snap.size());
            assertEquals(house.box.id(), snap.get(0).machineId());
        }
    }

    @Test
    void preExecutorMeshRefusesHonestly() throws Exception {
        var clock = new SmallHouse.Shifted();
        try (var svc = new HermodService(new SmallHouse.Loop(), house.list, house.box, house.list.houseId(), List.of(house.offer), null, new DoorLedger.InMemory(), clock)) {
            clock.by = java.time.Duration.ofMinutes(1);
            svc.start();
            Thread.sleep(200);
            var r = svc.mesh(house.me.id(), house.me).submit(Task.of("inference.chat", "model", "", Map.of(), 100));
            assertFalse(r.ok());
            assertTrue(r.error().contains("this machine does not do that kind of task"), r.error());
        }
    }
}
