package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.GroupName;
import org.wyrdsekai.hermod.HouseRecord;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.RecordBody.Membership;
import org.wyrdsekai.hermod.RecordBody.Revocation;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A camera or a microphone is one person's own. Whoever runs the house or the machine cannot give it, nor whoever its
 * owner let look after their data. And of what its owner gives, only one thing opens it: a grant on exactly this, to
 * exactly this person or program of the house, to read, open at this hour. What the house's list would let through
 * besides is signed here by other means than the command, and opens nothing.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class OnlyWhoeverACameraBelongsToGivesItTest {

    private static final Duration DAY = Duration.ofDays(1);

    @TempDir Path dir;
    private SenseDesk d;

    @BeforeEach
    void aCameraOfKims() throws Exception { d = new SenseDesk(dir); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private Target.Data eye() { return new Target.Data(d.eye().data()); }

    private Who.Person to(String person) { return new Who.Person(person, d.list().person(person, d.clock.instant()).body().name()); }

    @Test
    void its_owner_has_it_and_whoever_they_give_it_to_and_nobody_else() throws Exception {
        assertThat(d.gets("kid", "eye", "1111")).as("theirs").isTrue();
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
        assertThat(d.gets("sam", "eye", "2468")).as("not whoever runs the house and the machine either").isFalse();

        assertThat(d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d").get(0)).startsWith("Lee may see through your camera eye of desk, until ");
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
        assertThat(d.gets("lee", "ear", "3333")).as("the camera, and not the microphone").isFalse();
        assertThat(d.gets("sam", "eye", "2468")).isFalse();
        assertThat(d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "ear", "for", "3d").get(0)).as("at the machine itself its name is enough").startsWith("Lee may hear through your microphone ear of desk, until ");
        assertThat(d.gets("lee", "ear", "3333")).isTrue();
        assertThat(d.helper).as("the name, and what the settings take it for").contains("sense-lend eye " + SenseDesk.CAMERA, "sense-back eye", "sense-lend ear " + SenseDesk.MICROPHONE, "sense-back ear").hasSize(d.helper.stream().filter(l -> l.matches("sense-lend (eye|ear) [A-Za-z0-9:._+/-]+|sense-back (eye|ear)")).toList().size());
    }

    @Test
    void whoever_runs_the_house_or_the_machine_gives_nothing_that_opens_it() throws Exception {
        // By the command: for them it is not there.
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "desk/eye", "for", "3d")).hasMessage("desk is not heard to lend a device called 'eye'");
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "desk/nothing")).as("in the same words as what is not").hasMessage("desk is not heard to lend a device called 'nothing'");
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "Lee", "what", d.eye().data(), "called", "eye", "at", d.desk.program.house().key().id(), "sort", "camera", "seed", d.eye().seed())).as("also with all that Kim's phone says of it").hasMessageContaining("does not hold together");
        // By other means: the house's key, an admin, and in Kim's name with another's key.
        var given = Grant.of(d.kim, to(d.lee), eye(), d.clock.instant(), Grant.READ);
        var secret = LockedSecret.read(d.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        assertThat(d.takes(d.list().next(given, secret.houseKey(), DAY, d.clock.instant()))).isEqualTo("its signer may not give this");
        assertThat(d.signs("sam", d.sam, given, DAY)).isEqualTo("its signer may not give this");
        assertThat(d.signs("sam", d.kim, given, DAY)).isNotEmpty();
        d.desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Lee");
        assertThat(d.signs("lee", d.lee, given, DAY)).isEqualTo("its signer may not give this");
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
        // And everything of the house is not Kim's.
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "everything");
        d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "desk");
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
    }

    @Test
    void nor_does_somebody_whom_the_owner_let_look_after_their_data() throws Exception {
        for (var all : List.of(new Target.Everything(), new Target.Data(""), eye())) assertThat(d.signs("kid", d.kim, Grant.of(d.kim, to(d.sam), all, d.clock.instant(), Grant.MANAGE), DAY)).as(all.toString()).isEmpty();
        assertThat(d.gets("sam", "eye", "2468")).as("to manage it is not to have it").isFalse();
        assertThat(d.signs("sam", d.sam, Grant.of(d.kim, to(d.lee), eye(), d.clock.instant(), Grant.READ), DAY)).as("the house's list takes it").isEmpty();
        assertThat(d.list().may(d.lee, new org.wyrdsekai.hermod.Thing.Data(new org.wyrdsekai.hermod.PrivateData(d.kim, d.eye().data())), Grant.READ, d.clock.instant())).as("and would let Lee in by it").isTrue();
        assertThat(d.gets("lee", "eye", "3333")).as("but the camera is given by Kim alone").isFalse();
    }

    @Test
    void of_what_the_owner_gives_only_what_names_it_opens_it() throws Exception {
        var now = d.clock.instant();
        for (var wide : List.of(new Target.Everything(), new Target.Data(""), new Target.Data("photos"))) {
            assertThat(d.signs("kid", d.kim, Grant.of(d.kim, to(d.lee), wide, now, Grant.READ, Grant.WRITE), DAY)).as(wide.toString()).isEmpty();
            assertThat(d.gets("lee", "eye", "3333")).as(wide.toString()).isFalse();
        }
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, to(d.lee), eye(), now, Grant.WRITE), DAY)).isEmpty();
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, to(d.lee), eye(), now, "watch"), DAY)).isEmpty();
        assertThat(d.gets("lee", "eye", "3333")).as("and only to read").isFalse();
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, to(d.lee), eye(), now, Grant.READ), DAY)).isEmpty();
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
    }

    @Test
    void of_what_the_owner_gives_only_what_is_given_to_one_person_opens_it() throws Exception {
        var now = d.clock.instant();
        var friends = new GroupName(d.kim, "friends");
        assertThat(d.signs("kid", d.kim, new Membership(friends, d.lee, "Lee"), DAY)).isEmpty();
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, new Who.Group(friends), eye(), now, Grant.READ), DAY)).as("the list takes a group of one's own").isEmpty();
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, new Who.Everyone(), eye(), now, Grant.READ), DAY)).as("and everybody").isEmpty();
        assertThat(d.list().may(d.lee, new org.wyrdsekai.hermod.Thing.Data(new org.wyrdsekai.hermod.PrivateData(d.kim, d.eye().data())), Grant.READ, now)).isTrue();
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
        // By the command neither can be said, nor that somebody gives it on.
        d.desk.change("sam", "2468", "group-add", "group", "household", "person", "Lee");
        for (var who : List.of("household", "group:household", "everyone")) assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", who, "what", "desk/eye")).as(who).hasMessageStartingWith("a camera or a microphone is given to one person, or to one program of the house, and never to a group or to everyone");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "manage", "yes")).hasMessage("a camera or a microphone is given by its owner alone: nobody is let give it for them");
        for (var k : List.of("keep", "up-to", "tokens", "notice", "times")) assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", k, "5")).as(k).hasMessageContaining("nothing else can be said with it");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Kim", "what", "desk/eye")).hasMessage("it is yours already");
    }

    @Test
    void it_opens_in_its_hours_and_until_it_ends_or_is_taken_back_and_a_loan_ends_within_a_look() throws Exception {
        // It is asked for in the hour that comes next, so that now is outside of it.
        var hour = d.clock.instant().atZone(java.time.ZoneOffset.UTC).getHour();
        var when = String.format("daily %02d:00-%02d:00", (hour + 1) % 24, (hour + 2) % 24);
        assertThat(d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "when", when, "for", "3d").get(0)).startsWith("Lee may see through your camera eye of desk, every day, ");
        assertThat(d.gets("lee", "eye", "3333")).as("outside its hours").isFalse();
        var minutes = 60 - d.clock.instant().atZone(java.time.ZoneOffset.UTC).getMinute();
        d.pass(Duration.ofMinutes(minutes));
        assertThat(d.gets("lee", "eye", "3333")).as("in its hours").isTrue();
        d.desk.says("lee", "use", "name", "eye", "machine", "desk", "pin", "3333", "for", "300");
        d.look();
        assertThat(d.desk.program.devices().lent()).containsKey("camera:eye");
        d.pass(Duration.ofMinutes(61));
        d.look();
        assertThat(d.desk.program.devices().lent()).as("its hours are over").isEmpty();

        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.use("lee", "eye", "3333");
        var grant = d.desk.says("kid", "can", "person", "Lee").path("lines");
        assertThat(grant).hasSize(2);
        var ids = new java.util.ArrayList<String>();
        grant.forEach(l -> ids.add(l.path("id").asText()));
        for (var id : ids) assertThat(d.desk.change("kid", "1111", "stop", "id", id).get(0)).startsWith("this ends: Lee may see through your camera eye of desk");
        d.look();
        assertThat(d.desk.program.devices().lent()).as("taken back").isEmpty();
        assertThat(d.way.last(true).process().isAlive()).as("and nothing more goes through the way").isFalse();
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
    }

    @Test
    void only_root_at_the_machine_says_whose_it_is_and_a_manager_is_told_nothing_of_one() throws Exception {
        var before = d.desk.program.devices().settings();
        // To set one up, to make somebody's one's own, or to look which names are taken: the same words, whatever is there.
        for (var name : List.of("eye", "ear", "nothing")) for (var whose : List.of("sam", "Kim", "Lee")) for (var sort : Senses.SORTS) for (var which : List.of(SenseDesk.CAMERA, SenseDesk.OTHER_CAMERA)) {
            assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", name, "sort", sort, "which", which, "whose", whose, "at", "10.0.0.5", "pin", "2468")).as(name + " " + whose).hasMessage(Operations.ONLY_ROOT);
        }
        assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", "eye", "sort", "camera", "which", SenseDesk.CAMERA, "at", "10.0.0.5", "pin", "2468")).hasMessage(Operations.ONLY_ROOT);
        // To stop one: as if it were not there.
        for (var name : List.of("eye", "nothing")) assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", name, "not", "yes", "pin", "2468")).hasMessage("this machine lends no device called '" + name + "'");
        // To write something else over its name, or beside it at its port: that this will not do, and not why.
        for (var sort : List.of("printer", "speakers", "screen", "usb")) assertThatThrownBy(() -> d.desk.says("sam", "share-device", "name", "eye", "sort", sort, "which", "queue_1", "at", "10.0.0.5", "pin", "2468")).as(sort).hasMessage(Operations.NOT_THIS_NAME);
        // A port that a manager says is not heeded, whoever has it; and theirs is not the first that is free, which would show the gap.
        var ports = new java.util.HashSet<Integer>();
        for (int i = 0; i < 12; i++) {
            d.desk.says("sam", "share-device", "name", "paper", "sort", "printer", "which", "queue_1", "at", "10.0.0.5", "port", Integer.toString(d.eye().port()), "pin", "2468");
            ports.add(d.desk.program.devices().settings().stream().filter(x -> x.name().equals("paper")).findFirst().orElseThrow().port());
            d.desk.says("sam", "share-device", "name", "paper", "not", "yes", "pin", "2468");
        }
        assertThat(ports).as("by chance").hasSizeGreaterThan(2).doesNotContain(d.eye().port()).allMatch(p -> p >= Devices.FIRST_PORT && p <= Devices.LAST_PORT);
        for (var said : List.of(Operations.ONLY_ROOT, Operations.NOT_THIS_NAME)) assertThat(said).doesNotContain("Kim").doesNotContain("eye");
        assertThat(d.desk.program.devices().settings()).isEqualTo(before);
        assertThat(d.gets("sam", "eye", "2468")).isFalse();
        // What sam does manage goes on: a printer beside them, and to stop all that is the house's.
        d.desk.says("sam", "share-device", "name", "paper", "sort", "printer", "which", "queue_1", "at", "10.0.0.5", "pin", "2468");
        d.desk.says("sam", "share-device", "not", "yes", "all", "yes", "pin", "2468");
        assertThat(d.desk.program.devices().settings()).as("and theirs are lent still").isEqualTo(before);
        d.desk.says("root", "share-device", "not", "yes", "all", "yes");
        assertThat(d.desk.program.devices().settings()).isEmpty();
    }

    @Test
    void nothing_is_given_until_it_was_said_for_how_long() throws Exception {
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye")).hasMessage("nothing is given yet: say for how long somebody may see through your camera. For ten minutes from now: --once. For some days: --for 3d; and at set hours in them, if --when \"sat,sun 09:00-18:00\" is said too");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "when", "daily all-day")).as("hours do not say how long").hasMessageStartingWith("nothing is given yet");
        assertThat(d.gets("lee", "eye", "3333")).isFalse();
        for (var how : List.of(List.of("once", "yes"), List.of("for", "3d"))) assertThat(d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", how.get(0), how.get(1)).get(0)).startsWith("Lee may see through your camera eye of desk");
    }

    @Test
    void what_is_renewed_with_all_the_rest_is_no_camera() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "100d");
        d.desk.change("kid", "1111", "allow", "who", "library", "what", "notices", "for", "100d");
        var said = d.desk.change("kid", "1111", "renew", "within", "120d");
        assertThat(said).anyMatch(l -> l.startsWith("Library may tell Kim things")).contains("not renewed with the others, because it is a camera or a microphone of yours. To go on, give it anew with hermod allow; else it ends:")
            .anyMatch(l -> l.startsWith("  Lee may see through your camera eye of desk, until "));
        d.clock.pass(Duration.ofDays(101));
        assertThat(d.desk.can("library").toString()).contains("may tell Kim things");
        assertThat(Senses.mayUse(d.list(), d.eye(), d.lee, d.clock.instant())).isFalse();
        // Where nothing else is to be renewed either, it is said, and nothing is signed.
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "100d");
        assertThat(d.desk.says("kid", "plan", "change", "renew", "within", "120d").path("needs").asText()).isEqualTo("nothing");
    }

    @Test
    void what_a_lost_key_had_given_of_a_camera_is_not_signed_again_with_the_rest() throws Exception {
        var phone = SigningKey.generate();
        d.desk.program.house();
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.desk.change("kid", "1111", "allow", "who", "library", "what", "notices", "for", "3d");
        // A phone of Kim's that signed both anew, and is lost.
        assertThat(d.signs("kid", d.kim, RecordBody.OwnKey.of(phone, d.kim, "Kim's phone"), DAY)).isEmpty();
        var now = d.clock.instant();
        assertThat(d.takes(d.list().next(Grant.of(d.kim, to(d.lee), eye(), now, Grant.READ), d.kim, phone, DAY, now))).isEmpty();
        assertThat(d.takes(d.list().next(Grant.of(d.kim, to(d.library), new Target.Data(Told.DATA), now, Grant.WRITE), d.kim, phone, DAY, now))).isEmpty();
        // Given up and not lost, so that Kim's own key signs it all.
        var said = d.desk.says("kid", "plan", "change", "phone-remove", "phone", "Kim's phone").path("says").toString();
        assertThat(said).contains("signed there, and not signed again, because it is a camera or a microphone of yours").contains("  Lee may see through your camera eye of desk, until ")
            .contains("1. Library may tell Kim things").doesNotContain("2. ");
    }

    @Test
    void whoever_was_never_out_is_not_told_that_something_counts_again() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "30d");
        d.clock.pass(Duration.ofMinutes(2));
        // Their record is signed once more, as when they become an admin.
        d.desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Kim");
        assertThat(d.desk.says("kid", "asks").path("again")).isEmpty();
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
    }

    @Test
    void whoever_was_out_and_is_in_again_is_told_what_they_gave_that_counts_again() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "30d");
        assertThat(d.desk.says("kid", "asks").path("again")).isEmpty();
        d.desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        d.clock.pass(Duration.ofMinutes(2));
        var said = d.desk.change("sam", Trial.PASSPHRASE, "let-in", "name", "Kim");
        assertThat(said.toString()).as("whoever lets them in is told nothing of it").doesNotContain("camera").doesNotContain("eye");
        d.clock.pass(Duration.ofMinutes(1));
        assertThat(d.gets("lee", "eye", "3333")).as("it counts again").isTrue();
        assertThat(Hermod.asks(d.desk.says("kid", "asks"))).contains("You gave this before you were out of the house, and since you were let in again it counts again:\n  Lee may see through your camera eye of desk, until ").contains("; to end it: hermod stop ");
        assertThat(d.desk.says("lee", "asks").path("again")).isEmpty();
        d.desk.change("kid", "1111", "stop", "id", d.desk.says("kid", "asks").path("again").get(0).path("id").asText());
        assertThat(d.desk.says("kid", "asks").path("again")).isEmpty();
    }

    private void isOff(String as) { assertThatThrownBy(() -> d.use("lee", "eye", "3333")).as(as).hasMessage("it is not lent now"); }

    private void mine(String user, String... more) throws Exception { d.desk.says(user, "mine", more); }

    @Test
    void mine_said_at_the_machine_holds_until_whoever_said_it_releases_it_there_or_root() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.desk.change("sam", "2468", "allow", "who", "library", "what", "desk/hand");
        d.use("lee", "eye", "3333");
        assertThat(d.desk.says("a-guest", "mine", "minutes", "60").path("text").asText()).contains("Its cameras and microphones are off for so long, or until you say hermod release at this machine, or root does");
        assertThat(d.desk.program.devices().lent()).as("at once").isEmpty();
        // The program asks at the door, as from another machine: the cards are free again, and the camera is not.
        mine("library", "release", "yes");
        assertThat(d.desk.program.house().cards().mine()).isEmpty();
        isOff("released from afar");
        // Whoever looks may have an account at the machine too, and come to it over the network.
        assertThat(d.desk.says("lee", "mine", "release", "yes").path("text").asText()).contains("Its cameras and microphones stay off: from another account of this machine it was said too");
        isOff("released by another account");
        mine("lee", "minutes", "1");
        d.pass(Duration.ofMinutes(2));
        isOff("a shorter one of another account does not take its place");
        d.desk.restart();
        SenseDesk.standIns(d.desk, d.way);
        d.desk.program.devicesHelper = line -> line.startsWith("sense-lend ") ? d.lends : "ok";
        d.pass(Duration.ofSeconds(40));
        isOff("also when the service has begun anew");
        assertThat(d.desk.says("a-guest", "mine", "release", "yes").path("text").asText()).contains("can be used again");
        assertThat(d.gets("lee", "eye", "3333")).as("released by whoever said it").isTrue();

        mine("a-guest", "minutes", "60");
        mine("lee", "minutes", "120");
        mine("a-guest", "release", "yes");
        isOff("the longer holds");
        mine("root", "release", "yes");
        assertThat(d.gets("lee", "eye", "3333")).as("root releases it for all").isTrue();
        mine("a-guest", "minutes", "60");
        mine("library", "release", "yes");
        d.pass(Duration.ofMinutes(61));
        assertThat(d.gets("lee", "eye", "3333")).as("or its time is over").isTrue();
        // Said from afar it holds as it always did: a release from afar lifts it.
        mine("library", "minutes", "60");
        isOff("said from afar");
        mine("library", "release", "yes");
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
    }

    @Test
    void what_root_took_back_is_lent_no_more_here_either() throws Exception {
        d.use("kid", "eye", "1111");
        d.look();
        assertThat(d.desk.program.devices().lent()).isNotEmpty();
        java.nio.file.Files.delete(Path.of(d.lends)); // root's own watch ended it, and its socket went
        d.look();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(Hermod.status(d.desk.says("sam", "status"))).doesNotContain("being used through Hermod");
    }

    @Test
    void a_camera_goes_on_for_no_machine_that_is_not_heard_any_more() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.desk.says("lee", "use", "name", "eye", "machine", "desk", "pin", "3333", "for", "60");
        d.pass(Duration.ofMinutes(10));
        assertThat(d.desk.program.devices().lent()).as("its machine asks every half minute").isNotEmpty();
        d.clock.pass(Devices.UNHEARD.plusSeconds(1)); // it has lost its power
        d.desk.program.devices().look();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThat(d.helper).endsWith("sense-back eye");
    }

    @Test
    void the_house_cannot_take_back_what_the_owner_gave() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        var given = d.list().records(d.clock.instant()).stream().filter(r -> r.type().equals(RecordBody.GRANT) && r.inNameOf().equals(d.kim)).findFirst().orElseThrow();
        assertThatThrownBy(() -> d.desk.change("sam", Trial.PASSPHRASE, "stop", "id", given.id().substring(0, 8))).hasMessage("that is Kim's own, and only they can take it back");
        // By other means the list takes it, and it counts for nothing.
        var secret = LockedSecret.read(d.desk.home.state().resolve("owner-secret.json"), Trial.PASSPHRASE.toCharArray());
        d.takes(d.list().next(Revocation.of(given), secret.houseKey(), DAY, d.clock.instant()));
        assertThat(d.gets("lee", "eye", "3333")).isTrue();
        // Whoever is at the machine ends what is lent, and nothing is lent while they keep the machine.
        d.use("lee", "eye", "3333");
        d.desk.says("sam", "mine", "minutes", "60");
        d.look();
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThatThrownBy(() -> d.use("lee", "eye", "3333")).hasMessage("it is not lent now");
    }

    @Test
    void whoever_is_out_of_the_house_has_nothing_and_gives_nothing() throws Exception {
        d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "for", "3d");
        d.use("lee", "eye", "3333");
        d.desk.change("sam", Trial.PASSPHRASE, "put-out", "person", "Kim");
        d.look();
        assertThat(d.desk.program.devices().lent()).as("with the owner goes what they gave").isEmpty();
        assertThat(Senses.mayUse(d.list(), d.eye(), d.lee, d.clock.instant())).isFalse();
        assertThat(Senses.mayUse(d.list(), d.eye(), d.kim, d.clock.instant())).isFalse();
    }

    @Test
    void a_program_of_the_house_has_what_it_was_given_and_one_in_an_account_never() throws Exception {
        assertThat(d.gets("library", "eye", "")).isFalse();
        assertThat(d.desk.change("kid", "1111", "allow", "who", "library", "what", "desk/eye", "for", "3d").get(0)).startsWith("Library may see through your camera eye of desk, until ");
        assertThat(d.gets("library", "eye", "")).isTrue();
        d.use("library", "eye", "");
        var had = d.desk.says("library", "devices").path("borrowed").get(0);
        assertThat(had.path("gives").asText()).isEqualTo("mpegts");
        assertThat(had.path("way").asText()).as("the socket that it reads").endsWith("/way");
        assertThat(d.desk.says("library", "devices").path("lends")).as("and it is told of the one that it may use").hasSize(1);

        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "helper", "what", "desk/eye")).hasMessage("helper is a program in somebody's account, and cannot be told from whatever else runs there. A camera or a microphone is given to a person or to a program of the house");
        // Signed by other means, the list takes it, and it opens nothing.
        assertThat(d.signs("kid", d.kim, Grant.of(d.kim, to(d.account), eye(), d.clock.instant(), Grant.READ), DAY)).isEmpty();
        assertThat(d.list().may(d.account, new org.wyrdsekai.hermod.Thing.Data(new org.wyrdsekai.hermod.PrivateData(d.kim, d.eye().data())), Grant.READ, d.clock.instant())).isTrue();
        assertThat(Senses.mayUse(d.list(), d.eye(), d.account, d.clock.instant())).isFalse();
        assertThatThrownBy(() -> d.desk.program.senses().asked(d.account, d.desk.program.house().key().id(), java.util.Map.of("name", "eye"))).hasMessage(Senses.NOT_YOURS);
    }

    @Test
    void a_program_asks_for_one_by_proposing_it_to_its_owner_alone() throws Exception {
        var words = new String[]{"desk/eye", "desk/nothing"};
        for (var what : words) {
            assertThatThrownBy(() -> d.desk.says("library", "propose", "who", "library", "what", what)).as(what).hasMessage("desk is not heard to lend a device called '" + what.substring(5) + "'. If it is somebody's own camera or microphone, propose it to that person alone, with 'to'");
            assertThatThrownBy(() -> d.desk.says("sam", "propose", "as", "helper", "who", "helper", "what", what)).as(what).hasMessageContaining("propose it to that person alone");
        }
        assertThatThrownBy(() -> d.desk.says("library", "propose", "who", "helper", "what", "desk/eye", "to", "Kim", "for", "3d")).hasMessageContaining("is a program in somebody's account");
        assertThatThrownBy(() -> d.desk.says("library", "propose", "who", "library", "what", d.eye().data(), "to", "Kim")).hasMessageContaining("names a camera or a microphone as people do");
        for (var what : words) assertThatThrownBy(() -> d.desk.says("library", "propose", "who", "library", "what", what, "to", "Kim", "when", "daily 08:00-20:00")).as(what).hasMessage("a camera or a microphone is not proposed without an end: say for how long, with 'for'");
        // It is told the same whether there is such a thing or not.
        var there = d.desk.says("library", "propose", "who", "library", "what", "desk/eye", "to", "Kim", "when", "daily 08:00-20:00", "for", "3d");
        var not = d.desk.says("library", "propose", "who", "library", "what", "desk/nothing", "to", "Kim", "for", "3d");
        assertThat(there.path("text")).isEqualTo(not.path("text"));

        assertThat(d.desk.says("sam", "proposals").path("proposals")).isEmpty();
        assertThat(d.desk.says("lee", "proposals").path("proposals")).isEmpty();
        var kims = d.desk.says("kid", "proposals").path("proposals");
        assertThat(kims).hasSize(2);
        assertThat(kims.get(0).path("says").asText()).isEqualTo("Library would have the use of eye of desk, if that is a camera or a microphone of yours, every day, 08:00 to 20:00, for 3 days");
        var plan = d.desk.says("kid", "plan", "change", "proposal", "number", kims.get(0).path("number").asText());
        assertThat(plan.path("says").get(0).asText()).startsWith("Library may see through your camera eye of desk, every day, 08:00 to 20:00, until ");
        assertThatThrownBy(() -> d.desk.says("kid", "plan", "change", "proposal", "number", kims.get(1).path("number").asText())).as("what is not there is said to Kim").hasMessage("desk is not heard to lend a device called 'nothing'");
        d.desk.says("kid", "sign", "plan", plan.path("plan").asText(), "pin", "1111");
        assertThat(d.desk.says("library", "proposed").path("proposed").get(0).path("became").asText()).isEqualTo("signed");
    }
}
