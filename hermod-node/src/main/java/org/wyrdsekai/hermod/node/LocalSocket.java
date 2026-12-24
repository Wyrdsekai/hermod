package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jdk.net.ExtendedSocketOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * How the commands talk to the program on the same machine. The computer itself says which of its users is at the other
 * end, so nobody can claim to be another.
 *
 * <p>Windows does not say that of such a socket. There the program names a folder that is not there yet, in a place where
 * everybody may make folders, and whoever asks makes it: Windows writes down who made a folder, and nobody can make one
 * that is somebody else's. A file would not do, because a link to somebody else's file is a file of theirs.</p>
 */
final class LocalSocket implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(LocalSocket.class);
    static final ObjectMapper JSON = new ObjectMapper();
    /** A whole house list goes through here when a machine is put into the house. */
    private static final int MOST = 64 << 20;

    /** Answers one question from one user of this computer. */
    interface Answers { JsonNode answer(String user, String what, Map<String, String> args) throws Exception; }

    /** Whether who asks is to be shown by a folder. On Windows always; elsewhere for trying it. */
    static volatile boolean byFolder = System.getProperty("os.name", "").startsWith("Windows");
    private static final String NEWLINE = "\n";

    private final ServerSocketChannel server;
    private final Path file;
    private final ExecutorService threads = Executors.newCachedThreadPool(r -> {
        var t = new Thread(r, "hermod-local");
        t.setDaemon(true);
        return t;
    });

    LocalSocket(Path file, Answers answers) throws IOException {
        this.file = file;
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        if (Files.exists(file)) {
            try (var c = SocketChannel.open(UnixDomainSocketAddress.of(file))) { throw new IOException("hermod is running already"); }
            catch (java.net.ConnectException nobodyThere) { Files.delete(file); }
        }
        server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(file));
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-rw-rw-")); // everybody may ask; who may do what is decided for each question
        if (byFolder) Files.createDirectories(who(file));
        threads.execute(() -> {
            while (server.isOpen()) {
                try {
                    var c = server.accept();
                    threads.execute(() -> serve(c, file, answers));
                } catch (ClosedChannelException e) {
                    return;
                } catch (IOException e) {
                    log.warn("hermod: a command could not be heard: {}", e.getMessage());
                }
            }
        });
    }

    /** Where the folders are made that show who asks. The installer lets everybody make one there, and nobody remove another's. */
    static Path who(Path socket) { return socket.resolveSibling("who"); }

    /** Windows calls somebody MACHINE\\name. Whoever is an administrator in earnest makes things that belong to all of those, and is what root is elsewhere. */
    static String userOf(String owner) {
        var name = owner.substring(owner.lastIndexOf('\\') + 1);
        return name.equalsIgnoreCase("Administrators") || name.equalsIgnoreCase("SYSTEM") ? "root" : name;
    }

    private static void serve(SocketChannel c, Path file, Answers answers) {
        try (c) {
            String user;
            byte[] asked;
            if (byFolder) {
                var folder = who(file).resolve(org.wyrdsekai.hermod.Keys.randomId());
                c.write(ByteBuffer.wrap((folder + NEWLINE).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                asked = read(c); // it comes when the folder is made
                try {
                    if (!Files.isDirectory(folder, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw new IOException("whoever asked did not show who they are");
                    user = userOf(Files.getOwner(folder, java.nio.file.LinkOption.NOFOLLOW_LINKS).getName());
                } finally {
                    Files.deleteIfExists(folder);
                }
            } else {
                user = c.getOption(ExtendedSocketOptions.SO_PEERCRED).user().getName();
                asked = read(c);
            }
            var q = JSON.readTree(asked);
            var args = new java.util.HashMap<String, String>();
            q.path("args").fields().forEachRemaining(e -> args.put(e.getKey(), e.getValue().asText()));
            ObjectNode a = JSON.createObjectNode();
            try {
                a.set("data", answers.answer(user, q.path("what").asText(), args));
                a.put("ok", true);
            } catch (IllegalArgumentException | IllegalStateException | IOException e) {
                a.put("ok", false).put("error", e.getMessage() == null ? "it did not work" : e.getMessage());
            } catch (Exception e) {
                log.warn("hermod: a command failed", e);
                a.put("ok", false).put("error", "something went wrong here; the program's log says what");
            }
            write(c, JSON.writeValueAsBytes(a));
        } catch (IOException | RuntimeException e) {
            log.debug("hermod: a command was not finished: {}", e.getMessage());
        }
    }

    /** Ask the program on this machine. */
    static JsonNode ask(Path file, String what, Map<String, String> args) throws IOException {
        try (var c = SocketChannel.open(UnixDomainSocketAddress.of(file))) {
            if (byFolder) { // the program says which folder to make; only one beside its socket is made, whatever it says
                var line = new ByteArrayOutputStream();
                for (var b = ByteBuffer.allocate(1); line.size() < 600 && c.read(b) == 1 && b.get(0) != '\n'; b.clear()) line.write(b.get(0));
                var folder = Path.of(line.toString(java.nio.charset.StandardCharsets.UTF_8));
                if (!folder.getParent().equals(who(file)) || !folder.getFileName().toString().matches("[0-9a-f]{32}")) throw new IOException("that is not hermod at the other end");
                Files.createDirectory(folder);
            }
            write(c, JSON.writeValueAsBytes(Map.of("what", what, "args", args)));
            var a = JSON.readTree(read(c));
            if (!a.path("ok").asBoolean()) throw new IllegalArgumentException(a.path("error").asText());
            return a.path("data");
        } catch (java.net.SocketException | java.nio.file.NoSuchFileException e) {
            throw new IOException("hermod is not running on this machine");
        }
    }

    private static void write(SocketChannel c, byte[] b) throws IOException {
        var all = ByteBuffer.wrap(b);
        while (all.hasRemaining()) c.write(all);
        c.shutdownOutput();
    }

    private static byte[] read(SocketChannel c) throws IOException {
        var out = new ByteArrayOutputStream();
        var b = ByteBuffer.allocate(8192);
        while (c.read(b) >= 0) {
            out.write(b.array(), 0, b.position());
            b.clear();
            if (out.size() > MOST) throw new IOException("too long");
        }
        return out.toByteArray();
    }

    @Override
    public void close() throws IOException {
        server.close();
        threads.shutdownNow();
        Files.deleteIfExists(file);
    }
}
