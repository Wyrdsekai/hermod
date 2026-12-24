package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.wyrdsekai.hermod.SigningKey;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Does over HTTPS what the page does in a phone, and trusts nothing but the certificate of the page. */
final class PretendPhone {

    final String base;
    final Clock clock;
    final HttpClient http;
    SigningKey key = SigningKey.generate();
    String person;
    String house;
    String machine;
    /** What it was asked to sign, as text with the length bytes in it. */
    final List<String> signed = new ArrayList<>();
    /** What it was given of an answer while that was still being written, each time that it asked. */
    final List<String> more = new java.util.concurrent.CopyOnWriteArrayList<>();

    PretendPhone(Trial at, Clock clock) throws Exception {
        this.base = "https://127.0.0.1:" + at.program.pagePort();
        this.clock = clock;
        var authority = PageCertificate.own(at.home.state().resolve("page/127.0.0.1"), "127.0.0.1").authority;
        var trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("house", CertificateFactory.getInstance("X.509").generateCertificate(new java.io.ByteArrayInputStream(authority)));
        var t = TrustManagerFactory.getInstance("PKIX");
        t.init(trusted);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, t.getTrustManagers(), null);
        this.http = HttpClient.newBuilder().sslContext(tls).build();
    }

    JsonNode post(String path, JsonNode body) throws Exception {
        var r = http.send(HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
        var o = LocalSocket.JSON.readTree(r.body());
        if (o.has("error")) throw new IllegalArgumentException(o.path("error").asText());
        return o;
    }

    static ObjectNode object() { return LocalSocket.JSON.createObjectNode(); }

    /** Scan the code and answer it. */
    void scan(String code, String name) throws Exception {
        var id = Pairings.idOf(code);
        var p = post("/pairing", object().put("id", id));
        house = p.path("houseId").asText();
        machine = p.path("machineId").asText();
        person = p.path("kind").asText().equals("phone") ? p.path("personId").asText() : key.id();
        answer(id, code, name);
    }

    void answer(String id, String codeForSeal, String name) throws Exception {
        var m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(codeForSeal.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        m.update(key.publicKey());
        m.update((byte) 0);
        var b64 = Base64.getEncoder();
        post("/pair", object().put("id", id).put("key", b64.encodeToString(key.publicKey())).put("name", name).put("seal", b64.encodeToString(m.doFinal(name.getBytes(StandardCharsets.UTF_8))))
            .put("proof", b64.encodeToString(org.wyrdsekai.hermod.RecordBody.OwnKey.of(key, person, name).proof())));
    }

    ObjectNode question(String what, Map<String, String> args) throws Exception {
        long at = clock.instant().toEpochMilli();
        var nonce = org.wyrdsekai.hermod.Keys.randomId();
        var a = LocalSocket.JSON.writeValueAsString(args);
        var sig = key.sign(PageServer.callBytes(house, machine, person, key.id(), at, nonce, what, a));
        return object().put("person", person).put("key", key.id()).put("what", what).put("args", a).put("at", at).put("nonce", nonce).put("signature", Base64.getEncoder().encodeToString(sig));
    }

    JsonNode says(String what, String... args) throws Exception { return goOn(post("/call", question(what, Trial.args(args)))); }

    JsonNode goOn(JsonNode o) throws Exception {
        while (o.has("sign") || o.has("wait")) {
            var next = object().put("talk", o.path("talk").asText());
            if (o.has("more")) more.add(o.path("more").asText());
            if (o.has("sign")) {
                var data = Base64.getDecoder().decode(o.path("sign").asText());
                signed.add(new String(data, StandardCharsets.ISO_8859_1));
                next.put("signature", Base64.getEncoder().encodeToString(key.sign(data)));
            }
            o = post("/talk", next);
        }
        return o.path("data");
    }

    /** Read what a change would be, and sign it. */
    List<String> change(String change, String... args) throws Exception {
        var a = Trial.args(args);
        a.put("change", change);
        var p = goOn(post("/call", question("plan", a)));
        sign(p);
        var said = new ArrayList<String>();
        p.path("says").forEach(s -> said.add(s.asText()));
        return said;
    }

    void sign(JsonNode plan) throws Exception { says("sign", "plan", plan.path("plan").asText()); }

    static String hex(byte[] b) { return HexFormat.of().formatHex(b); }
}
