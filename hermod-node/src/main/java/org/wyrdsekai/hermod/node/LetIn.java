package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Lets one account of this machine at the socket of a loan that it borrowed, and no other. The service has no right to
 * give a file to somebody else, and a group would let in more than one; so the account is written beside the file's own
 * rights, as a rule for that account alone ({@code setfacl}, of the package {@code acl}). It may pass through the loan's
 * folder, not look into it, and it may use the socket. On a Mac chmod writes the same rule ({@link OnAMac#lets}).
 *
 * @param setfacl the program that does it
 * @param runs    starts it, and waits for it. A test puts something else in its place
 * @param mac     whether it is spoken to as the chmod of a Mac, and not as setfacl
 */
record LetIn(Path setfacl, Runs runs, boolean mac) {

    LetIn(Path setfacl, Runs runs) { this(setfacl, runs, false); }

    /** Whether a command ended well. */
    interface Runs { boolean run(List<String> command) throws IOException; }

    static final LetIn HERE = new LetIn(OnAMac.here() ? OnAMac.CHMOD : Path.of(System.getenv().getOrDefault("HERMOD_SETFACL", "/usr/bin/setfacl")), command -> {
        var p = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (p.waitFor(5, TimeUnit.SECONDS)) return p.exitValue() == 0;
            p.destroyForcibly();
            return false;
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }, OnAMac.here());

    /** For so long the socket is waited for. */
    static final Duration PATIENCE = Duration.ofSeconds(2);

    /** Whether a word is the name of an account as it may be handed to a command. */
    static boolean isAccount(String account) { return account != null && account.matches("[A-Za-z_][A-Za-z0-9_.-]{0,31}") && !account.endsWith("."); }

    /** Refuses where nobody could be let in: this is no account's name, or what lets it in is not here. */
    void ready(String account) {
        if (!System.getProperty("os.name", "").startsWith("Linux") && !OnAMac.here()) throw new IllegalArgumentException("in this version people at a Linux machine or a Mac borrow devices, and this one is neither");
        var no = mac ? OnAMac.untrusted() : null;
        if (no != null) throw new IllegalArgumentException(no);
        if (!isAccount(account)) throw new IllegalArgumentException("the account that asks has a name with which it cannot be let at what it borrows: letters, digits, dots, _ and - can be used, 32 at most, and no dot at the end");
        if (!Files.isExecutable(setfacl)) throw new IllegalArgumentException("a printer, speakers, a screen, a camera or a microphone cannot be borrowed at this machine yet: what lets you alone at them, setfacl, is not here. On Debian and Ubuntu: sudo apt install acl");
    }

    /**
     * Let that account in, once the way listens.
     *
     * @param socket the socket of the way, in the folder of its loan
     */
    void to(Path socket, String account) throws IOException {
        ready(account);
        if (!listens(socket, null)) throw new IOException("the protected way did not begin at this machine");
        if (!runs.run(mac ? OnAMac.lets(setfacl, account, true, socket.getParent()) : List.of(setfacl.toString(), "-m", "u:" + account + ":x", socket.getParent().toString()))
            || !runs.run(mac ? OnAMac.lets(setfacl, account, false, socket) : List.of(setfacl.toString(), "-m", "u:" + account + ":rw", socket.toString()))) throw new IOException("you could not be let at what you borrow on this machine");
    }

    /**
     * Wait until a socat listens at a socket that is for its owner alone. Its rights are the last that socat sets of it:
     * whoever is let in before that would be shut out again by it.
     *
     * @param by the program that is to listen, which may have ended instead; or null
     */
    static boolean listens(Path socket, Process by) throws IOException {
        long until = System.nanoTime() + PATIENCE.toNanos();
        while (true) {
            if (Files.exists(socket, LinkOption.NOFOLLOW_LINKS) && PosixFilePermissions.toString(Files.getPosixFilePermissions(socket, LinkOption.NOFOLLOW_LINKS)).equals("rw-------")) return true;
            if (System.nanoTime() >= until || by != null && !by.isAlive()) return false;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }
    }
}
