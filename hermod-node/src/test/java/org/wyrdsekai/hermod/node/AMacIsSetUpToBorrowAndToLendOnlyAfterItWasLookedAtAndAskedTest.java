package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod borrows desk} and {@code hermod lend tv screen --as bigscreen} where that machine is a Mac: it looks and
 * changes nothing, says what Homebrew will bring and as whom, what the firewall does, and what lending means, and asks.
 */
class AMacIsSetUpToBorrowAndToLendOnlyAfterItWasLookedAtAndAskedTest {

    private static final String SHARE = "sudo -n /opt/hermod/bin/hermod share-device";

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private String answer = "yes";
    private String there = "helper=yes\nhomebrew=kid\nhas=ffmpeg\nfirewall=0\n";
    private final Map<String, String> helper = new HashMap<>();
    private IOException shareFails;

    private Install at() {
        return new Install((command, in) -> {
            ran.add(command);
            if (command.equals("uname -s")) return "Darwin\n";
            if (command.equals("sh -s")) { assertThat(new String(in, StandardCharsets.UTF_8)).isEqualTo(MacDevices.LOOK); return there; }
            if (command.startsWith(helper(""))) return helper.getOrDefault(command.substring(helper("").length()).replace(" 2>&1 || true", ""), "ok\n");
            if (command.startsWith(SHARE)) { if (shareFails != null) throw shareFails; return "it is lent from now on"; }
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            var o = LocalSocket.JSON.createObjectNode();
            o.putArray("carriers");
            return o;
        }, q -> { said.add(q); return answer; }, said::add, Map.of());
    }

    private static String helper(String words) { return "sudo -n /usr/bin/perl /opt/hermod/devices-mac.pl " + words + (words.isEmpty() ? "" : " 2>&1 || true"); }

    private static Map<String, String> as(String name) { return new HashMap<>(Map.of("as", name, "at", "10.0.0.7")); }

    private int asked() { return said.indexOf("Go on? (yes) "); }

    private int says(String words) {
        for (int i = 0; i < said.size(); i++) if (said.get(i).contains(words)) return i;
        throw new AssertionError("nothing says '" + words + "': " + String.join("\n", said));
    }

    @Test
    void borrowing_says_what_homebrew_brings_and_as_whom_before_a_yes() throws Exception {
        helper.put("setup borrow", "ok: what borrowing needs is there; brought by Homebrew, as kid: mpv socat; and made newer by it, because these need it: xz; and these names lead to another package now: bin/python3 (python@3.13, now python@3.15)\n");
        at().borrows("desk", new HashMap<>());
        assertThat(ran).containsExactly("uname -s", "sh -s", helper("setup borrow"));
        for (var before : List.of("socat and mpv, with what they need in turn", "Homebrew installs them, as kid", "is made newer; and a name such as python3 can lead", "can exchange them", "Not a USB device as such", "nobody at desk but the account that borrowed something reaches it", "'hermod borrows desk --not --remove' takes it away")) {
            assertThat(says(before)).as(before).isLessThan(asked());
        }
        assertThat(says("brought by Homebrew, as kid: mpv socat")).isGreaterThan(asked());
        assertThat(says("and these names lead to another package now: bin/python3")).isGreaterThan(asked());
        assertThat(says("and made newer by it, because these need it: xz")).isGreaterThan(asked());
    }

    @Test
    void lending_says_what_it_means_for_whoever_is_at_the_mac_before_a_yes() throws Exception {
        at().lend("tv", "screen", "", as("bigscreen"));
        assertThat(ran).containsExactly("uname -s", "sh -s", helper("setup lend screen"), helper("add bigscreen screen"), SHARE + " --name bigscreen --sort screen --at 10.0.0.7");
        for (var before : List.of("The system starts it as root when the service asks it", "in the session of whoever is logged in at tv", "Escape or q there ends what is shown", "over a locked screen nothing can be shown", "the screen neither goes dark nor locks itself", "A screen that sleeps is woken for it",
            "whom you would let play a video file of theirs on tv", "The firewall of tv is off")) assertThat(says(before)).as(before).isLessThan(asked());
        assertThat(said).contains("To let somebody use it: hermod allow <person> tv/bigscreen. They use it with: hermod show <file> --to bigscreen --on tv");
        said.clear();
        there = there.replace("firewall=0", "firewall=1");
        at().lend("tv", "speakers", "", as("sound"));
        assertThat(says("it is told to let in what comes to socat")).isLessThan(asked());
        assertThat(says("as loud as they send it")).isLessThan(asked());
    }

    @Test
    void without_a_yes_nothing_is_done_as_root() throws Exception {
        for (var no : List.of("no", "", "y")) {
            answer = no;
            at().borrows("desk", new HashMap<>());
            at().lend("tv", "speakers", "", as("sound"));
            at().borrows("desk", new HashMap<>(Map.of("not", "", "remove", "")));
            at().lendNoMore("tv", "", new HashMap<>());
        }
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void what_a_mac_does_not_do_is_refused_before_it_is_looked_at_further() {
        for (var sort : List.of("usb", "printer", "storage", "scanner")) {
            assertThatThrownBy(() -> at().lend("tv", sort, "x", new HashMap<>(Map.of("as", "it", "whose", "Kim", "at", "10.0.0.7")))).as(sort).hasMessage(OnAMac.LENDS_ONLY);
        }
        assertThatThrownBy(() -> at().borrows("desk", new HashMap<>(Map.of("whatever-it-is", "")))).hasMessageContaining("a Mac borrows none as such");
        assertThat(ran).allMatch("uname -s"::equals);
        there = there.replace("homebrew=kid\n", "");
        assertThatThrownBy(() -> at().borrows("desk", new HashMap<>())).hasMessage("desk has no Homebrew, with which what this needs comes to a Mac. Hermod does not install it: https://brew.sh says how. Then say this once more");
        there = "firewall=0\n";
        assertThatThrownBy(() -> at().borrows("desk", new HashMap<>())).hasMessage("the hermod on desk is older than this one and cannot lend or borrow devices: hermod install desk first");
        there = "helper=yes\nhomebrew=kid\nfirewall=2\n";
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("tv"))).hasMessageContaining("Block all incoming connections");
        there = "helper=yes\nhomebrew=kid\nfirewall=1\nblocked=yes\n";
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("tv"))).hasMessageContaining("somebody has told the firewall of tv to keep out what comes to socat");
        there = "helper=yes\nhomebrew=kid\nfirewall=\n";
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("tv"))).hasMessageEndingWith("it answered nothing");
        there = "helper=yes\nhomebrew=kid\nfirewall=words\n";
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("tv"))).hasMessageEndingWith("in words that this version of Hermod does not know");
        assertThatThrownBy(() -> at().lend("tv", "screen", "", new HashMap<>(Map.of("as", "tv")))).hasMessageContaining("--at 10.0.0.2");
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void where_it_is_refused_in_the_middle_what_was_made_goes_unless_it_was_there_before() throws Exception {
        helper.put("add bigscreen screen", "hermod: this machine lends its screen already, under the name tv; stop that first\n");
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("bigscreen"))).hasMessageContaining("under the name tv");
        assertThat(ran).contains(helper("remove"));
        ran.clear();
        there += "before=yes\n";
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("bigscreen"))).hasMessageContaining("under the name tv");
        assertThat(ran).doesNotContain(helper("remove"));
        helper.clear();
        shareFails = new IOException("this machine lends 16 devices already, and that is the most");
        assertThatThrownBy(() -> at().lend("tv", "screen", "", as("bigscreen"))).hasMessage(shareFails.getMessage());
        assertThat(ran).contains(helper("drop bigscreen"));
    }

    @Test
    void it_is_taken_away_with_the_same_words_as_on_linux() throws Exception {
        at().lendNoMore("tv", "bigscreen", new HashMap<>());
        assertThat(ran).containsExactly("uname -s", SHARE + " --name bigscreen --not", helper("drop bigscreen"));
        ran.clear();
        helper.put("remove", "hermod: what Homebrew brought for this stays: Refusing to uninstall it\nok: nothing of it is left here\n");
        at().lendNoMore("tv", "", new HashMap<>());
        assertThat(ran).containsExactly("uname -s", SHARE + " --not --all", helper("remove"));
        assertThat(said).contains("what Homebrew brought for this stays: Refusing to uninstall it", "what was put there for devices is gone, but for that");
        helper.put("remove", "sh: perl: not found\n");
        assertThatThrownBy(() -> at().borrows("desk", new HashMap<>(Map.of("not", "", "remove", "")))).hasMessageStartingWith("that did not go through");
    }

    @Test
    void what_it_needs_goes_along_when_hermod_is_installed() throws Exception {
        assertThat(Install.PARTS).contains("devices-mac.pl", "carry-mac.sh");
        assertThat(Files.readString(Path.of("src/main/dist/install-mac.sh"))).contains("\"$1\"/*.sh \"$1\"/*.pl");
    }
}
