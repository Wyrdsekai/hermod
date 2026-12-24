package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.OfferState;
import org.wyrdsekai.hermod.Reply;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * While somebody has a device its machine announces it as lent, and as free again when the loan has ended, at once both
 * times and never to whom. Its door lets requests for it through all the same: whoever has it gives it back there and
 * asks how it is, and anybody else is told that it is in use. No other offer is let through while it is lent.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ADeviceReadsLentWhileSomebodyHasItAndIsStillGivenBackThroughItsDoorTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimAndLeeMayHaveTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        d.allow("Lee", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    /** As the machine announced it last: the table holds nothing but what was announced. */
    private OfferState announced(String what) {
        var offer = d.desk.program.deviceThing(what).orElseThrow().offer();
        return d.desk.program.house().service().table().stateOf(d.machineId(), offer.id(), d.clock.instant());
    }

    /** As 'hermod status' shows it to somebody. */
    private String status(String user) throws Exception {
        for (var m : d.desk.says(user, "status").path("machines")) for (var o : m.path("offers")) if (o.path("what").asText().equals("usb:reader")) return o.path("state").asText();
        return "not shown";
    }

    /** Asked at the door itself, as from a machine that knows nothing of the loan. */
    private Reply atTheDoor(String user, String personId, Map<String, String> params) throws Exception {
        var h = d.desk.program.house();
        var key = KeyFile.load(d.desk.home.state().resolve("people").resolve(user + "-key.json"));
        var offer = d.desk.program.deviceThing("usb:reader").orElseThrow().offer();
        return h.service().door().answer(TaskEnvelope.seal(Task.of(Devices.TASK, Offer.SERVICE, "usb:reader", params, 1), h.list().houseId(), personId, key, h.key(), h.key().id(), offer.id(), d.clock.instant()));
    }

    private Map<String, String> open(String keys) throws Exception { return Map.of("open", "", "certificate", LoanKeys.make(dir.resolve(keys), "").shown()); }

    @Test
    void it_reads_free_then_lent_and_free_again_when_it_is_given_back_through_the_door() throws Exception {
        assertThat(announced("usb:reader")).isEqualTo(OfferState.FREE);
        assertThat(status("lee")).isEqualTo("free");
        d.use("kid", "1111");
        assertThat(announced("usb:reader")).as("told at once: no time has passed").isEqualTo(OfferState.LENT);
        assertThat(status("lee")).isEqualTo("lent");
        assertThat(d.desk.says("lee", "status").path("machines").toString()).as("and not to whom").doesNotContain("Kim").doesNotContain(d.kim);

        assertThat(d.desk.says("kid", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).as("the door let it through").isTrue();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(announced("usb:reader")).isEqualTo(OfferState.FREE);
        assertThat(status("lee")).isEqualTo("free");
    }

    @Test
    void while_it_reads_lent_a_second_person_is_told_by_its_work_that_it_is_in_use_and_one_whom_no_grant_names_is_refused_at_the_door() throws Exception {
        d.use("kid", "1111");
        var lees = atTheDoor("lee", d.lee, open("his"));
        assertThat(lees.admitted()).as("the door let it through").isTrue();
        assertThat(lees.ok()).isFalse();
        assertThat(lees.reason()).isEqualTo("it is in use");
        assertThat(atTheDoor("lee", d.lee, Map.of()).output()).isEqualTo("{\"lent\":false,\"free\":false}");
        assertThat(atTheDoor("kid", d.kim, Map.of()).output()).as("who has it is told how it is").contains("\"lent\":true");

        var given = d.desk.program.house().list().records(d.clock.instant()).stream().filter(r -> r.type().equals("grant") && r.toString().contains("usb:reader") && r.toString().contains(d.lee)).toList();
        assertThat(given).hasSize(1);
        d.desk.change("sam", "2468", "stop", "id", given.get(0).id().substring(0, 8));
        d.allow("Lee", "everything");
        var refused = atTheDoor("lee", d.lee, Map.of());
        assertThat(refused.admitted()).isFalse();
        assertThat(refused.reason()).contains("this takes a grant of its own, which names it");
        assertThat(d.desk.program.devices().lent().get("usb:reader").personId()).isEqualTo(d.kim);
    }

    @Test
    void the_borrowing_end_still_gets_its_answer_while_it_reads_lent() throws Exception {
        d.use("kid", "1111");
        d.pass(Duration.ofSeconds(31));
        d.desk.program.borrowed().look();
        assertThat(d.desk.program.borrowed().of(d.kim)).as("it is still hers").hasSize(1);

        // Taken back, and lent to Lee before her end has noticed: it reads lent, and her end must hear that it is not to her.
        d.desk.program.devices().close("usb:reader", d.kim);
        assertThat(atTheDoor("lee", d.lee, open("his")).ok()).isTrue();
        assertThat(announced("usb:reader")).isEqualTo(OfferState.LENT);
        d.pass(Duration.ofSeconds(31));
        d.desk.program.borrowed().look();
        assertThat(DevicesRig.soon(() -> d.desk.program.borrowed().of(d.kim).isEmpty())).as("it asked, and was answered").isTrue();
        assertThat(d.desk.program.devices().lent().get("usb:reader").personId()).isEqualTo(d.lee);
    }

    @Test
    void it_reads_free_at_once_too_when_it_is_taken_back_by_a_look() throws Exception {
        d.use("kid", "1111", "for", "30");
        d.pass(Duration.ofMinutes(31));
        assertThat(DevicesRig.soon(() -> { d.desk.program.devices().look(); return d.desk.program.devices().lent().isEmpty(); })).isTrue();
        assertThat(DevicesRig.soon(() -> announced("usb:reader") == OfferState.FREE)).isTrue();
    }

    @Test
    void one_that_could_not_be_taken_back_reads_lent_until_it_is_back() throws Exception {
        d.use("kid", "1111");
        d.desk.program.devices().look();
        d.carrier.fails = "take back";
        d.carrier.leftOverFails = true;
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(announced("usb:reader")).isEqualTo(OfferState.LENT);
        d.carrier.fails = "";
        d.carrier.leftOverFails = false;
        assertThat(DevicesRig.soon(() -> { d.desk.program.devices().look(); return announced("usb:reader") == OfferState.FREE; })).isTrue();
    }

    @Test
    void it_goes_on_reading_lent_when_the_machine_begins_anew_and_no_other_device_does() throws Exception {
        d.use("kid", "1111");
        d.share("stick", "usb", "22901"); // the program takes up its settings anew, and the loan goes on
        d.pass(Duration.ZERO);
        assertThat(d.desk.program.devices().lent()).containsOnlyKeys("usb:reader");
        assertThat(announced("usb:reader")).isEqualTo(OfferState.LENT);
        assertThat(announced("usb:stick")).as("which nobody has, and nobody is given while the other is lent").isEqualTo(OfferState.BUSY);
    }

    @Test
    void the_house_is_told_once_for_each_change_and_not_when_somebody_is_refused() throws Exception {
        var told = java.util.Collections.synchronizedList(new ArrayList<String>());
        var devices = d.desk.program.devices();
        var reader = d.desk.program.deviceThing("usb:reader").orElseThrow().offer();
        devices.onChange(() -> told.add(devices.asLent(List.of(reader)).get(0).state().word()));
        d.use("kid", "1111");
        assertThatThrownBy(() -> d.use("lee", "3333")).hasMessageContaining("it is in use");
        atTheDoor("lee", d.lee, open("his"));
        d.use("kid", "1111"); // anew, from where she has it: never said to be free in between
        assertThat(told).containsExactly("lent", "lent");
        d.carrier.fails = "lend";
        assertThatThrownBy(() -> d.use("kid", "1111")).isInstanceOf(Exception.class);
        assertThat(told).as("what she had was ended, and she has it not anew").containsExactly("lent", "lent", "free");
    }

    @Test
    void only_a_device_is_such_an_offer() {
        for (var what : List.of("usb:reader", "printer:office", "speakers:kitchen", "screen:tv")) assertThat(Program.answersWhileLent(Offer.of(Offer.SERVICE, what))).as(what).isTrue();
        for (var what : List.of(Hand.WHAT, OwnWork.WHAT, PageWork.WHAT, RoomWork.WHAT, UpkeepWork.WHAT, Serving.what("library"))) assertThat(Program.answersWhileLent(Offer.of(Offer.SERVICE, what))).as(what).isFalse();
        for (var kind : List.of(Offer.CARD, Offer.MODEL, Offer.STORAGE)) assertThat(Program.answersWhileLent(Offer.of(kind, "usb:reader"))).as(kind).isFalse();
    }

    @Test
    void while_somebody_keeps_all_of_the_machine_its_devices_read_busy_and_one_that_is_lent_reads_lent_until_it_is_back() throws Exception {
        d.share("tv", "screen", "22902");
        d.pass(Duration.ZERO);
        d.use("kid", "1111");
        d.desk.program.devices().look();
        d.carrier.holdsTakeBack = new java.util.concurrent.CountDownLatch(1);
        d.desk.says("sam", "mine", "minutes", "30");
        assertThat(announced("screen:tv")).as("told at once").isEqualTo(OfferState.BUSY);
        assertThat(d.carrier.takeBackReached.await(30, java.util.concurrent.TimeUnit.SECONDS)).as("a look takes it back").isTrue();
        d.desk.program.house().service().speak();
        assertThat(announced("usb:reader")).as("still being taken back").isEqualTo(OfferState.LENT);
        assertThat(d.desk.program.devices().lent()).as("and it counts as lent, for whatever would start the machine again").containsKey("usb:reader");
        d.carrier.holdsTakeBack.countDown();
        assertThat(DevicesRig.soon(() -> announced("usb:reader") == OfferState.BUSY)).as("and then busy, as the others").isTrue();
        assertThat(atTheDoor("lee", d.lee, Map.of()).admitted()).as("the door puts it off").isFalse();
        assertThat(status("lee")).isEqualTo("busy");

        d.desk.says("sam", "mine", "release", "yes");
        assertThat(announced("usb:reader")).as("told at once too").isEqualTo(OfferState.FREE);
        assertThat(announced("screen:tv")).isEqualTo(OfferState.FREE);

        d.desk.says("sam", "mine", "minutes", "5");
        assertThat(announced("screen:tv")).isEqualTo(OfferState.BUSY);
        d.clock.pass(Duration.ofMinutes(6)); // it ends by its time: nobody says so, and it is seen
        assertThat(DevicesRig.soon(() -> announced("screen:tv") == OfferState.FREE)).isTrue();
    }

    @Test
    void one_card_kept_by_somebody_keeps_no_device() throws Exception {
        assertThat(d.desk.program.devices().asLent(List.of(d.desk.program.deviceThing("usb:reader").orElseThrow().offer()), false).get(0).state()).isEqualTo(OfferState.FREE);
        assertThat(d.desk.program.devices().asLent(List.of(Offer.of(Offer.SERVICE, Hand.WHAT)), true).get(0).state()).as("nor anything that is no device").isEqualTo(OfferState.FREE);
    }

    @Test
    void while_one_usb_device_is_lent_the_others_read_busy_and_what_is_no_usb_device_does_not() throws Exception {
        d.share("stick", "usb", "22901");
        d.share("tv", "screen", "22902");
        d.pass(Duration.ZERO);
        d.use("kid", "1111");
        assertThat(announced("usb:reader")).isEqualTo(OfferState.LENT);
        assertThat(announced("usb:stick")).isEqualTo(OfferState.BUSY);
        assertThat(announced("screen:tv")).isEqualTo(OfferState.FREE);
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThat(announced("usb:stick")).isEqualTo(OfferState.FREE);
    }

    @Test
    void the_borrowing_end_learns_that_it_was_taken_back_also_while_the_door_answers_nobody_about_it() throws Exception {
        d.use("kid", "1111");
        d.desk.says("sam", "mine", "minutes", "30");
        d.desk.program.devices().look();
        assertThat(DevicesRig.soon(() -> announced("usb:reader") == OfferState.BUSY)).isTrue();
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);
        d.pass(Duration.ofSeconds(31));
        assertThat(DevicesRig.soon(() -> { d.desk.program.borrowed().look(); return d.desk.program.borrowed().of(d.kim).isEmpty(); })).as("what is lent to her never reads busy").isTrue();
    }

    @Test
    void what_is_offered_is_put_together_and_told_with_the_cards_held_so_that_the_later_of_two_is_the_later_state() throws Exception {
        var seen = java.util.Collections.synchronizedList(new ArrayList<Boolean>());
        var watched = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var program = new java.util.concurrent.atomic.AtomicReference<Program>();
        // The clock is asked when it is told what "mine" says, after the cards were: held then, they are held for all of it.
        var clock = new java.time.Clock() {
            @Override public java.time.Instant instant() {
                if (Thread.currentThread() == watched.get()) seen.add(Thread.holdsLock(program.get().house().cards()));
                return java.time.Instant.now();
            }
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId z) { return this; }
        };
        try (var t = new Trial(dir.resolve("other"), clock)) {
            t.program.addressPort = 0;
            t.makeHouse();
            t.says("sam", "mine", "minutes", "30");
            program.set(t.program);
            watched.set(Thread.currentThread());
            t.program.tellOfPhones();
            watched.set(null);
        }
        assertThat(seen).isNotEmpty().doesNotContain(false);
    }
}
