package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program proposes, and a person decides. The program can ask what became of what it proposed: whether it still
 * waits, was signed, was done, or was put away. Its own proposals only, for the week that a proposal lasts, and not
 * by whom. What a machine does for itself when it is asked, a person can have done from their phone: such a proposal
 * is then done there, and not only at a computer.
 */
class AProgramSeesWhatBecameOfWhatItProposedTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private final List<String> helped = new CopyOnWriteArrayList<>();

    @BeforeEach
    void aHouseWithTwoProgramsOfItsOwn() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.program.upkeepSecond = 1;
        desk.program.upkeepHelper = (line, patience) -> { helped.add(line); return "ok"; };
        desk.program.pretends = command -> "Inst curl [1.0] (1.1 archive [amd64])\n";
        desk.makeHouse();
        int port;
        try (var free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); } // one port throughout: the page is opened anew when something is switched on at the machine
        desk.says("sam", "page", "at", "127.0.0.1:" + port, "pin", "2468");
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("robin", "Robin", "3333"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
        }
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "keeper", "house", "yes");
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes", "account", "books");
        clock.pass(Duration.ofMinutes(1));
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    private List<String> became(String program) throws Exception {
        var all = new ArrayList<String>();
        desk.says(program, "proposed").path("proposed").forEach(p -> all.add(p.path("number").asInt() + " " + p.path("change").asText() + ": " + p.path("became").asText()));
        return all;
    }

    private PretendPhone phoneOf(String user, String pin, String name) throws Exception {
        var phone = new PretendPhone(desk, clock);
        var shown = desk.says(user, "pair");
        phone.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), name);
        var p = desk.says(user, "paired", "pairing", shown.path("pairing").asText());
        desk.says(user, "sign", "plan", p.path("plan").asText(), p.path("needs").asText(), p.path("needs").asText().equals("pin") ? pin : Trial.PASSPHRASE);
        return phone;
    }

    private JsonNode proposalOf(JsonNode proposals, String change) {
        for (var p : proposals.path("proposals")) if (p.path("change").asText().equals(change)) return p;
        throw new AssertionError("no proposal to " + change + " among " + proposals);
    }

    @Test
    void it_waits_until_somebody_signs_it_or_does_it_or_puts_it_away_and_the_program_is_told_which() throws Exception {
        assertThat(became("keeper")).isEmpty();
        int first = desk.says("keeper", "propose", "change", "group-add", "group", "friends", "person", "Kim").path("number").asInt();
        int second = desk.says("keeper", "propose", "change", "group-add", "group", "friends", "person", "Robin").path("number").asInt();
        int third = desk.says("keeper", "propose", "change", "invite", "name", "Ana", "groups", "friends").path("number").asInt();
        desk.says("books", "propose", "change", "put-out", "person", "Robin");
        assertThat(became("keeper")).containsExactly(first + " group-add: waits", second + " group-add: waits", third + " invite: waits");
        assertThat(became("books")).as("each program is told of its own, and of no other's").hasSize(1).first().asString().endsWith("put-out: waits");

        // Signed by somebody who could; put away by them; and done, where nothing is signed for it.
        desk.change("sam", "2468", "proposal", "number", Integer.toString(first));
        desk.says("sam", "decline", "number", Integer.toString(second));
        desk.says("sam", "decline", "number", Integer.toString(third), "done", "yes");
        assertThat(became("keeper")).containsExactly(first + " group-add: signed", second + " group-add: put away", third + " invite: done");
        assertThat(desk.says("sam", "proposals").path("proposals")).as("what is done with waits for nobody any more").hasSize(1);
        assertThatThrownBy(() -> desk.says("sam", "decline", "number", Integer.toString(second))).hasMessage("there is no proposal " + second);
        // What it said is kept no longer than it waits: only that it was there, and what became of it.
        assertThat(Files.readString(desk.home.state().resolve("proposals.json"))).doesNotContain("Ana").contains("Robin"); // Robin's is the one that still waits
        // Those that are done with do not count against how many may wait.
        for (int i = 0; i < 20; i++) {
            int n = desk.says("keeper", "propose", "change", "put-out", "person", "Kim").path("number").asInt();
            desk.says("sam", "decline", "number", Integer.toString(n));
        }
        assertThat(desk.says("keeper", "propose", "change", "put-out", "person", "Kim").path("number").asInt()).isGreaterThan(third);

        // After its week a proposal is gone, with what became of it.
        clock.pass(Duration.ofDays(7).plusMinutes(1));
        assertThat(became("keeper")).isEmpty();
        // A program of somebody's is told of its own as well.
        desk.change("sam", "2468", "program-add", "name", "helper");
        desk.says("sam", "propose", "as", "helper", "who", "helper", "what", "models");
        assertThat(desk.says("sam", "proposed", "as", "helper").path("proposed").get(0).path("became").asText()).isEqualTo("waits");
    }

    @Test
    void what_a_machine_does_for_itself_is_done_from_a_phone_by_whoever_was_given_that_and_otherwise_at_a_computer() throws Exception {
        int update = desk.says("keeper", "propose", "change", "update", "machine", "desk").path("number").asInt();
        var phone = phoneOf("sam", "2468", "sam's phone");
        // The desk was not told to do it for itself: the phone shows the proposal, and says where it is done.
        assertThat(proposalOf(phone.says("proposals"), "update").path("where").asText()).isEqualTo("computer");
        assertThatThrownBy(() -> phone.says("update", "machine", "desk")).hasMessage("desk was not told to do that for itself. At a computer: hermod upkeep desk");

        desk.says("root", "share-upkeep");
        clock.pass(Duration.ofMinutes(1));
        var shown = proposalOf(phone.says("proposals"), "update");
        assertThat(shown.has("where")).as("now it can be done from here").isFalse();
        assertThat(shown.path("says").asText()).isEqualTo("bring desk up to date");
        // The phone asks the machine, through its door, as its person; and says that the proposal was done.
        phone.signed.clear();
        assertThat(phone.says("update", "machine", shown.path("args").path("machine").asText()).path("text").asText()).startsWith("begun");
        assertThat(phone.signed).as("the phone signed the request that its question became").anyMatch(s -> s.contains("hermod.update"));
        desk.program.upkeepNow.finished();
        assertThat(helped).containsExactly("news", "upgrade curl");
        phone.says("decline", "machine", "desk", "number", Integer.toString(update), "done", "yes");
        assertThat(became("keeper")).containsExactly(update + " update: done");

        // What changes the house's list, a phone plans and signs like anything else, and then says that it did.
        int grouped = desk.says("keeper", "propose", "change", "group-add", "group", "friends", "person", "Robin").path("number").asInt();
        var asks = proposalOf(phone.says("proposals"), "group-add");
        phone.sign(phone.says("plan", "change", "group-add", "group", asks.path("args").path("group").asText(), "person", asks.path("args").path("person").asText()));
        phone.says("decline", "machine", "desk", "number", Integer.toString(grouped), "signed", "yes");
        assertThat(became("keeper")).contains(grouped + " group-add: signed");

        // Kim was given nothing of the kind: the proposal is not put before her, and her phone can ask for neither.
        int restart = desk.says("keeper", "propose", "change", "restart", "machine", "desk").path("number").asInt();
        var kims = phoneOf("kid", "1111", "Kim's phone");
        assertThat(kims.says("proposals").path("proposals")).isEmpty();
        assertThatThrownBy(() -> kims.says("restart", "machine", "desk")).hasMessage("you may not ask that of desk");
        // Given it, she sees the proposal and has it done.
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "desk/upkeep");
        assertThat(proposalOf(kims.says("proposals"), "restart").path("says").asText()).isEqualTo("start desk again");
        helped.clear();
        assertThat(kims.says("restart", "machine", "desk").path("text").asText()).startsWith("begun");
        desk.program.upkeepNow.finished();
        assertThat(helped).containsExactly("restart");
        kims.says("decline", "machine", "desk", "number", Integer.toString(restart), "done", "yes");
        assertThat(became("keeper")).contains(restart + " restart: done");
    }
}
