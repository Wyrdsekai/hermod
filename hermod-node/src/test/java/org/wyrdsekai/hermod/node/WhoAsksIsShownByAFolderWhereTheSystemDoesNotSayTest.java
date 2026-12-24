package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The way of Windows, tried here: who made a folder is written down by the system, on every system. */
class WhoAsksIsShownByAFolderWhereTheSystemDoesNotSayTest {

    @TempDir Path dir;
    private LocalSocket socket;

    @BeforeEach
    void start() throws Exception {
        LocalSocket.byFolder = true;
        socket = new LocalSocket(dir.resolve("hermod.sock"), (user, what, args) -> LocalSocket.JSON.createObjectNode().put("user", user).put("what", what));
    }

    @AfterEach
    void stop() throws Exception {
        LocalSocket.byFolder = false;
        socket.close();
    }

    private static String read(SocketChannel c) throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        for (var b = ByteBuffer.allocate(4096); c.read(b) >= 0; b.clear()) out.write(b.array(), 0, b.position());
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void whoever_makes_the_folder_that_was_named_is_known_by_it() throws Exception {
        assertThat(LocalSocket.ask(dir.resolve("hermod.sock"), "status", Map.of()).path("user").asText()).isEqualTo(System.getProperty("user.name"));
        try (var left = Files.list(dir.resolve("who"))) { assertThat(left).as("and the folder is gone again").isEmpty(); }
    }

    @Test
    void whoever_makes_none_is_not_answered() throws Exception {
        try (var c = SocketChannel.open(UnixDomainSocketAddress.of(dir.resolve("hermod.sock")))) {
            c.write(ByteBuffer.wrap("{\"what\":\"status\",\"args\":{}}".getBytes(StandardCharsets.UTF_8)));
            c.shutdownOutput();
            assertThat(read(c)).as("only the name of a folder came, and no answer").doesNotContain("\"user\"").matches("(?s)\\S+/who/[0-9a-f]{32}\\n");
        }
        try (var c = SocketChannel.open(UnixDomainSocketAddress.of(dir.resolve("hermod.sock")))) {
            var named = Path.of(new String(java.util.Arrays.copyOf(first(c), 600), StandardCharsets.UTF_8).strip().split("\\n")[0]);
            Files.writeString(named, "a file, which could be a link to somebody else's"); // not a folder
            c.write(ByteBuffer.wrap("{\"what\":\"status\",\"args\":{}}".getBytes(StandardCharsets.UTF_8)));
            c.shutdownOutput();
            assertThat(read(c)).doesNotContain("\"user\"");
        }
    }

    private static byte[] first(SocketChannel c) throws Exception {
        var b = ByteBuffer.allocate(600);
        c.read(b);
        return java.util.Arrays.copyOf(b.array(), b.position());
    }

    @Test
    void a_command_makes_no_folder_where_something_else_than_hermod_says() throws Exception {
        socket.close();
        var file = dir.resolve("hermod.sock");
        try (var false_ = java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
            false_.bind(UnixDomainSocketAddress.of(file));
            var t = new Thread(() -> { try (var c = false_.accept()) { c.write(ByteBuffer.wrap((dir.resolve("elsewhere/x") + "\n").getBytes())); read(c); } catch (Exception e) { /* over */ } });
            t.start();
            assertThatThrownBy(() -> LocalSocket.ask(file, "status", Map.of())).hasMessageContaining("not hermod at the other end");
            assertThat(dir.resolve("elsewhere")).doesNotExist();
        }
        socket = new LocalSocket(dir.resolve("again.sock"), (user, what, args) -> LocalSocket.JSON.createObjectNode());
    }

    @Test
    void windows_names_are_read_as_what_they_mean() {
        assertThat(LocalSocket.userOf("BOX\\\\kim".replace("\\\\", "\\"))).isEqualTo("kim");
        assertThat(LocalSocket.userOf("BUILTIN\\\\Administrators".replace("\\\\", "\\"))).isEqualTo("root");
        assertThat(LocalSocket.userOf("NT AUTHORITY\\\\SYSTEM".replace("\\\\", "\\"))).isEqualTo("root");
        assertThat(LocalSocket.userOf("kim")).isEqualTo("kim");
        assertThat(Nvidia.named("C:\\\\tools\\\\llama-server.exe".replace("\\\\", "\\"))).isEqualTo("llama-server");
        assertThat(Nvidia.named("llama-server")).isEqualTo("llama-server");
    }
}
