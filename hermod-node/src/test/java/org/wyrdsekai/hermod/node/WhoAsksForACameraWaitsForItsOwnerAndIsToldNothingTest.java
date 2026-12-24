package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Somebody who asks for a camera or a microphone and may not have it waits for its owner, and for nobody else: for ten
 * minutes, once at a time, three times a day. A yes is for ten minutes, and what was lent by it ends with them. A
 * program does not ask so, an owner who wants to hear of nobody hears of nobody, and whoever asks is told the same each
 * time, whatever became of it.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class WhoAsksForACameraWaitsForItsOwnerAndIsToldNothingTest {

    @TempDir Path dir;
    private SenseDesk d;

    @BeforeEach
    void aCameraOfKims() throws Exception { d = new SenseDesk(dir); }

    @AfterEach
    void stop() { if (d != null) d.close(); }

    private void asks(String user, String name, String pin) { assertThatThrownBy(() -> d.use(user, name, pin)).hasMessage(Senses.NOT_YOURS); }

    private String shown(String user) throws Exception { return Hermod.asks(d.desk.says(user, "asks")); }

    private static final String NOBODY = "nobody asks for a camera or a microphone of yours\n";

    @Test
    void its_owner_reads_who_asks_and_from_where_and_says_yes_for_ten_minutes() throws Exception {
        assertThat(shown("kid")).isEqualTo(NOBODY);
        asks("lee", "eye", "3333");
        d.pass(Duration.ofMinutes(3));
        assertThat(shown("kid")).isEqualTo("Lee, at desk, asks to see through your camera eye of desk (3 minutes ago)\n  to say yes, for ten minutes: hermod allow Lee desk/eye --once\nNot to answer is no. They are told nothing either way.\n");
        for (var other : List.of("sam", "lee")) assertThat(shown(other)).as(other + " is not whose it is").isEqualTo(NOBODY);
        assertThatThrownBy(() -> d.desk.says("library", "asks")).hasMessage("a program can look, ask and propose");

        assertThat(d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "once", "yes").get(0)).startsWith("Lee may see through your camera eye of desk, until ");
        assertThat(shown("kid")).as("who may waits for nothing").isEqualTo(NOBODY);
        d.desk.says("lee", "use", "name", "eye", "machine", "desk", "pin", "3333", "for", "120");
        d.pass(Duration.ofMinutes(9));
        d.look();
        assertThat(d.desk.program.devices().lent()).containsKey("camera:eye");
        d.pass(Duration.ofSeconds(70));
        d.look();
        assertThat(d.desk.program.devices().lent()).as("a loan does not outlast the yes, however long was asked for").isEmpty();
        asks("lee", "eye", "3333");
        assertThat(shown("kid")).as("to go on is to ask again").contains("Lee, at desk, asks to see through your camera eye of desk");
    }

    @Test
    void an_asking_is_kept_once_for_ten_minutes_and_three_times_a_day() throws Exception {
        for (int i = 0; i < 3; i++) {
            for (int again = 0; again < 3; again++) asks("lee", "eye", "3333");
            assertThat(d.desk.says("kid", "asks").path("asks")).as("the " + (i + 1) + ". time").hasSize(1);
            d.pass(Duration.ofMinutes(10).plusSeconds(1));
            assertThat(shown("kid")).isEqualTo(NOBODY);
        }
        asks("lee", "eye", "3333");
        assertThat(shown("kid")).as("a fourth is refused as the others were, and the owner hears nothing").isEqualTo(NOBODY);
        asks("lee", "ear", "3333");
        assertThat(d.desk.says("kid", "asks").path("asks")).as("of another device they are told").hasSize(1);
        asks("sam", "eye", "2468");
        assertThat(d.desk.says("kid", "asks").path("asks")).as("and of somebody else").hasSize(2);
        d.pass(Duration.ofDays(1));
        asks("lee", "eye", "3333");
        assertThat(d.desk.says("kid", "asks").path("asks")).as("and the next day").hasSize(1);
    }

    @Test
    void only_to_ask_for_it_is_an_asking_and_who_asked_is_on_no_disk() throws Exception {
        d.desk.says("lee", "which-device", "sort", "camera", "name", "eye", "machine", "desk");
        assertThatThrownBy(() -> d.desk.says("lee", "use", "name", "eye", "machine", "desk", "stop", "yes")).hasMessageContaining("have not borrowed");
        assertThatThrownBy(() -> d.desk.says("lee", "use", "name", "eye", "machine", "desk", "pin", "0000")).hasMessageContaining("PIN");
        assertThat(shown("kid")).isEqualTo(NOBODY);
        asks("lee", "eye", "3333");
        assertThat(d.desk.says("kid", "asks").path("asks")).hasSize(1);
        try (var all = Files.walk(d.desk.home.state())) {
            for (var f : all.filter(Files::isRegularFile).toList()) assertThat(new String(Files.readAllBytes(f), java.nio.charset.StandardCharsets.ISO_8859_1)).as(f.toString()).doesNotContain("asking").doesNotContain(d.eye().data());
        }
        // Lent no more, or lent as another's, nobody waits for it.
        d.share("eye", "camera", SenseDesk.CAMERA, "sam");
        assertThat(shown("kid")).isEqualTo(NOBODY);
        assertThat(shown("sam")).isEqualTo(NOBODY);
    }

    @Test
    void a_program_does_not_ask_so_and_an_owner_who_wants_to_hear_of_nobody_does_not() throws Exception {
        asks("library", "eye", "");
        assertThat(shown("kid")).isEqualTo(NOBODY);
        d.share("eye", "camera", SenseDesk.CAMERA, "Kim", "no-asking", "yes");
        d.clock.pass(Duration.ofSeconds(40));
        asks("lee", "eye", "3333");
        assertThat(shown("kid")).isEqualTo(NOBODY);
        d.share("eye", "camera", SenseDesk.CAMERA, "Kim");
        assertThat(shown("kid")).as("nor afterwards").isEqualTo(NOBODY);
    }

    @Test
    void once_is_for_a_camera_or_a_microphone_and_for_ten_minutes_and_nothing_else() throws Exception {
        assertThatThrownBy(() -> d.desk.change("sam", "2468", "allow", "who", "Lee", "what", "models", "once", "yes")).hasMessage("only somebody's own camera or microphone is given once");
        assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "library", "what", "notices", "once", "yes")).hasMessage("only somebody's own camera or microphone is given once");
        for (var k : List.of(List.of("for", "3d"), List.of("when", "daily 08:00-20:00"), List.of("from", "1h"))) assertThatThrownBy(() -> d.desk.change("kid", "1111", "allow", "who", "Lee", "what", "desk/eye", "once", "yes", k.get(0), k.get(1))).hasMessageStartingWith("once is for ten minutes from now");
        var words = new java.util.ArrayList<String>();
        var options = new java.util.TreeMap<String, String>();
        Hermod.read(List.of("allow", "Lee", "desk/eye", "--once"), words, options);
        assertThat(words).containsExactly("allow", "Lee", "desk/eye");
        assertThat(options).isEqualTo(java.util.Map.of("once", "yes"));
        options.clear();
        words.clear();
        Hermod.read(List.of("lend", "tank", "camera", "--no-asking", "--as", "eye", "--whose", "Kim"), words, options);
        assertThat(options).isEqualTo(java.util.Map.of("no-asking", "yes", "as", "eye", "whose", "Kim"));
    }
}
