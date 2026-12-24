package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Keys;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** In 0.2.0 the private key file was readable by everybody on the machine, and a machine's id had nothing to do with its key. */
@DisabledOnOs(OS.WINDOWS)
class OthersCannotReadTheKeyFileTest {

    @TempDir Path dir;

    @Test
    void it_is_made_for_its_owner_only_and_read_back() throws Exception {
        var file = dir.resolve("new/machine-key.json");
        var key = KeyFile.loadOrCreate(file);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        assertThat(KeyFile.loadOrCreate(file).id()).isEqualTo(key.id()).isEqualTo(Keys.idOf(key.publicKey()));
    }

    @Test
    void one_that_others_can_open_is_not_used() throws Exception {
        var file = dir.resolve("machine-key.json");
        KeyFile.create(file);
        for (var open : new String[]{"rw-r--r--", "rw-r-----", "rw-----w-"}) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(open));
            assertThatThrownBy(() -> KeyFile.loadOrCreate(file)).as(open).isInstanceOf(IOException.class).hasMessageContaining("open to others");
        }
    }

    @Test
    void one_that_is_there_is_never_written_over_and_a_broken_one_is_not_quoted() throws Exception {
        var file = dir.resolve("machine-key.json");
        KeyFile.create(file);
        assertThatThrownBy(() -> KeyFile.create(file)).isInstanceOf(IOException.class);
        Files.writeString(file, "{\"privateKey\": \"c2VjcmV0\" oops");
        assertThatThrownBy(() -> KeyFile.load(file)).isInstanceOf(IOException.class).hasMessageContaining("does not hold a key")
            .hasNoCause().hasMessageNotContaining("c2VjcmV0");
    }
}
