package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * At the machine that borrowed it, a loan is its person's: they see it and give it back. Root can end this end of
 * anybody's, and then the machine that lends is told, in that person's name, as for every end but the time's.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhatWasBorrowedIsSeenAndGivenBackOnlyByWhoeverBorrowedItTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void kimHasTheReader() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.allow("Kim", "desk/reader");
        d.use("kid", "1111");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void kim_sees_hers_and_lee_sees_none_and_cannot_give_it_back() throws Exception {
        var hers = d.desk.says("kid", "devices").path("borrowed");
        assertThat(hers).hasSize(1);
        assertThat(hers.get(0).path("name").asText()).isEqualTo("reader");
        assertThat(hers.get(0).path("machine").asText()).isEqualTo("desk");
        assertThat(hers.get(0).has("person")).isFalse();
        assertThat(d.desk.says("lee", "devices").path("borrowed")).isEmpty();
        assertThatThrownBy(() -> d.desk.says("lee", "use", "name", "reader", "stop", "yes")).hasMessage("you have not borrowed reader here");
        assertThatThrownBy(() -> d.desk.program.borrowed().stop(d.lee, d.machineId(), "usb:reader")).hasMessage("you have not borrowed reader here");
        assertThat(d.desk.program.borrowed().of(d.kim)).hasSize(1);
    }

    @Test
    void root_sees_everybodys_and_ends_this_end_of_one_and_the_machine_that_lends_is_told() throws Exception {
        var all = d.desk.says("root", "devices").path("borrowed");
        assertThat(all.get(0).path("person").asText()).isEqualTo("Kim");
        assertThat(d.desk.says("root", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).isTrue();
        assertThat(d.desk.program.borrowed().of(null)).isEmpty();
        assertThat(LendingDesk.empty(d.borrowing())).isTrue();
        assertThat(d.carrier.times("give up")).isEqualTo(1);
        assertThat(d.desk.program.devices().lent()).isEmpty();
        assertThatThrownBy(() -> d.desk.says("root", "use", "name", "reader")).hasMessage("root borrows nothing: ask as yourself, without sudo");
    }

    @Test
    void she_gives_it_back_also_when_this_machine_knows_nothing_of_it_any_more() throws Exception {
        // The answer was lost, and so was what this end said after it: the machine that lends has it as hers, and this one knows nothing of it.
        d.desk.says("kid", "use", "name", "reader", "stop", "yes");
        assertThatThrownBy(() -> d.desk.program.borrowed().use(d.kim, d.machineId(), "usb:reader", 60, q -> {
            if (q.containsKey("open")) d.desk.program.devices().asked("usb:reader", d.kim, d.machineId(), q);
            throw new java.io.IOException("the machine that lends went away while it worked");
        })).isInstanceOf(java.io.IOException.class);
        assertThat(d.desk.program.devices().lent()).containsKey("usb:reader");
        assertThat(d.desk.program.borrowed().of(d.kim)).isEmpty();
        assertThat(d.desk.says("kid", "use", "name", "reader", "stop", "yes").path("told").asBoolean()).isTrue();
        assertThat(d.desk.program.devices().lent()).isEmpty();
    }
}
