package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What carries a USB device: usbip, which the kernels of both machines speak, with the helper as root at each end
 * ({@code devices.sh}, through {@link DevicesHelper}). At the machine that lends, the device is bound to what hands it
 * over, usbipd, which waits in a network of its own and is reached only at a socket beside it, for root and the service.
 * At the machine that borrows, what comes through the way is attached as if it were plugged in there, and the kernel
 * listens to it only once the helper has read what it says that it is.
 *
 * <p>It hands the helper names and numbers, and nothing else. What the helper answers is taken only as it may be: a bus
 * id, a socket. Anything else is a refusal: in the helper's own words where it gave some, in a sentence of this one's
 * where what it said is not understood. Nothing that it said is passed on as something else.</p>
 */
final class UsbCarrier implements Devices.Carrier {

    /** A bus id, as the kernel names a USB device: the bus, a dash, and the ports on the way to it. */
    static final Pattern BUS = Pattern.compile("[0-9]{1,3}-[0-9]{1,3}(\\.[0-9]{1,3}){0,6}");
    /** A socket, by its whole path, in letters that socat and a shell read as nothing but the path. */
    static final Pattern SOCKET = Pattern.compile("/[A-Za-z0-9/._-]{1,250}");
    /** How the helper ends its words when what arrived is of a kind that is taken only when the person who borrows says so. */
    static final String ONLY_WHEN_SAID = "which is taken only when whoever borrows it says so";
    /**
     * How it ends them when a device of any kind is asked for, or arrived, at a machine whose root did not say, when it
     * set it up, that it takes devices of any kind: then the person's word alone is not enough.
     */
    static final String ONLY_WHERE_SET_UP = "is taken here only where this machine was set up for it";
    static final String STRANGE = "the helper for devices answered something else than it was asked";

    /** What arrived is of a kind that is taken only when the person who borrows says so; and they did not. */
    static final class OnlyWhenSaid extends IllegalArgumentException {
        private static final long serialVersionUID = 1;
        OnlyWhenSaid(String why) { super(why); }
    }

    /** A device of any kind is taken at this machine only where whoever runs it said so when they set it up; they did not. */
    static final class NotSetUpForIt extends IllegalArgumentException {
        private static final long serialVersionUID = 1;
        NotSetUpForIt(String why) { super(why); }
    }

    private final DevicesHelper helper;

    UsbCarrier(DevicesHelper helper) { this.helper = helper; }

    @Override
    public Lent lend(Home.SharedDevice device) throws IOException {
        var said = asked("usb-lend " + Devices.name(device.name())).split(" ");
        if (said.length != 2 || !BUS.matcher(said[0]).matches() || !SOCKET.matcher(said[1]).matches()) throw new IOException(STRANGE);
        // One connection: usbip speaks over one, and the kernel takes it over. Its bus, for the borrowing end to ask for.
        return Lent.atSocket(Path.of(said[1]), true, Map.of("busid", said[0]));
    }

    @Override
    public void takeBack(Home.SharedDevice device) {
        try {
            ok(asked("usb-back " + Devices.name(device.name())));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /** A device that stayed bound to what lends it, when the service stopped while it was lent, comes back to this machine. */
    @Override
    public void leftOver(Home.SharedDevice device) { takeBack(device); }

    @Override
    public void borrow(String what, Path socket, Map<String, String> told, Map<String, String> allowed) throws IOException {
        var bus = told.get("busid");
        if (bus == null || !BUS.matcher(bus).matches()) throw new IllegalArgumentException("the machine that lends it did not say which device it is");
        // Which kinds are taken is said here, by the person who borrows: never by the machine that lends. The helper takes
        // a device of any kind only where root said so too, when it set this machine up.
        var said = asked("usb-take " + way(socket) + " " + bus + " " + (allowed.containsKey("any") ? "any" : "known"));
        if (!BUS.matcher(said).matches()) throw new IOException(STRANGE);
    }

    @Override
    public void giveUp(String what, Path socket) {
        try {
            ok(asked("usb-give " + way(socket)));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private static String way(Path socket) {
        var s = socket.toString();
        if (!SOCKET.matcher(s).matches()) throw new IllegalArgumentException("the way of the loan lies in a place whose name this cannot hand on");
        return s;
    }

    static void ok(String said) throws IOException {
        if (!said.equals("ok")) throw new IOException(STRANGE);
    }

    /**
     * What the helper answered, unless it refused: then its refusal, in its own words, if they are a sentence and no
     * more. Its words end in a refusal here and are not handed to anything that would read them otherwise.
     */
    private String asked(String line) throws IOException { return asked(helper, line); }

    static String asked(DevicesHelper helper, String line) throws IOException {
        var said = helper.ask(line);
        if (said == null) throw new IOException(STRANGE);
        if (!said.startsWith("hermod: ")) return said;
        var why = said.substring(8).strip();
        if (why.isEmpty() || why.length() > 300 || !why.matches("[\\x20-\\x7e]+")) throw new IOException(STRANGE);
        if (why.endsWith(ONLY_WHEN_SAID)) throw new OnlyWhenSaid(why);
        if (why.endsWith(ONLY_WHERE_SET_UP)) throw new NotSetUpForIt(why);
        throw new IllegalArgumentException(why);
    }
}
