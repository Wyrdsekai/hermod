package org.wyrdsekai.hermod.nats;

import io.nats.client.AuthHandler;
import io.nats.client.NKey;
import io.nats.client.Options;
import io.nats.client.ServerPool;
import io.nats.client.support.NatsUri;
import org.wyrdsekai.hermod.HouseList;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.net.Socket;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * The machines that run a message server for the house, as the house list has them: how the others connect to one, and
 * what the server is told about who may do what.
 *
 * <p>Only a machine of the house can connect, with the key its record names. It can speak only as itself, and hear only
 * the announcements, its own door and the answers to its own requests. The connection is encrypted, and only a server
 * with the certificate in a carrier's record is believed. None of that decides anything about a request: the door does.</p>
 */
public final class Carriers {

    /** Two carriers talk to each other on the port this much above the one for the others. */
    public static final int BETWEEN_CARRIERS = 2000;

    /** The longest that somebody waits for the answer to a request, the work included. */
    public static final Duration LONGEST_WORK = Duration.ofMinutes(15);
    /** One whole signed request or answer, including its JSON form. NATS advises no more than this. */
    public static final int LARGEST_MESSAGE = 8 * 1024 * 1024;

    private Carriers() {}

    /**
     * Where the answers to a machine's own requests arrive. Nobody else may listen there.
     *
     * @param houseId   the house
     * @param machineId the machine
     * @return the beginning of the subject
     */
    public static String replyPrefix(String houseId, String machineId) { return "hermod3." + houseId + ".reply." + machineId + "."; }

    /**
     * How a machine connects. It keeps trying for ever, at each carrier the house list has at that moment.
     *
     * @param list      the house list
     * @param machineId this machine
     * @param natsKey   its key for the message server
     * @param clock     this machine's clock
     * @return options to which a listener may still be added
     */
    public static Options.Builder options(HouseList list, String machineId, NKey natsKey, Clock clock) { return options(list, machineId, natsKey, clock, c -> true); }

    /**
     * How a machine connects to one carrier and no other, once. A carrier that was off may not know of one that was added
     * meanwhile, and then neither it nor what passes through it can be reached through the others.
     *
     * @param list      the house list
     * @param machineId this machine
     * @param natsKey   its key for the message server
     * @param clock     this machine's clock
     * @param carrierId the carrier
     * @return options to which a listener may still be added
     */
    public static Options.Builder toOne(HouseList list, String machineId, NKey natsKey, Clock clock, String carrierId) {
        // Whoever asks is told how it went; the library's own note of each try that fails would fill the log of a
        // machine whose carrier is off for a day.
        return options(list, machineId, natsKey, clock, carrierId::equals).maxReconnects(0).errorListener(new io.nats.client.ErrorListener() { });
    }

    private static Options.Builder options(HouseList list, String machineId, NKey natsKey, Clock clock, Predicate<String> which) {
        return new Options.Builder()
            .serverPool(new Pool(list, clock, which)).sslContext(trusting(list, clock)).authHandler(new KeyHandler(natsKey))
            .inboxPrefix(replyPrefix(list.houseId(), machineId)).ignoreDiscoveredServers()
            .maxReconnects(-1).reconnectWait(Duration.ofSeconds(2)).connectionTimeout(Duration.ofSeconds(3)).pingInterval(Duration.ofSeconds(20))
            .reconnectBufferSize(0); // what cannot be said now is out of date when it can
    }

    // ── what the server is told ───────────────────────────────────────────

    /**
     * The settings of a carrier's message server, written from the house list. When the list changes they are written again.
     *
     * @param list      the house list
     * @param machineId this machine, a carrier
     * @param certFile  its certificate, in PEM
     * @param keyFile   the key of that, in PEM
     * @param peersFile the certificates of all carriers, from {@link #certificates}
     * @param now       the current time
     * @return the text of a settings file for nats-server
     * @throws IllegalArgumentException if this machine is no carrier now
     */
    public static String serverSettings(HouseList list, String machineId, String certFile, String keyFile, String peersFile, Instant now) {
        var self = list.machine(machineId, now);
        if (!self.good() || !self.body().carries()) throw new IllegalArgumentException("this machine is no carrier of the house");
        var here = self.body().carrierAt().get(0);
        var routes = list.carriers(now).stream().filter(c -> !c.record().id().equals(machineId))
            .map(c -> quoted("nats-route://" + between(c.body().carrierAt().get(0)))).collect(Collectors.joining(", "));
        var users = list.machines(now).stream().filter(m -> isKey(m.body().natsKey()))
            .map(m -> user(list.houseId(), m.record().id(), m.body().natsKey(), m.body().shares())).collect(Collectors.joining("\n"));
        var tls = "cert_file: " + quoted(certFile) + ", key_file: " + quoted(keyFile);
        return """
            # Written by hermod from the house list. What is changed here is lost.
            server_name: %s
            listen: %s
            max_payload: %d
            tls { %s }
            cluster {
              name: %s
              listen: %s
              tls { %s, ca_file: %s, verify: true }
              no_advertise: true
              routes: [%s]
            }
            authorization {
              users: [
            %s
              ]
            }
            """.formatted(quoted(machineId), quoted(here), LARGEST_MESSAGE, tls, quoted("hermod-" + list.houseId()), quoted(between(here)), tls, quoted(peersFile), routes, users);
    }

    /** One bad record must not keep everybody else out, so this says no where the library throws. */
    private static boolean isKey(String natsKey) {
        try {
            return natsKey.matches("U[A-Z2-7]{55}") && NKey.isValidPublicUserKey(natsKey.toCharArray());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String user(String houseId, String machineId, String natsKey, boolean lends) {
        var h = "hermod3." + houseId + ".";
        var speaks = new ArrayList<>(List.of(h + "announce." + machineId, h + "news." + machineId, h + "door.*", h + "cancel.*", h + "list.*"));
        var hears = new ArrayList<>(List.of(h + "announce.*", h + "news.*", h + "door." + machineId, h + "cancel." + machineId, h + "list." + machineId, replyPrefix(houseId, machineId) + ">"));
        if (lends) { // only doors count what somebody has used
            speaks.add(h + "used." + machineId);
            hears.add(h + "used.*");
        }
        return "    { nkey: " + natsKey + ", permissions: { publish: { allow: " + subjects(speaks) + " }, subscribe: { allow: " + subjects(hears)
            // One answer to what it was asked, and before it the pieces of that answer, as many as a door sends at most.
            + " }, allow_responses: { max: " + (NatsDoors.MOST_PIECES + 1) + ", expires: \"" + LONGEST_WORK.plus(Duration.ofMinutes(1)).toMinutes() + "m\" } } }";
    }

    private static String subjects(List<String> names) { return names.stream().map(Carriers::quoted).collect(Collectors.joining(", ", "[", "]")); }

    private static String quoted(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }

    /** Where a carrier listens for the other carriers. */
    private static String between(String address) {
        int colon = address.lastIndexOf(':');
        return address.substring(0, colon + 1) + (Integer.parseInt(address.substring(colon + 1)) + BETWEEN_CARRIERS);
    }

    /**
     * The certificates of all carriers: the only ones that a carrier believes of another.
     *
     * @param list the house list
     * @param now  the current time
     * @return PEM
     */
    public static String certificates(HouseList list, Instant now) {
        return list.carriers(now).stream().map(c -> pem("CERTIFICATE", c.body().carrierCert())).collect(Collectors.joining());
    }

    /**
     * Bytes as PEM.
     *
     * @param what  what they are, such as {@code CERTIFICATE}
     * @param bytes the bytes
     * @return the text
     */
    public static String pem(String what, byte[] bytes) {
        return "-----BEGIN " + what + "-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes) + "\n-----END " + what + "-----\n";
    }

    // ── the other end ─────────────────────────────────────────────────────

    private static SSLContext trusting(HouseList list, Clock clock) {
        try {
            var context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[]{new OnlyCarriers(list, clock)}, null);
            return context;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has TLS", e);
        }
    }

    /** Believes a server that shows the certificate of a carrier that counts now, and looks at nothing else in it: the house key has vouched for it. */
    private static final class OnlyCarriers extends X509ExtendedTrustManager {
        private final HouseList list;
        private final Clock clock;
        OnlyCarriers(HouseList list, Clock clock) { this.list = list; this.clock = clock; }

        private void check(X509Certificate[] chain) throws CertificateException {
            if (chain.length == 0) throw new CertificateException("no certificate");
            var shown = chain[0].getEncoded();
            if (list.carriers(clock.instant()).stream().noneMatch(c -> Arrays.equals(c.body().carrierCert(), shown))) {
                throw new CertificateException("this is not the message server of a carrier of the house");
            }
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException { check(chain); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String auth, Socket s) throws CertificateException { check(chain); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String auth, SSLEngine e) throws CertificateException { check(chain); }
        @Override public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException { throw new CertificateException("this end is no server"); }
        @Override public void checkClientTrusted(X509Certificate[] chain, String auth, Socket s) throws CertificateException { checkClientTrusted(chain, auth); }
        @Override public void checkClientTrusted(X509Certificate[] chain, String auth, SSLEngine e) throws CertificateException { checkClientTrusted(chain, auth); }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }

    private record KeyHandler(NKey key) implements AuthHandler {
        @Override public byte[] sign(byte[] nonce) {
            try { return key.sign(nonce); } catch (GeneralSecurityException | IOException e) { return null; }
        }
        @Override public char[] getID() {
            try { return key.getPublicKey(); } catch (GeneralSecurityException | IOException e) { return null; }
        }
        @Override public char[] getJWT() { return null; }
    }

    /**
     * Where to connect, asked of the house list each time: a carrier may move, go, or be added while this machine runs.
     * Primary addresses (at home) come before secondary ones (such as Tailscale), and the address that last worked is
     * tried first on a brief drop so a machine away from home does not wait on home addresses before reconnecting.
     */
    private static final class Pool implements ServerPool {
        private final HouseList list;
        private final Clock clock;
        private final Predicate<String> which;
        private List<NatsUri> known = List.of();
        private NatsUri last;
        private NatsUri working;
        private boolean retryWorking;

        Pool(HouseList list, Clock clock, Predicate<String> which) { this.list = list; this.clock = clock; this.which = which; }

        private void look() {
            var carriers = list.carriers(clock.instant()).stream().filter(c -> which.test(c.record().id())).map(c -> c.body().carrierAt()).toList();
            int most = carriers.stream().mapToInt(List::size).max().orElse(0);
            var seen = new java.util.LinkedHashSet<String>();
            var now = new ArrayList<NatsUri>();
            for (int i = 0; i < most; i++) {
                for (var at : carriers) {
                    if (i < at.size() && seen.add(at.get(i))) {
                        try { now.add(new NatsUri("tls://" + at.get(i))); } catch (URISyntaxException e) { throw new IllegalStateException("an address that was checked", e); }
                    }
                }
            }
            if (!now.isEmpty()) known = now; // with none at all it goes on trying where there was one
        }
        @Override public synchronized void initialize(Options o) { look(); }
        @Override public synchronized NatsUri nextServer() {
            look();
            if (known.isEmpty()) return null;
            if (retryWorking && working != null && known.contains(working)) {
                retryWorking = false;
                return last = working;
            }
            return last = known.get((known.indexOf(last) + 1) % known.size());
        }
        @Override public synchronized NatsUri peekNextServer() {
            look();
            if (known.isEmpty()) return null;
            if (retryWorking && working != null && known.contains(working)) return working;
            return known.get((known.indexOf(last) + 1) % known.size());
        }
        @Override public boolean acceptDiscoveredUrls(List<String> urls) { return false; }
        @Override public List<String> resolveHostToIps(String host) { return null; }
        @Override public synchronized void connectSucceeded(NatsUri u) { working = u; retryWorking = true; }
        @Override public synchronized void connectFailed(NatsUri u) { if (u != null && u.equals(working)) retryWorking = false; }
        @Override public synchronized List<String> getServerList() { return known.stream().map(NatsUri::toString).toList(); }
        @Override public boolean hasSecureServer() { return true; }
    }
}
