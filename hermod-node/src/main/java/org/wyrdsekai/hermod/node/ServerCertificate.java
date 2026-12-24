package org.wyrdsekai.hermod.node;

import org.wyrdsekai.hermod.nats.Carriers;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * The certificate of a carrier's message server, and its key, as files that the server reads. The machine makes them
 * itself, with the tool that comes with Java, and the house key vouches for the certificate in the machine's record.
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
        var certificate = dir.resolve("server.crt");
        var key = dir.resolve("server.key");
        if (!Files.exists(certificate) || !Files.exists(key)) make(dir, addresses, certificate, key);
        KeyFile.needPrivate(key);
        try (InputStream in = Files.newInputStream(certificate)) {
            return new ServerCertificate(certificate, key, CertificateFactory.getInstance("X.509").generateCertificate(in).getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IOException(certificate + " does not hold a certificate");
        }
    }

    private static void make(Path dir, List<String> addresses, Path certificate, Path key) throws IOException {
        var names = addresses.stream().map(a -> a.substring(0, a.lastIndexOf(':')).replaceAll("[\\[\\]]", ""))
            .map(h -> (h.matches("[0-9.]+|.*:.*") ? "ip:" : "dns:") + h).distinct().collect(Collectors.joining(","));
        make(dir, names, DAYS, certificate, key);
    }

    /**
     * A key, and a certificate for it that vouches for itself.
     *
     * @param names       what it is for, as keytool takes them: {@code ip:10.0.0.2,dns:tank}
     * @param days        how long it is good for
     * @param more        further words for keytool, such as an extension
     */
    static void make(Path dir, String names, int days, Path certificate, Path key, String... more) throws IOException {
        Files.createDirectories(dir);
        var store = Files.createTempDirectory(dir, "making"); // for its owner only, like every temporary directory
        var file = store.resolve("server.p12");
        var password = HexFormat.of().formatHex(new SecureRandom().generateSeed(16));
        try {
            var words = new java.util.ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "hermod", "-keyalg", "EC",
                "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA", "-validity", Integer.toString(days), "-dname", "CN=hermod", "-ext", "SAN=" + names,
                "-keystore", file.toString(), "-storetype", "PKCS12", "-storepass:env", "HERMOD_STORE"));
            words.addAll(List.of(more));
            // What it says goes to a file, and is read once it has ended: read as it came, the wait for it had no limit.
            var told = store.resolve("said");
            var tool = new ProcessBuilder(words).redirectErrorStream(true).redirectOutput(told.toFile());
            tool.environment().put("HERMOD_STORE", password);
            var made = tool.start();
            if (!made.waitFor(30, TimeUnit.SECONDS)) {
                made.destroyForcibly();
                throw new IOException("no certificate could be made: keytool did not end within half a minute");
            }
            var said = Files.readString(told);
            Files.deleteIfExists(told);
            if (made.exitValue() != 0) throw new IOException("no certificate could be made: " + said.trim());
            var p12 = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(file)) { p12.load(in, password.toCharArray()); }
            KeyFile.writePrivate(key, Carriers.pem("PRIVATE KEY", p12.getKey("hermod", password.toCharArray()).getEncoded()).getBytes());
            Files.writeString(certificate, Carriers.pem("CERTIFICATE", p12.getCertificate("hermod").getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IOException("no certificate could be made: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while making a certificate");
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(store.resolve("said"));
            Files.deleteIfExists(store);
        }
    }
}
