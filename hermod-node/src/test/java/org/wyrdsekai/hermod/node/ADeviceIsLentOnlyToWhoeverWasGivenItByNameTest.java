package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A device is lent only to whoever was given that one device by name. What gives everything of a machine, or all its
 * services, was not meant to give somebody a camera or what is plugged in, and does not: at the asker's machine, at the
 * door, and behind the door once more. Whoever may manage it passes, as at every door. Taken back, it ends.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADeviceIsLentOnlyToWhoeverWasGivenItByNameTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void aMachineThatLendsAReader() throws Exception { d = new LendingDesk(dir.resolve("desk")); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void a_grant_on_everything_on_the_machine_or_on_its_services_does_not_lend_it_and_one_that_names_it_does() throws Exception {
        for (var what : List.of("everything", "desk", "services", "desk/services")) d.allow("Kim", what);
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("you may not ask that of desk");
        assertThat(d.carrier.said).as("nothing was even begun").isEmpty();

        // Behind the door the same: whatever stood in for the door would be refused all the same.
        var hers = LoanKeys.make(dir.resolve("hers"), "");
        assertThatThrownBy(() -> d.desk.program.devices().open("usb:reader", d.kim, d.machineId(), hers.shown(), 60)).hasMessage("you may not use that device");
        assertThat(d.desk.program.devices().lent()).isEmpty();

        assertThat(d.desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/reader").get(0)).startsWith("Kim may use desk's reader, a usb device, until ");
        var got = d.use("kid", "1111");
        assertThat(got.path("borrowed").asBoolean()).isTrue();
        assertThat(got.path("machine").asText()).isEqualTo("desk");
        assertThat(d.desk.program.devices().lent()).containsOnlyKeys("usb:reader");
        assertThat(d.desk.program.devices().lent().get("usb:reader").personId()).isEqualTo(d.kim);
        assertThat(d.desk.can("kid")).anyMatch(l -> l.startsWith("Kim may use desk's reader, a usb device, until "));
    }

    @Test
    void whoever_manages_what_the_machine_lends_passes_with_what_they_have() throws Exception {
        // Sam may manage everything of the house, and use everything of it: the door lets that in, as for anything that takes a grant of its own.
        assertThat(d.use("sam", "2468").path("borrowed").asBoolean()).isTrue();
        assertThat(d.desk.program.devices().lent().get("usb:reader").personId()).isEqualTo(d.desk.says("sam", "me").path("person").asText());
    }

    @Test
    void when_the_grant_is_taken_back_the_device_is_taken_back_within_a_look() throws Exception {
        d.allow("Kim", "desk/reader");
        d.use("kid", "1111");
        d.desk.change("sam", "2468", "stop", "id", d.grant("usb:reader"));
        d.look();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.carrier.times("take back")).isEqualTo(1);
        assertThat(d.way.last(true).process().isAlive()).isFalse();
        assertThat(LendingDesk.empty(d.lending())).isTrue();
        assertThat(d.desk.program.borrowed().of(null)).as("her machine knows it too, and ends its end").isEmpty();
        assertThat(LendingDesk.empty(d.borrowing())).isTrue();
        assertThatThrownBy(() -> d.use("kid", "1111")).hasMessage("you may not ask that of desk");
    }

    @Test
    void only_a_device_that_the_machine_is_heard_to_lend_can_be_given_by_its_name() throws Exception {
        assertThatThrownBy(() -> d.allow("Kim", "desk/printer")).hasMessage("desk is not heard to lend a device called 'printer'");
        assertThatThrownBy(() -> d.allow("Kim", "desk/Reader!")).hasMessageStartingWith("after the machine comes models, cards, storage, rooms, hand, upkeep, services, or the name of a device");
        // The words that said something before still say it.
        assertThat(d.desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/hand").get(0)).startsWith("Kim may use desk's hand");
    }

    @Test
    void a_device_is_not_called_by_a_word_that_says_something_else_after_a_machine() throws Exception {
        for (var no : Devices.RESERVED) {
            assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", no, "sort", "usb", "at", "10.0.0.5", "port", "22901", "pin", "2468")).as(no).hasMessageContaining("says something else after a machine");
        }
        for (var no : List.of("Reader", "r", "a reader", "reader:x", "-x", "x".repeat(32))) {
            assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", no, "sort", "usb", "at", "10.0.0.5", "port", "22901", "pin", "2468")).as(no).hasMessageStartingWith("a device's name is");
        }
        assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", "keys", "sort", "keyboard", "at", "10.0.0.5", "port", "22901", "pin", "2468")).hasMessageStartingWith("a device is one of usb, printer");
        assertThatThrownBy(() -> d.desk.says("root", "share-device", "name", "tv", "sort", "screen", "at", "10.0.0.5", "port", "22900")).hasMessage("another device of this machine is reached at port 22900");
        assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", "tv", "sort", "screen", "at", "10.0.0.5,exec=sh", "port", "22901", "pin", "2468")).hasMessageStartingWith("say at which of its addresses");
        assertThatThrownBy(() -> d.desk.says("kid", "share-device", "name", "tv", "sort", "screen", "at", "10.0.0.5", "port", "22901", "pin", "1111")).hasMessage("only somebody who manages what this machine lends can say that");
        assertThat(d.desk.program.home.settings().devices()).extracting(Home.SharedDevice::name).containsExactly("reader");
    }

    @Test
    void to_borrow_one_takes_the_pin_and_to_give_it_back_takes_nothing() throws Exception {
        d.allow("Kim", "desk/reader");
        assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "reader")).hasMessage("that is not your PIN");
        assertThatThrownBy(() -> d.use("kid", "2468")).hasMessage("that is not your PIN");
        assertThat(d.carrier.said).isEmpty();
        d.use("kid", "1111");
        assertThat(d.desk.says("kid", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).isTrue();
        assertThat(d.desk.program.devices().lent()).isEmpty();
    }

    @Test
    void a_program_in_a_persons_account_cannot_borrow_one_and_a_program_of_the_house_can_without_a_pin() throws Exception {
        d.desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        d.desk.change("sam", "2468", "program-add", "name", "helper");
        d.allow("helper", "desk/reader");
        assertThatThrownBy(() -> d.desk.says("sam", "use", "as", "helper", "name", "reader")).hasMessage("a program can look, ask and propose");
        assertThatThrownBy(() -> d.desk.says("sam", "devices", "as", "helper")).hasMessage("a program can look, ask and propose");

        assertThatThrownBy(() -> d.desk.says("library", "use", "name", "reader")).hasMessage("you may not ask that of desk");
        d.allow("library", "desk/reader");
        assertThat(d.desk.says("library", "use", "name", "reader").path("borrowed").asBoolean()).isTrue();
        assertThat(d.desk.says("library", "devices").path("borrowed").get(0).path("name").asText()).isEqualTo("reader");
        assertThat(d.desk.says("library", "use", "name", "reader", "stop", "yes").path("borrowed").asBoolean()).isFalse();
    }
    @Test
    void the_door_itself_refuses_a_grant_on_everything_when_it_is_asked_without_the_askers_machine_in_between() throws Exception {
        d.allow("Kim", "everything");
        var h = d.desk.program.house();
        var key = KeyFile.load(d.desk.home.state().resolve("people").resolve("kid-key.json"));
        var offer = d.desk.program.deviceThing("usb:reader").orElseThrow().offer();
        var request = org.wyrdsekai.hermod.TaskEnvelope.seal(org.wyrdsekai.hermod.Task.of(Devices.TASK, org.wyrdsekai.hermod.Offer.SERVICE, "usb:reader",
            java.util.Map.of("open", "", "certificate", LoanKeys.make(dir.resolve("hers"), "").shown()), 1), h.list().houseId(), d.kim, key, h.key(), h.key().id(), offer.id(), d.clock.instant());
        var reply = h.service().door().answer(request);
        assertThat(reply.admitted()).isFalse();
        assertThat(reply.reason()).contains("this takes a grant of its own, which names it");
        assertThat(d.carrier.said).isEmpty();
    }

    @Test
    void outside_the_hours_of_its_grant_it_is_taken_back_at_both_ends() throws Exception {
        var now = java.time.LocalTime.ofInstant(d.clock.instant(), java.time.ZoneOffset.UTC).withSecond(0).withNano(0);
        d.allow("Kim", "desk/reader", "when", "daily " + now.minusHours(1) + "-" + now.plusHours(1));
        d.use("kid", "1111"); // for two hours: longer than the hours go on
        d.pass(java.time.Duration.ofMinutes(50));
        d.look();
        assertThat(d.desk.program.devices().lent()).as("within them it stays").isNotEmpty();
        d.pass(java.time.Duration.ofMinutes(20));
        d.look();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.desk.program.borrowed().of(null)).isEmpty();
        assertThat(LendingDesk.empty(d.lending())).isTrue();
        assertThat(LendingDesk.empty(d.borrowing())).isTrue();
    }

    @Test
    void a_device_is_not_kept_free_for_somebody() throws Exception {
        assertThatThrownBy(() -> d.allow("Kim", "desk/reader", "keep", "yes")).hasMessageStartingWith("a device is not kept free for somebody");
    }
}
