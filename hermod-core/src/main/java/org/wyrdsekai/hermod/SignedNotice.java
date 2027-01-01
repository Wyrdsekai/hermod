package org.wyrdsekai.hermod;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/**
 * A verified, immutable Hermod release or security notice.
 *
 * <p>The input is the detached JSON envelope {@code {"message":"<base64>","signature":"<base64>"}}.
 * The signature is an Ed25519 signature over the exact UTF-8 bytes {@code "notice-v1\nhermod\n"} followed by the
 * decoded message bytes. The message is not parsed or otherwise used until that signature has verified. Unknown and
 * duplicate JSON fields, noncanonical base64, malformed UTF-8, oversized input, and wrong JSON types are refused.</p>
 *
 * <p>The optional version bounds are inclusive. An absent bound is represented by an empty string, matching the
 * command-line consumer. The default verification methods authenticate against {@link #PUBLIC_KEY}, the maintainer's
 * offline Ed25519 release-metadata public key (44-byte X.509 SPKI, base64). Tests and embedders with their own trust
 * root use {@link #verify(String, Instant, byte[])}.</p>
 *
 * @param id a bounded notice identifier
 * @param until the inclusive last instant at which this notice is current
 * @param text the English notice text, at most 400 characters
 * @param severity informational or security severity
 * @param latest the newest announced version, or an empty string
 * @param minSafe the minimum safe version, or an empty string
 * @param from the inclusive first applicable version, or an empty string
 * @param to the inclusive last applicable version, or an empty string
 * @param link a trusted HTTPS information link, or an empty string
 */
public record SignedNotice(String id, Instant until, String text, Severity severity, String latest, String minSafe,
                           String from, String to, String link) {

    /** The exact domain-separation prefix for a signed notice. */
    private static final byte[] DOMAIN = "notice-v1\nhermod\n".getBytes(StandardCharsets.UTF_8);
    /** A notice may be issued for at most ninety days from the instant at which it is checked. */
    public static final Duration LONGEST_NOTICE = Duration.ofDays(90);
    /** The largest accepted envelope, including its base64 and JSON punctuation. */
    public static final int LARGEST_ENVELOPE = 64 * 1024;
    /** The largest decoded notice message. */
    public static final int LARGEST_MESSAGE = 32 * 1024;

    /**
     * The maintainer's offline Ed25519 release-metadata public key (44-byte X.509 SPKI, base64).
     * Verifies both signed notices ({@code notice-v1\nhermod\n}) and signed release manifests
     * ({@code release-v1\nhermod\n}).
     */
    public static final String PUBLIC_KEY =
        "MCowBQYDK2VwAyEAdSP+JwnpjEF3nXsVKLtI9Mr20ArbdiwWr3mveKOqJuQ=";

    /** How urgently a verified notice should be presented. */
    public enum Severity {
        /** Routine release information. */
        INFO,
        /** A security notice that should be prominent. */
        SECURITY
    }

    /** Defensive validation for direct construction; only {@link #verify} authenticates a signed envelope. */
    public SignedNotice {
        ReleaseMetadataJson.identifier(id, "notice id");
        if (until == null || text == null || severity == null) throw new IllegalArgumentException("notice is incomplete");
        ReleaseMetadataJson.noticeText(text, "notice text.en");
        latest = versionOrEmpty(latest, "notice latest");
        minSafe = versionOrEmpty(minSafe, "notice min_safe");
        from = versionOrEmpty(from, "notice from");
        to = versionOrEmpty(to, "notice to");
        if (!from.isEmpty() && !to.isEmpty() && compareVersions(from, to) > 0) {
            throw new IllegalArgumentException("notice from is newer than notice to");
        }
        if (link == null) throw new IllegalArgumentException("notice link is missing");
        if (!link.isEmpty()) ReleaseMetadataJson.noticeLink(link);
    }

    /**
     * Verify with the embedded release key and the supplied current instant.
     *
     * @param envelope the detached JSON envelope
     * @param now the instant at which freshness is judged
     * @return the verified notice
     * @throws IllegalArgumentException for any invalid envelope, signature, message, or time bound
     */
    public static SignedNotice verify(String envelope, Instant now) {
        return verify(envelope, now, embeddedKey());
    }

    /**
     * Verify with an explicitly supplied trust root. This is the test and custom-embedder entry point.
     *
     * @param envelope the detached JSON envelope
     * @param now the instant at which freshness is judged
     * @param publicKey the Ed25519 public key as 44-byte X.509 SPKI; caller-owned bytes are never retained
     * @return the verified notice
     * @throws IllegalArgumentException for a missing or malformed key, signature failure, malformed message, expired
     *         notice, or a notice ending more than ninety days after {@code now}
     */
    public static SignedNotice verify(String envelope, Instant now, byte[] publicKey) {
        if (now == null) throw new IllegalArgumentException("the current instant is missing");
        var message = ReleaseMetadataJson.verifiedMessage(envelope, LARGEST_ENVELOPE, LARGEST_MESSAGE, DOMAIN,
            publicKey == null ? null : publicKey.clone(), "notice");
        var object = ReleaseMetadataJson.object(new String(message, StandardCharsets.UTF_8), LARGEST_MESSAGE, "notice message");
        ReleaseMetadataJson.only(object,
            Set.of("id", "until", "text", "severity", "latest", "min_safe", "from", "to", "link"), "notice message");
        var id = ReleaseMetadataJson.identifier(
            ReleaseMetadataJson.requiredString(object, "id", "notice message"), "notice id");
        var until = ReleaseMetadataJson.instant(
            ReleaseMetadataJson.requiredString(object, "until", "notice message"), "notice until");
        if (until.isBefore(now)) throw new IllegalArgumentException("notice has expired");
        if (Duration.between(now, until).compareTo(LONGEST_NOTICE) > 0) {
            throw new IllegalArgumentException("notice expires more than 90 days in the future");
        }
        var textObject = ReleaseMetadataJson.requiredObject(object, "text", "notice message");
        ReleaseMetadataJson.only(textObject, Set.of("en"), "notice text");
        var text = ReleaseMetadataJson.noticeText(
            ReleaseMetadataJson.requiredString(textObject, "en", "notice text"), "notice text.en");
        var severityText = ReleaseMetadataJson.optionalString(object, "severity", "notice message");
        Severity severity;
        if (severityText == null || severityText.equals("info")) severity = Severity.INFO;
        else if (severityText.equals("security")) severity = Severity.SECURITY;
        else throw new IllegalArgumentException("notice severity must be 'info' or 'security'");
        var latest = version(object, "latest");
        var minSafe = version(object, "min_safe");
        var from = version(object, "from");
        var to = version(object, "to");
        var link = ReleaseMetadataJson.optionalString(object, "link", "notice message");
        if (link == null) link = "";
        else ReleaseMetadataJson.noticeLink(link);
        return new SignedNotice(id, until, text, severity, latest, minSafe, from, to, link);
    }

    /**
     * Whether this notice applies to a version, including both endpoints. An empty bound imposes no limit.
     *
     * @param version a strict semantic version
     * @return true only when the version is valid and lies within both bounds
     * @throws IllegalArgumentException if {@code version} is not strict SemVer 2.0.0
     */
    public boolean appliesTo(String version) {
        var candidate = SemanticVersion.parse(version, "version");
        return (from.isEmpty() || candidate.compareTo(SemanticVersion.parse(from, "notice from")) >= 0)
            && (to.isEmpty() || candidate.compareTo(SemanticVersion.parse(to, "notice to")) <= 0);
    }

    /**
     * Compare two strict semantic versions according to SemVer 2.0.0 precedence. Build metadata does not affect the
     * result. This is suitable for detecting a downgrade: a negative result means {@code one} is older.
     *
     * @param one the first version
     * @param another the second version
     * @return negative, zero, or positive as the first version is older, equal in precedence, or newer
     * @throws IllegalArgumentException if either version is malformed
     */
    public static int compareVersions(String one, String another) {
        return SemanticVersion.parse(one, "version").compareTo(SemanticVersion.parse(another, "another version"));
    }

    /** Read and validate an optional version, representing absence by the established empty-string API. */
    private static String version(Map<String, Object> object, String name) {
        var value = ReleaseMetadataJson.optionalString(object, name, "notice message");
        if (value == null) return "";
        SemanticVersion.parse(value, "notice " + name);
        return value;
    }

    private static String versionOrEmpty(String value, String what) {
        if (value == null) throw new IllegalArgumentException(what + " is missing");
        if (!value.isEmpty()) SemanticVersion.parse(value, what);
        return value;
    }

    /**
     * Whether a valid embedded release public key is configured.
     *
     * @return true only when {@link #PUBLIC_KEY} decodes to a valid Ed25519 public key
     */
    public static boolean hasReleaseKey() {
        try {
            embeddedKey();
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Decode the configured release public key, refusing any malformed or small-order point. */
    static byte[] embeddedKey() {
        try {
            var decoded = Base64.getDecoder().decode(PUBLIC_KEY);
            if (!Keys.isKey(decoded)) throw new IllegalArgumentException("the release-metadata public key is invalid");
            return decoded;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("the release-metadata public key is invalid");
        }
    }
}
