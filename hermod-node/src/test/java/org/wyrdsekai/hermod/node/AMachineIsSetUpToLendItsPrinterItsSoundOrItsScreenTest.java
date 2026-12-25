package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod lend tank printer queue_1 --as paper}, and the same for speakers and a screen: it looks first, says what
 * it brings and what lending such a thing means, and asks. For a printer root is told nothing but what to bring.
 */
class AMachineIsSetUpToLendItsPrinterItsSoundOrItsScreenTest {

    private static final String FIREWALL = "sudo -n sh /opt/hermod/firewall.sh devices 10.0.0.9 22900 22915";

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private String answer = "yes", system = "Linux";
    private String there = "helper=yes\ncarry=yes\nsocat=yes\nopenssl=yes\nlp=yes\npw-cat=yes\nmpv=yes\n";
    private String queues = "queue=queue_1\nqueue=Office\n";
    /** What the look finds once the machine was set up. */
    private String after;
    private IOException shareFails;

    private Install at() {
        return new Install((command, in) -> {
            ran.add(command);
            if (command.equals("uname -s")) return system + "\n";
            if (command.equals("sh -s")) {
                var script = new String(in, StandardCharsets.UTF_8);
                assertThat(script).contains("lpstat -p").contains("sed -n 's/^printer \\([^ ]*\\) .*/queue=\\1/p'").doesNotContain("sudo").doesNotContain("lp -d");
                boolean setUp = ran.stream().anyMatch(c -> c.contains("setup lend"));
                return "system=" + system + "\napt=yes\nsystemd=yes\n" + there + (setUp && after != null ? after : queues);
            }
            if (command.startsWith("sudo -n sh /opt/hermod/devices.sh ")) return "ok\n";
            if (command.equals(FIREWALL)) return "";
            if (command.contains("share-device")) { if (shareFails != null) throw shareFails; return "it is lent from now on"; }
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            var o = LocalSocket.JSON.createObjectNode();
            o.putArray("carriers").addObject().put("name", "tank").put("here", false).put("at", "10.0.0.9:4222").put("host", "tank");
            return o;
        }, q -> { said.add(q); return answer; }, said::add, Map.of());
    }

    private static Map<String, String> as(String name) { return new HashMap<>(Map.of("as", name)); }

    private static String helper(String words) { return "sudo -n sh /opt/hermod/devices.sh " + words + " 2>&1 || true"; }

    @Test
    void a_printer_is_offered_by_its_queue_and_root_is_told_no_name() throws Exception {
        at().lend("tank", "printer", "queue_1", as("paper"));
        assertThat(ran).containsExactly("uname -s", "sh -s", helper("setup lend printer"), "uname -s", FIREWALL,
            "sudo -n /usr/local/bin/hermod share-device --name paper --sort printer --which queue_1 --at 10.0.0.9");
        assertThat(said).noneMatch(l -> l.contains("as root")).contains("To let somebody use it: hermod allow <person> tank/paper. They use it with: hermod print <file> --to paper --on tank");
    }

    @Test
    void a_queue_that_is_not_there_is_refused_with_those_that_are_before_anything_is_changed() {
        assertThatThrownBy(() -> at().lend("tank", "printer", "Attic", as("paper"))).hasMessage("tank has no printer whose queue is called 'Attic'. Its queues are: queue_1, Office");
        for (var no : List.of("a b", "a;reboot", "", "$(reboot)")) assertThatThrownBy(() -> at().lend("tank", "printer", no, as("paper"))).as(no).hasMessage(PrinterCarrier.WHICH_QUEUE);
        queues = "";
        assertThatThrownBy(() -> at().lend("tank", "printer", "queue_1", as("paper"))).hasMessage("tank has no printer whose queue is called 'queue_1', and no other that can be lent");
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void where_nothing_there_can_say_which_queues_it_has_that_comes_first_and_goes_again_when_the_queue_is_not_there() throws Exception {
        there = there.replace("lp=yes\n", "");
        queues = "";
        after = "queue=queue_1\n";
        at().lend("tank", "printer", "queue_1", as("paper"));
        assertThat(said).contains("  cups-client from its own package archive.");
        assertThat(ran).anyMatch(c -> c.contains("share-device"));
        ran.clear();
        after = "queue=Office\n";
        assertThatThrownBy(() -> at().lend("tank", "printer", "queue_1", as("paper"))).hasMessage("tank has no printer whose queue is called 'queue_1'. Its queues are: Office");
        assertThat(ran).contains(helper("remove")).noneMatch(c -> c.contains("share-device") || c.contains("firewall"));
    }

    @Test
    void speakers_and_a_screen_are_named_to_root_after_it_was_said_whose_session_they_are_in() throws Exception {
        at().lend("tank", "speakers", "", as("sound"));
        assertThat(ran).containsExactly("uname -s", "sh -s", helper("setup lend speakers"), helper("add sound speakers"), "uname -s", FIREWALL,
            "sudo -n /usr/local/bin/hermod share-device --name sound --sort speakers --at 10.0.0.9");
        assertThat(said).anyMatch(l -> l.contains("in the session of whoever is logged in there")).anyMatch(l -> l.contains("ends it with 'hermod mine'"));
        assertThat(said.indexOf("Go on? (yes) ")).isGreaterThan(said.stream().filter(l -> l.contains("plays sound on tank")).map(said::indexOf).findFirst().orElseThrow());
        ran.clear();
        said.clear();
        there = there.replace("mpv=yes\n", "");
        at().lend("tank", "screen", "", as("tv"));
        assertThat(ran).contains(helper("setup lend screen"), helper("add tv screen"), "sudo -n /usr/local/bin/hermod share-device --name tv --sort screen --at 10.0.0.9");
        assertThat(said).contains("  mpv from its own package archive.").anyMatch(l -> l.contains("the screen neither goes dark nor locks itself")).anyMatch(l -> l.contains("A screen that sleeps is woken for it, and sleeps again when the picture is over.")).anyMatch(l -> l.contains("Escape or q there ends what is shown")).anyMatch(l -> l.contains("whom you would let play a video file of theirs on tank"))
            .contains("To let somebody use it: hermod allow <person> tank/tv. They use it with: hermod show <file> --to tv --on tank");
    }

    @Test
    void left_as_it_was_when_the_answer_is_not_yes_and_forgotten_by_root_when_the_service_does_not_lend_it() throws Exception {
        answer = "no";
        for (var s : List.of("speakers", "screen")) at().lend("tank", s, "", as("tv"));
        at().lend("tank", "printer", "queue_1", as("paper"));
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
        answer = "yes";
        shareFails = new IOException("this machine lends 16 devices already, and that is the most");
        assertThatThrownBy(() -> at().lend("tank", "screen", "", as("tv"))).hasMessage(shareFails.getMessage());
        assertThat(ran).contains(helper("drop tv"));
    }

    @Test
    void another_system_and_an_older_hermod_are_told_so() {
        there = there.replace("carry=yes\n", "");
        assertThatThrownBy(() -> at().lend("tank", "speakers", "", as("sound"))).hasMessage("the hermod on tank is older than this one and cannot lend or borrow devices: hermod install tank first");
        system = "FreeBSD";
        assertThatThrownBy(() -> at().lend("tank", "screen", "", as("tv"))).hasMessage(Install.LINUX_ONLY);
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void a_name_that_root_knew_for_something_else_is_forgotten_there_when_it_becomes_a_printers() throws Exception {
        at().lend("tank", "printer", "queue_1", as("box"));
        assertThat(ran).as("where root lends nothing, it is told nothing").noneMatch(c -> c.contains("drop"));
        ran.clear();
        there += "lends=yes\nby-root=yes\n";
        at().lend("tank", "printer", "queue_1", as("box"));
        assertThat(ran).containsSubsequence(helper("setup lend printer"), helper("drop box"), "sudo -n /usr/local/bin/hermod share-device --name box --sort printer --which queue_1 --at 10.0.0.9");
    }
}
