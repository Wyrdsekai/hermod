package org.wyrdsekai.hermod.node;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A small HTTPS server for other devices in the house. Java's own has one time limit for a connection that says nothing
 * and for a large file that is on its way; here whoever says nothing is let go, and a file may take as long as it keeps
 * coming at a fair speed. Strangers have half of the connections between them, so they cannot keep out the devices that
 * this machine knows, and none of these has so many that there are none for the others.
 *
 * <p>It takes HTTP/1.1. A body has a length, or comes in pieces, as restic sends the empty one with which it begins.</p>
 */
final class TlsServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(TlsServer.class);
    private static final int MOST = 200;
    private static final int MOST_OF_STRANGERS = 100;
    private static final int MOST_OF_ONE = 40;
    private static final int MOST_KNOWN = 1000;
    /** For the whole of what comes before a body, from its first byte or from the beginning of the connection. */
    private static final Duration TO_ASK = Duration.ofSeconds(10);
    private static final Duration BETWEEN_REQUESTS = Duration.ofSeconds(60);
    /** For a body or an answer: so long, and more for a large one, at no less than so many bytes a second. */
    private static final Duration TO_CARRY = Duration.ofSeconds(30);
    private static final long SLOWEST = 50_000;
    /** A model may take its time. */
    private static final Duration TO_WORK = Duration.ofMinutes(20);
    private static final int LONGEST_LINE = 8_192;
    private static final int MOST_HEADERS = 100;
    private static final int WORTH_READING = 1 << 20;

    /** Answers one request. */
    interface Handler { void handle(Request q, Reply r) throws IOException; }

    /**
     * A request.
     *
     * @param path    without the query
     * @param headers by their names in lower case
     * @param length  how long its body is; -1 when that is not said beforehand
     */
    record Request(String method, String path, String query, Map<String, String> headers, long length, InputStream body) {
        String header(String name) { return headers.getOrDefault(name, ""); }
    }

    /** Where the answer goes, once. */
    static final class Reply {
        private final One one;
        private final OutputStream out;
        private final boolean head;
        private final Map<String, String> headers = new LinkedHashMap<>();
        private boolean begun;
        private boolean last;

        private Reply(One one, OutputStream out, boolean head) {
            this.one = one;
            this.out = out;
            this.head = head;
        }

        /** Whoever asked has shown that they belong here. Their device is no stranger from now on. */
        void isKnown() { one.server.known(one); }

        Reply with(String name, String value) {
            if ((name + value).chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("not a header");
            headers.put(name, value);
            return this;
        }

        void send(int status, String type, byte[] body) throws IOException {
            if (type != null) with("Content-Type", type);
            begin(status, body.length).write(head ? new byte[0] : body);
        }

        void send(int status) throws IOException { send(status, null, new byte[0]); }

        /** Begin an answer of that length. What is written after it is the body; to a HEAD nothing is to be written. */
        OutputStream begin(int status, long length) throws IOException {
            if (begun) throw new IOException("this has been answered");
            begun = true;
            var s = new StringBuilder("HTTP/1.1 ").append(status).append(' ').append(status < 400 ? "OK" : "No").append("\r\n");
            headers.forEach((k, v) -> s.append(k).append(": ").append(v).append("\r\n"));
            s.append("Content-Length: ").append(length).append("\r\n");
            if (last) s.append("Connection: close\r\n");
            one.until(TO_CARRY.plusSeconds(length / SLOWEST));
            out.write(s.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
            return out;
        }
    }

    /** A connection, and until when it has for what it is doing. Nothing else would end a write to somebody who does not read. */
    private static final class One {
        final TlsServer server;
        final SSLSocket socket;
        final InetAddress from;
        boolean stranger;
        volatile long end;

        One(TlsServer server, SSLSocket socket, InetAddress from, boolean stranger) {
            this.server = server;
            this.socket = socket;
            this.from = from;
            this.stranger = stranger;
            until(TO_ASK);
        }

        void until(Duration d) { end = System.nanoTime() + d.toNanos(); }
    }

    private final SSLServerSocket server;
    private final Handler handler;
    private final Map<InetAddress, Integer> held = new HashMap<>();
    private int strangers;
    /** The addresses of devices that have shown that they belong here, the latest last. */
    private final Set<InetAddress> known = new java.util.LinkedHashSet<>();
    private final Set<One> open = ConcurrentHashMap.newKeySet();
    private final ExecutorService threads;
    private final ScheduledExecutorService watch = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "hermod-watch-connections");
        t.setDaemon(true);
        return t;
    });

    TlsServer(String name, String address, int port, SSLContext tls, Handler handler) throws IOException {
        this.handler = handler;
        server = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket();
        server.setReuseAddress(true);
        server.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
        server.bind(new InetSocketAddress(InetAddress.getByName(address), port), 50);
        threads = new ThreadPoolExecutor(1, MOST + 1, 10, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            var t = new Thread(null, r, name, 256 << 10);
            t.setDaemon(true);
            return t;
        });
        threads.execute(this::accept);
        watch.scheduleWithFixedDelay(() -> { for (var o : open) if (System.nanoTime() - o.end > 0) cut(o.socket); }, 1, 1, TimeUnit.SECONDS);
    }

    int port() { return server.getLocalPort(); }

    private void accept() {
        while (!server.isClosed()) {
            try {
                var s = (SSLSocket) server.accept();
                var from = s.getInetAddress();
                One o;
                synchronized (held) {
                    boolean stranger = !known.contains(from);
                    if (held.getOrDefault(from, 0) >= MOST_OF_ONE || stranger && strangers >= MOST_OF_STRANGERS) o = null;
                    else {
                        held.merge(from, 1, Integer::sum);
                        if (stranger) strangers++;
                        o = new One(this, s, from, stranger);
                        open.add(o);
                    }
                }
                if (o == null) { cut(s); continue; }
                try { threads.execute(() -> { try { serve(o); } finally { letGo(o); } }); } catch (RejectedExecutionException full) { letGo(o); }
            } catch (IOException e) {
                if (!server.isClosed()) log.debug("hermod: a connection did not come about: {}", e.getMessage());
            }
        }
    }

    private void known(One o) {
        synchronized (held) {
            known.remove(o.from);
            known.add(o.from);
            if (known.size() > MOST_KNOWN) known.remove(known.iterator().next());
            if (o.stranger) strangers--;
            o.stranger = false;
        }
    }

    private void letGo(One o) {
        synchronized (held) {
            if (!open.remove(o)) return;
            held.computeIfPresent(o.from, (a, n) -> n == 1 ? null : n - 1);
            if (o.stranger) strangers--;
        }
        try { o.socket.close(); } catch (IOException e) { /* it is gone already */ }
    }

    /** At once, and without the farewell that TLS has: it would wait behind what cannot be written. */
    private static void cut(SSLSocket s) {
        try {
            s.setSoLinger(true, 0);
            s.close();
        } catch (IOException e) { /* it is gone already */ }
    }

    private void serve(One o) {
        try {
            o.socket.setTcpNoDelay(true);
            var in = new BufferedInputStream(o.socket.getInputStream(), 16 << 10);
            var out = new BufferedOutputStream(o.socket.getOutputStream(), 64 << 10);
            for (boolean more = true; more; ) {
                more = one(o, in, out);
                out.flush();
                o.until(BETWEEN_REQUESTS);
            }
        } catch (IOException | RuntimeException e) {
            if (!(e instanceof SocketException)) log.debug("hermod: a connection ended: {}", e.getMessage());
        }
    }

    /** Whether another may come on the same connection. */
    private boolean one(One o, InputStream in, OutputStream out) throws IOException {
        in.mark(1);
        if (in.read() < 0) return false;
        in.reset();
        o.until(TO_ASK);
        var first = line(in);
        if (first == null) return false;
        var p = first.split(" ");
        var headers = new TreeMap<String, String>();
        boolean good = p.length == 3 && p[2].equals("HTTP/1.1") && p[1].startsWith("/");
        for (int i = 0; ; i++) {
            var l = line(in);
            if (l == null || i > MOST_HEADERS) return false;
            if (l.isEmpty()) break;
            int colon = l.indexOf(':');
            if (colon < 1 || headers.put(l.substring(0, colon).toLowerCase(java.util.Locale.ROOT), l.substring(colon + 1).strip()) != null && l.regionMatches(true, 0, "content-length", 0, 14)) good = false;
        }
        long length = 0;
        if (headers.containsKey("content-length")) try { length = Long.parseLong(headers.get("content-length")); } catch (NumberFormatException e) { good = false; }
        var r = new Reply(o, out, p[0].equals("HEAD"));
        r.last = headers.getOrDefault("connection", "").equalsIgnoreCase("close");
        boolean pieces = headers.getOrDefault("transfer-encoding", "").equalsIgnoreCase("chunked");
        // Both at once would mean that somebody is to be misled about where this request ends.
        if (!good || length < 0 || headers.containsKey("transfer-encoding") && (!pieces || headers.containsKey("content-length"))) {
            r.last = true;
            r.send(400);
            return false;
        }
        if (headers.getOrDefault("expect", "").equalsIgnoreCase("100-continue")) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }
        int q = p[1].indexOf('?');
        var body = new Body(o, in, length, pieces);
        o.until(length > 0 || pieces ? TO_CARRY.plusSeconds(length / SLOWEST) : TO_WORK);
        handler.handle(new Request(p[0], q < 0 ? p[1] : p[1].substring(0, q), q < 0 ? "" : p[1].substring(q + 1), headers, pieces ? -1 : length, body), r);
        if (!r.begun) r.send(500);
        if (r.last) return false;
        if (body.left > WORTH_READING) { // refused before it had all come: whoever is still sending must get to hear why
            out.flush();
            o.until(Duration.ofSeconds(3));
            var drop = new byte[64 << 10];
            for (long end = System.nanoTime() + 2_000_000_000L; body.left > 0 && System.nanoTime() < end; ) if (body.read(drop, 0, drop.length) < 0) break;
            return false;
        }
        if (pieces) return body.readNBytes(WORTH_READING).length < WORTH_READING;
        body.skipNBytes(body.left);
        return true;
    }

    /** One line without its end; null when nothing comes any more. */
    private static String line(InputStream in) throws IOException {
        var b = new StringBuilder();
        for (int c; (c = in.read()) >= 0; ) {
            if (c == '\n') return b.length() > 0 && b.charAt(b.length() - 1) == '\r' ? b.substring(0, b.length() - 1) : b.toString();
            if (b.length() >= LONGEST_LINE) throw new IOException("too long a line");
            b.append((char) c);
        }
        return null;
    }

    /** So many bytes of a connection, and not what comes after them. */
    private static final class Body extends InputStream {
        private final One one;
        private final InputStream in;
        private final boolean pieces;
        private boolean begun;
        private boolean over;
        /** Of the whole, or of this piece. */
        private long left;

        Body(One one, InputStream in, long length, boolean pieces) {
            this.one = one;
            this.in = in;
            this.left = length;
            this.pieces = pieces;
        }

        /** Whether there is more to read. Between two pieces stands how long the next one is, and after the last a nought. */
        private boolean more() throws IOException {
            if (left > 0 || !pieces || over) return left > 0;
            if (begun && !"".equals(line(in))) throw new IOException("a piece is longer than it says");
            begun = true;
            var l = line(in);
            if (l == null || !l.split(";", 2)[0].strip().matches("[0-9a-fA-F]{1,8}")) throw new IOException("a piece without a length");
            left = Long.parseLong(l.split(";", 2)[0].strip(), 16);
            if (left > 0) return true;
            for (int i = 0; !"".equals(l = line(in)); i++) if (l == null || i > MOST_HEADERS) throw new IOException("it ended in the middle");
            over = true;
            one.until(TO_WORK);
            return false;
        }

        /** When it has all come, whatever is done with it may take longer. */
        private void came(int n) {
            left -= n;
            if (left == 0 && !pieces) one.until(TO_WORK);
        }

        @Override public int read() throws IOException {
            if (!more()) return -1;
            int c = in.read();
            if (c < 0) throw new IOException("it ended in the middle");
            came(1);
            return c;
        }

        @Override public int read(byte[] b, int at, int most) throws IOException {
            if (most == 0) return 0;
            if (!more()) return -1;
            int n = in.read(b, at, (int) Math.min(most, left));
            if (n < 0) throw new IOException("it ended in the middle");
            came(n);
            return n;
        }
    }

    @Override
    public void close() {
        try { server.close(); } catch (IOException e) { /* then nobody comes any more either */ }
        watch.shutdownNow();
        threads.shutdownNow();
        for (var o : open) cut(o.socket);
    }
}
