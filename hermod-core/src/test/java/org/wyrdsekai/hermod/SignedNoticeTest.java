package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Signed notices are believed only as exact, current, domain-separated bytes. */
class SignedNoticeTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String UNTIL = "2027-01-15T00:00:00Z";
    private final SigningKey key = SigningKey.generate();

    @Test
    void a_real_detached_envelope_is_verified_before_its_fields_are_returned() {
        var message = "{\"id\":\"release-2027-01\",\"until\":\"" + UNTIL + "\","
            + "\"text\":{\"en\":\"Hermod 1.2.3 is available.\"},\"severity\":\"security\","
            + "\"latest\":\"1.2.3\",\"min_safe\":\"1.2.0\",\"from\":\"1.0.0\",\"to\":\"2.0.0\","
            + "\"link\":\"https://github.com/Wyrdsekai/hermod/security/advisories/GHSA-1234\"}";
        var notice = SignedNotice.verify(envelope(message, "notice-v1\nhermod\n", key), NOW, key.publicKey());
        assertThat(notice.id()).isEqualTo("release-2027-01");
        assertThat(notice.until()).isEqualTo(Instant.parse(UNTIL));
        assertThat(notice.text()).isEqualTo("Hermod 1.2.3 is available.");
        assertThat(notice.severity()).isEqualTo(SignedNotice.Severity.SECURITY);
        assertThat(notice.latest()).isEqualTo("1.2.3");
        assertThat(notice.minSafe()).isEqualTo("1.2.0");
        assertThat(notice.appliesTo("1.0.0")).isTrue();
        assertThat(notice.appliesTo("2.0.0")).isTrue();
        assertThat(notice.appliesTo("0.9.9")).isFalse();
        assertThat(notice.appliesTo("2.0.1")).isFalse();
    }

    @Test
    void omitted_options_have_safe_defaults_and_the_time_bounds_are_exact() {
        var minimal = "{\"id\":\"n1\",\"until\":\"" + NOW + "\",\"text\":{\"en\":\"Current\"}}";
        var notice = SignedNotice.verify(envelope(minimal, "notice-v1\nhermod\n", key), NOW, key.publicKey());
        assertThat(notice.severity()).isEqualTo(SignedNotice.Severity.INFO);
        assertThat(notice.latest()).isEmpty();
        assertThat(notice.minSafe()).isEmpty();
        assertThat(notice.from()).isEmpty();
        assertThat(notice.to()).isEmpty();
        assertThat(notice.link()).isEmpty();
        assertThat(notice.appliesTo("999.0.0")).isTrue();

        var ninety = NOW.plus(Duration.ofDays(90));
        var atLimit = minimal.replace(NOW.toString(), ninety.toString());
        assertThatCode(() -> SignedNotice.verify(envelope(atLimit, "notice-v1\nhermod\n", key), NOW, key.publicKey()))
            .doesNotThrowAnyException();
        var tooLate = minimal.replace(NOW.toString(), ninety.plusNanos(1).toString());
        assertThatThrownBy(() -> SignedNotice.verify(envelope(tooLate, "notice-v1\nhermod\n", key), NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("90 days");
        var expired = minimal.replace(NOW.toString(), NOW.minusNanos(1).toString());
        assertThatThrownBy(() -> SignedNotice.verify(envelope(expired, "notice-v1\nhermod\n", key), NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expired");
    }

    @Test
    void changed_message_or_envelope_is_not_the_signed_notice() {
        var good = envelope(validMessage(), "notice-v1\nhermod\n", key);
        var message = Base64.getEncoder().encodeToString(validMessage().getBytes(StandardCharsets.UTF_8));
        var changedMessage = Base64.getEncoder().encodeToString(validMessage().replace("Current", "Changed")
            .getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> SignedNotice.verify(good.replace(message, changedMessage), NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        var signature = key.sign(concat("notice-v1\nhermod\n", validMessage().getBytes(StandardCharsets.UTF_8)));
        signature[0] ^= 1;
        var tampered = "{\"message\":\"" + message + "\",\"signature\":\""
            + Base64.getEncoder().encodeToString(signature) + "\"}";
        assertThatThrownBy(() -> SignedNotice.verify(tampered, NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
    }

    @Test
    void another_key_a_short_signature_and_another_programs_domain_all_fail() {
        var good = envelope(validMessage(), "notice-v1\nhermod\n", key);
        assertThatThrownBy(() -> SignedNotice.verify(good, NOW, SigningKey.generate().publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        var message = Base64.getEncoder().encodeToString(validMessage().getBytes(StandardCharsets.UTF_8));
        var shortSignature = Base64.getEncoder().encodeToString(new byte[63]);
        var truncated = "{\"message\":\"" + message + "\",\"signature\":\"" + shortSignature + "\"}";
        assertThatThrownBy(() -> SignedNotice.verify(truncated, NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("64 bytes");
        var replay = envelope(validMessage(), "notice-v1\nother\n", key);
        assertThatThrownBy(() -> SignedNotice.verify(replay, NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        var releaseReplay = envelope(validMessage(), "release-v1\nhermod\n", key);
        assertThatThrownBy(() -> SignedNotice.verify(releaseReplay, NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
    }

    @Test
    void duplicate_unknown_missing_and_wrong_typed_fields_are_refused_even_when_signed() {
        var malformed = new String[]{
            "", "not json", "[]", "{}",
            "{\"id\":\"n\",\"id\":\"other\",\"until\":\"" + UNTIL + "\",\"text\":{\"en\":\"x\"}}",
            validMessage().replace("\"text\":", "\"unknown\":true,\"text\":"),
            validMessage().replace("\"id\":\"n\"", "\"id\":7"),
            validMessage().replace("\"until\":", "\"issued_at\":"),
            validMessage().replace("\"text\":{\"en\":\"Current\"}", "\"text\":\"Current\""),
            validMessage().replace("\"text\":{\"en\":\"Current\"}", "\"text\":{\"en\":null}"),
            validMessage().replace("\"text\":{\"en\":\"Current\"}", "\"text\":{\"en\":\"x\",\"fr\":\"y\"}"),
            validMessage().replace("\"text\":", "\"severity\":\"urgent\",\"text\":"),
            validMessage().replace("\"text\":", "\"severity\":null,\"text\":"),
            validMessage().replace("\"text\":", "\"latest\":\"\",\"text\":"),
            validMessage().replace("\"text\":", "\"latest\":false,\"text\":"),
            validMessage().replace("\"text\":", "\"from\":\"2.0.0\",\"to\":\"1.0.0\",\"text\":"),
            validMessage().replace("\"text\":", "\"link\":\"\",\"text\":"),
            validMessage().replace("\"id\":\"n\"", "\"id\":\"bad id\""),
            validMessage().replace("\"id\":\"n\"", "\"id\":\"\""),
            validMessage().replace("\"text\":{\"en\":\"Current\"}", "\"text\":{\"en\":\"\"}"),
            validMessage().replace("\"text\":{\"en\":\"Current\"}", "\"text\":{\"en\":\"" + "x".repeat(401) + "\"}"),
            validMessage().replace("\"until\":\"" + UNTIL + "\"", "\"until\":\"tomorrow\"")
        };
        for (var message : malformed) {
            assertThatThrownBy(() -> SignedNotice.verify(envelope(message, "notice-v1\nhermod\n", key), NOW, key.publicKey()))
                .as(message).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void malformed_and_oversized_envelopes_are_refused_before_semantic_use() {
        var message = Base64.getEncoder().encodeToString(validMessage().getBytes(StandardCharsets.UTF_8));
        var signature = Base64.getEncoder().encodeToString(
            key.sign(concat("notice-v1\nhermod\n", validMessage().getBytes(StandardCharsets.UTF_8))));
        var envelopes = new String[]{
            null, "", "[]", "{}",
            "{\"message\":\"" + message + "\",\"message\":\"" + message + "\",\"signature\":\"" + signature + "\"}",
            "{\"message\":\"" + message + "\",\"signature\":\"" + signature + "\",\"extra\":false}",
            "{\"message\":7,\"signature\":\"" + signature + "\"}",
            "{\"message\":null,\"signature\":\"" + signature + "\"}",
            "{\"message\":\"!!!!\",\"signature\":\"" + signature + "\"}",
            "{\"message\":\"" + message + "\",\"signature\":7}",
            "{\"message\":\"" + message + "\",\"signature\":\"\"}",
            " ".repeat(SignedNotice.LARGEST_ENVELOPE + 1)
        };
        for (var candidate : envelopes) {
            assertThatThrownBy(() -> SignedNotice.verify(candidate, NOW, key.publicKey()))
                .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> SignedNotice.verify(envelope(validMessage(), "notice-v1\nhermod\n", key), null, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("instant");
    }

    @Test
    void only_exact_trusted_https_links_without_authority_tricks_are_accepted() {
        for (var link : new String[]{
                "https://wyrdsekai.org", "https://wyrdsekai.org/hermod", "https://wyrdsekai.org/hermod/security",
                "https://github.com/Wyrdsekai/hermod", "https://github.com/Wyrdsekai/hermod/releases/tag/v1.2.3"}) {
            var message = validMessage().replace("\"text\":", "\"link\":\"" + link + "\",\"text\":");
            assertThat(SignedNotice.verify(envelope(message, "notice-v1\nhermod\n", key), NOW, key.publicKey()).link())
                .isEqualTo(link);
        }
        for (var link : new String[]{
                "http://wyrdsekai.org/hermod", "https://www.wyrdsekai.org/hermod", "https://wyrdsekai.org.evil.test/hermod",
                "https://evil.test/?https://wyrdsekai.org/hermod", "https://user@wyrdsekai.org/hermod",
                "https://wyrdsekai.org:444/hermod", "https://wyrdsekai.org/hermod?next=evil",
                "https://wyrdsekai.org/hermod#fragment", "https://wyrdsekai.org/other",
                "https://github.com/Wyrdsekai/hermod.evil", "https://github.com/wyrdsekai/hermod",
                "https://github.com/Wyrdsekai/other", "https://github.com/Wyrdsekai/hermod/../other",
                "https://github.com/Wyrdsekai/hermod/%2e%2e/other", "https://github.com/Wyrdsekai/hermod.evil/path"
        }) {
            var message = validMessage().replace("\"text\":", "\"link\":\"" + link + "\",\"text\":");
            assertThatThrownBy(() -> SignedNotice.verify(envelope(message, "notice-v1\nhermod\n", key), NOW, key.publicKey()))
                .as(link).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void the_embedded_release_key_is_valid_and_refuses_other_keys_and_bad_keys() {
        assertThat(SignedNotice.hasReleaseKey()).isTrue();
        var good = envelope(validMessage(), "notice-v1\nhermod\n", key);
        assertThatThrownBy(() -> SignedNotice.verify(good, NOW))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        assertThatThrownBy(() -> SignedNotice.verify(good, NOW, null))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("key");
        assertThatThrownBy(() -> SignedNotice.verify(good, NOW, new byte[44]))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("key");
    }

    @Test
    void caller_key_bytes_are_not_retained_and_public_values_are_immutable() {
        var publicKey = key.publicKey();
        var good = envelope(validMessage(), "notice-v1\nhermod\n", key);
        var notice = SignedNotice.verify(good, NOW, publicKey);
        java.util.Arrays.fill(publicKey, (byte) 0);
        assertThat(SignedNotice.verify(good, NOW, key.publicKey())).isEqualTo(notice);
        assertThat(notice.toString()).doesNotContain(key.privateKey().toString());
    }

    @Test
    void semantic_version_order_refuses_prerelease_and_numeric_downgrades() {
        assertThat(SignedNotice.compareVersions("1.2.3", "1.2.2")).isPositive();
        assertThat(SignedNotice.compareVersions("1.2.3", "1.2.3+build.9")).isZero();
        assertThat(SignedNotice.compareVersions("1.2.3-alpha", "1.2.3")).isNegative();
        assertThat(SignedNotice.compareVersions("1.2.3-alpha.10", "1.2.3-alpha.2")).isPositive();
        assertThat(SignedNotice.compareVersions("1.2.3-alpha.1", "1.2.3-alpha")).isPositive();
        assertThat(SignedNotice.compareVersions("1.2.3-alpha", "1.2.3-beta")).isNegative();
        for (var bad : new String[]{"1", "1.2", "v1.2.3", "01.2.3", "1.02.3", "1.2.03", "1.2.3-01", "1.2.3+", " 1.2.3", ""}) {
            assertThatThrownBy(() -> SignedNotice.compareVersions(bad, "1.2.3"))
                .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static String validMessage() {
        return "{\"id\":\"n\",\"until\":\"" + UNTIL + "\",\"text\":{\"en\":\"Current\"}}";
    }

    /** An independent encoder: no production parser or signing helper participates in making the fixture. */
    static String envelope(String message, String domain, SigningKey signer) {
        return envelope(message.getBytes(StandardCharsets.UTF_8), domain, signer);
    }

    static String envelope(byte[] message, String domain, SigningKey signer) {
        var signature = signer.sign(concat(domain, message));
        return "{\"message\":\"" + Base64.getEncoder().encodeToString(message) + "\",\"signature\":\""
            + Base64.getEncoder().encodeToString(signature) + "\"}";
    }

    private static byte[] concat(String domain, byte[] message) {
        var prefix = domain.getBytes(StandardCharsets.UTF_8);
        var bytes = new ByteArrayOutputStream(prefix.length + message.length);
        bytes.writeBytes(prefix);
        bytes.writeBytes(message);
        return bytes.toByteArray();
    }
}
