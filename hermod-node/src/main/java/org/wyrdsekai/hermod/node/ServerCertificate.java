package org.wyrdsekai.hermod.node;

import org.slf4j.LoggerFactory;
import org.wyrdsekai.hermod.nats.Carriers;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateFactory;
import java.util.List;

/**
 * The certificate of a carrier's message server, and its key, as files that the server reads. The machine makes them
 * itself, and the house key vouches for the certificate in the machine's record.
 *
 * @param certificate the certificate, in PEM
 * @param key         its private key, in PEM, which nobody else may read
 * @param der         the certificate as the record has it
 */
public record ServerCertificate(Path certificate, Path key, byte[] der) {

    private static final int DAYS = 36_500;

    /**
     * Read the certificate, or make one the first time.
     *
     * @param dir       where the files are kept
     * @param addresses where the others reach the server, each with its port
     * @return the certificate
     * @throws IOException if it cannot be read or made
     */
    public static ServerCertificate loadOrCreate(Path dir, List<String> addresses) throws IOException {
        if (!both(dir)) {
            // One of the two alone: either the first writing of them ended half way, or one was taken away later, and then the house knows the other certificate.
            if (Files.exists(dir.resolve("server.crt")) || Files.exists(dir.resolve("server.key"))) {
                LoggerFactory.getLogger(ServerCertificate.class).warn("hermod: of the message server's certificate and its key only one was there, so both were made anew. If the others cannot reach this machine's message server now, install it once more with --carry");
            }
            make(dir, addresses);
        }
        return read(dir);
    }

    /** Whether what is there can be read. Nothing is made. */
    static void readable(Path dir) throws IOException { if (both(dir)) read(dir); }

    private static boolean both(Path dir) { return Files.exists(dir.resolve("server.crt")) && Files.exists(dir.resolve("server.key")); }

    private static ServerCertificate read(Path dir) throws IOException {
        var certificate = dir.resolve("server.crt");
        var key = dir.resolve("server.key");
        KeyFile.needPrivate(key);
        try (InputStream in = Files.newInputStream(certificate)) {
            return new ServerCertificate(certificate, key, CertificateFactory.getInstance("X.509").generateCertificate(in).getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IOException(certificate + " does not hold a certificate");
        }
    }

    /**
     * Both, or neither: they count only together, and each is put in its place whole. A certificate without its key goes first,
     * and the new one comes last, so wherever this ends, two files that are both there belong together; and one of them
     * alone, which nobody was told of yet, is made anew with the other.
     */
    private static void make(Path dir, List<String> addresses) throws IOException {
        var hosts = addresses.stream().map(a -> a.substring(0, a.lastIndexOf(':')).replaceAll("[\\[\\]]", "")).distinct().toList();
        Files.createDirectories(dir);
        try {
            var own = Certificates.key();
            var made = Certificates.alone(own, "CN=hermod", hosts, DAYS);
            Files.deleteIfExists(dir.resolve("server.crt"));
            KeyFile.replacePrivate(dir.resolve("server.key"), Carriers.pem("PRIVATE KEY", own.getPrivate().getEncoded()).getBytes());
            Home.replace(dir.resolve("server.crt"), Carriers.pem("CERTIFICATE", made.getEncoded()).getBytes());
        } catch (GeneralSecurityException e) {
            throw new IOException("no certificate could be made: " + e.getMessage());
        }
    }
}
