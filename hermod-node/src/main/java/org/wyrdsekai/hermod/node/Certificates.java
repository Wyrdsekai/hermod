package org.wyrdsekai.hermod.node;

import javax.security.auth.x500.X500Principal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;

/**
 * Makes the certificates that a machine makes for itself, as RFC 5280 writes them: a key on the curve P-256, signed with
 * ECDSA. Hermod does it itself, and starts no program of a Java's for it, because a machine that has Hermod as a native
 * program has no Java. What comes out is held by a test to what Java's own tool made before.
 */
final class Certificates {

    private Certificates() {}

    private static final String BASIC = "2.5.29.19";
    private static final String USAGE = "2.5.29.15";
    private static final String FOR = "2.5.29.37";
    private static final String NAMES = "2.5.29.17";
    private static final String ONLY = "2.5.29.30";
    private static final String KEY = "2.5.29.14";
    private static final String BY_KEY = "2.5.29.35";
    private static final byte[] TRUE = {0x01, 0x01, (byte) 0xff};

    static KeyPair key() throws GeneralSecurityException {
        var g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    /** One that vouches for itself, for these names: each an address or a name. */
    static X509Certificate alone(KeyPair key, String subject, List<String> hosts, int days) throws GeneralSecurityException, IOException {
        return signed(256, subject, key.getPublic(), new X500Principal(subject), key.getPrivate(), days, names(hosts), keyId(key.getPublic()));
    }

    /** An authority that may vouch for that one address or name, and for nothing else (RFC 5280, 4.2.1.10). */
    static X509Certificate authority(KeyPair key, String subject, String host, int days) throws GeneralSecurityException, IOException {
        return authority(key, subject, List.of(host), days);
    }

    /** An authority that may vouch for these addresses or one name, and for nothing else (RFC 5280, 4.2.1.10). */
    static X509Certificate authority(KeyPair key, String subject, List<String> hosts, int days) throws GeneralSecurityException, IOException {
        return signed(384, subject, key.getPublic(), new X500Principal(subject), key.getPrivate(), days,
            extension(BASIC, true, der(0x30, TRUE, der(0x02, new byte[]{0}))), // it may vouch for others, and none of those for more
            extension(USAGE, true, new byte[]{0x03, 0x02, 0x02, 0x04}),        // for signing certificates
            extension(ONLY, true, onlyFor(hosts)), keyId(key.getPublic()));
    }

    /** What an authority vouches for: a server at that address or name. */
    static X509Certificate server(PublicKey key, String subject, String host, X509Certificate authority, PrivateKey authoritysKey, int days) throws GeneralSecurityException, IOException {
        return server(key, subject, List.of(host), authority, authoritysKey, days);
    }

    /** What an authority vouches for: a server at these addresses or names. */
    static X509Certificate server(PublicKey key, String subject, List<String> hosts, X509Certificate authority, PrivateKey authoritysKey, int days) throws GeneralSecurityException, IOException {
        return signed(384, subject, key, authority.getSubjectX500Principal(), authoritysKey, days,
            names(hosts),
            extension(FOR, false, der(0x30, oid("1.3.6.1.5.5.7.3.1"))),        // to be a server
            extension(USAGE, true, new byte[]{0x03, 0x02, 0x07, (byte) 0x80}), // for signing what it says
            keyId(key), extension(BY_KEY, false, der(0x30, der(0x80, digest(authority.getPublicKey())))));
    }

    private static X509Certificate signed(int sha, String subject, PublicKey key, X500Principal issuer, PrivateKey by, int days, byte[]... extensions) throws GeneralSecurityException, IOException {
        var from = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var how = der(0x30, oid(sha == 256 ? "1.2.840.10045.4.3.2" : "1.2.840.10045.4.3.3")); // ECDSA with SHA-256, or with SHA-384
        var said = der(0x30,
            der(0xa0, der(0x02, new byte[]{2})),         // the third version, which has extensions
            der(0x02, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray()),
            how, issuer.getEncoded(),
            der(0x30, moment(from), moment(from.plus(Duration.ofDays(days)))),
            new X500Principal(subject).getEncoded(), key.getEncoded(),
            der(0xa3, der(0x30, extensions)));
        var s = Signature.getInstance("SHA" + sha + "withECDSA");
        s.initSign(by);
        s.update(said);
        var all = der(0x30, said, how, der(0x03, new byte[]{0}, s.sign()));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(all));
    }

    /** Until 2049 a year has two digits there, and from then on four. */
    private static byte[] moment(Instant at) {
        var t = at.atOffset(ZoneOffset.UTC);
        boolean four = t.getYear() >= 2050;
        return der(four ? 0x18 : 0x17, DateTimeFormatter.ofPattern(four ? "uuuuMMddHHmmss'Z'" : "uuMMddHHmmss'Z'", java.util.Locale.ROOT).format(t).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] extension(String which, boolean critical, byte[] value) {
        return der(0x30, oid(which), critical ? TRUE : new byte[0], der(0x04, value));
    }

    private static byte[] names(List<String> hosts) throws IOException {
        var all = new ByteArrayOutputStream();
        for (var h : hosts) all.writeBytes(isAddress(h) ? der(0x87, InetAddress.getByName(h).getAddress()) : der(0x82, h.getBytes(StandardCharsets.US_ASCII)));
        return extension(NAMES, false, der(0x30, all.toByteArray()));
    }

    private static byte[] keyId(PublicKey key) throws GeneralSecurityException { return extension(KEY, false, der(0x04, digest(key))); }

    /** By which a key is found: SHA-1 of the key itself, without what says of which kind it is (RFC 5280, 4.2.1.2). It protects nothing. */
    private static byte[] digest(PublicKey key) throws GeneralSecurityException {
        var all = key.getEncoded();
        return MessageDigest.getInstance("SHA-1").digest(Arrays.copyOfRange(all, all.length - 65, all.length)); // a point of P-256 has 65 bytes, and stands last
    }

    static boolean isAddress(String host) { return host.matches("[0-9.]+|.*:.*"); }

    /** Nothing can ever have a name that ends like this (RFC 2606). */
    private static final String NO_NAME = "hermod.invalid";

    /**
     * A limit for addresses says nothing of names, and one for names nothing of addresses, so there is one for each:
     * these addresses and no name that there can be, or these names and no address.
     */
    private static byte[] onlyFor(List<String> hosts) throws IOException {
        if (hosts.stream().allMatch(Certificates::isAddress)) {
            var permitted = new ByteArrayOutputStream();
            for (var h : hosts) permitted.writeBytes(der(0x30, der(0x87, network(h, 0xff))));
            permitted.writeBytes(der(0x30, der(0x82, NO_NAME.getBytes(StandardCharsets.US_ASCII))));
            return der(0x30, der(0xa0, permitted.toByteArray()));
        }
        var permitted = new ByteArrayOutputStream();
        for (var h : hosts) permitted.writeBytes(der(0x30, der(0x82, h.getBytes(StandardCharsets.US_ASCII))));
        return der(0x30, der(0xa0, permitted.toByteArray()), der(0xa1, der(0x30, der(0x87, network("0.0.0.0", 0))), der(0x30, der(0x87, network("::", 0)))));
    }

    private static byte[] network(String address, int mask) throws IOException {
        var a = InetAddress.getByName(address).getAddress();
        var out = Arrays.copyOf(a, a.length * 2);
        Arrays.fill(out, a.length, out.length, (byte) mask);
        return out;
    }

    private static byte[] oid(String dotted) {
        var n = Arrays.stream(dotted.split("\\.")).mapToInt(Integer::parseInt).toArray();
        var out = new ByteArrayOutputStream();
        out.write(n[0] * 40 + n[1]);
        for (int i = 2; i < n.length; i++) {
            int bits = 0;
            while (n[i] >> bits + 7 != 0) bits += 7;
            for (; bits > 0; bits -= 7) out.write(0x80 | n[i] >> bits & 0x7f);
            out.write(n[i] & 0x7f);
        }
        return der(0x06, out.toByteArray());
    }

    /** One value of DER: what it is, how long, and what is in it. */
    static byte[] der(int tag, byte[]... parts) {
        var content = new ByteArrayOutputStream();
        for (var p : parts) content.writeBytes(p);
        int n = content.size();
        var out = new ByteArrayOutputStream();
        out.write(tag);
        if (n < 128) out.write(n);
        else if (n < 256) { out.write(0x81); out.write(n); }
        else if (n < 65536) { out.write(0x82); out.write(n >> 8); out.write(n); }
        else throw new IllegalArgumentException("too long for a certificate");
        out.writeBytes(content.toByteArray());
        return out.toByteArray();
    }
}
