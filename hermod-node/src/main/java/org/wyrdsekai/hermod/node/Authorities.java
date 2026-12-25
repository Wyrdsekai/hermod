package org.wyrdsekai.hermod.node;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Whom Hermod believes when it asks a server at an {@code https} address: the authorities on Java's own list, and those
 * on the machine's. The Java that Hermod brings along has the list of its makers, and an authority of the house's own,
 * which somebody added to the machine, is not on that one.
 *
 * <p>A certificate has to be right in every way by one list or by the other; what is wrong with it by both, such as
 * another name or a day that is over, is refused. The machine's list is read only when Java's does not do, and again
 * when it has changed.</p>
 */
final class Authorities extends X509ExtendedTrustManager {

    /** Where a Linux machine has its list: Debian, Ubuntu, Arch and Alpine; Fedora and its kin; openSUSE. A Mac and Windows have theirs in no file. */
    static final List<Path> OF_LINUX = List.of(Path.of("/etc/ssl/certs/ca-certificates.crt"), Path.of("/etc/pki/tls/certs/ca-bundle.crt"), Path.of("/etc/ssl/ca-bundle.pem"));
    private static final Pattern ONE = Pattern.compile("-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----", Pattern.DOTALL);

    /** A server was not asked anything, because its certificate is not believed. What it says is for whoever asked. */
    static final class NotBelieved extends IOException {
        private static final long serialVersionUID = 1;
        NotBelieved(String why, Throwable cause) { super("the certificate of the model server is not believed: " + why, cause); }
    }

    private final List<Path> places;
    private X509ExtendedTrustManager javas;
    private X509ExtendedTrustManager machines;
    private Path read;
    private FileTime readAsOf;

    private Authorities(List<Path> places) { this.places = places; }

    /** What a client is given that asks servers on this machine's behalf. */
    static SSLContext context() { return context(System.getProperty("os.name", "").startsWith("Linux") ? OF_LINUX : List.of()); }

    /** @param places where the machine's list may be; the first that is there counts */
    static SSLContext context(List<Path> places) {
        try {
            var c = SSLContext.getInstance("TLS");
            c.init(null, new TrustManager[]{new Authorities(places)}, null);
            return c;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("this Java knows no TLS", e);
        }
    }

    /** That failure, said as one of the certificate if the certificate is the reason; otherwise as it was. */
    static IOException said(IOException e) {
        var all = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        gather(e, all);
        if (all.stream().noneMatch(t -> t instanceof CertificateException)) return e;
        if (all.stream().anyMatch(t -> t instanceof CertificateExpiredException)) return new NotBelieved("its time is over", e);
        if (all.stream().anyMatch(t -> t instanceof CertificateNotYetValidException)) return new NotBelieved("its time has not begun, or the clock of the machine is wrong", e);
        if (all.stream().map(t -> String.valueOf(t.getMessage())).anyMatch(m -> m.startsWith("No subject alternative") || m.startsWith("No name matching"))) return new NotBelieved("it is for another address than the one that was asked", e);
        return new NotBelieved("no authority that the machine trusts has given it out", e);
    }

    private static void gather(Throwable t, java.util.Set<Throwable> all) {
        if (t == null || !all.add(t)) return;
        gather(t.getCause(), all);
        for (var s : t.getSuppressed()) gather(s, all);
    }

    private interface Check { void by(X509ExtendedTrustManager list) throws CertificateException; }

    private void check(Check c) throws CertificateException {
        try {
            c.by(javas());
        } catch (CertificateException byJavas) {
            var list = machines();
            if (list == null) throw byJavas;
            try { c.by(list); } catch (CertificateException byTheMachines) { byTheMachines.addSuppressed(byJavas); throw byTheMachines; }
        }
    }

    private synchronized X509ExtendedTrustManager javas() throws CertificateException {
        if (javas == null) javas = of(null);
        return javas;
    }

    /** By the machine's list as it is now; null where there is none that can be read. */
    private synchronized X509ExtendedTrustManager machines() throws CertificateException {
        for (var p : places) {
            try {
                var asOf = Files.getLastModifiedTime(p);
                if (p.equals(read) && asOf.equals(readAsOf)) return machines;
                machines = of(Files.readString(p, StandardCharsets.ISO_8859_1));
                read = p;
                readAsOf = asOf;
                return machines;
            } catch (IOException notHere) { /* then perhaps the next */ }
        }
        return null;
    }

    /** @param pem the authorities, or null for Java's own */
    private static X509ExtendedTrustManager of(String pem) throws CertificateException {
        try {
            KeyStore all = null;
            if (pem != null) {
                all = KeyStore.getInstance("PKCS12");
                all.load(null, null);
                var each = ONE.matcher(pem);
                while (each.find()) {
                    try {
                        var one = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(each.group().getBytes(StandardCharsets.ISO_8859_1)));
                        all.setCertificateEntry("a" + all.size(), one);
                    } catch (CertificateException unreadable) { /* one that Java cannot read is trusted by nobody here, and the others are read all the same */ }
                }
                if (all.size() == 0) return null;
            }
            var by = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            by.init(all);
            for (var t : by.getTrustManagers()) if (t instanceof X509ExtendedTrustManager x) return x;
            throw new CertificateException("this Java checks no certificates");
        } catch (GeneralSecurityException | IOException e) {
            throw e instanceof CertificateException c ? c : new CertificateException(e);
        }
    }

    @Override public void checkServerTrusted(X509Certificate[] chain, String kind, SSLEngine engine) throws CertificateException { check(l -> l.checkServerTrusted(chain, kind, engine)); }
    @Override public void checkServerTrusted(X509Certificate[] chain, String kind, Socket socket) throws CertificateException { check(l -> l.checkServerTrusted(chain, kind, socket)); }
    @Override public void checkServerTrusted(X509Certificate[] chain, String kind) throws CertificateException { check(l -> l.checkServerTrusted(chain, kind)); }

    private static CertificateException serves() { return new CertificateException("this asks servers, and is none"); }
    @Override public void checkClientTrusted(X509Certificate[] chain, String kind, SSLEngine engine) throws CertificateException { throw serves(); }
    @Override public void checkClientTrusted(X509Certificate[] chain, String kind, Socket socket) throws CertificateException { throw serves(); }
    @Override public void checkClientTrusted(X509Certificate[] chain, String kind) throws CertificateException { throw serves(); }
    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
}
