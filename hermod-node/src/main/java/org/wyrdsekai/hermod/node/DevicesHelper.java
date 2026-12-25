package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * The helper that does as root what lending and borrowing a device needs, {@code devices.sh}: one line in, one line
 * back; on a Mac {@code devices-mac.pl}. The service has no right to take a USB device from its machine, to attach one, or to load a part of the kernel,
 * and gets none. The system starts the helper as root for each request, behind a socket that only the service's group
 * reaches, on a machine where whoever runs it said that it lends or borrows devices. It is handed names and numbers,
 * and looks at each.
 */
interface DevicesHelper {

    /** Where it listens, when it was put there. */
    Path SOCKET = OnAMac.here() ? OnAMac.HELPER : Path.of("/run/hermod-devices.sock");
    /**
     * For so long it is waited for: longer than the helper takes at most (twenty seconds at work, the wait for the
     * request before it included, and a few to let go of what it began), and within the thirty seconds in which a
     * carrier comes back. Were it shorter, a loan could be counted as failed here while the helper still lets it in.
     */
    Duration PATIENCE = Duration.ofSeconds(28);
    String NOT_SET_UP = "this machine was not set up to lend or borrow devices: hermod lend <machine> …, or hermod borrows <machine>, at a computer of the house";

    /** There is no helper on this machine now: nothing was asked, and nothing was begun. */
    final class NotThere extends IOException {
        private static final long serialVersionUID = 1;
        NotThere() { super(NOT_SET_UP); }
    }

    /**
     * @return what it answered: what was asked for, or a refusal that begins with {@code hermod: }
     * @throws IOException when it is not there, or did not answer in time
     */
    String ask(String line) throws IOException;

    /** The helper as it stands on a real machine. A machine where it was not put has no socket, and says so. */
    static DevicesHelper bySocket(Path socket) {
        return line -> {
            // Verbs, names, bus ids, the path of a socket, and what a camera is: nothing else ever goes there.
            if (!line.matches("[A-Za-z0-9 ./_:+-]{1,1000}")) throw new IOException("that is not for the helper");
            if (!Files.exists(socket)) throw new NotThere();
            return UpkeepWork.oneLine(socket, line, PATIENCE);
        };
    }
}
