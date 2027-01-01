package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.ReleaseManifest;
import org.wyrdsekai.hermod.SignedNotice;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * The operator-driven {@code hermod upgrade} command. Verification and all downloads finish before the first install;
 * only then are carriers upgraded one at a time, followed by the other machines. The service is never asked to fetch or
 * execute release material.
 */
final class Upgrades {

    static final String DEFAULT_MANIFEST = "https://wyrdsekai.org/hermod/v1/release";
    private static final int LARGEST_METADATA = 1024 * 1024;
    private static final long LARGEST_ASSET = 1024L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 2;
    private static final Set<Integer> REDIRECT_CODES = Set.of(301, 302, 303, 307, 308);

    /** One machine in the rollout plan. */
    record Machine(String name, String id, String version, boolean carrier, boolean busy, boolean here, boolean there, String host) {}
    /** A verified release and the local files belonging to it. */
    record Staged(ReleaseManifest manifest, Path directory, Path nativeProgram, Path runtime, Path javaDist) {}
    /** The small network surface, replaced entirely in offline and ordering tests. */
    interface Source {
        String metadata(URI uri) throws IOException, InterruptedException;
        Path download(URI uri, Path to, long largest) throws IOException, InterruptedException;
    }
    /** The privileged boundary, replaced in tests. No unverified argument crosses it. */
    interface Installer {
        void install(Machine machine, Staged staged) throws IOException;
    }
    /** An action that may fail with an I/O error (used for local sudo warm-up). */
    interface IoAction { void run() throws IOException; }

    private final Install.Ask ask;
    private final UnaryOperator<String> prompt;
    private final Consumer<String> say;
    private final IoAction sudoFirst;
    private final Path cache;
    private final String currentVersion;
    private final Clock clock;
    private final Function<String, String> environment;
    private final Source source;
    private final Installer installer;
    private final byte[] publicKey;

    Upgrades(Install.Ask ask, UnaryOperator<String> prompt, Consumer<String> say, IoAction sudoFirst, Path cache, String currentVersion) {
        this(ask, prompt, say, sudoFirst, cache, currentVersion, Clock.systemUTC(), System::getenv, new HttpSource(), null, null);
    }

    Upgrades(Install.Ask ask, UnaryOperator<String> prompt, Consumer<String> say, Path cache, String currentVersion,
             Clock clock, Function<String, String> environment, Source source, Installer installer, byte[] publicKey) {
        this(ask, prompt, say, () -> {}, cache, currentVersion, clock, environment, source, installer, publicKey);
    }

    private Upgrades(Install.Ask ask, UnaryOperator<String> prompt, Consumer<String> say, IoAction sudoFirst, Path cache,
                     String currentVersion, Clock clock, Function<String, String> environment, Source source,
                     Installer installer, byte[] publicKey) {
        this.ask = ask;
        this.prompt = prompt;
        this.say = say;
        this.sudoFirst = sudoFirst;
        this.cache = cache;
        this.currentVersion = currentVersion;
        this.clock = clock;
        this.environment = environment;
        this.source = source;
        this.installer = installer == null ? this::install : installer;
        this.publicKey = publicKey;
    }

    /** Run a check or a rollout. A check never downloads an artifact and never calls the installer. */
    void run(List<String> names, Map<String, String> options) throws IOException, InterruptedException {
        if (Notices.offline(environment)) throw new IllegalArgumentException("HERMOD_OFFLINE=1: no release metadata or artifact is fetched");
        if (options.containsKey("native") && options.containsKey("java"))
            throw new IllegalArgumentException("--native and --java do not go together");
        boolean check = options.containsKey("check");
        if (check && (!names.isEmpty() || options.containsKey("force") || options.containsKey("native")
                || options.containsKey("java") || options.containsKey("no-runtime")))
            throw new IllegalArgumentException("--check takes no machines, --force, --native, --java or --no-runtime");
        var manifest = manifest(options.get("manifest"));
        var machines = plan(names, manifest);
        say.accept("release " + manifest.version() + ", released " + manifest.releasedAt());
        if (!manifest.minSafe().isEmpty() && SignedNotice.compareVersions(currentVersion, manifest.minSafe()) < 0)
            say.accept("this command runs a version older than the signed minimum safe version; upgrade this machine first");
        for (var m : machines) {
            var comparison = m.version().isEmpty() ? "version not reported"
                : SignedNotice.compareVersions(m.version(), manifest.version()) < 0 ? "older (" + m.version() + ")"
                : SignedNotice.compareVersions(m.version(), manifest.version()) == 0 ? "same (" + m.version() + ")"
                : "newer (" + m.version() + ")";
            say.accept((m.carrier() ? "carrier " : "then    ") + m.name() + "  " + comparison
                + (!m.there() ? "  away" : "") + (m.busy() ? "  busy" : ""));
        }
        if (check) return;
        boolean force = options.containsKey("force");
        var selected = new ArrayList<Machine>();
        for (var m : machines) {
            if (!m.there()) {
                if (names.isEmpty()) { say.accept("skip " + m.name() + ": it is away"); continue; }
                throw new IllegalArgumentException(m.name() + " is away; nothing was installed");
            }
            if (m.busy() && !force) { say.accept("skip " + m.name() + ": it is busy (use --force to upgrade it anyway)"); continue; }
            if (!m.version().isEmpty() && SignedNotice.compareVersions(m.version(), manifest.version()) > 0 && !force)
                throw new IllegalArgumentException(m.name() + " runs newer Hermod " + m.version() + "; a downgrade needs --force. Nothing was installed");
            selected.add(m);
        }
        if (selected.isEmpty()) { say.accept("nothing to upgrade"); return; }
        for (var m : selected) {
            if (!m.here() && m.host().isEmpty()) {
                throw new IllegalArgumentException("'" + m.name() + "' was not installed from here, so it cannot be reached over SSH; upgrade it there. Nothing was installed");
            }
        }
        try (var staged = stage(manifest, options)) {
            // Everything is verified before this loop. No later download can fail halfway through the house.
            for (var machine : selected) {
                say.accept("upgrade " + machine.name() + (machine.carrier() ? " (carrier)" : ""));
                installer.install(machine, staged.staged());
                say.accept(machine.name() + " answers after the install");
            }
        }
    }

    private ReleaseManifest manifest(String where) throws IOException, InterruptedException {
        String envelope;
        if (where == null || where.isBlank()) {
            envelope = source.metadata(URI.create(DEFAULT_MANIFEST));
        } else if (!where.contains("://")) {
            var path = Path.of(where);
            if (!Files.isRegularFile(path)) throw new IOException("the signed release manifest was not found: " + where);
            if (Files.size(path) > LARGEST_METADATA) throw new IOException("the signed release manifest is too large");
            envelope = Files.readString(path, StandardCharsets.UTF_8);
        } else {
            envelope = source.metadata(validateMetadataUri(where));
        }
        return publicKey == null ? ReleaseManifest.verify(envelope, clock.instant()) : ReleaseManifest.verify(envelope, clock.instant(), publicKey);
    }

    /** Only plain HTTPS (or loopback HTTP for local tests) with no credentials or fragments may serve a manifest. */
    static URI validateMetadataUri(String raw) {
        final URI uri;
        try { uri = URI.create(raw.strip()); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("manifest address is not a valid URL", e); }
        if (!uri.isAbsolute() || uri.isOpaque() || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || !("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()) && Notices.isLocal(uri))) {
            throw new IllegalArgumentException("manifest address must be https (or loopback http for local tests)");
        }
        return uri;
    }

    /** Resolve names once, then put every carrier before every other machine without disturbing their relative order. */
    List<Machine> plan(List<String> names, ReleaseManifest manifest) throws IOException {
        var status = ask.ask("status", Map.of("versions", "yes")).path("machines");
        var hosts = ask.ask("hosts", Map.of()).path("hosts");
        var byName = new LinkedHashMap<String, Machine>();
        for (var m : status) {
            var name = m.path("name").asText();
            var host = "";
            for (var h : hosts) if (h.path("name").asText().equalsIgnoreCase(name)) host = h.path("host").asText();
            byName.put(name.toLowerCase(Locale.ROOT), new Machine(name, m.path("id").asText(""), m.path("version").asText(""),
                m.path("carrier").asBoolean(false), m.path("busy").asBoolean(false), m.path("here").asBoolean(false),
                m.path("there").asBoolean(true), host));
        }
        var chosen = new ArrayList<Machine>();
        if (names.isEmpty()) chosen.addAll(byName.values());
        else for (var name : names) {
            var found = byName.get(name.toLowerCase(Locale.ROOT));
            if (found == null) throw new IllegalArgumentException("no reachable machine called '" + name + "'; nothing was installed");
            if (!chosen.contains(found)) chosen.add(found);
        }
        chosen.sort(Comparator.comparing((Machine m) -> !m.carrier()));
        return List.copyOf(chosen);
    }

    /** A closeable staging directory. It contains only verified files and is removed after the rollout. */
    private static final class Stage implements AutoCloseable {
        private final Path directory;
        private final Staged staged;
        private Stage(Path directory, Staged staged) { this.directory = directory; this.staged = staged; }
        private Staged staged() { return staged; }
        @Override public void close() throws IOException {
            if (!Files.exists(directory)) return;
            try (var paths = Files.walk(directory)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    private Stage stage(ReleaseManifest manifest, Map<String, String> options) throws IOException, InterruptedException {
        Files.createDirectories(cache.resolve("upgrades"));
        var directory = Files.createTempDirectory(cache.resolve("upgrades"), "verified-");
        try { Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------")); }
        catch (UnsupportedOperationException notPosix) { /* directory ACLs protect it on non-POSIX systems */ }
        boolean keep = false;
        try {
            var nativeName = "hermod-" + manifest.version() + "-linux-amd64.tar.gz";
            boolean wantNative = options.containsKey("native")
                || !options.containsKey("java") && manifest.assets().containsKey(nativeName);
            Path nativeProgram = wantNative ? asset(manifest, nativeName, directory) : null;
            var runtimeName = "java-linux-amd64.tar.gz";
            Path runtime = nativeProgram != null || options.containsKey("no-runtime") ? null : optionalAsset(manifest, runtimeName, directory);
            Path javaDist = null;
            if (nativeProgram == null) {
                var distName = "hermod-node-" + manifest.version() + ".tar.gz";
                var packed = asset(manifest, distName, directory);
                javaDist = unpack(packed, directory.resolve("java-dist"));
            }
            keep = true;
            return new Stage(directory, new Staged(manifest, directory, nativeProgram, runtime, javaDist));
        } finally {
            if (!keep) new Stage(directory, null).close();
        }
    }

    private Path asset(ReleaseManifest manifest, String name, Path directory) throws IOException, InterruptedException {
        var asset = manifest.assets().get(name);
        if (asset == null) throw new IllegalArgumentException("the signed release has no asset '" + name + "'; nothing was installed");
        return verified(asset, name, directory);
    }

    private Path optionalAsset(ReleaseManifest manifest, String name, Path directory) throws IOException, InterruptedException {
        var asset = manifest.assets().get(name);
        return asset == null ? null : verified(asset, name, directory);
    }

    private Path verified(ReleaseManifest.Asset asset, String name, Path directory) throws IOException, InterruptedException {
        var file = source.download(URI.create(asset.url()), directory.resolve(name), LARGEST_ASSET);
        final MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException("this Java has no SHA-256", e); }
        try (var in = Files.newInputStream(file)) {
            var buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) >= 0;) digest.update(buffer, 0, n);
        }
        var actual = HexFormat.of().formatHex(digest.digest());
        if (!MessageDigest.isEqual(actual.getBytes(StandardCharsets.US_ASCII), asset.sha256().getBytes(StandardCharsets.US_ASCII)))
            throw new IOException("the SHA-256 of '" + name + "' is not the signed one; nothing was installed");
        return file;
    }

    /**
     * Validate every archive entry BEFORE extracting (no symlinks, hardlinks, devices, absolute paths, or {@code ..}),
     * then unpack safely and normalize a single Gradle distribution root folder.
     */
    static Path unpack(Path archive, Path to) throws IOException {
        var archivePath = archive.toAbsolutePath().toString();
        var verbose = new String(Install.output(List.of("tar", "-tvzf", archivePath), new byte[0]), StandardCharsets.UTF_8)
            .lines().filter(l -> !l.isEmpty()).toList();
        var names = new String(Install.output(List.of("tar", "-tzf", archivePath), new byte[0]), StandardCharsets.UTF_8)
            .lines().filter(l -> !l.isEmpty()).toList();
        if (verbose.isEmpty() || verbose.size() != names.size()) {
            throw new IOException("the verified Java distribution archive is empty or unreadable");
        }
        for (var line : verbose) {
            var type = line.charAt(0);
            if (type != '-' && type != 'd') {
                throw new IOException("the verified Java distribution contains an unsafe archive entry");
            }
        }
        for (var entry : names) {
            if (entry.startsWith("/") || entry.contains("\\")) {
                throw new IOException("the verified Java distribution has an unsafe path");
            }
            for (var part : entry.split("/", -1)) {
                if (part.equals("..")) throw new IOException("the verified Java distribution has a parent traversal path");
            }
        }
        Files.createDirectories(to);
        var root = to.toAbsolutePath().normalize();
        Install.output(List.of("tar", "-xzf", archivePath, "-C", root.toString(), "--no-same-owner", "--no-same-permissions"), new byte[0]);
        try (var paths = Files.walk(root)) {
            for (var path : paths.toList()) {
                if (!path.toAbsolutePath().normalize().startsWith(root) || Files.isSymbolicLink(path))
                    throw new IOException("the verified Java distribution has an unsafe path");
            }
        }
        // Standard Gradle distTar packs one top-level folder (hermod-node-<ver>/bin, lib). Unwrap it when present.
        if (!Files.isDirectory(root.resolve("bin"))) {
            try (var children = Files.list(root)) {
                var dirs = children.toList();
                if (dirs.size() == 1 && Files.isDirectory(dirs.get(0).resolve("bin"))) return dirs.get(0);
            }
        }
        return root;
    }

    /** The only production bridge from verified staging to the existing atomic installer. */
    private void install(Machine machine, Staged staged) throws IOException {
        Path dist = staged.javaDist();
        if (dist == null) {
            dist = staged.directory().resolve("native-wrapper");
            Files.createDirectories(dist.resolve("bin"));
            // NativeProgram.give sends the verified archive itself; no unverified executable is unpacked or run here.
        }
        if (machine.here()) {
            sudoFirst.run();
        } else {
            var cannot = Install.cannotInstallFrom(System.getProperty("os.name", ""));
            if (cannot != null) throw new IOException(cannot);
        }
        var shell = machine.here() ? Install.local() : Install.ssh(machine.host());
        var host = machine.here() ? "" : machine.host();
        var install = new Install(shell, ask, prompt, say, Map.of(), cache);
        install.upgrade(dist, staged.nativeProgram(), staged.runtime(), host);
    }

    /** Validate a redirect hop: HTTPS-only to GitHub / Wyrdsekai release hosts (or loopback HTTP for local tests). */
    static URI trustedRedirect(URI from, String location, boolean allowLoopbackHttp) throws IOException {
        if (location == null || location.isBlank()) throw new IOException("release redirect had no Location");
        final URI next;
        try { next = from.resolve(location.strip()); }
        catch (IllegalArgumentException e) { throw new IOException("release redirect had an invalid Location", e); }
        if (!next.isAbsolute() || next.isOpaque() || next.getHost() == null
                || next.getRawUserInfo() != null || next.getRawFragment() != null) {
            throw new IOException("release redirect target is not a plain host URL");
        }
        if (allowLoopbackHttp && "http".equalsIgnoreCase(next.getScheme()) && Notices.isLocal(next)) return next;
        if (!"https".equalsIgnoreCase(next.getScheme()) || next.getPort() != -1 && next.getPort() != 443
                || !isTrustedReleaseHost(next.getHost())) {
            throw new IOException("refusing release redirect to untrusted location: " + next.getScheme() + "://" + next.getHost());
        }
        return next;
    }

    private static boolean isTrustedReleaseHost(String host) {
        var h = host.toLowerCase(Locale.ROOT);
        return h.equals("wyrdsekai.org") || h.equals("github.com")
            || h.endsWith(".githubusercontent.com") && h.length() > ".githubusercontent.com".length();
    }

    /**
     * Bounded HTTP with manual, host-restricted redirects: GitHub Releases redirects asset downloads via 302 to
     * {@code *.githubusercontent.com}, while HTTP downgrades and third-party hosts are always refused.
     */
    static final class HttpSource implements Source {
        @Override public String metadata(URI uri) throws IOException, InterruptedException {
            var file = download(uri, Files.createTempFile("hermod-release-", ".json"), LARGEST_METADATA);
            try { return Files.readString(file, StandardCharsets.UTF_8); }
            finally { Files.deleteIfExists(file); }
        }

        @Override public Path download(URI uri, Path to, long largest) throws IOException, InterruptedException {
            Files.createDirectories(to.getParent());
            boolean allowLoopbackHttp = "http".equalsIgnoreCase(uri.getScheme()) && Notices.isLocal(uri);
            var current = uri;
            try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER).build()) {
                for (int hops = 0; ; hops++) {
                    var request = HttpRequest.newBuilder(current).timeout(Duration.ofSeconds(60))
                        .header("User-Agent", "Hermod-admin-cli").GET().build();
                    var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                    int status = response.statusCode();
                    if (REDIRECT_CODES.contains(status)) {
                        try (var ignored = response.body()) { /* drain/close redirect body */ }
                        if (hops >= MAX_REDIRECTS) throw new IOException("too many redirects while fetching release file");
                        var location = response.headers().firstValue("Location").orElse("");
                        current = trustedRedirect(current, location, allowLoopbackHttp);
                        continue;
                    }
                    if (status != 200) {
                        try (var ignored = response.body()) { /* close error stream */ }
                        throw new IOException(current + " answered " + status);
                    }
                    long total = 0;
                    try (var in = response.body(); var out = Files.newOutputStream(to)) {
                        var buffer = new byte[8192];
                        for (int n; (n = in.read(buffer)) >= 0;) {
                            total += n;
                            if (total > largest) throw new IOException("the release file is larger than allowed");
                            out.write(buffer, 0, n);
                        }
                    } catch (IOException e) {
                        Files.deleteIfExists(to);
                        throw e;
                    }
                    return to;
                }
            }
        }
    }
}
