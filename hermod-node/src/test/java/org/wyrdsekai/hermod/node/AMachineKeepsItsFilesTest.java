package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AMachineKeepsItsFilesTest {

    @TempDir Path dir;

    @Test
    void a_trial_house_is_whole_on_each_machine_and_ends_in_a_week() throws Exception {
        var now = Instant.now();
        TrialHouse.create(dir.resolve("trial"), List.of("desk", "box"), now);
        var desk = new MachineDirectory(dir.resolve("trial/desk"));
        var box = new MachineDirectory(dir.resolve("trial/box"));
        var list = box.houseList(now);
        assertThat(list.digest(now)).isEqualTo(desk.houseList(now).digest(now)).hasSize(7); // the house, two machines, the owner, a key of theirs on each, and their grant
        assertThat(list.machine(desk.machineKey().id(), now).body().name()).isEqualTo("desk");
        assertThat(list.machine(desk.machineKey().id(), now.plus(Duration.ofDays(8))).good()).isFalse();
        var owner = list.records(now).stream().filter(r -> r.type().equals("person")).findFirst().orElseThrow();
        assertThat(list.keyOf(owner.id(), box.personKey().id(), now)).isPresent();
        assertThatThrownBy(() -> TrialHouse.create(dir.resolve("trial"), List.of("desk"), now)).isInstanceOf(IOException.class);
    }

    @Test
    void a_list_signed_by_another_house_is_not_taken() throws Exception {
        var now = Instant.now();
        TrialHouse.create(dir.resolve("one"), List.of("desk"), now);
        TrialHouse.create(dir.resolve("two"), List.of("desk"), now);
        Files.copy(dir.resolve("two/desk/house.json"), dir.resolve("one/desk/house.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertThatThrownBy(() -> new MachineDirectory(dir.resolve("one/desk")).houseList(now)).hasMessageContaining("is not the list of the house whose key is beside it");
    }

    @Test
    void an_offer_has_the_same_id_after_a_restart() throws Exception {
        var files = new MachineDirectory(dir.resolve("box"));
        var id = files.offer("model", "m").id();
        assertThat(files.offer("model", "other").id()).isNotEqualTo(id);
        assertThat(new MachineDirectory(dir.resolve("box")).offer("model", "m").id()).isEqualTo(id);
    }

    /** What was saved in one order may need another by the time it is read: here the house key's word has ended, and an admin's has not. */
    @Test
    void a_list_is_read_back_whole_also_when_somebody_counts_by_another_word_than_before() throws Exception {
        var now = Instant.now();
        var house = SigningKey.generate();
        var admin = SigningKey.generate();
        var nanny = SigningKey.generate();
        var phone = SigningKey.generate();
        var list = new HouseList(house.publicKey());
        sign(list, new RecordBody.House(house.publicKey(), "home", ZoneOffset.UTC), house, 0, now);
        sign(list, new RecordBody.Person(admin.publicKey(), "admin"), house, 90, now);
        sign(list, RecordBody.Grant.of(house.id(), new Who.Person(admin.id(), "admin"), new Target.People(), now, RecordBody.Grant.MANAGE), house, 90, now);
        sign(list, new RecordBody.Person(nanny.publicKey(), "nanny"), house, 7, now);
        sign(list, new RecordBody.Person(nanny.publicKey(), "nanny"), admin, 30, now);
        sign(list, RecordBody.OwnKey.of(phone, nanny.id(), "phone"), nanny, 30, now);
        var files = new MachineDirectory(dir.resolve("box"));
        files.keep(house.publicKey(), list.records(now));
        var later = now.plus(Duration.ofDays(10));
        assertThat(files.houseList(later).keyOf(nanny.id(), phone.id(), later)).isPresent();
        assertThat(files.houseList(later).digest(later)).isEqualTo(list.digest(later));
    }

    private static void sign(HouseList list, RecordBody body, SigningKey by, int days, Instant now) {
        assertThat(list.add(list.next(body, by, Duration.ofDays(days), now), now).reason()).isEmpty();
    }
}
