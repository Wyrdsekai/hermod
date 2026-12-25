package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.wyrdsekai.hermod.SigningKey;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A private key on disk. The file is made so that only its owner can read it, from its first byte on, and a file that
 * others can read is not used: whoever could read it may have the key.
 *
 * <p>On Windows the file is given to its owner, the system and the administrators alone, who can read anything there
 * anyhow, and one that somebody else may open is not used.</p>
 */
public final class KeyFile {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rw-------");

    private KeyFile() {}

    /**
     * Read the key, or make one the first time.
     *
     * @param file where it is kept
     * @return the key
     * @throws IOException if the file cannot be read or made, if others can read it, or if it holds no key
     */
    public static SigningKey loadOrCreate(Path file) throws IOException {
        return Files.exists(file) ? load(file) : create(file);
    }

    /**
     * Read a key.
     *
     * @param file where it is kept
     * @return the key
     * @throws IOException if the file cannot be read, if others can read it, or if it holds no key
     */
    public static SigningKey load(Path file) throws IOException {
        needPrivate(file);
        try {
            var json = JSON.readTree(Files.readAllBytes(file));
            return SigningKey.of(Base64.getDecoder().decode(json.path("publicKey").asText()), Base64.getDecoder().decode(json.path("privateKey").asText()));
        } catch (IllegalArgumentException | com.fasterxml.jackson.core.JacksonException e) {
            // Not the cause: a parser's message may quote the file.
            throw new IOException(file + " does not hold a key");
        }
    }

    /**
     * Make a new key and keep it.
     *
     * @param file where; there must be nothing there yet
     * @return the key
     * @throws IOException if it cannot be written, or if there is something there
     */
    public static SigningKey create(Path file) throws IOException {
        var key = SigningKey.generate();
        write(file, key);
        return key;
    }

    /** Keep a key, where there is nothing yet. */
    static void write(Path file, SigningKey key) throws IOException {
        var json = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(Map.of("id", key.id(), "algorithm", "Ed25519",
            "publicKey", Base64.getEncoder().encodeToString(key.publicKey()), "privateKey", Base64.getEncoder().encodeToString(key.privateKey())));
        writePrivate(file, json);
    }

    /** Refuse a file with something secret in it that others can read. */
    static void needPrivate(Path file) throws IOException {
        if (knowsPermissions() && Files.getPosixFilePermissions(file).stream().anyMatch(p -> !p.name().startsWith("OWNER_"))) {
            throw new IOException(file + " is open to others, so its key is not used. Make a new key, or if nobody can have read it: chmod 600 " + file);
        }
        var lists = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (!knowsPermissions() && lists != null) {
            var owner = lists.getOwner();
            for (var e : lists.getAcl()) {
                if (e.type() == AclEntryType.ALLOW && !e.principal().equals(owner) && !isOfTheSystem(e.principal().getName())) throw new IOException(file + " is open to " + e.principal().getName() + ", so its key is not used");
            }
        }
    }

    /** Write something secret where there is nothing yet. Only its owner can read it, from its first byte on. */
    static void writePrivate(Path file, byte[] secret) throws IOException {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        if (knowsPermissions()) Files.createFile(file, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
        else {
            Files.createFile(file); // empty, and closed to the others before anything is in it
            var lists = Files.getFileAttributeView(file, AclFileAttributeView.class);
            if (lists != null) {
                var all = java.util.EnumSet.allOf(AclEntryPermission.class);
                var mine = new java.util.ArrayList<>(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(lists.getOwner()).setPermissions(all).build()));
                for (var e : lists.getAcl()) if (e.type() == AclEntryType.ALLOW && isOfTheSystem(e.principal().getName()) && !e.principal().equals(lists.getOwner())) mine.add(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(e.principal()).setPermissions(all).build());
                lists.setAcl(mine);
            }
        }
        try (var out = java.nio.channels.FileChannel.open(file, StandardOpenOption.WRITE)) {
            var b = java.nio.ByteBuffer.wrap(secret);
            while (b.hasRemaining()) out.write(b);
            out.force(true); // on the disk before anything counts on it: what is put beside it, or in its place, is forced there too
        }
    }

    /** The same, in the place of what is there: whole or not at all, and closed to the others at every moment. */
    static void replacePrivate(Path file, byte[] secret) throws IOException {
        var next = file.resolveSibling(file.getFileName() + ".next");
        Files.deleteIfExists(next);
        writePrivate(next, secret);
        Files.move(next, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean isOfTheSystem(String principal) { return principal.equalsIgnoreCase("NT AUTHORITY\\SYSTEM") || principal.equalsIgnoreCase("BUILTIN\\Administrators"); }

    private static boolean knowsPermissions() { return FileSystems.getDefault().supportedFileAttributeViews().contains("posix"); }
}
