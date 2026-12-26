package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.Keys;
import org.wyrdsekai.hermod.Signs;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The page for phones. Each phone has a key of its own, which never leaves it, and signs with it whatever its person says
 * yes to: what is asked here, what is asked of other machines, and what is written into the house list. This machine holds
 * nobody's key, so nothing can be signed while no phone has the page open. But the page itself comes from here: whoever
 * runs this machine could have an open page sign something else than it shows. It is to be trusted like a computer at
 * which one types a PIN.
 */
final class PageServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(PageServer.class);
    static final int PORT = 4243;
    private static final Duration FRESH = Duration.ofMinutes(2);
    private static final Duration A_PHONE_SIGNS = Duration.ofMinutes(2);
    /** How long a phone waits for an answer before it is told to ask once more: a browser gives up on longer silences. */
    private static final Duration A_BREATH = Duration.ofSeconds(20);
    /** How long an answer is kept for a phone that was away for a moment. */
    private static final Duration KEPT = Duration.ofMinutes(2);
    private static final int AT_ONCE = 8;
    private static final int LARGEST = 200_000;
    private static final Map<String, String> FILES = Map.of("/", "page.html text/html; charset=utf-8", "/page.js", "page.js text/javascript; charset=utf-8", "/page.css", "page.css text/css; charset=utf-8",
        "/words.txt", "words.txt text/plain; charset=utf-8", "/app.webmanifest", "app.webmanifest application/manifest+json", "/icon.svg", "icon.svg image/svg+xml", "/icon.png", "icon.png image/png");

    /** One HTTPS address where this machine serves the page, with its self-signed authority (base64 DER) or empty if publicly trusted. */
    record PageWay(String url, String authority) {}

    /** Whoever answers what a phone asks. */
    interface Answers {
        /** The public key, if it is this person's now and they are in the house. */
        java.util.Optional<byte[]> keyOf(String personId, String keyId);
        /**
         * Answer. It may ask the phone to sign, as often as it needs.
         *
         * @param pieces takes what is written of the answer as it comes, to be given to the phone when it next asks
         */
        JsonNode answer(String personId, Signs phone, String what, Map<String, String> args, java.util.function.Consumer<String> pieces) throws Exception;
        String houseId();
        String houseName();
        String nameOf(String personId);
        /** A program's own page that is kept here for a browser to fetch, by the name that it was kept under. */
        default java.util.Optional<String> framed(String name) { return java.util.Optional.empty(); }
        /** Every URL at which this machine serves the page, home first, for paired apps to roam across networks. */
        default java.util.List<PageWay> ways() { return java.util.List.of(); }
    }

    /** One thing that a phone asked, for as long as that needs its signature. */
    private static final class Talk implements Signs {
        final String keyId;
        final byte[] key;
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition changed = lock.newCondition();
        /** What the phone is to be told; it stays until the phone has done it, so that it can ask again. */
        private ObjectNode said;
        private byte[] asked;
        private byte[] signed;
        private Instant over;
        /** What was written of the answer since the phone last asked, for a phone that reads along. */
        private final StringBuilder more = new StringBuilder();

        Talk(String keyId, byte[] key) { this.keyId = keyId; this.key = key; }

        @Override public String id() { return keyId; }

        @Override
        public byte[] sign(byte[] data) {
            return locked(() -> {
                signed = null;
                asked = data;
                said = LocalSocket.JSON.createObjectNode().put("sign", Base64.getEncoder().encodeToString(data));
                changed.signalAll();
                waitFor(A_PHONE_SIGNS, () -> signed != null);
                said = null;
                if (signed == null) throw new IllegalStateException("the phone did not sign");
                return signed;
            });
        }

        /** A phone whose connection broke may send one twice, and then the first is not the answer to the second question. */
        void signature(byte[] s) {
            locked(() -> {
                if (said == null || !said.has("sign") || !Keys.verify(key, asked, s)) return null;
                signed = s;
                said = null;
                changed.signalAll();
                return null;
            });
        }

        void end(ObjectNode o, Instant now) {
            locked(() -> {
                said = o;
                over = now;
                changed.signalAll();
                return null;
            });
        }

        /** Something more was written of the answer. The phone is given it when it next asks, with whatever came besides. */
        void piece(String text) {
            locked(() -> {
                more.append(text);
                changed.signalAll();
                return null;
            });
        }

        boolean isOver(Instant since) { return locked(() -> over != null && over.isBefore(since)); }

        boolean goesOn() { return locked(() -> over == null); }

        /** What there is to say, or null after a while. */
        ObjectNode next() {
            return locked(() -> {
                waitFor(A_BREATH, () -> said != null || more.length() > 0);
                // What was written so far goes first, and the phone asks again: also when the answer is there already, which then ends it.
                if (more.length() > 0) {
                    var o = LocalSocket.JSON.createObjectNode().put("wait", true).put("more", more.toString());
                    more.setLength(0);
                    return o;
                }
                return said == null ? null : said.deepCopy();
            });
        }

        private <T> T locked(Supplier<T> work) {
            lock.lock();
            try { return work.get(); } finally { lock.unlock(); }
        }

        private void waitFor(Duration most, BooleanSupplier until) {
            try {
                for (long left = most.toNanos(); !until.getAsBoolean() && left > 0; ) left = changed.awaitNanos(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted");
            }
        }
    }

    private final TlsServer https;
    private final Answers answers;
    private final Pairings pairings;
    private final Clock clock;
    private final String machineId;
    private final PageCertificate certificate;

    /** The authority that the house made for this address, or nothing where the certificate is not the house's own. */
    byte[] authority() { return certificate.authority; }
    private final Map<String, Instant> seen;
    private final Map<String, Talk> talks = new ConcurrentHashMap<>();
    /** Those that do what a phone asked. A phone has few at once, and only a phone of the house has any. */
    private final ExecutorService work = Executors.newCachedThreadPool(r -> {
        var t = new Thread(r, "hermod-page");
        t.setDaemon(true);
        return t;
    });

    PageServer(String address, int port, PageCertificate certificate, String machineId, Answers answers, Pairings pairings, Map<String, Instant> seen, Clock clock) throws IOException {
        this.seen = seen;
        this.answers = answers;
        this.pairings = pairings;
        this.clock = clock;
        this.machineId = machineId;
        this.certificate = certificate;
        https = new TlsServer("hermod-page", address, port, certificate.context(), (q, r) -> {
            try { serve(q, r); }
            catch (IllegalArgumentException | IllegalStateException e) { send(r, 400, LocalSocket.JSON.createObjectNode().put("error", e.getMessage())); }
            catch (RuntimeException e) {
                log.warn("hermod: the page could not answer", e);
                send(r, 500, LocalSocket.JSON.createObjectNode().put("error", "something went wrong here"));
            }
        });
    }

    int port() { return https.port(); }

    private void serve(TlsServer.Request x, TlsServer.Reply r) throws IOException {
        var path = x.path();
        // Nothing here is shown inside another page, and the only thing that this page shows inside itself is from here: a program's own page, below.
        r.with("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; manifest-src 'self'; frame-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        r.with("X-Content-Type-Options", "nosniff");
        r.with("Referrer-Policy", "no-referrer");
        r.with("Cache-Control", "no-store");
        boolean get = x.method().equals("GET") || x.method().equals("HEAD");
        if (get && path.startsWith("/frame/")) {
            // A program's own page. Its rules are said with it, so that they hold however it is opened; and a browser that says what it fetches for is given it for a frame only.
            var page = answers.framed(path.substring("/frame/".length()));
            var wanted = x.header("sec-fetch-dest");
            r.with("Content-Security-Policy", Framed.SERVED);
            if (page.isEmpty() || !wanted.isEmpty() && !wanted.equals("iframe")) send(r, 404, LocalSocket.JSON.createObjectNode().put("error", "there is nothing here"));
            else r.send(200, "text/html; charset=utf-8", page.get().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } else if (get && FILES.containsKey(path)) {
            var f = FILES.get(path).split(" ", 2);
            try (var in = PageServer.class.getResourceAsStream(f[0])) { r.send(200, f[1], in.readAllBytes()); }
        } else if (get && path.equals("/hermod.crt") && certificate.authority != null) {
            r.send(200, "application/x-x509-ca-cert", certificate.forPhones());
        } else if (x.method().equals("POST")) {
            // A page of another site could otherwise send something here from the phone of somebody at home.
            if (!x.header("content-type").startsWith("application/json")) throw new IllegalArgumentException("this is not for you");
            if (x.length() < 0 || x.length() > LARGEST) throw new IllegalArgumentException("that is too much");
            JsonNode q;
            try { q = LocalSocket.JSON.readTree(x.body().readNBytes((int) x.length())); } catch (com.fasterxml.jackson.core.JacksonException e) { throw new IllegalArgumentException("that cannot be read"); }
            send(r, 200, switch (path) {
                case "/about" -> LocalSocket.JSON.createObjectNode().put("houseId", answers.houseId()).put("machineId", machineId).put("own", certificate.authority != null);
                case "/pairing" -> pairing(q);
                case "/pair" -> pair(q);
                case "/call" -> call(q, r);
                case "/talk" -> talk(q);
                default -> throw new IllegalArgumentException("there is nothing here");
            });
        } else {
            send(r, 404, LocalSocket.JSON.createObjectNode().put("error", "there is nothing here"));
        }
    }

    private static void send(TlsServer.Reply r, int status, JsonNode o) throws IOException { r.send(status, "application/json", LocalSocket.JSON.writeValueAsBytes(o)); }

    // ── a phone that has no key yet ──

    private ObjectNode pairing(JsonNode q) {
        var s = pairings.slot(q.path("id").asText());
        if (s == null || s.kind().equals("type")) throw new IllegalArgumentException("this QR code is good no more; show a new one");
        // Somebody new, or a further phone, is told before they write down any words. One who is to be confirmed goes on: their answer is refused, and they look for themselves what came of it.
        if (!s.over().isEmpty() && !s.kind().equals("confirm")) throw new Pairings.Taken();
        return LocalSocket.JSON.createObjectNode().put("kind", s.kind()).put("name", s.name()).put("house", answers.houseName()).put("houseId", answers.houseId()).put("machineId", machineId)
            .put("personId", s.personId()).put("person", answers.nameOf(s.personId()));
    }

    private ObjectNode pair(JsonNode q) {
        pairing(q); // what is waited for here, and not what is typed at this machine, of which others know the id
        var a = Pairings.read(q);
        pairings.scanned(q.path("id").asText(), a, answers.houseId()); // also of one that comes too late
        pairings.answer(q.path("id").asText(), a);
        return LocalSocket.JSON.createObjectNode().put("ok", true);
    }

    // ── a phone that has one ──

    /** Everything a phone asks is signed by it, for this machine, once. */
    private ObjectNode call(JsonNode q, TlsServer.Reply r) throws IOException {
        var person = q.path("person").asText();
        var keyId = q.path("key").asText();
        var what = q.path("what").asText();
        var args = q.path("args").asText("{}");
        var nonce = q.path("nonce").asText();
        var at = Instant.ofEpochMilli(q.path("at").asLong());
        var now = clock.instant();
        // First, so that a phone hears of its clock also while the house does not know it: before it answers a picture by which its person comes back.
        if (Duration.between(at, now).abs().compareTo(FRESH) > 0) throw new IllegalArgumentException("the clock of this phone is wrong by more than two minutes");
        var key = answers.keyOf(person, keyId).orElseThrow(() -> new IllegalArgumentException("the house does not know this phone any more"));
        if (!Keys.verify(key, callBytes(answers.houseId(), machineId, person, keyId, q.path("at").asLong(), nonce, what, args), Base64.getDecoder().decode(q.path("signature").asText()))) throw new IllegalArgumentException("that was not signed by this phone");
        synchronized (seen) {
            seen.values().removeIf(t -> t.isBefore(now.minus(FRESH.multipliedBy(2))));
            if (!nonce.matches("[0-9a-f]{32}") || seen.putIfAbsent(keyId + nonce, now) != null) throw new IllegalArgumentException("that was asked before");
        }
        r.isKnown();
        var all = new HashMap<String, String>();
        LocalSocket.JSON.readTree(args).fields().forEachRemaining(e -> { if (!e.getValue().isNull()) all.put(e.getKey(), e.getValue().asText()); });
        talks.values().removeIf(t -> t.isOver(now.minus(KEPT)));
        if (talks.values().stream().filter(t -> t.keyId.equals(keyId) && t.goesOn()).count() >= AT_ONCE) throw new IllegalArgumentException("this phone has asked for much already; wait a moment");
        var t = new Talk(keyId, key);
        var id = Keys.randomId();
        talks.put(id, t);
        work.execute(() -> {
            var o = LocalSocket.JSON.createObjectNode();
            try {
                var data = answers.answer(person, t, what, all, t::piece);
                if (what.equals("me") && data instanceof ObjectNode m) {
                    var ways = answers.ways();
                    if (!ways.isEmpty()) {
                        var list = m.putArray("ways");
                        for (var w : ways) list.addObject().put("url", w.url()).put("authority", w.authority());
                    }
                }
                o.set("data", data);
            } catch (IllegalArgumentException | IllegalStateException | IOException e) {
                o.put("error", e.getMessage() == null ? "it did not work" : e.getMessage());
            } catch (Exception e) {
                log.warn("hermod: something that a phone asked failed", e);
                o.put("error", "something went wrong here");
            }
            t.end(o, clock.instant());
        });
        return next(id, t);
    }

    private ObjectNode talk(JsonNode q) {
        var id = q.path("talk").asText();
        var t = talks.get(id);
        if (t == null) throw new IllegalArgumentException("that is over");
        if (q.has("signature")) t.signature(Base64.getDecoder().decode(q.path("signature").asText()));
        return next(id, t);
    }

    /** The answer, or what the phone must sign first, or that it is still being worked on: a model may take minutes. */
    private static ObjectNode next(String id, Talk t) {
        var o = t.next();
        if (o == null) o = LocalSocket.JSON.createObjectNode().put("wait", true);
        return o.has("sign") || o.has("wait") ? o.put("talk", id) : o;
    }

    /** What a phone signs when it asks something: the usual form, so that it can be taken for nothing else. */
    static byte[] callBytes(String houseId, String machineId, String person, String keyId, long at, String nonce, String what, String args) {
        var out = new ByteArrayOutputStream();
        var d = new DataOutputStream(out);
        try {
            for (var s : new String[]{"hermod/3", "page", houseId, machineId, person, keyId}) text(d, s);
            d.writeLong(at);
            for (var s : new String[]{nonce, what}) text(d, s);
            var hash = MessageDigest.getInstance("SHA-256").digest(args.getBytes(StandardCharsets.UTF_8));
            d.writeInt(hash.length);
            d.write(hash);
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static void text(DataOutputStream d, String s) throws IOException {
        var b = s.getBytes(StandardCharsets.UTF_8);
        d.writeInt(b.length);
        d.write(b);
    }

    @Override
    public void close() {
        https.close();
        work.shutdownNow();
    }
}
