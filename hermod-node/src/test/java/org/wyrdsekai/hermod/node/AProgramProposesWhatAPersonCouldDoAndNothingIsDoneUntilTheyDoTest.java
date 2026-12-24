package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.GroupName;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A program proposes whatever a person of the house could do: a change to the house's list, or something that is done at
 * a computer. It waits for whoever could do it, who reads it in the house's words and signs it or does it, as if they had
 * typed it. Until then nothing has changed, and what no person could do from where they are, no proposal does for them.
 */
class AProgramProposesWhatAPersonCouldDoAndNothingIsDoneUntilTheyDoTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private PretendPhone lees;

    @BeforeEach
    void aHouseWithAProgramOfItsOwnAndAnAdminWithAPhone() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        desk.makeHouse();
        desk.says("sam", "page", "at", "127.0.0.1:0", "pin", "2468");
        for (var who : List.of(List.of("kid", "Kim", "1111"), List.of("lee", "Lee", "3333"), List.of("robin", "Robin", "4444"))) {
            desk.says(who.get(0), "hello", "name", who.get(1), "pin", who.get(2));
            desk.change("sam", "2468", "let-in", "name", who.get(1));
        }
        desk.change("sam", Trial.PASSPHRASE, "group-add", "group", "admins", "person", "Lee");
        desk.change("sam", Trial.PASSPHRASE, "program-add", "name", "library", "house", "yes");
        desk.change("sam", "2468", "program-add", "name", "helper");
        clock.pass(Duration.ofMinutes(1));
        lees = new PretendPhone(desk, clock);
        var shown = desk.says("lee", "pair");
        lees.scan(shown.path("url").asText().replaceFirst(".*#", "").replaceFirst("\\..*", ""), "Lee's phone");
        var paired = desk.says("lee", "paired", "pairing", shown.path("pairing").asText());
        desk.says("lee", "sign", "plan", paired.path("plan").asText(), paired.path("needs").asText(), "3333");
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    private List<String> waiting(JsonNode proposals) {
        var all = new ArrayList<String>();
        proposals.path("proposals").forEach(p -> all.add(p.path("program").asText() + " " + p.path("change").asText() + (p.has("where") ? " (at a " + p.path("where").asText() + ")" : "") + ": " + p.path("says").asText().replaceFirst(", until .*", "")));
        return all;
    }

    private boolean inGroup(String user, String group) throws Exception {
        var list = desk.program.house().list();
        return list.isMember(desk.says(user, "me").path("person").asText(), new GroupName(list.houseId(), group), clock.instant());
    }

    @Test
    void a_place_in_a_group_is_proposed_and_signed_on_a_phone_by_somebody_who_may_give_it() throws Exception {
        desk.says("library", "propose", "change", "group-add", "group", "friends", "person", "Kim");
        assertThat(inGroup("kid", "friends")).as("nothing has changed by proposing").isFalse();
        // It waits for whoever could do it, in the house's words: the admins. Not for Kim, and not for anybody else.
        assertThat(waiting(desk.says("sam", "proposals"))).containsExactly("library group-add: Kim will be in friends");
        assertThat(waiting(lees.says("proposals"))).containsExactly("library group-add: Kim will be in friends");
        assertThat(waiting(desk.says("kid", "proposals"))).isEmpty();
        assertThat(waiting(desk.says("robin", "proposals"))).isEmpty();

        // Lee signs on the phone, as if Lee had typed it, and it is done with.
        var number = lees.says("proposals").path("proposals").get(0).path("number").asText();
        assertThat(lees.change("group-add", "group", "friends", "person", "Kim")).containsExactly("Kim will be in friends");
        lees.says("decline", "machine", "desk", "number", number);
        assertThat(inGroup("kid", "friends")).isTrue();
        assertThat(waiting(desk.says("sam", "proposals"))).isEmpty();
    }

    @Test
    void what_ends_something_and_what_puts_somebody_out_is_proposed_the_same_and_signed_at_the_keyboard() throws Exception {
        desk.change("sam", "2468", "allow", "who", "Robin", "what", "models", "tokens", "5000");
        var grant = desk.program.house().list().records(clock.instant()).stream().filter(r -> r.type().equals("grant")).reduce((a, b) -> b).orElseThrow().id().substring(0, 8);
        desk.says("library", "propose", "change", "stop", "id", grant);
        desk.says("library", "propose", "change", "put-out", "person", "Robin");
        desk.says("library", "propose", "change", "group-remove", "group", "admins", "person", "Lee");
        var waits = waiting(desk.says("sam", "proposals"));
        assertThat(waits).hasSize(3);
        assertThat(waits.get(0)).isEqualTo("library stop: this ends: Robin may use any model of the house, 5,000 tokens a day");
        assertThat(waits.get(1)).startsWith("library put-out: Robin, a person, will be out of the house");
        assertThat(waits.get(2)).isEqualTo("library group-remove: Lee will not be in admins any more");
        assertThat(desk.can("robin")).hasSize(1);

        // "hermod yes 1": the same as if sam had typed "hermod stop <id>", and then it is done with.
        var until = desk.can("robin").get(0).replaceFirst(".*, until ", "");
        assertThat(desk.change("sam", "2468", "proposal", "number", "1")).containsExactly("this ends: Robin may use any model of the house, 5,000 tokens a day, until " + until);
        assertThat(desk.can("robin")).isEmpty();
        assertThat(waiting(desk.says("sam", "proposals"))).hasSize(2);
        desk.change("sam", "2468", "proposal", "number", "2");
        assertThat(desk.program.house().list().person(desk.program.home.settings().people().get("robin"), clock.instant()).good()).isFalse();
        // What takes the passphrase of the house takes it for a proposal too.
        assertThatThrownBy(() -> desk.change("sam", "2468", "proposal", "number", "3")).hasMessage("that is not the passphrase");
        assertThat(inGroup("lee", "admins")).isTrue();
        desk.change("sam", Trial.PASSPHRASE, "proposal", "number", "3");
        assertThat(inGroup("lee", "admins")).isFalse();
        assertThat(waiting(desk.says("sam", "proposals"))).isEmpty();
    }

    @Test
    void what_is_done_at_a_computer_is_shown_on_a_phone_and_done_by_whoever_says_yes_at_a_computer() throws Exception {
        desk.says("library", "propose", "change", "update", "machine", "desk");
        desk.says("library", "propose", "change", "restart", "machine", "desk");
        desk.says("library", "propose", "change", "invite", "name", "Ana", "groups", "friends", "for", "7d");
        desk.says("library", "propose", "change", "renew", "within", "400d");
        var before = desk.program.house().list().records(clock.instant()).size();
        // Whoever manages what the machine lends, and for an invitation whoever may let people in: here, the admins.
        var onThePhone = waiting(lees.says("proposals"));
        assertThat(onThePhone).contains("library update (at a computer): bring desk up to date", "library restart (at a computer): start desk again", "library invite: invite Ana into friends, for 7 days");
        assertThat(waiting(desk.says("sam", "proposals"))).hasSize(4).anyMatch(l -> l.startsWith("library renew (at a computer): "));
        assertThat(waiting(desk.says("robin", "proposals"))).isEmpty();

        // From a phone none of the three that are done at a computer can be done, whoever proposed them.
        for (var no : List.of("update", "restart", "renew")) {
            assertThatThrownBy(() -> lees.says("plan", "change", no, "machine", "desk")).as(no).hasMessageContaining("that cannot be done from a phone");
        }
        // At a computer, saying yes signs nothing for these: the command does them, as whoever said yes, and it is told what.
        var update = desk.says("sam", "plan", "change", "proposal", "number", "1");
        assertThat(update.path("does").asText()).isEqualTo("update");
        assertThat(update.path("args").path("machine").asText()).isEqualTo("desk");
        assertThat(update.path("says").asText()).isEqualTo("bring desk up to date");
        assertThat(update.has("plan")).as("there is nothing to sign").isFalse();
        var invite = desk.says("sam", "plan", "change", "proposal", "number", "3");
        assertThat(invite.path("does").asText()).isEqualTo("invite");
        assertThat(invite.path("args").toString()).contains("\"name\":\"Ana\"", "\"groups\":\"friends\"", "\"for\":\"7d\"");
        assertThat(desk.program.house().list().records(clock.instant()).size()).as("nothing was signed, and nothing has changed").isEqualTo(before);
        // When it has been done, or was not wanted, it is put away.
        desk.says("sam", "decline", "number", "1");
        desk.says("lee", "decline", "number", "2");
        assertThatThrownBy(() -> desk.says("robin", "decline", "number", "3")).hasMessage("there is no proposal 3");
        assertThat(waiting(desk.says("sam", "proposals"))).hasSize(2);
        // What is renewed is planned at a computer like any renewal, with what it takes.
        assertThat(desk.says("sam", "plan", "change", "proposal", "number", "4").path("needs").asText()).isIn("passphrase", "pin");
    }

    @Test
    void what_no_person_could_plan_from_outside_a_machine_no_program_proposes_and_what_cannot_be_said_is_refused_at_once() throws Exception {
        for (var no : List.of("machine-in", "machine-out", "program-add", "let-in", "phone-remove", "proposal", "house-create")) {
            assertThatThrownBy(() -> desk.says("library", "propose", "change", no, "name", "x", "person", "Kim", "machine", "desk")).as(no)
                .hasMessage("a program can propose: allow, group-add, group-remove, invite, put-out, renew, restart, stop, update");
        }
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "stop", "id", "0123456789")).hasMessageContaining("say which by the digits");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "group-add", "group", "friends", "person", "Nobody")).hasMessageContaining("there is no person 'Nobody'");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "update", "machine", "tank")).hasMessageContaining("there is no machine 'tank'");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "invite", "name", "<b>Ana</b>")).hasMessage("that is no name for somebody");
        assertThatThrownBy(() -> desk.says("library", "propose", "who", "Kim", "what", "folder:0123456789abcdef")).hasMessageContaining("a folder is given by its owner");
        assertThat(waiting(desk.says("sam", "proposals"))).isEmpty();

        // A program of somebody's proposes to them, whatever it proposes; and to nobody else.
        desk.says("sam", "propose", "as", "helper", "change", "group-add", "group", "friends", "person", "Kim");
        assertThat(waiting(desk.says("sam", "proposals"))).containsExactly("helper group-add: Kim will be in friends");
        assertThat(waiting(desk.says("lee", "proposals"))).isEmpty();
        // What could be done when it was proposed and cannot be done any more says so, and is put away like any other.
        desk.change("sam", "2468", "put-out", "person", "Kim");
        assertThat(waiting(desk.says("sam", "proposals")).get(0)).startsWith("helper group-add: this cannot be done any more: ");
        desk.says("sam", "decline", "number", "1");

        // So many wait for an answer, and no more.
        for (int i = 0; i < 20; i++) desk.says("library", "propose", "change", "group-add", "group", "friends", "person", "Lee");
        assertThatThrownBy(() -> desk.says("library", "propose", "change", "group-add", "group", "friends", "person", "Lee")).hasMessageContaining("20 proposals of yours that nobody has answered");
    }
}
