package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A house makes its own certificate, and a browser warns of it. Where a machine has a name with a public authority behind
 * it, as it has in Tailscale, the page is served under that name too, and nobody is asked to wave a warning away.
 */
class ThePageHasACertificateThatPhonesBelieveTest {

    @TempDir Path dir;

    private static byte[] der(int tag, byte[] content) {
        var out = new ByteArrayOutputStream();
        out.write(tag);
        out.write(content.length);
        out.writeBytes(content);
        return out.toByteArray();
    }

    /** Tailscale writes the key by itself, as "EC PRIVATE KEY", which Java does not read. */
    @Test
    void a_key_written_the_short_way_is_read() throws Exception {
        for (var curve : new String[]{"secp256r1", "secp384r1"}) {
            var g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec(curve));
            var key = (ECPrivateKey) g.generateKeyPair().getPrivate();
            int size = curve.equals("secp256r1") ? 32 : 48;
            var s = key.getS().toByteArray();
            var scalar = new byte[size];
            System.arraycopy(s, Math.max(0, s.length - size), scalar, Math.max(0, size - s.length), Math.min(size, s.length));
            byte[] oid = curve.equals("secp256r1") ? new byte[]{0x06, 0x08, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 0x03, 0x01, 0x07} : new byte[]{0x06, 0x05, 0x2b, (byte) 0x81, 0x04, 0x00, 0x22};
            var body = new ByteArrayOutputStream();
            body.writeBytes(new byte[]{0x02, 0x01, 0x01});
            body.writeBytes(der(0x04, scalar));
            body.writeBytes(der(0xa0, oid));
            var read = (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(PageCertificate.wrapped(der(0x30, body.toByteArray()))));
            assertThat(read.getS()).as(curve).isEqualTo(key.getS());
            assertThat(read.getParams().getCurve()).isEqualTo(key.getParams().getCurve());
        }
        assertThatThrownBy(() -> PageCertificate.wrapped(new byte[]{0x30, 0x03, 0x02, 0x01, 0x01})).hasMessageContaining("a curve that this does not know");
    }

    @Test
    void the_name_and_its_certificate_are_for_the_last_address_alone() {
        var p = new Home.ServedPage("10.0.0.2,100.64.0.2", 4243, null, null, null, "north.example.ts.net", "/etc/hermod/page-tailscale.crt", "/etc/hermod/page-tailscale.key");
        assertThat(p.url()).as("at home, by the address, with the certificate that the house made").isEqualTo("https://10.0.0.2:4243");
        assertThat(p.outside()).as("and from elsewhere by the name").isEqualTo("https://north.example.ts.net:4243");
        assertThat(p.byOutsideName("10.0.0.2")).isFalse();
        assertThat(p.byOutsideName("100.64.0.2")).isTrue();
        var only = new Home.ServedPage("100.64.0.2", 4243, null, null, null, "north.example.ts.net", "/a", "/b");
        assertThat(only.url()).as("a machine that is reached by that one address only").isEqualTo("https://north.example.ts.net:4243");
        var plain = new Home.ServedPage("10.0.0.2,100.64.0.2", 4243, null, null, null);
        assertThat(plain.outside()).isEqualTo("https://100.64.0.2:4243");
    }

    /**
     * With a real certificate from Tailscale for this computer: HERMOD_TEST_TAILSCALE=<certificate>,<key>,<name>,<its address in
     * Tailscale>. Whoever asks trusts what every browser trusts and nothing else.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "HERMOD_TEST_TAILSCALE", matches = ".+,.+,.+,.+")
    void under_its_name_in_tailscale_the_page_is_believed_by_whoever_trusts_only_the_public_authorities() throws Exception {
        var given = System.getenv("HERMOD_TEST_TAILSCALE").split(",");
        var clock = new Trial.Shifting();
        try (var desk = new Trial(dir.resolve("desk"), clock)) {
            desk.makeHouse();
            int port;
            try (var s = new java.net.ServerSocket(0)) { port = s.getLocalPort(); }
            assertThatThrownBy(() -> desk.says("sam", "page", "at", "127.0.0.1," + given[3] + ":" + port, "outside-name", given[2], "pin", "2468")).hasMessageContaining("needs its certificate");
            var said = desk.says("sam", "page", "at", "127.0.0.1," + given[3] + ":" + port, "outside-name", given[2], "outside-certificate", given[0], "outside-key", given[1], "pin", "2468");
            assertThat(said.path("text").asText()).contains("https://127.0.0.1:" + port);
            clock.pass(Duration.ofMinutes(1));
            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(); // trusts what Java trusts, as a browser does
            var page = http.send(HttpRequest.newBuilder(URI.create("https://" + given[2] + ":" + port + "/")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).contains("<title>");
            var about = http.send(HttpRequest.newBuilder(URI.create("https://" + given[2] + ":" + port + "/about")).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(about.body()).as("the page then offers no certificate to install: there is nothing to wave away").contains("houseId").contains("\"own\":false");
            assertThatThrownBy(() -> http.send(HttpRequest.newBuilder(URI.create("https://127.0.0.1:" + port + "/")).build(), HttpResponse.BodyHandlers.ofString()))
                .as("at the other address it has the certificate that the house made, which nobody believes by itself").isInstanceOf(javax.net.ssl.SSLHandshakeException.class);
            assertThat(desk.says("sam", "pair", "outside", "yes").path("url").asText()).as("and whoever comes from outside is sent to the name").startsWith("https://" + given[2] + ":" + port + "/#")
                .as("under a name that everybody believes there is nothing more to say of the house: the link ends with the code").matches(".*/#[A-Za-z0-9_-]{22}");
            assertThat(desk.says("sam", "pair").path("url").asText()).startsWith("https://127.0.0.1:" + port + "/#")
                .as("at home the link says by what the house is known").matches(".*/#[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}");
        }
    }
}
