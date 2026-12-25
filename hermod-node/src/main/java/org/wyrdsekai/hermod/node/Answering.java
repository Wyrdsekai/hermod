package org.wyrdsekai.hermod.node;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * This end of what is said with storage or a scanner that somebody borrowed, as PROTOCOL.md, section 9, writes it down: a
 * message is a word, how many bytes follow, and those bytes. It needs the way of the loan and nothing else of the system:
 * no program is started for it, so it is the same on every system on which Hermod runs.
 *
 * <p>Nothing hangs on the other machine: where nothing has moved for a minute, this ends by itself.</p>
 */
final class Answering implements AutoCloseable {

    /** The most that one message holds. */
    static final int PIECE = 65536;
    /** For so long nothing may move, and then the other machine counts as gone; whoever takes longer there says that it is still at work. Shorter where it is tried out. */
    static volatile Duration patience = Duration.ofSeconds(60);

    /** One message. */
    record Said(String word, byte[] body) {
        String text() { return new String(body, StandardCharsets.UTF_8); }
    }

    /** The other machine said why not: by a word of the protocol, and sometimes a little more. */
    static final class Refused extends IOException {
        private static final long serialVersionUID = 1;
        final String code, more;
        Refused(String said) {
            super("not done: " + said);
            int space = said.indexOf(' ');
            code = space < 0 ? said : said.substring(0, space);
            more = space < 0 ? "" : said.substring(space + 1);
        }
    }

    /** The connection ended before what was asked for was there whole. */
    static final class CutShort extends IOException {
        private static final long serialVersionUID = 1;
        CutShort() { super("the connection ended before it was done"); }
    }

    private final SocketChannel c;
    private final ByteBuffer in = ByteBuffer.allocate(PIECE);
    private final AtomicLong moved = new AtomicLong(System.nanoTime());
    private final Thread watches;
    private volatile boolean closed;

    /** @param way where the way of the loan waits at this machine */
    Answering(Path way) throws IOException {
        c = SocketChannel.open(UnixDomainSocketAddress.of(way));
        in.flip();
        long most = patience.toNanos();
        watches = new Thread(() -> { // a socket of this kind has no time after which it gives up by itself
            while (!closed) {
                long left = moved.get() + most - System.nanoTime();
                if (left <= 0) { close(); return; }
                try { Thread.sleep(Math.max(1, left / 1_000_000)); } catch (InterruptedException over) { return; }
            }
        }, "hermod-answering");
        watches.setDaemon(true);
        watches.start();
    }

    void say(String word) throws IOException { say(word, new byte[0], 0); }

    void say(String word, String body) throws IOException { var b = body.getBytes(StandardCharsets.UTF_8); say(word, b, b.length); }

    void say(String word, byte[] body, int n) throws IOException {
        if (n > PIECE) throw new IllegalArgumentException("that is too long to be asked for");
        moved.set(System.nanoTime());
        try {
            for (var all : new ByteBuffer[]{ByteBuffer.wrap((word + " " + n + "\n").getBytes(StandardCharsets.US_ASCII)), ByteBuffer.wrap(body, 0, n)}) while (all.hasRemaining()) { c.write(all); moved.set(System.nanoTime()); }
        } catch (IOException over) {
            // It takes no more. It may have said why before it closed, and that is what they are told.
            try { for (Said s; ; ) if ((s = next()).word().equals("no")) throw new Refused(shown(s)); } catch (Refused why) { throw why; } catch (IOException nothing) { throw new CutShort(); }
        }
    }

    /** What it says next; that it is still at work is passed over. */
    Said hear() throws IOException {
        moved.set(System.nanoTime());
        while (true) {
            var s = next();
            if (s.word().equals("no")) throw new Refused(shown(s));
            if (!s.word().equals("wait")) return s;
        }
    }

    /** The same, where only this word can follow. */
    Said hear(String word) throws IOException {
        var s = hear();
        if (!s.word().equals(word)) throw new IOException("the machine that lends it answered something else than it was asked");
        return s;
    }

    /** Whether something is there to be read: while much is sent, that can only be why it goes no further. */
    boolean hasSaid() throws IOException {
        if (in.hasRemaining()) return true;
        c.configureBlocking(false);
        try {
            in.clear();
            int n;
            try { n = c.read(in); } finally { in.flip(); }
            if (n > 0) moved.set(System.nanoTime());
            return n != 0;
        } catch (IOException over) {
            throw new CutShort();
        } finally {
            if (c.isOpen()) c.configureBlocking(true);
        }
    }

    private Said next() throws IOException {
        var line = new ByteArrayOutputStream();
        for (byte b; (b = one()) != '\n'; ) {
            if (line.size() >= 40) throw new IOException("the machine that lends it answered something else than it was asked");
            line.write(b);
        }
        var said = line.toString(StandardCharsets.ISO_8859_1);
        if (!said.matches("[a-z]{1,16} (0|[1-9][0-9]{0,4})") || Integer.parseInt(said.substring(said.indexOf(' ') + 1)) > PIECE) throw new IOException("the machine that lends it answered something else than it was asked");
        var body = new byte[Integer.parseInt(said.substring(said.indexOf(' ') + 1))];
        for (int at = 0; at < body.length; ) {
            if (!in.hasRemaining()) more();
            int n = Math.min(in.remaining(), body.length - at);
            in.get(body, at, n);
            at += n;
        }
        return new Said(said.substring(0, said.indexOf(' ')), body);
    }

    private byte one() throws IOException {
        if (!in.hasRemaining()) more();
        return in.get();
    }

    private void more() throws IOException {
        in.clear();
        int n = -1;
        try { n = c.read(in); } catch (IOException over) { /* it ended, or nothing came for too long */ } finally { in.flip(); }
        if (n <= 0) throw new CutShort();
        moved.set(System.nanoTime());
    }

    /** Why not, as far as it can be one of the words that are written down: letters, digits and spaces. */
    private static String shown(Said s) {
        var why = new String(s.body(), StandardCharsets.ISO_8859_1);
        return why.matches("[a-z]{1,16}( [a-z0-9 ]{1,200})?") ? why : "failed";
    }

    @Override
    public void close() {
        closed = true;
        try { c.close(); } catch (IOException e) { /* it is closed */ }
        watches.interrupt();
    }
}
