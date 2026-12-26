package org.wyrdsekai.hermod.node;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * The key and the certificate of one end of the protected way of one loan, made when the loan begins and thrown away
 * when it ends. The tools that carry a device have no login and no secrecy of their own, so what they say travels
 * inside a connection that both ends prove themselves to: each end lets in the certificate of the other and no other,
 * and that certificate came in the request that the asker signed, or in the answer that the lending machine signed.
 * So whoever passes messages on cannot stand between the two, and neither can anybody else on the network.
 *
 * <p>They are made by openssl, which is on every machine that has socat. Not by the tool that comes with Java: that is a
 * whole second Java, inside a service that may have little memory, at the beginning of every loan.</p>
 *
 * @param dir         where the files of this end are, for the service alone. The borrowing end of the way waits here too
 * @param key         this end's private key, in PEM
 * @param certificate this end's certificate, in PEM
 * @param other       the certificate of the other end, once it is known
 */
record LoanKeys(Path dir, Path key, Path certificate, Path other) {

    /** A loan ends long before. What somebody copied of it is of no use after. */
    static final int DAYS = 2;
    /** One certificate of this kind has a few hundred letters. What is much longer is not one, and is not read. */
    static final int LARGEST = 4000;
    /** The program that makes them. A test, or a machine that keeps it elsewhere, says where. Null on a Mac: there it is Homebrew's, and may come later than this service. */
    static volatile Path openssl = OnAMac.here() && System.getenv("HERMOD_OPENSSL") == null ? null : Path.of(System.getenv().getOrDefault("HERMOD_OPENSSL", "/usr/bin/openssl"));

    /** That program now; null where a Mac has none that can. */
    static Path tool() { var o = openssl; return o != null ? o : OnAMac.openssl(); }

    /**
     * Make the key and the certificate of one end.
     *
     * @param under   the directory in which each loan has one of its own
     * @param address where the other end reaches this one, such as {@code 10.0.0.2}; empty for the end that only calls
     */
    static LoanKeys make(Path under, String address) throws IOException {
        String names;
        if (address.isEmpty()) names = "DNS:hermod-loan";
        else {
            var parts = new java.util.ArrayList<String>();
            for (var a : address.split(",")) parts.add((Pipes.host(a).matches("[0-9.]+") ? "IP:" : "DNS:") + a);
            names = String.join(",", parts);
        }
        var openssl = tool();
        if (openssl == null) throw new IOException("no key could be made for the loan: the openssl that comes with socat is not here");
        Files.createDirectories(under);
        var dir = Files.createTempDirectory(under, "loan"); // for its owner only, like every temporary directory
        var made = new LoanKeys(dir, dir.resolve("own.key"), dir.resolve("own.crt"), dir.resolve("other.crt"));
        try {
            var told = dir.resolve("said");
            var tool = new ProcessBuilder(openssl.toString(), "req", "-x509", "-newkey", "ed25519", "-nodes", "-days", Integer.toString(DAYS), "-subj", "/CN=hermod",
                "-addext", "subjectAltName=" + names, "-addext", "basicConstraints=critical,CA:FALSE", "-keyout", made.key.toString(), "-out", made.certificate.toString())
                .redirectErrorStream(true).redirectOutput(told.toFile());
            tool.environment().remove("OPENSSL_CONF"); // the machine's own settings for it, and nobody else's
            var p = tool.start();
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("no key could be made for the loan: openssl did not end within half a minute");
            }
            var said = Files.readString(told).strip();
            Files.deleteIfExists(told);
            if (p.exitValue() != 0 || !Files.isRegularFile(made.key) || !Files.isRegularFile(made.certificate)) {
                throw new IOException("no key could be made for the loan: " + (said.isEmpty() ? "openssl said nothing" : said.lines().reduce((a, b) -> b).orElse("")));
            }
            if (made.key.getFileSystem().supportedFileAttributeViews().contains("posix")) Files.setPosixFilePermissions(made.key, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            read(Files.readString(made.certificate)); // what it made is one certificate, as the other end will be sent it
        } catch (InterruptedException e) {
            made.remove();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while the key of a loan was made");
        } catch (IOException | RuntimeException e) {
            made.remove();
            throw e;
        }
        return made;
    }

    /** This end's certificate, to send to the other end. It is no secret. */
    String shown() throws IOException { return Files.readString(certificate).strip(); }

    /**
     * Take the certificate of the other end, as it came in what the other end signed.
     *
     * @param pem what came
     * @throws IllegalArgumentException if it is not one certificate and nothing else
     */
    LoanKeys trusting(String pem) throws IOException {
        Files.writeString(other, read(pem) + "\n");
        return this;
    }

    /** One certificate, as it is written down: nothing before it, nothing after it, nothing in it but a certificate. */
    static String read(String pem) {
        if (pem == null || pem.length() > LARGEST) throw new IllegalArgumentException("that is not the certificate of the other end");
        var text = pem.strip();
        if (!text.startsWith("-----BEGIN CERTIFICATE-----") || !text.endsWith("-----END CERTIFICATE-----")) {
            throw new IllegalArgumentException("that is not the certificate of the other end");
        }
        try {
            var all = CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)));
            if (all.size() != 1 || !(all.iterator().next() instanceof X509Certificate c)) throw new IllegalArgumentException("that is not the certificate of the other end");
            return Carriers.pem(c.getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("that is not the certificate of the other end");
        }
    }

    /** Throw this end's files away, and whatever else is in its directory: the socket of the way, what a tool wrote. Nothing is said if one is gone already. */
    void remove() {
        try (var all = Files.walk(dir)) {
            for (var f : all.sorted(Comparator.reverseOrder()).toList()) {
                try { Files.deleteIfExists(f); } catch (IOException left) { /* then it stays until the machine tidies its state */ }
            }
        } catch (IOException | RuntimeException gone) {
            for (var f : List.of(key, certificate, other, dir)) {
                try { Files.deleteIfExists(f); } catch (IOException left) { /* the same */ }
            }
        }
    }

    private static final class Carriers {
        static String pem(byte[] der) { return org.wyrdsekai.hermod.nats.Carriers.pem("CERTIFICATE", der).strip(); }
    }
}
