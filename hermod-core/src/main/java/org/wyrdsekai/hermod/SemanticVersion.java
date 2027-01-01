package org.wyrdsekai.hermod;

import java.util.regex.Pattern;

/**
 * A strict Semantic Versioning 2.0.0 version, with the ordering needed for safe release decisions.
 *
 * <p>Only ASCII {@code major.minor.patch} versions are accepted. Numeric components have no leading zeroes; an
 * optional prerelease and build suffix follow the SemVer grammar. Build metadata never changes precedence. This
 * class is package-private because release metadata exposes versions as strings and comparison through
 * {@link ReleaseManifest}.</p>
 *
 * @param original the exact validated version
 * @param major the major component
 * @param minor the minor component
 * @param patch the patch component
 * @param prerelease dot-separated prerelease identifiers, empty for a final release
 */
record SemanticVersion(String original, long major, long minor, long patch, String prerelease)
        implements Comparable<SemanticVersion> {

    private static final Pattern VERSION = Pattern.compile(
        "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"
            + "(?:-((?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)"
            + "(?:\\.(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*))*))?"
            + "(?:\\+([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?");
    private static final int MAX_LENGTH = 128;

    /**
     * Parse a strict semantic version.
     *
     * @param text the version
     * @param what a fixed description for errors
     * @return the parsed version
     * @throws IllegalArgumentException if it is empty, oversized, has a numeric overflow, or is not SemVer 2.0.0
     */
    static SemanticVersion parse(String text, String what) {
        if (text == null || text.isEmpty() || text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(what + " must be a semantic version of at most 128 characters");
        }
        var match = VERSION.matcher(text);
        if (!match.matches()) throw new IllegalArgumentException(what + " is not a strict semantic version");
        try {
            return new SemanticVersion(text, Long.parseLong(match.group(1)), Long.parseLong(match.group(2)),
                Long.parseLong(match.group(3)), match.group(4) == null ? "" : match.group(4));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " has a numeric component that is too large");
        }
    }

    /**
     * Compare precedence according to SemVer 2.0.0, ignoring build metadata.
     *
     * @param other the other version
     * @return negative when this is older, zero for equal precedence, positive when this is newer
     */
    @Override
    public int compareTo(SemanticVersion other) {
        var result = Long.compare(major, other.major);
        if (result == 0) result = Long.compare(minor, other.minor);
        if (result == 0) result = Long.compare(patch, other.patch);
        if (result != 0) return result;
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
            if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0;
            return prerelease.isEmpty() ? 1 : -1;
        }
        var mine = prerelease.split("\\.", -1);
        var theirs = other.prerelease.split("\\.", -1);
        for (int i = 0; i < Math.min(mine.length, theirs.length); i++) {
            result = identifier(mine[i], theirs[i]);
            if (result != 0) return result;
        }
        return Integer.compare(mine.length, theirs.length);
    }

    /** Numeric prerelease identifiers compare numerically and below nonnumeric identifiers. */
    private static int identifier(String one, String another) {
        var oneNumeric = numeric(one);
        var anotherNumeric = numeric(another);
        if (oneNumeric && anotherNumeric) {
            // A prerelease component is bounded by the whole version's length; compare without integer overflow.
            var left = stripZeroes(one);
            var right = stripZeroes(another);
            var result = Integer.compare(left.length(), right.length());
            return result != 0 ? result : left.compareTo(right);
        }
        if (oneNumeric != anotherNumeric) return oneNumeric ? -1 : 1;
        return one.compareTo(another);
    }

    private static boolean numeric(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
        }
        return true;
    }

    private static String stripZeroes(String value) {
        var at = 0;
        while (at + 1 < value.length() && value.charAt(at) == '0') at++;
        return value.substring(at);
    }

    @Override
    public String toString() { return original; }
}
