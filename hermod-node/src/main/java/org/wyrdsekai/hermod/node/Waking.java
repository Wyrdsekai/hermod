package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Wakes a machine that sleeps, by the message that its network card listens for. That message goes no further than the
 * network it is sent in, so every machine of the house that is there sends it into each of its own. Whether a machine
 * wakes is set in the machine itself.
 */
final class Waking {

    private static final Pattern ADDRESS = Pattern.compile("[0-9a-f]{2}(:[0-9a-f]{2}){5}");
    private static final int MOST = 8;
    private static final int PORT = 9;

    private Waking() {}

    /** Addresses of network cards, such as {@code 02:00:5e:10:00:01}, with commas between them. */
    static List<String> addresses(String typed) {
        var all = List.of(typed.toLowerCase(java.util.Locale.ROOT).replace('-', ':').split(" *, *", -1));
        if (all.size() > MOST || !all.stream().allMatch(a -> ADDRESS.matcher(a).matches() && (Integer.parseInt(a.substring(0, 2), 16) & 1) == 0)) throw new IllegalArgumentException("the address of a network card is written like 02:00:5e:10:00:01");
        return all;
    }

    /** Six times ff, and then the address sixteen times. */
    static byte[] message(String address) {
        var out = new byte[6 + 16 * 6];
        java.util.Arrays.fill(out, 0, 6, (byte) 0xff);
        var a = address.split(":");
        for (int i = 6; i < out.length; i++) out[i] = (byte) Integer.parseInt(a[i % 6], 16);
        return out;
    }

    /** The networks that this machine is in, by the address that everybody in them hears. */
    static List<InetAddress> networks() throws SocketException {
        var all = new ArrayList<InetAddress>();
        for (var i : java.util.Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!i.isUp() || i.isLoopback() || i.isVirtual() || i.isPointToPoint()) continue;
            for (var a : i.getInterfaceAddresses()) if (a.getBroadcast() != null) all.add(a.getBroadcast());
        }
        return all;
    }

    /** Send it, three times, because nobody says that it arrived. */
    static void wake(List<String> addresses, List<InetAddress> networks, int port) throws IOException {
        try (var s = new DatagramSocket()) {
            s.setBroadcast(true);
            for (int i = 0; i < 3; i++) {
                for (var a : addresses) for (var n : networks) {
                    var m = message(a);
                    try { s.send(new DatagramPacket(m, m.length, n, port)); } catch (IOException e) { /* the others may reach it */ }
                }
            }
        }
    }

    static void wake(List<String> addresses) throws IOException { wake(addresses, networks(), PORT); }
}
