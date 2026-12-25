package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Lends a camera or a microphone of this machine: the stream goes the other way than with speakers and a screen. What
 * sends it needs a device that the service may not open, and nobody has to be logged in; so the helper as root starts it
 * as a unit of the system that has this one device and nothing else ({@code devices.sh}, through {@link DevicesHelper}).
 * It is handed the name, and what the settings here say that this is. That whoever is at the machine is told, now and when they come later, root sees
 * to by itself, and nothing is asked of it here. On a Mac its owner has to be at the screen: Hermod's helper sends from it, in their session.
 */
final class SenseCarrier extends StreamCarrier {

    /** How the helper on a Mac begins where its owner has to allow something in the settings of that Mac. */
    static final String NOT_ALLOWED = "macOS does not allow Hermod to use it. ";

    /** A refusal that its owner is told in full, and whoever else asked is not. */
    static final class ForItsOwner extends IllegalArgumentException {
        private static final long serialVersionUID = 1;
        ForItsOwner(String why, Throwable cause) { super(why, cause); }
    }

    private final DevicesHelper helper;
    /** After a click on the notice at a Mac nothing of that device is lent for so long: whoever clicked has the time to say "mine", which keeps it off. */
    static final java.time.Duration RESTS = java.time.Duration.ofMinutes(1);
    private static final byte[] CLICKED = "clicked".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    /** Which device each socket is of, and when each was clicked off last, by a clock that nobody sets. */
    private final Map<Path, String> sockets = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> clicks = new java.util.concurrent.ConcurrentHashMap<>();
    java.util.function.LongSupplier nanos = System::nanoTime;

    /** Whether this is a Mac. Another where it is tried out. */
    boolean mac = OnAMac.here();

    SenseCarrier(DevicesHelper helper, Supplier<LetIn> letIn) {
        super(letIn);
        this.helper = helper;
    }

    @Override
    public Lent lend(Home.SharedDevice device) throws IOException { return lend(device, false, Senses.MINUTES); }

    @Override
    public Lent lend(Home.SharedDevice device, boolean writes, int minutes) throws IOException {
        if (writes) throw new IllegalArgumentException(Devices.NOT_WRITTEN_TO);
        // With what these settings take the name for: root's list may say another by now, and then nothing is lent.
        if (!Senses.WHICH.matcher(device.which()).matches()) throw new IllegalArgumentException("what that device is was not said as it may be");
        String said;
        try {
            said = UsbCarrier.asked(helper, "sense-lend " + Devices.name(device.name()) + " " + device.which() + (mac ? " " + minutes : ""));
        } catch (IllegalArgumentException no) {
            throw no.getMessage().startsWith(NOT_ALLOWED) ? new ForItsOwner(no.getMessage(), no) : no;
        }
        if (!UsbCarrier.SOCKET.matcher(said).matches()) throw new IOException(UsbCarrier.STRANGE);
        if (mac) {
            sockets.values().remove(device.name());
            sockets.put(Path.of(said), device.name());
        }
        return Lent.atSocket(Path.of(said), false, Map.of(GIVES, KINDS.get(device.sort())));
    }

    /** Root ends it too: where nobody could be told, or another device was in its place. Then its socket is gone, and it is lent no more here either. */
    @Override
    public boolean isThere(Lent lent) {
        if (mac) looksForAClick(lent.socket());
        return Files.exists(lent.socket(), LinkOption.NOFOLLOW_LINKS) && (!mac || isHeld(lent.socket().resolveSibling("there")));
    }

    @Override
    public boolean rests(Home.SharedDevice device) {
        if (!mac) return false;
        sockets.forEach((socket, name) -> { if (name.equals(device.name())) looksForAClick(socket); }); // they may ask again before the next look
        var at = clicks.get(device.name());
        return at != null && nanos.getAsLong() - at < RESTS.toNanos();
    }

    /** The helper writes it into the file that it holds, as the last thing that it does: into its own, because the place is root's by then. */
    private void looksForAClick(Path socket) {
        var there = socket.resolveSibling("there");
        var name = sockets.get(socket);
        if (name == null || !Files.isRegularFile(there, LinkOption.NOFOLLOW_LINKS)) return;
        try (var in = Files.newInputStream(there, LinkOption.NOFOLLOW_LINKS)) {
            if (java.util.Arrays.equals(in.readNBytes(CLICKED.length), CLICKED) && sockets.remove(socket, name)) clicks.put(name, nanos.getAsLong());
        } catch (IOException gone) { /* the loan has ended meanwhile */ }
    }


    /**
     * On a Mac the helper runs as its owner, who cannot take the socket out of a folder that is root's by then: it stays when the
     * helper has ended, because they logged out or somebody else is at the screen. So the helper holds a file beside it, which the
     * system lets go when it ends. Root has looked that it is a file; anything else, or nothing, is no helper that runs: to open what
     * is no file could keep whoever looks after all loans waiting.
     */
    private static boolean isHeld(Path there) {
        if (!Files.isRegularFile(there, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var c = FileChannel.open(there, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS); var mine = c.tryLock(0, Long.MAX_VALUE, true)) {
            return mine == null;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public void takeBack(Home.SharedDevice device) {
        rests(device); // before the file goes with the rest
        try {
            UsbCarrier.ok(UsbCarrier.asked(helper, "sense-back " + Devices.name(device.name())));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /** What still sent when the service stopped is ended: it is a unit of the system, and did not end with the service. */
    @Override
    public void leftOver(Home.SharedDevice device) { takeBack(device); }
}
