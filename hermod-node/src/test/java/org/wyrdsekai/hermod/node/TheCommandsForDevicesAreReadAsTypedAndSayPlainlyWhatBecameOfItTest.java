package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/** hermod use and hermod devices: what is typed, and what they say. */
class TheCommandsForDevicesAreReadAsTypedAndSayPlainlyWhatBecameOfItTest {

    private static TreeMap<String, String> read(String... typed) {
        var words = new ArrayList<String>();
        var options = new TreeMap<String, String>();
        Hermod.read(List.of(typed), words, options);
        options.put("", String.join(" ", words));
        return options;
    }

    @Test
    void stop_takes_no_value_after_use_and_still_says_which_folder_after_keep() {
        assertThat(read("use", "reader", "--stop", "--on", "tank")).containsEntry("stop", "yes").containsEntry("on", "tank").containsEntry("", "use reader");
        assertThat(read("use", "reader", "--on", "tank", "--stop")).containsEntry("stop", "yes");
        assertThat(read("keep", "--stop", "docs")).containsEntry("stop", "docs").containsEntry("", "keep");
    }

    @Test
    void the_help_has_them() {
        assertThat(Hermod.HELP).contains("hermod use <name> [--on tank] [--for 2h]").contains("hermod devices").contains("--stop gives it back").contains("hermod allow Kim tank/<its name>");
    }

    @Test
    void what_became_of_it_is_said_plainly() {
        var got = LocalSocket.JSON.createObjectNode().put("borrowed", true).put("name", "reader").put("machine", "tank").put("ends", "Monday 14:30");
        assertThat(Hermod.use(got)).isEqualTo("reader of tank is yours until Monday 14:30. Whoever is at tank can take it back before.\n  To give it back: hermod use reader --on tank --stop\n");
        var back = LocalSocket.JSON.createObjectNode().put("borrowed", false).put("name", "reader").put("machine", "tank").put("told", true);
        assertThat(Hermod.use(back)).isEqualTo("given back to tank\n");
        assertThat(Hermod.use(back.put("told", false))).isEqualTo("given back here; tank could not be told, and takes it back when its time is over\n");

        var none = LocalSocket.JSON.createObjectNode();
        none.putArray("lends");
        none.putArray("borrowed");
        assertThat(Hermod.devices(none)).isEqualTo("this machine lends no device\n");
        var some = LocalSocket.JSON.createObjectNode();
        some.putArray("lends").addObject().put("name", "tv").put("sort", "screen").put("state", "free");
        some.putArray("borrowed").addObject().put("name", "reader").put("sort", "usb").put("machine", "tank").put("until", "Monday 14:30");
        assertThat(Hermod.devices(some)).isEqualTo("tv, a screen: free\nborrowed: reader of tank until Monday 14:30; to give it back: hermod use reader --on tank --stop\n");
        assertThat(Hermod.devices(LocalSocket.JSON.createObjectNode().set("lends", LocalSocket.JSON.createArrayNode().add(LocalSocket.JSON.createObjectNode().put("name", "reader").put("sort", "usb").put("state", "free")))))
            .isEqualTo("reader, a usb device: free\n");
    }
}
