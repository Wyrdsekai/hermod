package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Lends a camera or a microphone of this machine: the stream goes the other way than with speakers and a screen. What
 * sends it needs a device that the service may not open, and nobody has to be logged in; so the helper as root starts it
 * as a unit of the system that has this one device and nothing else ({@code devices.sh}, through {@link DevicesHelper}).
 * It is handed the name, and what the settings here say that this is. That whoever is at the machine is told, now and when they come later, root sees
 * to by itself, and nothing is asked of it here.
 */
final class SenseCarrier extends StreamCarrier {

    private final DevicesHelper helper;

    SenseCarrier(DevicesHelper helper, Supplier<LetIn> letIn) {
        super(letIn);
        this.helper = helper;
    }

    @Override
    public Lent lend(Home.SharedDevice device) throws IOException {
        // With what these settings take the name for: root's list may say another by now, and then nothing is lent.
        if (!Senses.WHICH.matcher(device.which()).matches()) throw new IllegalArgumentException("what that device is was not said as it may be");
        var said = UsbCarrier.asked(helper, "sense-lend " + Devices.name(device.name()) + " " + device.which());
        if (!UsbCarrier.SOCKET.matcher(said).matches()) throw new IOException(UsbCarrier.STRANGE);
        return Lent.atSocket(Path.of(said), false, Map.of(GIVES, KINDS.get(device.sort())));
    }

    /** Root ends it too: where nobody could be told, or another device was in its place. Then its socket is gone, and it is lent no more here either. */
    @Override
    public boolean isThere(Lent lent) { return java.nio.file.Files.exists(lent.socket(), java.nio.file.LinkOption.NOFOLLOW_LINKS); }

    @Override
    public void takeBack(Home.SharedDevice device) {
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
