package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The scripts that set a machine up wait for the service by asking its status, as root. On a machine whose
 * administrator comes in as root, and not through somebody's sudo, the status ended in "root is nobody in the house":
 * it was said after the status itself, because the command went on to look at the copies of whoever asks. So those
 * scripts waited half a minute and then said that the service does not start. Root that keeps nothing is told the
 * status and nothing else.
 */
class RootThatKeepsNothingIsToldTheStatusAndNothingElseTest {

    @TempDir Path home;

    @Test
    void the_status_does_not_end_in_a_refusal_for_root_that_came_from_nobodys_sudo() {
        var sudo = System.getenv("SUDO_USER");
        Assumptions.assumeTrue(sudo == null || sudo.isEmpty() || sudo.equals("root"), "this build runs under somebody's sudo");
        var name = System.getProperty("user.name");
        var was = System.getProperty("user.home");
        System.setProperty("user.name", "root");
        System.setProperty("user.home", home.toString());
        try {
            assertThat(Keeping.worryHere((what, args) -> { throw new AssertionError("nothing is asked of the service for somebody who keeps nothing"); })).isEmpty();
            assertThatThrownBy(() -> Keeping.here((what, args) -> null)).as("to keep something, root still has to say for whom").hasMessageContaining("root is nobody in the house");
        } finally {
            System.setProperty("user.name", name);
            System.setProperty("user.home", was);
        }
    }
}
