package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A release is usable only with its own authenticated manifest and safe asset locations. */
class ReleaseManifestTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String URL = "https://github.com/Wyrdsekai/hermod/releases/download/v1.2.3/hermod.tar.gz";
    private final SigningKey key = SigningKey.generate();

    @Test
    void a_real_signed_manifest_returns_its_exact_assets_and_version() {
        var manifest = ReleaseManifest.verify(SignedNoticeTest.envelope(validMessage(), "release-v1\nhermod\n", key),
            NOW, key.publicKey());
        assertThat(manifest.version()).isEqualTo("1.2.3");
        assertThat(manifest.releasedAt()).isEqualTo(Instant.parse("2026-12-31T23:00:00Z"));
        assertThat(manifest.minSafe()).isEqualTo("1.2.0");
        assertThat(manifest.assets()).hasSize(1);
        assertThat(manifest.assets().get("hermod.tar.gz").sha256()).isEqualTo(DIGEST);
        assertThat(manifest.assets().get("hermod.tar.gz").url()).isEqualTo(URL);
        assertThat(manifest.compareToInstalled("1.2.2")).isPositive();
        assertThat(manifest.compareToInstalled("1.2.3+local")).isZero();
        assertThat(manifest.isDowngradeFrom("1.2.4")).isTrue();
        assertThat(manifest.isDowngradeFrom("1.2.3")).isFalse();
    }

    @Test
    void both_official_asset_locations_work_and_min_safe_may_be_absent() {
        var message = validMessage().replace(URL, "https://wyrdsekai.org/hermod/releases/hermod.tar.gz")
            .replace(",\"min_safe\":\"1.2.0\"", "");
        var manifest = ReleaseManifest.verify(SignedNoticeTest.envelope(message, "release-v1\nhermod\n", key),
            NOW, key.publicKey());
        assertThat(manifest.minSafe()).isEmpty();
        assertThat(manifest.assets().get("hermod.tar.gz").url())
            .isEqualTo("https://wyrdsekai.org/hermod/releases/hermod.tar.gz");
    }

    @Test
    void tampering_wrong_keys_truncation_and_cross_program_replay_fail() {
        var good = SignedNoticeTest.envelope(validMessage(), "release-v1\nhermod\n", key);
        var encoded = Base64.getEncoder().encodeToString(validMessage().getBytes(StandardCharsets.UTF_8));
        var changed = Base64.getEncoder().encodeToString(validMessage().replace("1.2.3", "9.9.9")
            .getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> ReleaseManifest.verify(good.replace(encoded, changed), NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        assertThatThrownBy(() -> ReleaseManifest.verify(good, NOW, SigningKey.generate().publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        var truncated = good.replaceFirst("\"signature\":\"[^\"]+\"", "\"signature\":\"AAAA\"");
        assertThatThrownBy(() -> ReleaseManifest.verify(truncated, NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class);
        for (var domain : new String[]{"notice-v1\nhermod\n", "release-v1\nother\n"}) {
            var replay = SignedNoticeTest.envelope(validMessage(), domain, key);
            assertThatThrownBy(() -> ReleaseManifest.verify(replay, NOW, key.publicKey()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        }
    }

    @Test
    void malformed_duplicate_unknown_and_wrong_typed_manifest_fields_fail_when_signed() {
        var messages = new String[]{
            "", "null", "[]", "{}",
            validMessage().replace("\"version\":", "\"version\":\"1.2.3\",\"version\":"),
            validMessage().replace("\"assets\":", "\"unknown\":true,\"assets\":"),
            validMessage().replace("\"version\":\"1.2.3\"", "\"version\":1.2"),
            validMessage().replace("\"version\":\"1.2.3\"", "\"version\":\"v1.2.3\""),
            validMessage().replace("\"released_at\":", "\"issued_at\":"),
            validMessage().replace("\"assets\":{", "\"assets\":[],\"unused\":{"),
            validMessage().replace(validAssets(), "{}"),
            validMessage().replace(validAssets(), "[]"),
            validMessage().replace("\"sha256\":", "\"hash\":"),
            validMessage().replace("\"sha256\":", "\"sha256\":7,\"old\":"),
            validMessage().replace(DIGEST, DIGEST.toUpperCase(java.util.Locale.ROOT)),
            validMessage().replace(DIGEST, "abcd"),
            validMessage().replace("\"url\":", "\"url\":false,\"old\":"),
            validMessage().replace("\"min_safe\":\"1.2.0\"", "\"min_safe\":\"\""),
            validMessage().replace("\"min_safe\":\"1.2.0\"", "\"min_safe\":null"),
            validMessage().replace("\"hermod.tar.gz\":", "\"bad name\":")
        };
        for (var message : messages) {
            assertThatThrownBy(() -> ReleaseManifest.verify(
                SignedNoticeTest.envelope(message, "release-v1\nhermod\n", key), NOW, key.publicKey()))
                .as(message).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void untrusted_asset_urls_and_authority_or_path_aliases_fail() {
        for (var bad : new String[]{
            "http://github.com/Wyrdsekai/hermod/releases/download/v1/a", "https://evil.test/hermod/a",
            "https://github.com.evil.test/Wyrdsekai/hermod/releases/download/v1/a",
            "https://user@github.com/Wyrdsekai/hermod/releases/download/v1/a",
            "https://github.com:444/Wyrdsekai/hermod/releases/download/v1/a",
            "https://github.com/Wyrdsekai/hermod/releases/download/v1/a?x=1",
            "https://github.com/Wyrdsekai/hermod/releases/download/v1/a#x",
            "https://github.com/Wyrdsekai/hermod/releases/download/v1/",
            "https://github.com/Wyrdsekai/hermod/releases/download/../a",
            "https://github.com/Wyrdsekai/hermod/releases/download/%2e%2e/a",
            "https://github.com/wyrdsekai/hermod/releases/download/v1/a",
            "https://wyrdsekai.org/other/a", "https://www.wyrdsekai.org/hermod/a",
            "https://wyrdsekai.org/hermod/", "https://wyrdsekai.org/hermod/a b"
        }) {
            var message = validMessage().replace(URL, bad);
            assertThatThrownBy(() -> ReleaseManifest.verify(
                SignedNoticeTest.envelope(message, "release-v1\nhermod\n", key), NOW, key.publicKey()))
                .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void embedded_key_refuses_test_key_and_bad_key_null_time_and_invalid_signed_utf8_fail_closed() {
        var good = SignedNoticeTest.envelope(validMessage(), "release-v1\nhermod\n", key);
        assertThatThrownBy(() -> ReleaseManifest.verify(good, NOW))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("signature");
        assertThatThrownBy(() -> ReleaseManifest.verify(good, NOW, null))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("key");
        assertThatThrownBy(() -> ReleaseManifest.verify(good, null, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("instant");
        var invalidUtf8 = SignedNoticeTest.envelope(new byte[]{(byte) 0xc3, 0x28}, "release-v1\nhermod\n", key);
        assertThatThrownBy(() -> ReleaseManifest.verify(invalidUtf8, NOW, key.publicKey()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("UTF-8");
    }

    @Test
    void asset_maps_are_defensively_copied_and_immutable() {
        var asset = new ReleaseManifest.Asset(DIGEST, URL);
        var mutable = new LinkedHashMap<String, ReleaseManifest.Asset>();
        mutable.put("one", asset);
        var direct = new ReleaseManifest("1.2.3", NOW, mutable, "1.2.0");
        mutable.put("two", asset);
        assertThat(direct.assets()).containsOnlyKeys("one");
        assertThatThrownBy(() -> direct.assets().put("three", asset))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> direct.assets().clear()).isInstanceOf(UnsupportedOperationException.class);

        var verified = ReleaseManifest.verify(SignedNoticeTest.envelope(validMessage(), "release-v1\nhermod\n", key),
            NOW, key.publicKey());
        assertThatThrownBy(() -> verified.assets().remove("hermod.tar.gz"))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThat(verified.assets().get("hermod.tar.gz")).isEqualTo(asset);
    }

    @Test
    void strict_semver_comparison_rejects_a_malformed_installed_version() {
        var manifest = ReleaseManifest.verify(SignedNoticeTest.envelope(validMessage(), "release-v1\nhermod\n", key),
            NOW, key.publicKey());
        assertThatThrownBy(() -> manifest.isDowngradeFrom("1.2"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("semantic version");
        assertThat(manifest.isDowngradeFrom("2.0.0-alpha")).isTrue();
        assertThat(manifest.isDowngradeFrom("1.2.3-alpha.9")).isFalse();
    }

    private static String validAssets() {
        return "{\"hermod.tar.gz\":{\"sha256\":\"" + DIGEST + "\",\"url\":\"" + URL + "\"}}";
    }

    private static String validMessage() {
        return "{\"version\":\"1.2.3\",\"released_at\":\"2026-12-31T23:00:00Z\",\"assets\":"
            + validAssets() + ",\"min_safe\":\"1.2.0\"}";
    }
}
