package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Picks whichever of a machine's addresses answers first (for example, its home address at home and its Tailscale
 * address away from home), while preferring earlier (home) addresses when both answer within a brief window so a
 * machine at home uses its local network instead of detouring over a VPN.
 */
final class Reachable {

    /** How long to wait for an earlier address to answer once a later one has connected. */
    private static final long PREFER_EARLIER_MS = 150;
    /** Total cap on probing before falling back to the first address. */
    private static final int TIMEOUT_MS = 1_500;

    private Reachable() {}

    /** @return the first reachable address, preferring earlier entries; or the first entry if none answers */
    static String pick(List<String> addresses, int port) { return pick(addresses, port, PREFER_EARLIER_MS, TIMEOUT_MS); }

    static String pick(List<String> addresses, int port, long preferEarlierMs, int timeoutMs) {
        if (addresses == null || addresses.isEmpty()) throw new IllegalArgumentException("no addresses");
        if (addresses.size() == 1) return addresses.get(0);
        var targets = new ArrayList<Target>(addresses.size());
        for (var a : addresses) targets.add(new Target(a, a, port));
        return choose(targets, preferEarlierMs, timeoutMs);
    }

    /** The same for HTTPS/HTTP URLs such as {@code https://10.0.0.2:4244/}. */
    static String pickUrl(List<String> urls) { return pickUrl(urls, PREFER_EARLIER_MS, TIMEOUT_MS); }

    static String pickUrl(List<String> urls, long preferEarlierMs, int timeoutMs) {
        if (urls == null || urls.isEmpty()) throw new IllegalArgumentException("no urls");
        if (urls.size() == 1) return urls.get(0);
        var targets = new ArrayList<Target>(urls.size());
        for (var u : urls) {
            var uri = URI.create(u);
            var host = uri.getHost();
            if (host == null || host.isEmpty()) continue;
            int port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
            targets.add(new Target(u, host.replaceAll("^\\[|]$", ""), port));
        }
        return targets.isEmpty() ? urls.get(0) : choose(targets, preferEarlierMs, timeoutMs);
    }

    private record Target(String value, String host, int port) {}

    private static String choose(List<Target> targets, long preferEarlierMs, int timeoutMs) {
        if (targets.size() == 1) return targets.get(0).value();
        int n = targets.size();
        // 0 = pending, 1 = reachable, -1 = failed
        int[] state = new int[n];
        Object lock = new Object();
        long[] firstOkAt = {0L};
        var sockets = new Socket[n];
        for (int i = 0; i < n; i++) {
            final int idx = i;
            final var t = targets.get(i);
            var thread = new Thread(() -> {
                var s = new Socket();
                synchronized (lock) { sockets[idx] = s; }
                boolean ok = false;
                try {
                    s.connect(new InetSocketAddress(InetAddress.getByName(t.host()), t.port()), timeoutMs);
                    ok = true;
                } catch (IOException ignored) {
                    // Unreachable on this network.
                } finally {
                    try { s.close(); } catch (IOException ignored) { /* done */ }
                }
                synchronized (lock) {
                    state[idx] = ok ? 1 : -1;
                    if (ok && firstOkAt[0] == 0L) firstOkAt[0] = System.nanoTime();
                    lock.notifyAll();
                }
            }, "hermod-probe-" + i);
            thread.setDaemon(true);
            thread.start();
        }
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        int chosen = 0;
        synchronized (lock) {
            while (true) {
                int bestOk = -1;
                boolean earlierPending = false;
                boolean anyPending = false;
                for (int i = 0; i < n; i++) {
                    if (state[i] == 1 && bestOk < 0) bestOk = i;
                    if (state[i] == 0) {
                        anyPending = true;
                        if (bestOk < 0) earlierPending = true;
                    }
                }
                if (bestOk >= 0 && !earlierPending) { chosen = bestOk; break; }
                if (!anyPending) { chosen = bestOk >= 0 ? bestOk : 0; break; }
                long now = System.nanoTime();
                long waitUntil = bestOk >= 0 ? Math.min(deadline, firstOkAt[0] + preferEarlierMs * 1_000_000L) : deadline;
                long leftMs = (waitUntil - now) / 1_000_000L;
                if (leftMs <= 0) { chosen = bestOk >= 0 ? bestOk : 0; break; }
                try { lock.wait(Math.max(1L, leftMs)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); chosen = bestOk >= 0 ? bestOk : 0; break; }
            }
            for (var s : sockets) if (s != null) try { s.close(); } catch (IOException ignored) { /* abort remaining probes */ }
        }
        return targets.get(chosen).value();
    }
}
