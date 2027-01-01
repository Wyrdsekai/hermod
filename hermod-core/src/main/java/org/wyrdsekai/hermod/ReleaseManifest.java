package org.wyrdsekai.hermod;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * A verified, immutable manifest for one Hermod release.
 *
 * <p>The detached envelope has exactly two fields, {@code message} and {@code signature}. The Ed25519 signature
 * covers the exact UTF-8 bytes {@code "release-v1\nhermod\n"} followed immediately by the decoded message bytes.
 * Verification precedes every semantic use of the message. Assets are returned in their signed order in an immutable
 * map, and each asset contains only immutable values.</p>
 *
 * <p>The default verification methods use {@link SignedNotice#PUBLIC_KEY} as the embedded trust root. The overload
 * accepting an Ed25519 X.509 SPKI public key supports tests and explicitly configured embedders.</p>
 *
 * @param version the strict semantic version of this release
 * @param releasedAt when the release was published
 * @param assets a nonempty immutable map from bounded asset names to their digest and trusted HTTPS URL
 * @param minSafe the minimum safe version, or an empty string when the manifest does not state one
 */
public record ReleaseManifest(String version, Instant releasedAt, Map<String, Asset> assets, String minSafe) {

    /** The exact domain-separation prefix for a signed release manifest. */
    private static final byte[] DOMAIN = "release-v1\nhermod\n".getBytes(StandardCharsets.UTF_8);
    /** The largest accepted detached manifest envelope. */
    public static final int LARGEST_ENVELOPE = 256 * 1024;
    /** The largest decoded manifest message. */
    public static final int LARGEST_MESSAGE = 128 * 1024;
    /** A manifest cannot contain an unbounded number of downloads. */
    public static final int MOST_ASSETS = 64;

    /**
     * One downloadable release artifact. The digest is lowercase hexadecimal SHA-256; the URL is restricted to the
     * official Hermod release directories. No content is downloaded by this core verifier.
     *
     * @param sha256 exactly 64 lowercase hexadecimal characters
     * @param url a trusted HTTPS release URL
     */
    public record Asset(String sha256, String url) {
        /** Validate direct construction too, so every Asset value is safe to consume. */
        public Asset {
            ReleaseMetadataJson.sha256(sha256, "asset sha256");
            if (url == null) throw new IllegalArgumentException("asset URL is missing");
            ReleaseMetadataJson.assetUrl(url);
        }
    }

    /** Defensive validation for direct construction; only {@link #verify} authenticates a signed envelope. */
    public ReleaseManifest {
        SemanticVersion.parse(version, "release version");
        if (releasedAt == null) throw new IllegalArgumentException("release released_at is missing");
        if (assets == null || assets.isEmpty() || assets.size() > MOST_ASSETS) {
            throw new IllegalArgumentException("release assets must contain 1 to 64 entries");
        }
        var copy = new LinkedHashMap<String, Asset>();
        for (var entry : assets.entrySet()) {
            ReleaseMetadataJson.identifier(entry.getKey(), "release asset name");
            if (entry.getValue() == null) throw new IllegalArgumentException("release asset is missing");
            copy.put(entry.getKey(), entry.getValue());
        }
        assets = Collections.unmodifiableMap(copy);
        if (minSafe == null) throw new IllegalArgumentException("release min_safe is missing");
        if (!minSafe.isEmpty()) SemanticVersion.parse(minSafe, "release min_safe");
    }

    /**
     * Verify with the embedded release key.
     *
     * @param envelope the detached JSON envelope
     * @param now the current instant at which verification is requested
     * @return the verified manifest
     * @throws IllegalArgumentException for any invalid envelope, signature, or manifest field
     */
    public static ReleaseManifest verify(String envelope, Instant now) {
        return verify(envelope, now, SignedNotice.embeddedKey());
    }

    /**
     * Verify with an explicitly supplied trust root.
     *
     * @param envelope the detached JSON envelope
     * @param now the current instant at which verification is requested
     * @param publicKey the Ed25519 public key as 44-byte X.509 SPKI; caller-owned bytes are never retained
     * @return the verified manifest
     * @throws IllegalArgumentException for an invalid key, envelope, signature, message, release time, version, asset,
     *         digest, or URL
     */
    public static ReleaseManifest verify(String envelope, Instant now, byte[] publicKey) {
        if (now == null) throw new IllegalArgumentException("the current instant is missing");
        var message = ReleaseMetadataJson.verifiedMessage(envelope, LARGEST_ENVELOPE, LARGEST_MESSAGE, DOMAIN,
            publicKey == null ? null : publicKey.clone(), "release manifest");
        var object = ReleaseMetadataJson.object(new String(message, StandardCharsets.UTF_8), LARGEST_MESSAGE,
            "release manifest message");
        ReleaseMetadataJson.only(object, Set.of("version", "released_at", "assets", "min_safe"),
            "release manifest message");
        var version = SemanticVersion.parse(
            ReleaseMetadataJson.requiredString(object, "version", "release manifest message"), "release version")
            .toString();
        var releasedAt = ReleaseMetadataJson.instant(
            ReleaseMetadataJson.requiredString(object, "released_at", "release manifest message"), "release released_at");
        var minSafe = ReleaseMetadataJson.optionalString(object, "min_safe", "release manifest message");
        if (minSafe == null) minSafe = "";
        else SemanticVersion.parse(minSafe, "release min_safe");
        var assetObject = ReleaseMetadataJson.requiredObject(object, "assets", "release manifest message");
        if (assetObject.isEmpty() || assetObject.size() > MOST_ASSETS) {
            throw new IllegalArgumentException("release assets must contain 1 to 64 entries");
        }
        var assets = new LinkedHashMap<String, Asset>();
        for (var entry : assetObject.entrySet()) {
            var name = ReleaseMetadataJson.identifier(entry.getKey(), "release asset name");
            var value = ReleaseMetadataJson.requiredObject(assetObject, name, "release assets");
            ReleaseMetadataJson.only(value, Set.of("sha256", "url"), "release asset");
            var sha256 = ReleaseMetadataJson.sha256(
                ReleaseMetadataJson.requiredString(value, "sha256", "release asset"), "asset sha256");
            var url = ReleaseMetadataJson.requiredString(value, "url", "release asset");
            ReleaseMetadataJson.assetUrl(url);
            assets.put(name, new Asset(sha256, url));
        }
        return new ReleaseManifest(version, releasedAt, assets, minSafe);
    }

    /**
     * Compare this release's version with an installed version. A negative result means installation would be a
     * downgrade; zero means equal SemVer precedence; positive means this manifest is newer.
     *
     * @param installedVersion the installed strict semantic version
     * @return this release's precedence relative to the installed version
     * @throws IllegalArgumentException if the installed version is malformed
     */
    public int compareToInstalled(String installedVersion) {
        return SignedNotice.compareVersions(version, installedVersion);
    }

    /**
     * Whether installing this release over the given version would be a downgrade.
     *
     * @param installedVersion the installed strict semantic version
     * @return true only when this manifest is strictly older
     * @throws IllegalArgumentException if the installed version is malformed
     */
    public boolean isDowngradeFrom(String installedVersion) {
        return compareToInstalled(installedVersion) < 0;
    }
}
