package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.SignedNotice;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Signed release notices for the administrator's command line. There is deliberately no caller in the service: a
 * daemon never fetches these, and a phone page never causes a fetch. A fresh cached notice is used without a network;
 * an absent, stale or invalid cache fails quietly and is never an emergency by itself.
 */
final class Notices {

    /** Where Wyrdsekai publishes the signed notice. */
    static final String DEFAULT_URL = "https://wyrdsekai.org/hermod/v1/notice";
    /** How long a verified notice may be used before the command line asks again. */
    static final Duration CACHE_FOR = Duration.ofHours(24);
    /** The largest signed envelope accepted, before decoding it. */
    static final int LARGEST = 64 * 1024;

    /** A notice and when it was fetched. The envelope, rather than its decoded fields, is kept. */
    record Cached(String envelope, Instant fetchedAt) {}

    /** What one command may print. */
    record View(String footer, String banner) {
        static final View NONE = new View("", "");
    }

    /** The small part of HTTP that can be replaced by a test. */
    interface Fetch {
        String get(URI url) throws IOException, InterruptedException;
    }

    private final Path cache;
    private final Clock clock;
    private final Function<String, String> environment;
    private final Fetch fetch;
    private final String currentVersion;
    private final byte[] publicKey;

    Notices(Path state, String currentVersion) {
        this(state, currentVersion, Clock.systemUTC(), System::getenv, Notices::get, null);
    }

    Notices(Path state, String currentVersion, Clock clock, Function<String, String> environment, Fetch fetch, byte[] publicKey) {
        this.cache = state.resolve("notice.json");
        this.currentVersion = currentVersion;
        this.clock = clock;
        this.environment = environment;
        this.fetch = fetch;
        this.publicKey = publicKey;
    }

    /**
     * Look for a notice once, synchronously. Offline mode and the machine's setting are checked before any HTTP work.
     * Every fetch, cache or validation failure produces no output: an unavailable notice service must not stop an
     * administrator from using Hermod. A correctly signed urgent notice is still shown when a newer fetch fails.
     */
    View look(boolean enabled) {
        if (!enabled || offline(environment)) return View.NONE;
        // Without a real embedded release key (and no test override), nothing can verify; do not open a network connection.
        if (publicKey == null && !SignedNotice.hasReleaseKey()) return View.NONE;
        var now = clock.instant();
        var old = read();
        if (old.isPresent() && fresh(old.get(), now)) return view(old.get());
        try {
            var envelope = fetch.get(url());
            // Verify before writing. A placeholder public key therefore leaves no apparently valid cache behind.
            verify(envelope, now);
            var fresh = new Cached(envelope, now);
            try { write(fresh); } catch (IOException readOnlyCache) { /* still show an already-verified notice */ }
            return view(fresh);
        } catch (Exception unavailable) {
            if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
            return old.map(this::view).orElse(View.NONE);
        }
    }

    /** Read only an already verified cached notice; never performs I/O outside the cache file. */
    View cached(boolean enabled) {
        if (!enabled || offline(environment)) return View.NONE;
        return read().map(this::view).orElse(View.NONE);
    }

    private URI url() {
        var said = environment.apply("HERMOD_NOTICE_URL");
        var url = said == null || said.isBlank() ? DEFAULT_URL : said.strip();
        try {
            var uri = URI.create(url);
            if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || !(uri.getScheme().equals("https") || uri.getScheme().equals("http") && isLocal(uri))) throw new IllegalArgumentException("not a notice address");
            return uri;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("HERMOD_NOTICE_URL is not an http or https address", e);
        }
    }

    static boolean isLocal(URI uri) {
        var host = uri.getHost();
        return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1") || host.equals("[::1]"));
    }

    /** Offline is exact and case-insensitive; unrelated values do not silently disable the safeguard. */
    static boolean offline(Function<String, String> environment) {
        return "1".equals(environment.apply("HERMOD_OFFLINE"));
    }

    private boolean fresh(Cached cached, Instant now) {
        return !cached.fetchedAt().isAfter(now.plus(Duration.ofMinutes(5)))
            && !cached.fetchedAt().isBefore(now.minus(CACHE_FOR));
    }

    private View view(Cached cached) {
        try {
            var notice = verify(cached.envelope(), clock.instant());
            if (!notice.appliesTo(currentVersion)) return View.NONE;
            boolean urgent = notice.severity() == SignedNotice.Severity.SECURITY
                || !notice.minSafe().isEmpty() && SignedNotice.compareVersions(currentVersion, notice.minSafe()) < 0;
            var banner = urgent ? "SECURITY NOTICE: " + notice.text() + "\n" : "";
            var footer = "";
            if (!notice.latest().isEmpty() && SignedNotice.compareVersions(currentVersion, notice.latest()) < 0)
                footer = "Hermod " + notice.latest() + " is available; you have " + currentVersion + ". Check: hermod upgrade --check\n";
            return new View(footer, banner);
        } catch (IllegalArgumentException invalid) {
            return View.NONE;
        }
    }

    private SignedNotice verify(String envelope, Instant now) {
        return publicKey == null ? SignedNotice.verify(envelope, now) : SignedNotice.verify(envelope, now, publicKey);
    }

    private Optional<Cached> read() {
        try {
            if (!Files.isRegularFile(cache) || Files.size(cache) > LARGEST + 1024) return Optional.empty();
            var tree = LocalSocket.JSON.readTree(Files.readString(cache, StandardCharsets.UTF_8));
            if (!tree.isObject() || tree.size() != 2 || !tree.path("envelope").isTextual() || !tree.path("fetchedAt").isTextual()) return Optional.empty();
            return Optional.of(new Cached(tree.path("envelope").asText(), Instant.parse(tree.path("fetchedAt").asText())));
        } catch (Exception bad) {
            return Optional.empty();
        }
    }

    private void write(Cached value) throws IOException {
        Files.createDirectories(cache.getParent());
        var fresh = Files.createTempFile(cache.getParent(), ".notice-", ".tmp");
        boolean kept = false;
        try {
            var tree = LocalSocket.JSON.createObjectNode().put("envelope", value.envelope()).put("fetchedAt", value.fetchedAt().toString());
            try (var out = Files.newOutputStream(fresh)) {
                LocalSocket.JSON.writeValue(out, tree);
            }
            try { Files.setPosixFilePermissions(fresh, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")); }
            catch (UnsupportedOperationException notPosix) { /* the directory and the account protect it there */ }
            Files.move(fresh, cache, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            kept = true;
        } finally {
            if (!kept) Files.deleteIfExists(fresh);
        }
    }

    private static String get(URI uri) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
            .header("Accept", "application/json").header("User-Agent", "Hermod-admin-cli").GET().build();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var in = response.body()) {
                if (response.statusCode() != 200) throw new IOException("the notice address answered " + response.statusCode());
                var body = in.readNBytes(LARGEST + 1);
                if (body.length == 0 || body.length > LARGEST) throw new IOException("the signed notice is empty or too large");
                return new String(body, StandardCharsets.UTF_8);
            }
        }
    }
}
