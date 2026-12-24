package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A machine brings itself up to date and starts again when the house asks: so that this can be done on a machine that
 * nobody reaches from a desk. It is off until somebody who runs the machine switches it on there. It takes a grant
 * that names it: neither a machine's hand nor "every service" brings it. The kernel, the drivers and their like are
 * left out unless whoever asks says all. A program is refused where it would end somebody's work, and a person is
 * not. The service itself does none of it: a helper does, which is handed names and three words, and nothing else.
 */
class AMachineBringsItselfUpToDateOnlyForWhoeverWasGivenThatTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    /** Every line that the helper was handed. */
    private final List<String> helped = new CopyOnWriteArrayList<>();
    /** What waits on this machine, as its archives would say. */
    private volatile List<String> waits = List.of("curl", "libcurl4", "tzdata", "linux-image-generic", "nvidia-driver-570");
    private volatile String helperSays = "ok";
    private volatile java.util.concurrent.CountDownLatch slow;
    /** What a package brings or takes with it when it is brought up to date by name, as a line of apt-get's own: 'libcurl4' wants the kernel newer too. */
    private volatile java.util.Map<String, String> with = java.util.Map.of("libcurl4", "Inst linux-image-generic [6.1] (6.2 archive [amd64])");
    /** What is not on the machine yet, and would come with the rest. */
    private volatile List<String> comesNew = List.of();
    private static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPretendKeyPretendKeyPretendKeyPretendKeyPretend";
    private static final String BUSY = "that would end work that runs on this machine now, or it is somebody's just now: a person can say it, a program cannot";

    @BeforeEach
    void aHouseWithACardAndAProgramOfItsOwn() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.program.upkeepSecond = 1;
        desk.program.upkeepHelper = (line, patience) -> {
            var wait = slow; // the archives take their time, where a test says so
            if (wait != null && line.equals("news")) try { wait.await(30, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            helped.add(line);
            return helperSays;
        };
        // What apt-get would do, without doing it: everything that waits, with what is new; or of the named ones those that wait, with what they bring or take.
        desk.program.pretends = command -> {
            var out = new StringBuilder();
            boolean byName = command.contains("--only-upgrade");
            var named = byName ? command.subList(command.indexOf("--only-upgrade") + 1, command.size()) : waits;
            for (var name : named) if (waits.contains(name)) out.append("Inst ").append(name).append(" [1.0] (1.1 archive [amd64])\n");
            if (byName) with.forEach((name, line) -> { if (named.contains(name) && waits.contains(name)) out.append(line).append('\n'); });
            else for (var name : comesNew) out.append("Inst ").append(name).append(" (1.0 archive [amd64])\n");
            return out.toString();
        };
        desk.makeHouse();
        desk.says("sam", "share", "card", "0", "pin", "2468");
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
        }
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "keeper", "house", "yes");
        quiet();
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    /** A minute in which nothing happens on the card: after it, the card is free. */
    private void quiet() throws Exception {
        for (int i = 0; i < 14; i++) { clock.pass(Duration.ofSeconds(5)); desk.program.house().cards().look(); }
    }

    private static void soon(String what, Callable<Boolean> is) throws Exception {
        for (int i = 0; i < 250 && !is.call(); i++) Thread.sleep(40);
        assertThat(is.call()).as(what).isTrue();
    }

    private void done() throws Exception { desk.program.upkeepNow.finished(); }

    /** A request put straight to this machine's door, signed with the key that somebody has on it: what the door says to it, or "taken". */
    private String atTheDoor(String user, String what) throws Exception {
        var h = desk.program.house();
        var key = KeyFile.load(desk.program.home.state().resolve("people").resolve(user + "-key.json"));
        var offer = h.service().table().snapshot(clock.instant()).stream().filter(l -> l.offer().what().equals(UpkeepWork.WHAT)).findFirst().orElseThrow().offer();
        var request = org.wyrdsekai.hermod.TaskEnvelope.seal(org.wyrdsekai.hermod.Task.of(what, org.wyrdsekai.hermod.Offer.SERVICE, UpkeepWork.WHAT, java.util.Map.of(), 1),
            h.list().houseId(), desk.says(user, "me").path("person").asText(), key, h.key(), h.key().id(), offer.id(), clock.instant());
        var reply = h.service().door().answer(request);
        return reply.admitted() ? "taken" : reply.reason();
    }

    private boolean offered(String user) throws Exception { return desk.says(user, "status").path("machines").get(0).path("offers").toString().contains("\"what\":\"upkeep\""); }

    @Test
    void it_is_off_until_whoever_runs_the_machine_switches_it_on_and_takes_a_grant_that_names_it() throws Exception {
        assertThat(offered("sam")).isFalse();
        assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "update")).hasMessage("desk was not told to do that for itself. At a computer: hermod upkeep desk");
        assertThatThrownBy(() -> desk.says("kid", "share-upkeep", "pin", "1111")).hasMessage("only somebody who manages what this machine lends can say that");
        assertThat(desk.says("root", "share-upkeep").path("text").asText()).startsWith("this machine brings itself up to date and starts again when the house asks");
        assertThat(offered("sam")).isTrue();
        assertThat(helped).as("switching it on asks the helper for nothing").isEmpty();

        // Kim has the machine's hand, every service of the machine besides, and then everything: none of them was meant to say this, and none does.
        assertThatThrownBy(() -> desk.says("kid", "upkeep", "machine", "desk", "what", "update")).hasMessage("you may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/hand");
        assertThatThrownBy(() -> desk.says("kid", "upkeep", "machine", "desk", "what", "restart")).hasMessage("you may not ask that of desk");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/services");
        var named = "that takes a grant of its own, which names it: hermod allow <who> desk/upkeep";
        assertThatThrownBy(() -> desk.says("kid", "upkeep", "machine", "desk", "what", "restart")).hasMessage(named);
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "everything");
        assertThatThrownBy(() -> desk.says("kid", "upkeep", "machine", "desk", "what", "restart")).hasMessage(named);
        assertThatThrownBy(() -> desk.says("kid", "upkeep", "machine", "desk", "what", "update")).hasMessage(named);
        assertThat(helped).isEmpty();
        // That was this machine's own command, which does not even ask. The door says the same to a request that reaches it some other way,
        // signed by Kim's key and well formed: the door is what decides.
        clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
        assertThat(atTheDoor("kid", UpkeepWork.RESTART)).isEqualTo("this takes a grant of its own, which names it");
        assertThat(atTheDoor("kid", UpkeepWork.UPDATE)).isEqualTo("this takes a grant of its own, which names it");
        assertThat(helped).isEmpty();
        assertThat(desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/upkeep").get(0)).startsWith("Kim may have desk bring itself up to date and start again, until ");
        assertThat(desk.says("kid", "upkeep", "machine", "desk", "what", "update").path("text").asText()).startsWith("begun");
        done();
        assertThat(helped).containsExactly("news", "upgrade curl tzdata");

        // Whoever runs the machine needs no grant for it. And every request is in the door's record, under who asked.
        helped.clear();
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(helped).containsExactly("news", "upgrade curl tzdata");
        var kim = desk.says("kid", "me").path("person").asText();
        assertThat(desk.program.house().ledger().totals(desk.program.house().list().today(clock.instant())).stream().filter(t -> t.personId().equals(kim) && t.kind().equals("service")).mapToLong(FileLedger.Total::requests).sum())
            .as("what Kim asked of the machine is written down at its door").isGreaterThanOrEqualTo(1);

        // Switched off again, there is nothing to ask, whatever was given.
        assertThat(desk.says("root", "share-upkeep", "not", "").path("text").asText()).isEqualTo("this machine does not bring itself up to date or start again for the house any more");
        assertThat(offered("sam")).isFalse();
        assertThatThrownBy(() -> desk.says("kid", "upkeep", "machine", "desk", "what", "update")).hasMessage("desk was not told to do that for itself. At a computer: hermod upkeep desk");
    }

    @Test
    void what_a_machine_says_of_a_request_just_begun_is_of_that_one_and_it_does_one_thing_at_a_time() throws Exception {
        desk.says("root", "share-upkeep");
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(desk.program.upkeepNow.last()).contains("2 were brought up to date");

        // The archives are slow this time. Whoever asks and looks at once is told where this request is, not how the last one went.
        slow = new java.util.concurrent.CountDownLatch(1);
        try {
            assertThat(desk.says("sam", "upkeep", "machine", "desk", "what", "update").path("text").asText()).startsWith("begun");
            assertThat(desk.program.upkeepNow.last()).contains("it asks for news").doesNotContain("brought up to date");
            assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "restart")).hasMessageContaining("it is being brought up to date just now");
            assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "update")).hasMessageContaining("it is being brought up to date just now");
            // Also when the service has read its settings anew meanwhile: what runs is not forgotten by that.
            desk.says("root", "share-upkeep");
            clock.pass(Duration.ofMinutes(1)); // a door takes nothing in its first half minute
            assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "restart")).hasMessageContaining("it is being brought up to date just now");
        } finally {
            slow.countDown();
        }
        done();
        assertThat(helped).as("the second request was done once, and what was refused was not done at all").containsExactly("news", "upgrade curl tzdata", "news", "upgrade curl tzdata");
        assertThat(desk.program.upkeepNow.last()).contains("2 were brought up to date");
    }

    @Test
    void the_kernel_the_drivers_and_their_like_are_left_out_unless_whoever_asks_says_all_and_so_is_what_would_bring_them() throws Exception {
        desk.says("root", "share-upkeep");
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(helped).as("not the kernel and not the driver; and not libcurl4, which would bring the kernel with it").containsExactly("news", "upgrade curl tzdata");
        assertThat(desk.program.upkeepNow.last()).contains("2 were brought up to date").contains("left out, because somebody should be there for them: 2");

        helped.clear();
        desk.says("sam", "upkeep", "machine", "desk", "what", "update", "all", "yes");
        done();
        assertThat(helped).containsExactly("news", "upgrade curl libcurl4 tzdata linux-image-generic nvidia-driver-570");

        // Nothing waits: nothing is handed to the helper but the question for news.
        helped.clear();
        waits = List.of();
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(helped).containsExactly("news");
        assertThat(desk.program.upkeepNow.last()).contains("nothing else waits");
        // What became of it is said with the machine's updates, to whoever looks.
        assertThat(desk.says("sam", "updates").path("machines").get(0).path("says").asText()).contains("asked by the house just now: nothing else waits");

        // The helper is handed names and three words, and nothing else, whatever the archives call a package.
        helped.clear();
        waits = List.of("curl", "evil; rm -rf /", "$(reboot)", "-o", "Dpkg::Options", "UPPER", "a b");
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(helped).containsExactly("news", "upgrade curl");
        assertThat(helped).allMatch(l -> l.matches("news|restart|upgrade( [a-z0-9][a-z0-9.+-]+)+"));

        // What the helper will not do is said, and not passed over.
        helperSays = "no: the archives could not be asked";
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(desk.program.upkeepNow.last()).contains("it failed: the archives could not be asked");
    }

    @Test
    void only_what_is_on_the_machine_is_named_what_it_needs_comes_with_it_and_nothing_is_taken_away() throws Exception {
        desk.says("root", "share-upkeep");
        // 'curl' needs a library that is not there yet. 'perf-tools' would bring a kernel that is not there yet. 'libshift2' could only be newer if another were taken away.
        waits = List.of("curl", "perf-tools", "libshift2", "tzdata");
        comesNew = List.of("libnew1", "linux-image-6.9.0-1-generic");
        with = java.util.Map.of("curl", "Inst libnew1 (1.0 archive [amd64])", "perf-tools", "Inst linux-image-6.9.0-1-generic (6.9.0-1.1 archive [amd64])", "libshift2", "Remv libshift1 [1.0]");
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(helped).as("what is not there yet is never named; what would bring a kernel is left, and so is what would take something away").containsExactly("news", "upgrade curl tzdata");
        assertThat(desk.program.upkeepNow.last()).contains("2 were brought up to date");

        helped.clear();
        desk.says("sam", "upkeep", "machine", "desk", "what", "update", "all", "yes");
        done();
        assertThat(helped).as("with all, the kernel may come; still nothing is taken away, and still nothing is named that is not there").containsExactly("news", "upgrade curl perf-tools tzdata");

        // Everything is said in one way, and nothing else is read as it.
        helped.clear();
        var how = "all is said as all: yes, with update, or not at all";
        assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "update", "all", "no")).hasMessage(how);
        assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "restart", "all", "yes")).hasMessage(how);
        assertThat(helped).isEmpty();

        // A machine that was left alone for long: the names go to the helper some at a time, and all of them go.
        waits = java.util.stream.IntStream.range(0, 450).mapToObj(i -> "pkg" + i).toList();
        comesNew = List.of();
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        done();
        assertThat(helped.stream().skip(1).map(l -> l.split(" ").length - 1)).containsExactly(200, 200, 50);
        assertThat(helped).allMatch(l -> l.length() <= 60_000);
        assertThat(desk.program.upkeepNow.last()).contains("450 were brought up to date");
    }

    @Test
    void what_somebody_said_is_theirs_stays_theirs_and_what_a_program_asked_is_looked_at_again_before_anything_is_ended() throws Exception {
        desk.says("root", "share-upkeep");
        desk.change("sam", "2468", "allow", "who", "keeper", "what", "upkeep");
        quiet();
        soon("the card is free", () -> desk.cardOf("sam", "desk").equals("free"));
        // A program asks for everything while the machine is nobody's. The archives are slow, and meanwhile somebody says that it is theirs.
        slow = new java.util.concurrent.CountDownLatch(1);
        try {
            assertThat(desk.says("keeper", "update", "machine", "desk", "all", "yes").path("text").asText()).startsWith("begun");
            desk.says("sam", "mine", "machine", "desk", "minutes", "30");
        } finally {
            slow.countDown();
        }
        done();
        slow = null;
        assertThat(helped).as("the news was asked for, and then nothing was changed").containsExactly("news");
        assertThat(desk.program.upkeepNow.last()).contains("nothing was done: " + BUSY);
        assertThat(desk.program.house().cards().mine()).as("and it is still theirs").isNotEmpty();

        // A person asks for everything. The cards are kept back while the drivers change; and what somebody said is theirs is theirs afterwards.
        helped.clear();
        desk.says("sam", "upkeep", "machine", "desk", "what", "update", "all", "yes");
        done();
        assertThat(helped).hasSize(2);
        assertThat(desk.program.house().cards().mine()).as("bringing the machine up to date did not take it from them").isNotEmpty();

        // The helper will not start the machine again: that is said, what was theirs is theirs, and the cards are not kept back for nothing.
        helped.clear();
        helperSays = "no: it is busy with what it was asked before";
        desk.says("sam", "upkeep", "machine", "desk", "what", "restart");
        done();
        assertThat(desk.program.upkeepNow.last()).contains("it could not be started again: it is busy with what it was asked before");
        assertThat(desk.program.house().cards().mine()).isNotEmpty();
        desk.says("sam", "mine", "machine", "desk", "release", "");
        quiet();
        soon("with nobody saying mine, the card is lent again", () -> desk.cardOf("sam", "desk").equals("free"));
    }

    @Test
    void a_room_that_runs_is_somebodys_work_too_and_a_program_does_not_end_it() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(PretendIncus.can());
        try (var pretend = new PretendIncus(dir.resolve("incus"))) {
            desk.says("sam", "share-rooms", "up-to", "2", "cpus", "2", "memory", "2048", "disk", "4", "at", "10.0.0.5", "first", "22800", "net", "10.77.80.1", "pin", "2468");
            desk.says("root", "share-upkeep");
            desk.change("sam", "2468", "allow", "who", "keeper", "what", "upkeep");
            quiet(); // more than the half minute in which a door takes nothing; and what the machine last said of itself is still fresh
            soon("the card is free", () -> desk.cardOf("sam", "desk").equals("free"));
            assertThat(desk.says("sam", "room", "machine", "desk", "key", KEY + " sam@laptop", "pin", "2468").path("machines").get(0).path("runs").asBoolean()).isTrue();
            assertThatThrownBy(() -> desk.says("keeper", "restart", "machine", "desk")).hasMessage(BUSY);
            assertThatThrownBy(() -> desk.says("keeper", "update", "machine", "desk", "all", "yes")).hasMessage(BUSY);
            assertThat(helped).isEmpty();
            desk.says("sam", "room", "machine", "desk", "close", "");
            assertThat(desk.says("keeper", "restart", "machine", "desk").path("text").asText()).as("with the room stopped, nothing of anybody's would be ended").startsWith("begun");
            done();
            assertThat(helped).containsExactly("restart");
        }
    }

    @Test
    void a_device_that_is_lent_is_somebodys_too_and_a_program_does_not_cut_it_off() throws Exception {
        try (var way = new PretendWay()) {
            desk.program.carriers.put("usb", new PretendCarrier());
            desk.program.pipes = way.pipes();
            desk.says("sam", "share-device", "name", "reader", "sort", "usb", "which", "1d6b:0002", "at", "10.0.0.5", "port", "22900", "pin", "2468");
            desk.says("root", "share-upkeep");
            desk.change("sam", "2468", "allow", "who", "keeper", "what", "upkeep");
            desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/reader");
            quiet();
            soon("the card is free", () -> desk.cardOf("sam", "desk").equals("free"));
            assertThat(desk.says("kid", "use", "name", "reader", "pin", "1111").path("borrowed").asBoolean()).isTrue();
            assertThatThrownBy(() -> desk.says("keeper", "restart", "machine", "desk")).hasMessage(BUSY);
            assertThatThrownBy(() -> desk.says("keeper", "update", "machine", "desk", "all", "yes")).hasMessage(BUSY);
            assertThat(helped).isEmpty();
            desk.says("kid", "use", "name", "reader", "stop", "yes");
            assertThat(desk.says("keeper", "restart", "machine", "desk").path("text").asText()).as("given back, nothing of anybody's would be ended").startsWith("begun");
            done();
            assertThat(helped).containsExactly("restart");
        }
    }

    @Test
    void a_card_that_works_is_somebodys_work_though_nobody_said_a_word() throws Exception {
        desk.says("root", "share-upkeep");
        desk.change("sam", "2468", "allow", "who", "keeper", "what", "upkeep");
        quiet();
        soon("the card is free", () -> desk.cardOf("sam", "desk").equals("free"));
        // Somebody at the machine has the card at work, and has told the house nothing.
        desk.computing = "blender 30000";
        for (int i = 0; i < 6; i++) { clock.pass(Duration.ofSeconds(5)); desk.program.house().cards().look(); }
        soon("the card is in use", () -> !desk.cardOf("sam", "desk").equals("free"));
        assertThat(desk.program.house().cards().mine()).as("nobody said that it is theirs").isEmpty();
        assertThatThrownBy(() -> desk.says("keeper", "restart", "machine", "desk")).hasMessage(BUSY);
        assertThatThrownBy(() -> desk.says("keeper", "update", "machine", "desk", "all", "yes")).hasMessage(BUSY);
        assertThat(helped).isEmpty();
        // A person may: it is theirs to say.
        assertThat(desk.says("sam", "upkeep", "machine", "desk", "what", "restart").path("text").asText()).startsWith("begun");
        done();
        assertThat(helped).containsExactly("restart");
    }

    @Test
    void a_machine_that_was_told_to_start_again_and_did_not_go_down_says_so_and_lends_its_cards_again() throws Exception {
        desk.says("root", "share-upkeep");
        quiet();
        soon("the card is free", () -> desk.cardOf("sam", "desk").equals("free"));
        // The helper says ok, and the machine stays up all the same: here, because nothing is really started again.
        assertThat(desk.says("sam", "upkeep", "machine", "desk", "what", "restart").path("text").asText()).startsWith("begun");
        done();
        assertThat(helped).containsExactly("restart");
        assertThat(desk.program.upkeepNow.last()).contains("it was told to start again, and did not go down");
        quiet(); // a card that was kept back is lent again when it has been quiet for a minute
        assertThat(desk.cardOf("sam", "desk")).as("its cards are not kept back for a restart that did not come").isEqualTo("free");
        assertThat(desk.program.house().cards().idle()).isTrue();
    }

    @Test
    void a_program_is_refused_where_it_would_end_somebodys_work_and_a_person_is_not() throws Exception {
        desk.says("root", "share-upkeep");
        desk.change("sam", "2468", "allow", "who", "keeper", "what", "upkeep");
        assertThat(desk.can("keeper")).anyMatch(l -> l.contains("may have any machine of the house that was told to bring itself up to date and start again"));
        quiet();
        // Nothing runs, and nobody said mine: a program may start it again, and bring all of it up to date.
        soon("the card is free", () -> desk.cardOf("sam", "desk").equals("free"));
        assertThat(desk.says("keeper", "restart", "machine", "desk").path("text").asText()).startsWith("begun");
        done();
        assertThat(helped).containsExactly("restart");
        assertThat(desk.program.upkeepNow.last()).contains("it was told to start again");

        // Somebody says that the machine is theirs now.
        helped.clear();
        desk.says("sam", "mine", "machine", "desk", "minutes", "30");
        assertThatThrownBy(() -> desk.says("keeper", "restart", "machine", "desk")).hasMessage(BUSY);
        assertThatThrownBy(() -> desk.says("keeper", "update", "machine", "desk", "all", "yes")).hasMessage(BUSY);
        assertThat(helped).isEmpty();
        // What ends nobody's work, a program may still do: the packages that are neither kernel nor driver.
        assertThat(desk.says("keeper", "update", "machine", "desk").path("text").asText()).startsWith("begun");
        done();
        assertThat(helped).containsExactly("news", "upgrade curl tzdata");
        // A person is not refused: it is theirs to say.
        helped.clear();
        assertThat(desk.says("sam", "upkeep", "machine", "desk", "what", "restart").path("text").asText()).startsWith("begun");
        done();
        assertThat(helped).containsExactly("restart");

        // One thing at a time.
        desk.program.upkeepHelper = (line, patience) -> { try { Thread.sleep(600); } catch (InterruptedException e) { throw new java.io.IOException(e); } return "ok"; };
        desk.says("root", "share-upkeep");
        desk.says("sam", "upkeep", "machine", "desk", "what", "update");
        assertThatThrownBy(() -> desk.says("sam", "upkeep", "machine", "desk", "what", "restart")).hasMessage("it is being brought up to date just now");
        done();

        // A program of somebody's, which only looks, asks and proposes, cannot ask for it at all.
        desk.change("sam", "2468", "program-add", "name", "helper");
        assertThatThrownBy(() -> desk.says("sam", "restart", "as", "helper", "machine", "desk")).hasMessage("a program can look, ask and propose");
    }

    /** The service's side of the way to the helper: one line there, one line back, and nothing that is not a name or one of three words. */
    @Test
    void the_service_hands_the_helper_one_line_of_names_and_reads_one_line_back() throws Exception {
        var socket = dir.resolve("helper.sock");
        var helper = UpkeepWork.bySocket(socket);
        assertThatThrownBy(() -> helper.ask("news", Duration.ofSeconds(5))).hasMessage("this machine was not told to do that for itself: hermod upkeep <machine>, at a computer");
        var heard = new CopyOnWriteArrayList<String>();
        var ended = new java.util.concurrent.atomic.AtomicInteger();
        try (var server = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
            server.bind(java.net.UnixDomainSocketAddress.of(socket));
            var answers = new Thread(() -> {
                try {
                    while (true) {
                        try (var c = server.accept()) {
                            var in = new java.io.BufferedReader(new java.io.InputStreamReader(java.nio.channels.Channels.newInputStream(c), java.nio.charset.StandardCharsets.UTF_8));
                            var line = in.readLine();
                            heard.add(line);
                            if (in.readLine() == null) ended.incrementAndGet(); // the helper reads until whoever asks says that this was all
                            if (line.equals("restart")) Thread.sleep(3000); // a helper that does not answer
                            c.write(java.nio.ByteBuffer.wrap((line.startsWith("upgrade") ? "no: curl is not installed here\nand more that is not read\n" : "ok\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                        }
                    }
                } catch (Exception closed) { /* the test is over */ }
            });
            answers.setDaemon(true);
            answers.start();
            assertThat(helper.ask("news", Duration.ofSeconds(5))).isEqualTo("ok");
            assertThat(helper.ask("upgrade curl libstdc++6 tzdata", Duration.ofSeconds(5))).as("one line, whatever else comes").isEqualTo("no: curl is not installed here");
            assertThat(heard).containsExactly("news", "upgrade curl libstdc++6 tzdata");
            assertThat(ended.get()).as("one line, and then it says that this was all: the helper does not wait for more").isEqualTo(2);
            // Nothing but names and the three words ever goes there, whoever made the line.
            for (var line : List.of("upgrade curl; reboot", "upgrade $(reboot)", "news\nrestart", "upgrade CURL", "upgrade ../x", "upgrade curl=1", "")) {
                assertThatThrownBy(() -> helper.ask(line, Duration.ofSeconds(5))).as("'%s'", line).hasMessage("that is not for the helper");
            }
            assertThat(heard).hasSize(2);
            // A helper that does not answer is not waited for longer than was said.
            long began = System.nanoTime();
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> helper.ask("restart", Duration.ofMillis(300)))).isInstanceOfAny(java.io.IOException.class).hasMessageContaining("did not answer in").hasMessageContaining("may still be at it");
            assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(2));
        }
    }
}
