package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Whoever sends something to a printer, to speakers or to a screen says which only where they may use more than one of that sort. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhichPrinterIsMeantNeedsNoSayingWhereThereIsOneTest {

    @TempDir Path dir;
    private LendingDesk d;

    @BeforeEach
    void twoPrintersAndAScreen() throws Exception {
        d = new LendingDesk(dir.resolve("desk"));
        d.share("paper", "printer", "22901");
        d.share("labels", "printer", "22902");
        d.share("tv", "screen", "22903");
        d.allow("Kim", "desk/paper");
        d.allow("Kim", "desk/reader");
    }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    @Test
    void the_only_one_that_they_may_use_and_else_the_one_that_they_name() throws Exception {
        var one = d.desk.says("kid", "which-device", "sort", "printer");
        assertThat(one.path("name").asText()).isEqualTo("paper");
        assertThat(one.path("machine").asText()).isEqualTo("desk");
        assertThat(one.path("pin").asBoolean()).isTrue();
        d.allow("Kim", "desk/labels");
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "printer")).hasMessageStartingWith("you may use more than one; say which: ").hasMessageContaining("--to paper --on desk").hasMessageContaining("--to labels --on desk");
        assertThat(d.desk.says("kid", "which-device", "sort", "printer", "name", "labels").path("name").asText()).isEqualTo("labels");
    }

    @Test
    void one_that_they_may_not_use_is_not_offered_and_one_of_another_sort_is_said_to_be_that() {
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "screen")).hasMessage("no machine of the house lends a screen that you may use now");
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "printer", "name", "labels", "machine", "desk")).hasMessage("desk lends no printer called 'labels' that you may use now");
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "printer", "name", "reader")).hasMessage("reader of desk is a usb device, and this is for a printer");
        assertThatThrownBy(() -> d.desk.says("kid", "which-device", "sort", "fridge")).hasMessageStartingWith("a device is one of");
    }
}
