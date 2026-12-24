package org.wyrdsekai.hermod.node;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The certificate with which the page is served. Either one that its owner has for a name of their own, or one that this
 * machine makes: an authority that can vouch for this one address and nothing else, and what it vouches for. A phone warns
 * of it once, or never, if it is told to trust that authority; and since that can speak for this address only, whoever
 * stole it could not pass for a bank.
 */
final class PageCertificate {

    /** Phones take none that lasts longer. */
    private static final int DAYS = 800;
    private static final Duration RENEW_BEFORE = Duration.ofDays(60);
    private static final char[] PASSWORD = "in memory only".toCharArray();

    private final KeyStore store;
    /** What a phone may be told to trust, in DER; null when the certificate is one that everybody trusts. */
    final byte[] authority;

    private PageCertificate(KeyStore store, byte[] authority) {
        this.store = store;
        this.authority = authority;
    }

    SSLContext context() throws IOException {
        try {
            var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(store, PASSWORD);
            var c = SSLContext.getInstance("TLS");
            c.init(keys.getKeyManagers(), null, null);
            return c;
        } catch (GeneralSecurityException e) {
            throw new IOException("the page cannot be served with this certificate: " + e.getMessage());
        }
    }

    /** One that its owner has: the chain and its key, both in PEM. */
    static PageCertificate of(Path chain, Path key) throws IOException {
        try (InputStream in = Files.newInputStream(chain)) {
            var all = CertificateFactory.getInstance("X.509").generateCertificates(in).toArray(Certificate[]::new);
            if (all.length == 0) throw new IOException(chain + " holds no certificate");
            var pem = Files.readString(key);
            var der = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
            if (pem.contains("BEGIN EC PRIVATE KEY")) der = wrapped(der);
            java.security.PrivateKey k = null;
            for (var kind : List.of("EC", "RSA", "Ed25519")) {
                try { k = KeyFactory.getInstance(kind).generatePrivate(new PKCS8EncodedKeySpec(der)); break; } catch (GeneralSecurityException another) { /* try the next */ }
            }
            if (k == null) throw new IOException(key + " holds no key that this can read. It wants PKCS#8: openssl pkcs8 -topk8 -nodes -in old.pem -out new.pem");
            return new PageCertificate(stored(k, all), null);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("that certificate cannot be used: " + e.getMessage());
        }
    }

    /**
     * A key of an elliptic curve as it is often written by itself ("EC PRIVATE KEY", as Tailscale writes it), put into the
     * wrapping that Java reads. Which curve it is on stands in the key.
     */
    static byte[] wrapped(byte[] sec1) throws IOException {
        byte[] p256 = {0x06, 0x08, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x03, 0x01, 0x07};
        byte[] p384 = {0x06, 0x05, 0x2b, (byte) 0x81, 0x04, 0x00, 0x22};
        byte[] curve = has(sec1, p256) ? p256 : has(sec1, p384) ? p384 : null;
        if (curve == null) throw new IOException("that key is on a curve that this does not know; it knows P-256 and P-384");
        byte[] kind = {0x06, 0x07, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x02, 0x01}; // a key of an elliptic curve
        return der(0x30, joined(new byte[]{0x02, 0x01, 0x00}, der(0x30, joined(kind, curve)), der(0x04, sec1)));
    }

    private static boolean has(byte[] in, byte[] what) {
        outer:
        for (int i = 0; i + what.length <= in.length; i++) {
            for (int k = 0; k < what.length; k++) if (in[i + k] != what[k]) continue outer;
            return true;
        }
        return false;
    }

    private static byte[] joined(byte[]... parts) {
        var out = new java.io.ByteArrayOutputStream();
        for (var p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private static KeyStore stored(java.security.PrivateKey k, Certificate[] chain) throws GeneralSecurityException, IOException {
        var s = KeyStore.getInstance("PKCS12");
        s.load(null, null);
        s.setKeyEntry("page", k, PASSWORD, chain);
        return s;
    }

    /** One of this machine's own making, for an address such as {@code 10.0.0.2}. Made the first time, and anew before it ends or when the address is another. */
    static PageCertificate own(Path dir, String host) throws IOException {
        var file = dir.resolve("page.p12");
        var secret = dir.resolve("page.p12.key");
        try {
            if (Files.exists(file) && Files.exists(secret)) {
                KeyFile.needPrivate(file);
                KeyFile.needPrivate(secret);
                var s = KeyStore.getInstance("PKCS12");
                var pass = Files.readString(secret).strip().toCharArray();
                try (InputStream in = Files.newInputStream(file)) { s.load(in, pass); }
                var leaf = (X509Certificate) s.getCertificate("page");
                boolean good = leaf != null && leaf.getNotAfter().after(Date.from(Instant.now().plus(RENEW_BEFORE))) && leaf.getSubjectX500Principal().getName().equals(named(host));
                if (good) return new PageCertificate(stored((java.security.PrivateKey) s.getKey("page", pass), s.getCertificateChain("page")), s.getCertificate("authority").getEncoded());
            }
            make(dir, host, file, secret);
            return own(dir, host);
        } catch (GeneralSecurityException e) {
            throw new IOException("no certificate for the page: " + e.getMessage());
        }
    }

    private static void make(Path dir, String host, Path file, Path secret) throws IOException {
        Files.createDirectories(dir);
        // Phones were told to trust the authority. So it stays for as long as it is good, and only what it vouches for is made anew.
        boolean again = goesOn(file, secret, host);
        var pass = again ? Files.readString(secret).strip() : HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        var work = Files.createTempDirectory(dir, "making");
        var p12 = work.resolve("page.p12");
        boolean ip = isAddress(host);
        var name = (ip ? "ip:" : "dns:") + host;
        try {
            // The authority may vouch for this one address (2.5.29.30, name constraints), and nobody may take it for more.
            if (again) {
                Files.copy(file, p12);
                tool(pass, null, "-delete", "-alias", "page", "-keystore", p12.toString());
            } else tool(pass, null, "-genkeypair", "-alias", "authority", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "3650", "-dname", "CN=Hermod at " + host,
                "-ext", "bc:critical=ca:true,pathlen:0", "-ext", "ku:critical=keyCertSign", "-ext", "2.5.29.30:critical=" + HexFormat.ofDelimiter(":").formatHex(onlyFor(host, ip)), "-keystore", p12.toString(), "-storetype", "PKCS12");
            tool(pass, null, "-genkeypair", "-alias", "page", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", Integer.toString(DAYS), "-dname", named(host), "-keystore", p12.toString());
            var request = tool(pass, null, "-certreq", "-alias", "page", "-keystore", p12.toString());
            var leaf = tool(pass, request, "-gencert", "-alias", "authority", "-validity", Integer.toString(DAYS), "-ext", "san=" + name, "-ext", "eku=serverAuth", "-ext", "ku:critical=digitalSignature", "-rfc", "-keystore", p12.toString());
            tool(pass, leaf, "-importcert", "-alias", "page", "-noprompt", "-keystore", p12.toString());
            if (!again) {
                Files.deleteIfExists(file);
                Files.deleteIfExists(secret);
                KeyFile.writePrivate(secret, pass.getBytes(StandardCharsets.UTF_8));
            }
            var fresh = work.resolve("fresh");
            KeyFile.writePrivate(fresh, Files.readAllBytes(p12));
            Files.move(fresh, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(p12);
            Files.deleteIfExists(work);
        }
    }

    private static boolean goesOn(Path file, Path secret, String host) throws IOException {
        if (!Files.exists(file) || !Files.exists(secret)) return false;
        KeyFile.needPrivate(file);
        KeyFile.needPrivate(secret);
        try (InputStream in = Files.newInputStream(file)) {
            var s = KeyStore.getInstance("PKCS12");
            s.load(in, Files.readString(secret).strip().toCharArray());
            return s.getCertificate("authority") instanceof X509Certificate a && s.containsAlias("page") && a.getSubjectX500Principal().getName().equals("CN=Hermod at " + host)
                && a.getNotAfter().after(Date.from(Instant.now().plus(Duration.ofDays(DAYS))));
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /** With spaces in it, or it would be taken for a name that the authority may not vouch for. */
    private static String named(String host) { return "CN=Page at " + host; }

    static boolean isAddress(String host) { return host.matches("[0-9.]+|.*:.*"); }

    /**
     * Name constraints in DER. A limit for addresses says nothing of names, and one for names nothing of addresses, so
     * there is one for each: this address and no name that there can be, or this name and no address.
     */
    private static byte[] onlyFor(String host, boolean ip) throws IOException {
        if (ip) return der(0x30, der(0xa0, joined(der(0x30, der(0x87, network(host, 0xff))), der(0x30, der(0x82, NO_NAME.getBytes(StandardCharsets.US_ASCII))))));
        return der(0x30, joined(der(0xa0, der(0x30, der(0x82, host.getBytes(StandardCharsets.US_ASCII)))), der(0xa1, joined(der(0x30, der(0x87, network("0.0.0.0", 0))), der(0x30, der(0x87, network("::", 0)))))));
    }

    /** Nothing can ever have a name that ends like this (RFC 2606). */
    private static final String NO_NAME = "hermod.invalid";

    private static byte[] network(String address, int mask) throws IOException {
        var a = InetAddress.getByName(address).getAddress();
        var out = java.util.Arrays.copyOf(a, a.length * 2);
        java.util.Arrays.fill(out, a.length, out.length, (byte) mask);
        return out;
    }

    private static byte[] joined(byte[] a, byte[] b) {
        var out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static byte[] der(int tag, byte[] content) {
        if (content.length > 255) throw new IllegalArgumentException("too long a name");
        var out = new ByteArrayOutputStream();
        out.write(tag);
        if (content.length > 127) out.write(0x81);
        out.write(content.length);
        out.writeBytes(content);
        return out.toByteArray();
    }

    private static byte[] tool(String pass, byte[] in, String... args) throws IOException {
        var command = new java.util.ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
        command.addAll(List.of(args));
        command.addAll(List.of("-storepass:env", "HERMOD_STORE"));
        var b = new ProcessBuilder(command);
        b.environment().put("HERMOD_STORE", pass);
        var p = b.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (in != null) p.getOutputStream().write(in);
            p.getOutputStream().close();
            var out = p.getInputStream().readAllBytes();
            if (!p.waitFor(30, TimeUnit.SECONDS) || p.exitValue() != 0) throw new IOException("no certificate could be made: " + new String(out, StandardCharsets.UTF_8).strip());
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    /** The authority as a file that a phone takes. */
    byte[] forPhones() throws IOException {
        if (authority == null) throw new IOException("this page has a certificate that everybody trusts");
        try { return CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(authority)).getEncoded(); } catch (GeneralSecurityException e) { throw new IOException(e.getMessage()); }
    }

    /** What to trust, as a file for other programs. */
    String pem() { return "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(authority) + "\n-----END CERTIFICATE-----\n"; }

    /** Which one it is. */
    String fingerprint() throws IOException {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(store.getCertificate("page").getEncoded())); } catch (GeneralSecurityException e) { throw new IOException(e.getMessage()); }
    }
}
