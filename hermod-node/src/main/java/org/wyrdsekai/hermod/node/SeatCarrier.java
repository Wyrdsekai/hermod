package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Lends the speakers or the screen of this machine. They belong to whoever is logged in at it, so what plays or shows
 * runs in that person's session, and the service cannot start it there: the helper as root does ({@code devices.sh},
 * through {@link DevicesHelper}). It is handed the name of the device and nothing else. Which of the two that name is,
 * and in whose session it runs, the helper finds in what root wrote down and in what the system says.
 */
final class SeatCarrier extends StreamCarrier {

    private final DevicesHelper helper;

    SeatCarrier(DevicesHelper helper, Supplier<LetIn> letIn) {
        super(letIn);
        this.helper = helper;
    }

    @Override
    public Lent lend(Home.SharedDevice device) throws IOException {
        var said = UsbCarrier.asked(helper, "seat-lend " + Devices.name(device.name()));
        if (!UsbCarrier.SOCKET.matcher(said).matches()) throw new IOException(UsbCarrier.STRANGE);
        return Lent.atSocket(Path.of(said), false, Map.of(TAKES, KINDS.get(device.sort())));
    }

    @Override
    public void takeBack(Home.SharedDevice device) {
        try {
            UsbCarrier.ok(UsbCarrier.asked(helper, "seat-back " + Devices.name(device.name())));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /** What still played or showed when the service stopped is ended: it runs in somebody's session, and did not end with the service. */
    @Override
    public void leftOver(Home.SharedDevice device) { takeBack(device); }
}
