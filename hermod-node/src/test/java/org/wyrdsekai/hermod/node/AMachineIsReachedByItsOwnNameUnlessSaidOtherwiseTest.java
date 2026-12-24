package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Found on a real machine: 'hermod install' a second time, which only brings a newer program, ended with an error that
 * had no words, for every machine that is reached by its own name. It asked to have written down how the machine is
 * reached, and "by its name" was taken for nothing said.
 */
class AMachineIsReachedByItsOwnNameUnlessSaidOtherwiseTest {

    @TempDir Path dir;

    @Test
    void how_a_machine_is_reached_can_be_its_own_name_which_is_nothing_to_write_down() throws Exception {
        try (var desk = new Trial(dir, new Trial.Shifting())) {
            desk.makeHouse();
            desk.says("sam", "reached", "name", "desk", "host", "", "cards", "");
            assertThat(desk.program.home.settings().hosts()).doesNotContainKey("desk");
            desk.says("sam", "reached", "name", "desk", "host", "sam@10.0.0.9", "cards", "");
            assertThat(desk.program.home.settings().hosts()).containsEntry("desk", "sam@10.0.0.9");
            desk.says("sam", "reached", "name", "desk");
            assertThat(desk.program.home.settings().hosts()).as("by its own name again").doesNotContainKey("desk");
        }
    }
}
