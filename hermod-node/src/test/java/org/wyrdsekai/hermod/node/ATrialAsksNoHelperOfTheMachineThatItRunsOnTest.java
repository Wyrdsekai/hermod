package org.wyrdsekai.hermod.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The tests run on machines where Hermod itself is installed, and there the helpers that do things as root are real:
 * one for devices, one for bringing the machine up to date. A trial's program asks neither. It did once: a machine that
 * had been set up to borrow devices answered a test's "is anything left of an earlier loan" with "Permission denied",
 * and the device then read as in use. Run by an account that the helper lets in, the test would have been obeyed.
 */
@Timeout(60)
class ATrialAsksNoHelperOfTheMachineThatItRunsOnTest {

    @TempDir Path dir;

    @Test
    void its_program_looks_for_roots_helpers_where_no_machine_has_any_also_after_it_began_anew() throws Exception {
        try (var d = new LendingDesk(dir.resolve("desk"))) {
            for (int round = 0; round < 2; round++) {
                var program = d.desk.program;
                assertThat(program.devicesSocket).isNotEqualTo(DevicesHelper.SOCKET).doesNotExist();
                assertThat(program.devicesSocket.startsWith("/run")).isFalse();
                assertThat(program.upkeepHelper).isInstanceOfSatisfying(UpkeepWork.BySocket.class, h -> {
                    assertThat(h.socket()).isNotEqualTo(UpkeepWork.SOCKET).doesNotExist();
                    assertThat(h.socket().startsWith("/run")).isFalse();
                });
                assertThatThrownBy(() -> DevicesHelper.bySocket(program.devicesSocket).ask("seat-back tv")).isInstanceOf(DevicesHelper.NotThere.class);
                assertThatThrownBy(() -> program.upkeepHelper.ask("look", Duration.ofSeconds(1))).hasMessageContaining("was not told to do that for itself");
                d.desk.restart();
            }
        }
        assertThat(Files.exists(Trial.NOWHERE)).isFalse();
    }
}
