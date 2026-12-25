package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Announcement;
import org.wyrdsekai.hermod.HouseList;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.RecordBody;
import org.wyrdsekai.hermod.RecordBody.Grant;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Target;
import org.wyrdsekai.hermod.Who;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a machine does that hears of a sort of device that it does not know, as one of an earlier version does with those
 * that came later: it believes the announcement and goes on, shows the thing by its name, borrows and gives none of it, and
 * keeps and passes on what was given of it elsewhere, also where that allows more than it knows. So the sorts can grow
 * without another version of the protocol. This was run against 0.3.0 itself, too, with {@code storage} for the sort.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ASortOfDeviceThatAMachineDoesNotKnowIsLeftAloneTest {

    private static final String SORT = "loom", WHAT = SORT + ":weaver";

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private final SigningKey tank = SigningKey.generate();
    private Trial desk;
    private SigningKey houseKey;
    private String kim;

    @BeforeEach
    void aDeskAndANewerMachine() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.program.addressPort = 0;
        houseKey = OwnerSecret.fromWords(desk.makeHouse()).houseKey();
        desk.says("kid", "hello", "name", "Kim", "pin", "1111");
        desk.change("sam", "2468", "let-in", "name", "Kim");
        kim = desk.says("kid", "me").path("person").asText();
        signed(new RecordBody.Machine(tank.publicKey(), "", "tank", houseKey.id(), true, true, true, Operations.OFFERS, List.of()));
        clock.pass(Duration.ofSeconds(40));
        var heard = desk.program.house().service().table().hear(Announcement.sign(houseKey.id(), tank, clock.instant(), List.of(), List.of(Offer.of(Offer.SERVICE, WHAT), Offer.of(Offer.SERVICE, "printer:paper")), false), clock.instant());
        assertThat(heard.believed()).as(heard.reason()).isTrue();
    }

    @AfterEach
    void stop() { if (desk != null) desk.close(); }

    private void signed(RecordBody body) {
        var list = desk.program.house().list();
        var added = list.add(list.next(body, houseKey, Duration.ofDays(100), clock.instant()), clock.instant());
        assertThat(added.outcome()).as(added.reason()).isNotEqualTo(HouseList.Outcome.REFUSED);
    }

    @Test
    void it_is_seen_and_what_is_beside_it_is_used_as_before() throws Exception {
        assertThat(desk.says("sam", "status").toString()).contains("tank", WHAT, "printer:paper");
        desk.change("sam", "2468", "allow", "who", "Kim", "what", "tank/paper");
        assertThat(desk.says("kid", "which-device", "sort", "printer").path("name").asText()).isEqualTo("paper");
    }

    @Test
    void it_is_neither_given_nor_borrowed_from_there() throws Exception {
        // It asks tank whether that is a camera there, which is announced to nobody; tank is no real machine here, and does not answer.
        assertThatThrownBy(() -> desk.change("sam", "2468", "allow", "who", "Kim", "what", "tank/weaver")).isInstanceOf(IllegalArgumentException.class);
        assertThat(desk.can("kid")).as("nothing was signed").noneMatch(l -> l.contains("weaver"));
        assertThatThrownBy(() -> desk.says("kid", "which-device", "sort", SORT)).hasMessageStartingWith("a device is one of ");
        assertThatThrownBy(() -> desk.says("kid", "use", "name", "weaver", "pin", "1111")).hasMessage("no machine of the house lends a device called 'weaver' now");
    }

    @Test
    void what_was_given_of_it_elsewhere_is_kept_and_read_out() throws Exception {
        // As another machine signs it, that knows the sort, and that it can be written to.
        signed(Grant.of(houseKey.id(), new Who.Person(kim, "Kim"), new Target.Offers(Offer.SERVICE, WHAT, tank.id(), ""), clock.instant(), Grant.USE, Grant.WRITE));
        assertThat(desk.can("kid")).anySatisfy(l -> assertThat(l).startsWith("Kim may use and write ").contains("weaver"));
        // A word that nobody here knows allows nothing more, and nothing less.
        signed(Grant.of(houseKey.id(), new Who.Person(kim, "Kim"), new Target.Offers(Offer.SERVICE, "printer:paper", tank.id(), ""), clock.instant(), Grant.USE, "weave"));
        assertThat(desk.says("kid", "which-device", "sort", "printer").path("name").asText()).isEqualTo("paper");
    }
}
