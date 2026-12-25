package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertPathValidator;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Hermod made its certificates with keytool, which comes with Java. A machine that has Hermod as a native program has no
 * Java, so it writes them itself now, on every machine. They say the same as those did, down to the bytes of what limits
 * them, and a machine that has some of those goes on with them.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class ACertificateIsAsJavasOwnToolMadeItTest {

    @TempDir Path dir;

    private static final String PASS = "a password of the test";

    private void keytool(Path in, Path out, Path store, String... words) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
        command.addAll(List.of(words));
        command.addAll(List.of("-keystore", store.toString(), "-storetype", "PKCS12", "-storepass", PASS));
        var b = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(out == null ? ProcessBuilder.Redirect.DISCARD : ProcessBuilder.Redirect.to(out.toFile()));
        if (in != null) b.redirectInput(in.toFile());
        assertThat(b.start().waitFor()).as(String.join(" ", command)).isZero();
    }

    private static KeyStore open(Path store, String pass) throws Exception {
        var s = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(store)) { s.load(in, pass.toCharArray()); }
        return s;
    }

    /** Everything that a certificate says, but for its number, its keys, their names, and the moment it was made. */
    private static TreeMap<String, String> says(X509Certificate c) {
        var all = new TreeMap<String, String>();
        all.put("version", "" + c.getVersion());
        all.put("signed how", c.getSigAlgName());
        all.put("key", c.getPublicKey().getAlgorithm() + ((java.security.interfaces.ECPublicKey) c.getPublicKey()).getParams());
        all.put("whose", HexFormat.of().formatHex(c.getSubjectX500Principal().getEncoded()));
        all.put("from whom", HexFormat.of().formatHex(c.getIssuerX500Principal().getEncoded()));
        all.put("for how long", "" + Duration.between(c.getNotBefore().toInstant(), c.getNotAfter().toInstant()).toDays());
        for (var critical : List.of(true, false)) for (var oid : critical ? c.getCriticalExtensionOIDs() : c.getNonCriticalExtensionOIDs()) {
            boolean ofItsKey = oid.equals("2.5.29.14") || oid.equals("2.5.29.35");
            all.put((critical ? "must " : "may ") + oid, ofItsKey ? "" + c.getExtensionValue(oid).length : HexFormat.of().formatHex(c.getExtensionValue(oid)));
        }
        return all;
    }

    @Test
    void that_of_a_message_server_says_the_same() throws Exception {
        var store = dir.resolve("theirs.p12");
        keytool(null, null, store, "-genkeypair", "-alias", "hermod", "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA", "-validity", "36500", "-dname", "CN=hermod", "-ext", "SAN=ip:10.0.0.2,ip:fd00::2,dns:tank");

        var made = ServerCertificate.loadOrCreate(dir.resolve("carrier"), List.of("10.0.0.2:4222", "[fd00::2]:4222", "tank:4222", "10.0.0.2:6222"));

        X509Certificate mine;
        try (var in = Files.newInputStream(made.certificate())) { mine = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in); }
        assertThat(says(mine)).isEqualTo(says((X509Certificate) open(store, PASS).getCertificate("hermod")));
        mine.verify(mine.getPublicKey());
    }

    private Path theirs(String host, String limits) throws Exception {
        var store = dir.resolve("page.p12");
        Files.deleteIfExists(store);
        var name = (Certificates.isAddress(host) ? "ip:" : "dns:") + host;
        keytool(null, null, store, "-genkeypair", "-alias", "authority", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "3650", "-dname", "CN=Hermod at " + host,
            "-ext", "bc:critical=ca:true,pathlen:0", "-ext", "ku:critical=keyCertSign", "-ext", "2.5.29.30:critical=" + limits);
        keytool(null, null, store, "-genkeypair", "-alias", "page", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "800", "-dname", "CN=Page at " + host);
        keytool(null, dir.resolve("asked"), store, "-certreq", "-alias", "page");
        keytool(dir.resolve("asked"), dir.resolve("leaf"), store, "-gencert", "-alias", "authority", "-validity", "800", "-ext", "san=" + name, "-ext", "eku=serverAuth", "-ext", "ku:critical=digitalSignature", "-rfc");
        keytool(dir.resolve("leaf"), null, store, "-importcert", "-alias", "page", "-noprompt");
        return store;
    }

    private static String limits(String host) {
        var hex = HexFormat.ofDelimiter(":");
        if (host.equals("10.0.0.2")) { // hermod.invalid has fourteen letters
            var name = "hermod.invalid".getBytes();
            return hex.formatHex(Certificates.der(0x30, Certificates.der(0xa0, Certificates.der(0x30, Certificates.der(0x87, new byte[]{10, 0, 0, 2, -1, -1, -1, -1})), Certificates.der(0x30, Certificates.der(0x82, name)))));
        }
        return hex.formatHex(Certificates.der(0x30, Certificates.der(0xa0, Certificates.der(0x30, Certificates.der(0x82, host.getBytes()))),
            Certificates.der(0xa1, Certificates.der(0x30, Certificates.der(0x87, new byte[8])), Certificates.der(0x30, Certificates.der(0x87, new byte[32])))));
    }

    @Test
    void those_of_the_page_say_the_same_for_an_address_and_for_a_name() throws Exception {
        for (var host : List.of("10.0.0.2", "tank.home")) {
            var old = open(theirs(host, limits(host)), PASS);
            var folder = dir.resolve("of " + host);
            PageCertificate.own(folder, host);
            var mine = open(folder.resolve("page.p12"), Files.readString(folder.resolve("page.p12.key")).strip());
            for (var which : List.of("authority", "page")) assertThat(says((X509Certificate) mine.getCertificate(which))).as(which + " of " + host).isEqualTo(says((X509Certificate) old.getCertificate(which)));
            assertThat(mine.getCertificateChain("page")).hasSize(2);
            assertThat(mine.getCertificateChain("page")[1]).isEqualTo(mine.getCertificate("authority"));
        }
    }

    @Test
    void a_machine_goes_on_with_what_the_tool_made_and_its_phones_need_not_trust_anew() throws Exception {
        var folder = Files.createDirectories(dir.resolve("page"));
        var store = theirs("10.0.0.2", limits("10.0.0.2"));
        var old = open(store, PASS);
        KeyFile.writePrivate(folder.resolve("page.p12"), Files.readAllBytes(store));
        KeyFile.writePrivate(folder.resolve("page.p12.key"), PASS.getBytes());

        assertThat(PageCertificate.own(folder, "10.0.0.2").authority).as("good as it is").isEqualTo(old.getCertificate("authority").getEncoded());

        // Its page's certificate ends soon: a new one, by the same authority.
        var ending = open(store, PASS);
        var key = Certificates.key();
        ending.setKeyEntry("page", key.getPrivate(), PASS.toCharArray(), new java.security.cert.Certificate[]{
            Certificates.server(key.getPublic(), "CN=Page at 10.0.0.2", "10.0.0.2", (X509Certificate) old.getCertificate("authority"), (java.security.PrivateKey) old.getKey("authority", PASS.toCharArray()), 30), old.getCertificate("authority")});
        Files.delete(folder.resolve("page.p12"));
        var out = new java.io.ByteArrayOutputStream();
        ending.store(out, PASS.toCharArray());
        KeyFile.writePrivate(folder.resolve("page.p12"), out.toByteArray());
        assertThat(PageCertificate.own(folder, "10.0.0.2").authority).isEqualTo(old.getCertificate("authority").getEncoded());
        var now = open(folder.resolve("page.p12"), PASS);
        assertThat(((X509Certificate) now.getCertificate("page")).getNotAfter().toInstant()).isAfter(java.time.Instant.now().plus(Duration.ofDays(700)));
        assertThat(believed(now, (X509Certificate) old.getCertificate("authority"))).isTrue();
    }

    /** By which others find a key: the same for the same key, and in the page's certificate the one of the authority that is meant. */
    @Test
    void a_key_goes_by_the_name_that_the_tool_gives_it() throws Exception {
        var old = open(theirs("10.0.0.2", limits("10.0.0.2")), PASS);
        var authority = (X509Certificate) old.getCertificate("authority");
        var page = (X509Certificate) old.getCertificate("page");
        var itsKey = (java.security.PrivateKey) old.getKey("authority", PASS.toCharArray());
        var again = Certificates.authority(new java.security.KeyPair(authority.getPublicKey(), itsKey), "CN=Hermod at 10.0.0.2", "10.0.0.2", 3650);
        var leaf = Certificates.server(page.getPublicKey(), "CN=Page at 10.0.0.2", "10.0.0.2", authority, itsKey, 800);
        assertThat(again.getExtensionValue("2.5.29.14")).isEqualTo(authority.getExtensionValue("2.5.29.14"));
        assertThat(leaf.getExtensionValue("2.5.29.14")).isEqualTo(page.getExtensionValue("2.5.29.14")).isNotEqualTo(authority.getExtensionValue("2.5.29.14"));
        assertThat(leaf.getExtensionValue("2.5.29.35")).isEqualTo(page.getExtensionValue("2.5.29.35"));
        assertThat(List.of(again.getSerialNumber(), leaf.getSerialNumber(), authority.getSerialNumber())).doesNotHaveDuplicates().allMatch(n -> n.signum() > 0);
    }

    @Test
    void a_certificate_and_its_key_are_there_together_wherever_the_writing_of_them_ended() throws Exception {
        var folder = dir.resolve("carrier");
        var at = List.of("10.0.0.2:4222");
        var first = ServerCertificate.loadOrCreate(folder, at);
        assertThat(ServerCertificate.loadOrCreate(folder, at).der()).as("both there: they stay").isEqualTo(first.der());
        for (var alone : List.of("server.key", "server.crt")) { // the other was not written any more
            Files.delete(folder.resolve(alone.equals("server.key") ? "server.crt" : "server.key"));
            Files.writeString(folder.resolve("server.key.next"), "half of a key");
            Files.writeString(folder.resolve("server.crt.new"), "half of a certificate");
            var made = ServerCertificate.loadOrCreate(folder, at);
            KeyFile.needPrivate(made.key());
            var key = java.security.KeyFactory.getInstance("EC").generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(java.util.Base64.getMimeDecoder().decode(Files.readString(made.key()).replaceAll("-----[A-Z ]+-----", ""))));
            var s = java.security.Signature.getInstance("SHA256withECDSA");
            s.initSign(key);
            s.update(new byte[]{1});
            var signed = s.sign();
            s.initVerify(CertificateFactory.getInstance("X.509").generateCertificate(new java.io.ByteArrayInputStream(made.der())));
            s.update(new byte[]{1});
            assertThat(s.verify(signed)).as("they belong together, after " + alone + " was alone").isTrue();
            try (var left = Files.list(folder)) { assertThat(left.map(p -> p.getFileName().toString())).containsExactlyInAnyOrder("server.crt", "server.key"); }
        }
    }

    private static boolean believed(KeyStore s, X509Certificate authority) throws Exception {
        var p = new PKIXParameters(Set.of(new TrustAnchor(authority, null)));
        p.setRevocationEnabled(false);
        CertPathValidator.getInstance("PKIX").validate(CertificateFactory.getInstance("X.509").generateCertPath(List.of(s.getCertificate("page"))), p);
        return true;
    }

    @Test
    void the_authority_of_a_page_is_believed_for_that_one_address_and_for_nothing_else() throws Exception {
        var key = Certificates.key();
        var authority = Certificates.authority(key, "CN=Hermod at 10.0.0.2", "10.0.0.2", 3650);
        for (var host : List.of("10.0.0.2", "10.0.0.3", "bank.example")) {
            var s = KeyStore.getInstance("PKCS12");
            s.load(null, null);
            var its = Certificates.key();
            s.setKeyEntry("page", its.getPrivate(), PASS.toCharArray(), new java.security.cert.Certificate[]{Certificates.server(its.getPublic(), "CN=Page at " + host, host, authority, key.getPrivate(), 800)});
            // With the authority in the path as well, what it says of itself is read, as a phone reads it.
            var path = CertificateFactory.getInstance("X.509").generateCertPath(List.of(s.getCertificate("page"), authority));
            var p = new PKIXParameters(Set.of(new TrustAnchor(authority, null)));
            p.setRevocationEnabled(false);
            if (host.equals("10.0.0.2")) CertPathValidator.getInstance("PKIX").validate(path, p);
            else assertThatThrownBy(() -> CertPathValidator.getInstance("PKIX").validate(path, p)).as(host).isInstanceOf(CertPathValidatorException.class);
        }
    }

    @Test
    void no_program_of_a_java_is_started_for_them() throws Exception {
        var main = Path.of("src/main/java");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(main));
        try (var all = Files.walk(main)) {
            for (var f : all.filter(f -> f.toString().endsWith(".java")).toList()) assertThat(Files.readString(f)).as(f.toString()).doesNotContain("\"java.home\"").doesNotContain("\"keytool\"");
        }
    }
}
