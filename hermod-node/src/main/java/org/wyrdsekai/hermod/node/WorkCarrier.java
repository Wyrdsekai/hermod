package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Lends storage or a scanner by what is done with it: whoever borrowed it asks for what they want through the way of the
 * loan, and what does it runs at this machine, closed off from the rest of it ({@code lent.pl}, started by the helper as
 * root, {@code devices.sh}). So the device never becomes a part of the machine that borrows, and that can be of any system.
 * What is asked and answered is in PROTOCOL.md, section 9; this machine's service carries none of it and reads none of it.
 */
final class WorkCarrier extends StreamCarrier {

    static final List<String> SORTS = List.of("storage", "scanner");
    private static final Pattern SAID = Pattern.compile("(" + UsbCarrier.SOCKET.pattern() + ") (" + UsbCarrier.BUS.pattern() + ") ([0-9]{1,3}-[0-9]{1,3}) ([a-z][a-z0-9-]{0,30}|-) ([0-9]{1,20}|-)");

    static boolean isWork(String sort) { return sort != null && SORTS.contains(sort); }

    /**
     * Where a device is plugged in now, and which plugging-in it is: another gets another number, also the same device in the
     * same place. And of storage the disk, and the number that the kernel gave to what is in it: a reader stays plugged in
     * when its card is exchanged for another. Either is "-" where there is none.
     */
    private record Plugged(String bus, String number, String disk, String medium) {}

    private final DevicesHelper helper;
    private final Path sys;
    /** By the socket of its loan. */
    private final Map<Path, Plugged> plugged = new ConcurrentHashMap<>();

    /** @param sys where the kernel shows the devices of this machine: {@code /sys} */
    WorkCarrier(DevicesHelper helper, Supplier<LetIn> letIn, Path sys) {
        super(letIn);
        this.helper = helper;
        this.sys = sys;
    }

    @Override
    public Lent lend(Home.SharedDevice device) throws IOException { return lend(device, false); }

    @Override
    public Lent lend(Home.SharedDevice device, boolean writes) throws IOException {
        // With what these settings take the name for: root's list may say another by now, and then nothing is lent.
        if (!Senses.WHICH.matcher(device.which()).matches()) throw new IllegalArgumentException("what that device is was not said as it may be");
        var said = SAID.matcher(UsbCarrier.asked(helper, "work-lend " + Devices.name(device.name()) + " " + device.which() + (writes ? " rw" : " ro")));
        if (!said.matches()) throw new IOException(UsbCarrier.STRANGE);
        var socket = Path.of(said.group(1));
        plugged.keySet().removeIf(s -> !Files.exists(s, LinkOption.NOFOLLOW_LINKS));
        plugged.put(socket, new Plugged(said.group(2), said.group(said.groupCount() - 2), said.group(said.groupCount() - 1), said.group(said.groupCount())));
        return Lent.atSocket(socket, false, Map.of(ANSWERS, KINDS.get(device.sort())));
    }

    /** Pulled out in the middle, or its card: then the loan is over, also where another was put in its place meanwhile. */
    @Override
    public boolean isThere(Lent lent) {
        var p = plugged.get(lent.socket());
        if (p == null || !Files.exists(lent.socket(), LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            var at = sys.resolve("bus/usb/devices").resolve(p.bus());
            if (!(Files.readString(at.resolve("busnum")).strip() + "-" + Files.readString(at.resolve("devnum")).strip()).equals(p.number())) return false;
            if (p.disk().equals("-")) return true;
            var disk = sys.resolve("class/block").resolve(p.disk());
            if (Files.readString(disk.resolve("size")).strip().equals("0")) return false; // a reader with nothing in it
            return p.medium().equals("-") || Files.readString(disk.resolve("diskseq")).strip().equals(p.medium());
        } catch (IOException gone) {
            return false;
        }
    }

    /** Only once everything that was written is on it: where that takes longer, it counts as lent, and is asked for again. */
    @Override
    public void takeBack(Home.SharedDevice device) {
        try {
            UsbCarrier.ok(UsbCarrier.asked(helper, "work-back " + Devices.name(device.name())));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /** What the helper finds of storage when it looks whether it can be pulled out: nobody has it; somebody at this machine does; a loan does; it is not plugged in. */
    static final String FREE = "free", USED = "used", LENT = "lent", GONE = "gone";

    private String found(String verb, Home.SharedDevice device) throws IOException {
        var said = UsbCarrier.asked(helper, verb + " " + Devices.name(device.name()));
        if (!List.of(FREE, USED, LENT, GONE).contains(said)) throw new IOException(UsbCarrier.STRANGE);
        return said;
    }

    String whether(Home.SharedDevice device) throws IOException { return found("work-free", device); }

    /** The same; and from now on the desktop of this machine shows it. */
    String show(Home.SharedDevice device) throws IOException { return found("work-show", device); }

    /** Whether it is hidden from the desktop of this machine again: not while somebody has it open there. */
    boolean hide(Home.SharedDevice device) throws IOException {
        var said = UsbCarrier.asked(helper, "work-hide " + Devices.name(device.name()));
        if (!said.equals(USED)) UsbCarrier.ok(said);
        return !said.equals(USED);
    }

    /** A stick that was still mounted when the service stopped is mounted no more: that did not end with the service. */
    @Override
    public void leftOver(Home.SharedDevice device) { takeBack(device); }
}
