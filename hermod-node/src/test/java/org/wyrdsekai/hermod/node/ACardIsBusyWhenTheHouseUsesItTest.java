package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.wyrdsekai.hermod.node.Noticing.Kind;
import org.wyrdsekai.hermod.node.Noticing.Running;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Fast to busy, slow to free, and a model that sits in memory keeps nobody away. */
class ACardIsBusyWhenTheHouseUsesItTest {

    private static final Running DESKTOP = new Running(Kind.DRAWS, 475, false);
    private static final Running RUNNER = new Running(Kind.COMPUTES, 20_000, true);
    private final Noticing card = new Noticing(475);
    private final Instant t = Instant.parse("2026-12-17T20:00:00Z");

    /** Looked at every five seconds from one second to another; what it says at the end. */
    private boolean from(int begin, int end, int use, Running... running) {
        boolean last = false;
        for (int s = begin; s <= end; s += 5) last = card.busy(List.of(running), use, t.plusSeconds(s));
        return last;
    }

    @Test
    void it_is_free_only_after_a_quiet_minute() {
        assertThat(from(0, 55, 0, DESKTOP)).as("nobody knows yet").isTrue();
        assertThat(from(60, 60, 0, DESKTOP)).isFalse();
    }

    @Test
    void somebodys_own_work_makes_it_busy_at_once_and_for_a_minute_after() {
        from(0, 60, 0, DESKTOP);
        assertThat(from(65, 65, 0, DESKTOP, new Running(Kind.COMPUTES, 300, false))).as("however small").isTrue();
        assertThat(from(70, 120, 0, DESKTOP)).isTrue();
        assertThat(from(125, 125, 0, DESKTOP)).isFalse();
    }

    @Test
    void a_game_makes_it_busy_within_twenty_seconds_and_a_window_that_opens_does_not() {
        from(0, 60, 0, DESKTOP);
        assertThat(from(65, 70, 0, DESKTOP, new Running(Kind.DRAWS, 600, false))).as("a moment").isFalse();
        assertThat(from(75, 80, 0, DESKTOP)).isFalse();
        assertThat(from(85, 95, 3, DESKTOP, new Running(Kind.DRAWS, 3_000, false))).as("ten seconds of it").isTrue();
    }

    @Test
    void the_desktop_itself_and_a_little_more_are_nothing() {
        from(0, 60, 0, DESKTOP);
        assertThat(from(65, 200, 10, DESKTOP, new Running(Kind.DRAWS, 500, false))).isFalse();
        assertThat(from(205, 210, 11, DESKTOP)).isFalse();
        assertThat(from(215, 215, 11, DESKTOP)).as("a film that works the card").isTrue();
    }

    @Test
    void a_model_that_is_loaded_and_idle_leaves_it_free_and_one_that_answers_does_not() {
        assertThat(from(0, 60, 0, DESKTOP, RUNNER)).isFalse();
        assertThat(from(65, 75, 97, DESKTOP, RUNNER)).isTrue();
        assertThat(from(80, 130, 0, DESKTOP, RUNNER)).isTrue();
        assertThat(from(135, 135, 0, DESKTOP, RUNNER)).isFalse();
    }

    @Test
    void what_cannot_be_seen_is_not_free() {
        from(0, 60, 0, DESKTOP);
        assertThat(card.unseen(t.plusSeconds(65))).isTrue();
        assertThat(from(70, 120, 0, DESKTOP)).isTrue();
        assertThat(from(125, 125, 0, DESKTOP)).isFalse();
    }

    // ── what the tool prints ──

    private static final String CARDS = """
        0, GPU-38c2b69b-0000-0000-0000-000000000001, NVIDIA RTX A6000, 49140, 21003, 0, 610.10
        1, GPU-3f49037e-0000-0000-0000-000000000002, NVIDIA RTX A6000, 49140, 4, [N/A], 610.10
        """;

    /** Driver 610 and, below, the columns of an older one. */
    private static final String NEW = """
        # gpu         pid   type     sm    mem    enc    dec    jpg    ofa     fb   ccpm    command\s
        # Idx           #    C/G      %      %      %      %      %      %     MB     MB    name\s
            0       2106     G      -      -      -      -      -      -    475      0    Xorg          \s
            0       6187     C     12      3      -      -      -      -  20528      0    llama-server  \s
            0       7001   C+G      -      -      -      -      -      -    120      0    some viewer    \s
            1          -     -      -      -      -      -      -      -      -      -    -             \s
        """;
    private static final String OLD = """
        # gpu        pid  type    sm   mem   enc   dec    fb   command
        # Idx          #   C/G     %     %     %     %    MB   name
            0       6187     C    12     3     -     -  1098   python3
        """;

    @Test
    void cards_and_processes_are_read_whichever_columns_there_are() throws Exception {
        var asked = new java.util.ArrayList<String>();
        var cards = new Nvidia(c -> { asked.add(String.join(" ", c)); return c.contains("pmon") ? NEW : CARDS; }).look();
        assertThat(cards).hasSize(2);
        assertThat(cards.get(0).name()).isEqualTo("RTX A6000");
        assertThat(cards.get(0).id()).startsWith("GPU-38c2b69b");
        assertThat(cards.get(0).processes()).containsExactly(new Nvidia.Process(Kind.DRAWS, 475, "Xorg"), new Nvidia.Process(Kind.COMPUTES, 20_528, "llama-server"), new Nvidia.Process(Kind.DRAWS, 120, "some viewer"));
        assertThat(cards.get(1).processes()).isEmpty();
        assertThat(cards.get(1).use()).isZero();
        assertThat(asked.get(1)).as("it shows four cards unless it is told which").endsWith("-i 0,1");
        assertThat(Nvidia.processes(OLD).get(0)).containsExactly(new Nvidia.Process(Kind.COMPUTES, 1_098, "python3"));
    }

    @Test
    void a_tool_that_says_something_else_is_an_error_and_none_at_all_is_no_card() throws Exception {
        assertThatThrownBy(() -> Nvidia.processes("Unable to determine the device handle")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> Nvidia.processes("# gpu pid what\n 0 1 2\n")).isInstanceOf(IOException.class);
        assertThat(new Nvidia(c -> "").look()).isEmpty();
        assertThat(Nvidia.run(List.of("no-such-tool-anywhere"))).isEmpty();
        assertThatThrownBy(() -> Nvidia.run(List.of("false"))).isInstanceOf(IOException.class);
    }
}
