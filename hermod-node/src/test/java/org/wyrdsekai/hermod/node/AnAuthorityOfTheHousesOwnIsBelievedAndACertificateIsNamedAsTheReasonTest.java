package org.wyrdsekai.hermod.node;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.wyrdsekai.hermod.Job;
import org.wyrdsekai.hermod.Offer;
import org.wyrdsekai.hermod.SigningKey;
import org.wyrdsekai.hermod.Task;
import org.wyrdsekai.hermod.TaskEnvelope;
import org.wyrdsekai.hermod.nats.Carriers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyStore;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Found by a reader (2026-12-24): the Java that Hermod brings along has its makers' list of authorities, and not the
 * machine's. A model server on {@code https} whose certificate an authority of the house's own had given out, and
 * which was believed as long as Hermod ran on the machine's Java, was gone after an update, and all that was said was
 * that no model server answered. Now both lists count, and where a certificate is the reason, that is said.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AnAuthorityOfTheHousesOwnIsBelievedAndACertificateIsNamedAsTheReasonTest {

    private static final String BY_NOBODY = "the certificate of the model server is not believed: no authority that the machine trusts has given it out";

    @TempDir Path dir;
    private HttpsServer server;
    private String url;

    /** A model server with a certificate for that address, from an authority of its own. @return the authority, as PEM */
    private String serves(String address) throws Exception {
        var its = PageCertificate.own(dir.resolve("its"), address);
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(its.context()));
        server.createContext("/", x -> {
            try (x) {
                x.getRequestBody().readAllBytes();
                var said = (x.getRequestURI().getPath().equals("/v1/models") ? "{\"data\":[{\"id\":\"small\"}]}" : "{\"choices\":[{\"message\":{\"content\":\"hi\"}}]}").getBytes();
                x.sendResponseHeaders(200, said.length);
                x.getResponseBody().write(said);
            }
        });
        server.start();
        url = "https://127.0.0.1:" + server.getAddress().getPort();
        return Carriers.pem("CERTIFICATE", its.authority);
    }

    @AfterEach void stop() { if (server != null) server.stop(0); }

    private Path list(String content) throws IOException { return Files.writeString(dir.resolve("the-machines-list.crt"), content); }

    private LlamaSwap.Answer asks(LlamaSwap swap, boolean piecewise) {
        var body = LlamaSwap.JSON.createObjectNode().put("model", "small");
        return piecewise ? swap.chat(body, Duration.ofSeconds(10), s -> { }, w -> { }) : swap.chat(body, Duration.ofSeconds(10), s -> { });
    }

    private static Job chat() {
        var key = SigningKey.generate();
        return new Job(TaskEnvelope.seal(Task.of("inference.chat", "model", "", Map.of("prompt", "hello"), 7), "h", key.id(), key, key, key.id(), "o", Instant.now()), Offer.of("model", "small"));
    }

    @Test
    void one_that_was_added_to_the_machine_is_believed() throws Exception {
        var authority = serves("127.0.0.1");
        // As such a list is: names between the certificates, and now and then one that this Java cannot read.
        var list = list("# Somebody\n-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n\n# The house\n" + authority);
        var believes = Authorities.context(List.of(dir.resolve("not-on-this-kind-of-machine"), list));
        assertThat(new LlamaSwap(url, believes).models()).containsExactly("small");
        assertThat(asks(new LlamaSwap(url, believes), false).said().toString()).contains("hi");
        assertThat(new OpenAiChatExecutor(url, Duration.ofSeconds(10), believes).execute(chat()).output()).isEqualTo("hi");
    }

    @Test
    void one_that_is_added_while_hermod_runs_is_believed_from_then_on() throws Exception {
        var authority = serves("127.0.0.1");
        var list = list("nobody yet");
        Files.setLastModifiedTime(list, FileTime.from(Instant.now().minusSeconds(60)));
        var swap = new LlamaSwap(url, Authorities.context(List.of(list)));
        assertThatThrownBy(swap::models).isInstanceOf(Authorities.NotBelieved.class);
        list(authority);
        assertThat(swap.models()).containsExactly("small");
    }

    @Test
    void javas_own_list_counts_as_before_also_where_the_machine_has_one() throws Exception {
        var authority = serves("127.0.0.1");
        var store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setCertificateEntry("one", CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(authority.getBytes())));
        var file = dir.resolve("javas.p12");
        try (var out = Files.newOutputStream(file)) { store.store(out, "changeit".toCharArray()); }
        var before = System.getProperty("javax.net.ssl.trustStore");
        System.setProperty("javax.net.ssl.trustStore", file.toString()); // which is how Java itself is told of another list
        System.setProperty("javax.net.ssl.trustStorePassword", "changeit");
        try {
            assertThat(new LlamaSwap(url, Authorities.context(List.of())).models()).containsExactly("small");
            assertThat(new LlamaSwap(url, Authorities.context(List.of(list("nobody")))).models()).containsExactly("small");
        } finally {
            if (before == null) System.clearProperty("javax.net.ssl.trustStore"); else System.setProperty("javax.net.ssl.trustStore", before);
            System.clearProperty("javax.net.ssl.trustStorePassword");
        }
    }

    @Test
    void one_that_nobody_vouches_for_is_refused_and_the_certificate_is_named_as_the_reason() throws Exception {
        serves("127.0.0.1");
        var swap = new LlamaSwap(url); // as it is made for a real one
        assertThatThrownBy(swap::models).isInstanceOf(Authorities.NotBelieved.class).hasMessage(BY_NOBODY);
        for (boolean piecewise : List.of(false, true)) assertThat(asks(swap, piecewise)).isEqualTo(new LlamaSwap.Answer(null, BY_NOBODY, false));
        assertThat(new OpenAiChatExecutor(url, Duration.ofSeconds(10)).execute(chat()).error()).isEqualTo(BY_NOBODY);
    }

    @Test
    void whoever_lends_the_models_reads_that_it_is_the_certificate_and_of_which_server() throws Exception {
        serves("127.0.0.1");
        try (var desk = new Trial(dir.resolve("desk"), new Trial.Shifting())) {
            desk.program.addressPort = 0;
            desk.makeHouse();
            assertThatThrownBy(() -> desk.says("sam", "share-models", "url", url, "card", "0", "pin", "2468")).hasMessageStartingWith(BY_NOBODY + ". It is the one at " + url + ".");
            assertThatThrownBy(() -> desk.says("sam", "share-models", "url", "https://127.0.0.1:1", "card", "0", "pin", "2468")).hasMessageStartingWith("no model server answers at https://127.0.0.1:1");
        }
    }

    @Test
    void a_certificate_for_another_address_is_refused_also_from_an_authority_that_is_trusted() throws Exception {
        var authority = serves("127.0.0.2");
        assertThatThrownBy(() -> new LlamaSwap(url, Authorities.context(List.of(list(authority)))).models())
            .hasMessage("the certificate of the model server is not believed: it is for another address than the one that was asked");
    }

    @Test
    void its_time_is_named_too_and_what_is_no_certificates_doing_is_said_as_before() {
        assertThat(Authorities.said(new IOException("x", new CertificateExpiredException("y")))).hasMessageEndingWith("not believed: its time is over");
        assertThat(Authorities.said(new IOException("x", new CertificateNotYetValidException("y")))).hasMessageEndingWith("its time has not begun, or the clock of the machine is wrong");
        var gone = new java.net.ConnectException("refused");
        assertThat(Authorities.said(gone)).isSameAs(gone);
        assertThat(asks(new LlamaSwap("https://127.0.0.1:1"), false).error()).isEqualTo("the model server failed: ConnectException");
    }
}
