package org.wyrdsekai.hermod.nats;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.DoorLedger;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.Mesh;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In 0.2.0 one constructor argument was both, so a node trusted permissions it had signed itself and refused the
 * house's; and the caller had to sign each request, because the service did not.
 */
class TheHouseKeyAndTheMachineKeyAreTwoKeysTest {

    private final SmallHouse house = new SmallHouse();
    private final SmallHouse.Loop loop = new SmallHouse.Loop();
    private final SmallHouse.Shifted clock = new SmallHouse.Shifted();

    private String askUnderALoan(SigningKey loanSignedBy) throws Exception {
        try (var box = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(house.offer), SmallHouse.echo("did "), new DoorLedger.InMemory(), clock);
             var desk = new HermodService(loop, house.list, house.desk, house.list.houseId(), List.of(), null, new DoorLedger.InMemory(), clock)) {
            clock.by = clock.by.plus(Duration.ofMinutes(1));
            box.start();
            desk.start();
            Thread.sleep(200);
            var friend = house.friend();
            var oneMoment = Instant.now(); // read once: when a record is signed and from when it counts are one moment
            var loan = HouseRecord.sign(house.loan(friend), house.list.houseId(), loanSignedBy, oneMoment, oneMoment, Duration.ofHours(1));
            house.list.add(loan, Instant.now());
            var mesh = new Mesh(house.list, new org.wyrdsekai.hermod.DefaultRouter(desk.table(), clock), id -> e -> new Mesh.Answered(box.door().answer(e)),
                (t, to) -> org.wyrdsekai.hermod.TaskEnvelope.seal(t, house.list.houseId(), friend.id(), friend, house.desk, to.machineId(), to.offer().id(), clock.instant()), clock);
            var r = mesh.submit(Task.of("inference.chat", "model", "", Map.of("prompt", "this"), 10).with(loan));
            return r.ok() ? r.output() : r.error();
        }
    }

    @Test
    void the_houses_permission_is_taken() throws Exception {
        assertThat(askUnderALoan(house.key)).isEqualTo("did this");
    }

    @Test
    void and_the_service_signs_what_it_asks() throws Exception {
        try (var box = new HermodService(loop, house.list, house.box, house.list.houseId(), List.of(house.offer), SmallHouse.echo("did "), new DoorLedger.InMemory(), clock);
             var desk = new HermodService(loop, house.list, house.desk, house.list.houseId(), List.of(), null, new DoorLedger.InMemory(), clock)) {
            clock.by = clock.by.plus(Duration.ofMinutes(1));
            box.start();
            desk.start();
            Thread.sleep(700); // the box hears that somebody new has come, and speaks
            desk.remoteDoors(id -> e -> new Mesh.Answered(box.door().answer(e)));
            var asked = Task.of("inference.chat", "model", "", Map.of("prompt", "this"), 10);
            assertThat(desk.mesh(house.me.id(), house.me).submit(asked).output()).isEqualTo("did this");
            var friend = house.friend();
            assertThat(desk.mesh(friend.id(), friend).submit(asked).error()).as("and asks nobody where the answer is known to be no").startsWith("no machine offers a model");
        }
    }

    @Test
    void the_machines_own_is_not() throws Exception {
        assertThat(askUnderALoan(house.box)).contains("nothing allows you this model (what came with the request was refused: this list does not know who signed it)");
    }
}
