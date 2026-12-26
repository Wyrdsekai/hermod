package org.wyrdsekai.hermod.node;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Passes raw TCP bytes from a second address of this machine (such as its Tailscale address) straight to the primary
 * address where {@code nats-server} listens. Because {@code nats-server} binds only one address and must not bind
 * {@code 0.0.0.0}, this lets a carrier answer on a second network without opening any unintended interface and while
 * keeping end-to-end TLS and NKey authentication untouched inside {@code nats-server}.
 *
 * <p>If the secondary address is not up yet (for example, {@code tailscaled} has not finished starting at boot), this
 * keeps retrying quietly in the background and begins accepting as soon as the address appears.</p>
 */
final class Forwarder implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Forwarder.class);
    private static final int MOST_CONNECTIONS = 128;
    private static final int CONNECT_TIMEOUT_MS = 3_000;
    private static final Duration DEFAULT_RETRY = Duration.ofSeconds(3);
    private static final AtomicInteger THREAD_ID = new AtomicInteger();

    private final String listenHost;
    private final int listenPort;
    private final String targetHost;
    private final int targetPort;
    private final Duration retry;
    private final Semaphore slots = new Semaphore(MOST_CONNECTIONS);
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final ExecutorService pipes = Executors.newCachedThreadPool(r -> {
        var t = new Thread(r, "hermod-forward-" + THREAD_ID.incrementAndGet());
        t.setDaemon(true);
        return t;
    });
    private final Thread loop;
    private volatile ServerSocket server;
    private volatile boolean bound;
    private volatile boolean closed;

    Forwarder(String listenAddress, String targetAddress) { this(listenAddress, targetAddress, DEFAULT_RETRY); }

    Forwarder(String listenAddress, String targetAddress, Duration retry) {
        this.listenHost = hostOf(listenAddress);
        this.listenPort = portOf(listenAddress);
        this.targetHost = hostOf(targetAddress);
        this.targetPort = portOf(targetAddress);
        this.retry = retry;
        this.loop = new Thread(this::run, "hermod-forward-accept-" + listenAddress);
        this.loop.setDaemon(true);
        this.loop.start();
    }

    /** Whether the secondary address is bound and accepting connections right now. */
    boolean isBound() { return bound && !closed; }

    String listenAddress() { return format(listenHost, listenPort); }

    String targetAddress() { return format(targetHost, targetPort); }

    private void run() {
        boolean warned = false;
        while (!closed) {
            ServerSocket s = null;
            try {
                s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(InetAddress.getByName(listenHost), listenPort), 64);
                server = s;
                bound = true;
                if (warned) log.info("hermod: the message server is now also reached at {}", listenAddress());
                warned = false;
                while (!closed) {
                    var client = s.accept();
                    if (closed) { quietClose(client); break; }
                    if (!slots.tryAcquire()) { quietClose(client); continue; }
                    open.add(client);
                    pipes.execute(() -> bridge(client));
                }
            } catch (IOException e) {
                bound = false;
                if (!closed && !warned) {
                    log.warn("hermod: waiting for {} for the message server ({})", listenAddress(), e.getMessage());
                    warned = true;
                }
            } finally {
                bound = false;
                if (s != null) try { s.close(); } catch (IOException ignored) { /* closing */ }
                if (server == s) server = null;
            }
            if (!closed) {
                try { Thread.sleep(retry.toMillis()); } catch (InterruptedException e) { if (closed) break; }
            }
        }
    }

    private void bridge(Socket client) {
        Socket upstream = null;
        try {
            client.setTcpNoDelay(true);
            upstream = new Socket();
            upstream.setTcpNoDelay(true);
            open.add(upstream);
            upstream.connect(new InetSocketAddress(InetAddress.getByName(targetHost), targetPort), CONNECT_TIMEOUT_MS);
            final Socket up = upstream;
            var back = pipes.submit(() -> copy(up, client));
            copy(client, up);
            try { up.shutdownOutput(); } catch (IOException ignored) { /* may already be closed */ }
            try { back.get(); } catch (Exception ignored) { /* done */ }
        } catch (IOException ignored) {
            // Connection dropped or upstream unavailable: both ends close cleanly below.
        } finally {
            open.remove(client);
            quietClose(client);
            if (upstream != null) {
                open.remove(upstream);
                quietClose(upstream);
            }
            slots.release();
        }
    }

    private static void copy(Socket from, Socket to) {
        byte[] buf = new byte[16_384];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
            // Peer closed or aborted.
        }
    }

    private static void quietClose(Socket s) { try { s.close(); } catch (IOException ignored) { /* closing */ } }

    static String hostOf(String address) {
        int colon = address.lastIndexOf(':');
        if (colon <= 0) throw new IllegalArgumentException("not a host and port: " + address);
        var h = address.substring(0, colon);
        return h.startsWith("[") && h.endsWith("]") ? h.substring(1, h.length() - 1) : h;
    }

    static int portOf(String address) {
        int colon = address.lastIndexOf(':');
        if (colon <= 0) throw new IllegalArgumentException("not a host and port: " + address);
        return Integer.parseInt(address.substring(colon + 1));
    }

    private static String format(String host, int port) { return (host.contains(":") ? "[" + host + "]" : host) + ":" + port; }

    @Override
    public void close() {
        closed = true;
        bound = false;
        var s = server;
        if (s != null) try { s.close(); } catch (IOException ignored) { /* closing */ }
        loop.interrupt();
        open.forEach(Forwarder::quietClose);
        open.clear();
        pipes.shutdownNow();
    }
}
