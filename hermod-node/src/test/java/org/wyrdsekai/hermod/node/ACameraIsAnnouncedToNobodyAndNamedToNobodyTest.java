package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Nobody but its owner learns from the house that there is a camera or a microphone, whose, where or that it is in use:
 * it is no offer, and what a machine announces is the same while it is lent; what was given of it is read by others as
 * something of its owner's own; and whoever asks for one that they may not have hears the same words as for one that is
 * not there. Only whoever is at the machine itself is told that it is in use, and neither whose nor by whom.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ACameraIsAnnouncedToNobodyAndNamedToNobodyTest {

    @TempDir Path dir;
    private SenseDesk d;

    @BeforeEach
    void aCameraOfKims() throws Exception { d = new SenseDesk(dir); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    /** Nothing of these words that would say that there is one. */
    private static void saysNothing(String of, String said) { assertThat(said.toLowerCase(java.util.Locale.ROOT)).as(of).doesNotContain("camera", "microphone", "\"eye", "\"ear", " eye", " ear ", "/eye", "046d:0825", "webcam", "hermod.sense"); }

    private String announced() { return d.desk.program.house().service().table().snapshot(d.clock.instant()).stream().map(l -> l.offer().toString()).sorted().toList().toString(); }

    @Test
    void it_is_no_offer_and_what_is_announced_is_the_same_while_it_is_lent() throws Exception {
        var before = announced();
        saysNothing("what is announced", before);
        assertThat(before).doesNotContain(d.eye().data()).doesNotContain(d.eye().data().substring(6));
        assertThat(d.desk.program.deviceThing("camera:eye")).isEmpty();
        var told = new int[1];
        d.desk.program.devices().onChange(() -> told[0]++);
        d.use("kid", "eye", "1111");
        assertThat(announced()).isEqualTo(before);
        assertThat(told[0]).as("nor is the house told anything at that moment").isZero();
        d.desk.says("kid", "use", "name", "eye", "machine", "desk", "stop", "yes");
        d.use("kid", "eye", "1111");
        d.pass(Duration.ofMinutes(11));
        d.look();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(told[0]).isZero();
        // What another machine might say of itself is not taken for one either.
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "desk/camera")).hasMessage("desk is not heard to lend a device called 'camera'");
    }

    @Test
    void it_is_among_the_devices_only_for_its_owner_for_root_and_for_whoever_may_use_it_now() throws Exception {
        for (var other : List.of("sam", "lee", "library")) assertThat(d.desk.says(other, "devices").path("lends")).as(other + ", whoever manages the machine too").isEmpty();
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.use("lee", "eye", "3333");
        assertThat(d.desk.says("sam", "devices").path("lends")).isEmpty();
        var lees = d.desk.says("lee", "devices").path("lends");
        assertThat(lees).hasSize(1);
        assertThat(lees.get(0).has("person")).isFalse();
        assertThat(Hermod.devices(d.desk.says("kid", "devices"))).contains("eye, your camera: in use, to Lee at desk until ").contains("ear, your microphone: free\n");
        assertThat(Hermod.devices(d.desk.says("root", "devices"))).contains("eye, a camera of Kim's own: in use, to Lee at desk until ").contains("ear, a microphone of Kim's own: free\n");
    }

    @Test
    void status_says_it_only_to_whoever_is_at_the_machine_and_neither_whose_nor_by_whom() throws Exception {
        saysNothing("while it is not used", Hermod.status(d.desk.says("sam", "status")));
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.use("lee", "eye", "3333");
        for (var user : List.of("sam", "kid", "lee", "root", "a-guest")) {
            var said = Hermod.status(d.desk.says(user, "status"));
            assertThat(said).as(user).contains("A camera of this machine is being used through Hermod. To end it: hermod mine\n");
            assertThat(said).as(user).doesNotContain("Kim").doesNotContain("Lee").doesNotContain("eye");
        }
        saysNothing("to a program", d.desk.says("library", "status").toString());
        saysNothing("to a program in an account", d.desk.says("sam", "status", "as", "helper").toString());
        d.desk.says("a-guest", "mine", "minutes", "60");
        d.look();
        saysNothing("once somebody ended it", Hermod.status(d.desk.says("sam", "status")).replace("yours until", ""));
    }

    @Test
    void what_was_given_of_it_is_named_to_its_owner_and_to_nobody_else() throws Exception {
        d.desk.change("sam", "2468", "allow", "who", "library", "what", "list");
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d", "when", "daily 08:00-20:00");
        for (var other : List.of("sam", "lee")) {
            var said = d.desk.can(other, "person", "Lee").toString();
            saysNothing(other, said);
            assertThat(said).as(other).contains("Lee may read something of Kim's own, every day, 08:00 to 20:00, until ").doesNotContain("thing-");
        }
        saysNothing("a machine", d.desk.says("sam", "who", "machine", "desk").toString());
        saysNothing("a program that reads the list", d.desk.says("library", "list").toString());
        assertThat(d.desk.can("kid", "person", "Lee").toString()).contains("Lee may see through your camera eye of desk, every day, 08:00 to 20:00, until ");
        // Once it is lent no more, its owner reads that; and where this machine has not learned before what stood for it, they still read that they gave something of that kind.
        d.desk.says("root", "share-device", "name", "eye", "not", "yes");
        assertThat(d.desk.can("kid", "person", "Lee").toString()).contains("Lee may see through your camera eye of desk (which is lent there no more), every day, 08:00 to 20:00, until ");
        d.desk.program.operations.known.clear();
        assertThat(d.desk.can("kid", "person", "Lee").toString()).contains("Lee may read something of Kim's own (a camera or a microphone; its machine is not heard now, or has it no more)");
    }

    @Test
    void whoever_may_not_have_it_hears_the_same_whether_it_is_there_or_not() throws Exception {
        d.desk.says("sam", "share-device", "name", "paper", "sort", "printer", "which", "queue_1", "at", "10.0.0.5", "pin", "2468");
        var senses = d.desk.program.senses();
        var here = d.desk.program.house().key().id();
        var certificate = LoanKeys.make(dir.resolve("other"), "").shown();
        var log = new ByteArrayOutputStream();
        var before = System.err;
        System.setErr(new PrintStream(log, true, StandardCharsets.UTF_8));
        try {
            for (var who : List.of(d.sam, d.lee, d.library, d.account)) for (var name : List.of("eye", "ear", "nothing", "paper", "", "camera:eye")) {
                for (var how : List.of(Map.<String, String>of(), Map.of("close", ""), Map.of("open", "", "certificate", certificate), Map.of("open", "", "certificate", certificate, "for", "30"))) {
                    var asked = new java.util.HashMap<>(how);
                    asked.put("name", name);
                    assertThatThrownBy(() -> senses.asked(who, here, asked)).as(name + " " + how.keySet()).isInstanceOf(IllegalArgumentException.class).hasMessage(Senses.NOT_YOURS);
                }
                // What is wrong with the asking itself is said for each name alike.
                assertThatThrownBy(() -> senses.asked(who, here, Map.of("open", "", "name", name, "certificate", "x"))).as(name).hasMessage("that is not the certificate of the other end");
                assertThatThrownBy(() -> senses.asked(who, here, Map.of("open", "", "name", name, "certificate", certificate, "for", "9999"))).as(name).hasMessageContaining("twelve hours at most");
            }
            // And so at the command, through the door.
            for (var name : List.of("eye", "ear", "nothing")) {
                for (var sort : List.of("camera", "microphone")) assertThatThrownBy(() -> d.desk.says("lee", "use", "name", name, "machine", "desk", "pin", "3333", "sort", sort)).as(name).hasMessage(Senses.NOT_YOURS);
                // Whoever did not say that they mean a camera may have mistyped a printer's name, and is told so too, of each name alike.
                assertThatThrownBy(() -> d.desk.says("lee", "use", "name", name, "machine", "desk", "pin", "3333")).as(name).hasMessage("desk is not heard to lend a device called '" + name + "'. Or: " + Senses.NOT_YOURS);
                assertThatThrownBy(() -> d.desk.says("lee", "use", "name", name, "machine", "desk", "stop", "yes")).hasMessage("you have not borrowed " + name + " here");
                assertThat(d.desk.says("lee", "which-device", "sort", "camera", "name", name, "machine", "desk").path("name").asText()).as("what is asked before the PIN says nothing either").isEqualTo(name);
            }
        } finally {
            System.setErr(before);
        }
        saysNothing("the log", log.toString(StandardCharsets.UTF_8));
        assertThat(log.toString(StandardCharsets.UTF_8)).doesNotContain("Lee").doesNotContain(d.lee);
        assertThat(d.helper).as("and root was asked for nothing").noneMatch(l -> l.startsWith("sense-lend"));
    }

    @Test
    void the_same_work_is_done_for_every_name_whether_it_is_there_or_not() throws Exception {
        // Each step of it asks what time it is: so often as it asks, so much was done.
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        var senses = new Senses(d.desk.program.devices(), () -> d.list(), () -> { asked.incrementAndGet(); return d.clock.instant(); }, () -> d.desk.program.house().key().id());
        var certificate = LoanKeys.make(dir.resolve("other"), "").shown();
        java.util.function.BiFunction<String, String, Integer> work = (who, name) -> {
            asked.set(0);
            assertThatThrownBy(() -> senses.asked(who, "here", Map.of("open", "", "certificate", certificate, "name", name))).hasMessage(Senses.NOT_YOURS);
            return asked.get();
        };
        for (var who : List.of(d.lee, d.sam, d.library)) {
            int nothing = work.apply(who, "nothing");
            assertThat(work.apply(who, "eye")).as("the first time that it is asked for").isEqualTo(nothing);
            nothing = work.apply(who, "nothing");
            for (var name : List.of("eye", "zzz", "eye")) assertThat(work.apply(who, name)).as("and while an asking waits: " + name).isEqualTo(nothing);
        }
        assertThat(senses.waitingFor(d.kim)).as("and only what is there is told").hasSize(2);
    }

    @Test
    void what_an_owner_is_told_of_theirs_holds_no_more_than_was_asked_for() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.use("lee", "eye", "3333");
        var senses = d.desk.program.senses();
        var here = d.desk.program.house().key().id();
        var plain = senses.asked(d.kim, here, Map.of("mine", "")).toString();
        assertThat(plain).as("whoever carries the messages can read it").doesNotContain(d.eye().seed()).doesNotContain(d.lee).doesNotContain("until");
        assertThat(senses.asked(d.kim, here, Map.of("mine", "", "seeds", "")).toString()).contains(d.eye().seed()).doesNotContain(d.lee);
        assertThat(senses.asked(d.kim, here, Map.of("mine", "", "who", "")).toString()).contains(d.lee).doesNotContain(d.eye().seed());
    }

    @Test
    void what_could_not_be_taken_back_is_said_at_the_machine_and_to_nobody_else() throws Exception {
        d.use("kid", "eye", "1111");
        var before = announced();
        var told = new int[1];
        d.desk.program.devices().onChange(() -> told[0]++);
        d.desk.program.devicesHelper = line -> line.startsWith("sense-back ") ? "hermod: what is sent from it could not be ended" : "ok";
        d.desk.says("kid", "use", "name", "eye", "machine", "desk", "stop", "yes");
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(Hermod.status(d.desk.says("sam", "status"))).as("it may still be at work").contains("A camera of this machine is being used through Hermod");
        // The same where a service that has just begun finds what is left of a camera, and cannot take it back.
        var left = new Devices(dir.resolve("lending"), List.of(d.eye()), d.desk.program.carriers, () -> d.desk.program.pipes, new Devices.Rights() {
            @Override public boolean may(String person, String what) { return false; }
            @Override public boolean mine() { return false; }
        }, d.clock);
        left.onChange(() -> told[0]++);
        left.look();
        assertThat(left.sensesOut()).containsExactly("camera");
        left.close();
        assertThat(told[0]).as("the house is told nothing").isZero();
        assertThat(announced()).isEqualTo(before);
        d.desk.program.devicesHelper = line -> "ok";
        d.look();
        assertThat(Hermod.status(d.desk.says("sam", "status"))).doesNotContain("being used through Hermod");
        assertThat(told[0]).isZero();
    }

    @Test
    void whoever_may_have_it_is_told_what_it_is_and_that_a_microphone_is_no_camera() throws Exception {
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "camera", "name", "ear", "machine", "desk")).hasMessage("ear of desk is a microphone, and this is for a camera");
        assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "ear", "machine", "desk", "sort", "camera", "pin", "1111")).hasMessage("ear of desk is a microphone, and this is for a camera");
        assertThat(d.helper).noneMatch(l -> l.startsWith("sense-lend"));
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "camera", "name", "eye")).hasMessage("say which camera, and of which machine with --on: machines do not announce it, because it is somebody's own");
        assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "eye", "sort", "camera", "pin", "1111")).hasMessageStartingWith("say of which machine, with --on");
        assertThatThrownBy(() -> d.desk.says("kid", "use", "name", "eye", "machine", "desk", "pin", "9999")).as("it takes the PIN").hasMessageContaining("PIN");
    }

    @Test
    void of_a_loan_only_the_sort_and_the_times_are_written_down() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        var o = d.use("lee", "eye", "3333");
        assertThat(Duration.between(d.clock.instant(), java.time.Instant.ofEpochMilli(o.path("until").asLong()))).as("ten minutes, when no time is said").isBetween(Duration.ofMinutes(9), Duration.ofMinutes(10));
        for (boolean lending : List.of(true, false)) assertThat(d.way.last(lending).words()).as("neither end goes on once whoever looks has gone, as those do that print or play").doesNotContain("-t");
        d.pass(Duration.ofMinutes(5));
        d.desk.says("lee", "use", "name", "eye", "machine", "desk", "stop", "yes");
        var ran = Files.readString(d.desk.home.state().resolve("devices-ran.json"));
        assertThat(ran).contains("\"camera " + d.kim + "\"").contains(d.lee).doesNotContain("eye").doesNotContain("thing-").doesNotContain("046d");
    }

    @Test
    void how_long_it_was_used_is_told_to_whoever_used_it_and_to_its_owner_and_to_nobody_who_runs_the_house() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.use("lee", "eye", "3333");
        d.pass(Duration.ofMinutes(5));
        assertThat(Hermod.used(d.desk.says("sam", "used"))).as("while it lasts").doesNotContain("Lee").doesNotContain("camera");
        d.desk.says("lee", "use", "name", "eye", "machine", "desk", "stop", "yes");
        assertThat(Hermod.used(d.desk.says("lee", "used"))).contains("Lee: a camera of desk for 5 min");
        assertThat(Hermod.used(d.desk.says("kid", "used"))).as("the owner sees afterwards that it was used, and by whom").contains("Lee: your camera of desk for 5 min");
        for (var other : List.of("sam", "library")) assertThat(Hermod.used(d.desk.says(other, "used"))).as(other).doesNotContain("Lee").doesNotContain("camera");
        d.desk.restart();
        SenseDesk.standIns(d.desk, d.way);
        assertThat(Hermod.used(d.desk.says("kid", "used"))).as("also after a restart").contains("Lee: your camera of desk for 5 min");
        assertThat(Hermod.used(d.desk.says("sam", "used"))).doesNotContain("Lee");
    }
}
