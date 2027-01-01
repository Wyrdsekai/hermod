package org.wyrdsekai.hermod;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded, strict JSON reading and validation for offline release metadata.
 *
 * <p>This is deliberately not a general JSON API. Objects retain their order, duplicate names are refused, numbers
 * have no semantic meaning in release metadata, and every input is bounded before it is parsed. The parser accepts
 * only strict UTF-8 JSON: no comments, trailing commas, leading zeroes, unpaired surrogates, or non-canonical base64.
 * No input value is included in an exception message.</p>
 */
final class ReleaseMetadataJson {

    /** A nesting limit well beyond the two levels used by notices and manifests. */
    private static final int MAX_DEPTH = 16;
    /** A collection limit that also bounds work on a wrong-shaped document. */
    private static final int MAX_MEMBERS = 64;
    private static final int MAX_IDENTIFIER = 128;
    private static final int MAX_URL = 2048;

    private ReleaseMetadataJson() {}

    /**
     * Parse one bounded JSON object.
     *
     * @param json the complete JSON text
     * @param largest largest permitted UTF-8 size, in bytes
     * @param what a fixed description for errors
     * @return an immutable, insertion-ordered object
     * @throws IllegalArgumentException if the input is null, oversized, malformed, or not an object
     */
    static Map<String, Object> object(String json, int largest, String what) {
        if (json == null) throw new IllegalArgumentException(what + " is missing");
        if (json.length() > largest) throw new IllegalArgumentException(what + " is too large");
        var utf8 = utf8(json, what);
        if (utf8.length > largest) throw new IllegalArgumentException(what + " is too large");
        var parser = new Parser(utf8, what);
        var value = parser.value(0);
        parser.whiteSpace();
        if (!parser.atEnd()) throw parser.refuse("has trailing data");
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException(what + " must be a JSON object");
        @SuppressWarnings("unchecked") var object = (Map<String, Object>) map;
        return object;
    }

    /**
     * Read a detached envelope and authenticate its exact decoded message bytes.
     *
     * @param envelope the complete envelope JSON
     * @param largestEnvelope largest envelope size in UTF-8 bytes
     * @param largestMessage largest decoded message size in bytes
     * @param domain the exact domain-separation prefix, including its final newline
     * @param publicKey an Ed25519 X.509 SPKI public key
     * @param what a fixed description for errors
     * @return the authenticated message bytes, never a caller-owned array
     * @throws IllegalArgumentException if the envelope, key, or signature is not acceptable
     */
    static byte[] verifiedMessage(String envelope, int largestEnvelope, int largestMessage, byte[] domain,
                                  byte[] publicKey, String what) {
        if (publicKey == null || !Keys.isKey(publicKey)) {
            throw new IllegalArgumentException("the release-metadata public key is not configured");
        }
        var object = object(envelope, largestEnvelope, what + " envelope");
        only(object, Set.of("message", "signature"), what + " envelope");
        var messageText = requiredString(object, "message", what + " envelope");
        var signatureText = requiredString(object, "signature", what + " envelope");
        var message = base64(messageText, what + " message", -1);
        if (message.length > largestMessage) throw new IllegalArgumentException(what + " message is too large");
        var signature = base64(signatureText, what + " signature", 64);
        var signed = new byte[domain.length + message.length];
        System.arraycopy(domain, 0, signed, 0, domain.length);
        System.arraycopy(message, 0, signed, domain.length, message.length);
        if (!Keys.verify(publicKey, signed, signature)) {
            throw new IllegalArgumentException(what + " signature does not verify");
        }
        try {
            // Verification precedes semantic use, but replacement-character decoding would still change the message.
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(message));
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException(what + " message is not valid UTF-8");
        }
        return message;
    }

    /**
     * Refuse names outside a field's closed schema.
     *
     * @param object the object
     * @param allowed all allowed names
     * @param what a fixed description for errors
     * @throws IllegalArgumentException if an unknown name is present
     */
    static void only(Map<String, Object> object, Set<String> allowed, String what) {
        for (var name : object.keySet()) {
            if (!allowed.contains(name)) throw new IllegalArgumentException(what + " has an unknown field");
        }
    }

    /**
     * Read a required JSON string.
     *
     * @param object the containing object
     * @param name the field name
     * @param what a fixed description for errors
     * @return the string
     * @throws IllegalArgumentException if it is absent, null, or not a string
     */
    static String requiredString(Map<String, Object> object, String name, String what) {
        if (!object.containsKey(name) || object.get(name) == null) {
            throw new IllegalArgumentException(what + " is missing required field '" + name + "'");
        }
        return string(object.get(name), what + " field '" + name + "'");
    }

    /** A required string's JSON type is part of the signed schema, not coerced from another value. */
    private static String string(Object value, String what) {
        if (!(value instanceof String text)) throw new IllegalArgumentException(what + " must be a string");
        return text;
    }

    /**
     * Read an optional JSON string; JSON null is not an omitted field.
     *
     * @param object the containing object
     * @param name the field name
     * @param what a fixed description for errors
     * @return the string, or null when absent
     * @throws IllegalArgumentException if present with the wrong JSON type
     */
    static String optionalString(Map<String, Object> object, String name, String what) {
        if (!object.containsKey(name)) return null;
        var value = object.get(name);
        if (value == null) throw new IllegalArgumentException(what + " field '" + name + "' must be a string");
        return string(value, what + " field '" + name + "'");
    }

    /**
     * Read a required nested JSON object.
     *
     * @param object the containing object
     * @param name the field name
     * @param what a fixed description for errors
     * @return the immutable nested object
     * @throws IllegalArgumentException if it is absent or not an object
     */
    static Map<String, Object> requiredObject(Map<String, Object> object, String name, String what) {
        if (!object.containsKey(name) || !(object.get(name) instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(what + " field '" + name + "' must be an object");
        }
        @SuppressWarnings("unchecked") var result = (Map<String, Object>) map;
        return result;
    }

    /**
     * Validate a bounded release/notice identifier.
     *
     * @param value the identifier
     * @param what a fixed description for errors
     * @return the same identifier
     * @throws IllegalArgumentException if it is empty, over 128 characters, or outside ASCII letters, digits,
     *         dot, underscore, and dash (the first character must be a letter or digit)
     */
    static String identifier(String value, String what) {
        if (value == null || value.isEmpty() || value.length() > MAX_IDENTIFIER) {
            throw new IllegalArgumentException(what + " must have 1 to 128 characters");
        }
        for (int i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            var alphaNumeric = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
            if (!alphaNumeric && !(i > 0 && (c == '.' || c == '_' || c == '-'))) {
                throw new IllegalArgumentException(what + " has an invalid character");
            }
        }
        return value;
    }

    /**
     * Parse an ISO-8601 instant without applying a local time zone.
     *
     * @param value the timestamp
     * @param what a fixed description for errors
     * @return the instant
     * @throws IllegalArgumentException if it is not an ISO-8601 instant with an offset
     */
    static Instant instant(String value, String what) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException(what + " must be an ISO-8601 instant");
        }
    }

    /**
     * Validate a lowercase SHA-256 hex digest.
     *
     * @param value the digest
     * @param what a fixed description for errors
     * @return the same digest
     * @throws IllegalArgumentException unless it is exactly 64 lowercase hexadecimal characters
     */
    static String sha256(String value, String what) {
        if (value == null || value.length() != 64) {
            throw new IllegalArgumentException(what + " must be 64 lowercase hex characters");
        }
        for (int i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) {
                throw new IllegalArgumentException(what + " must be 64 lowercase hex characters");
            }
        }
        return value;
    }

    /**
     * Validate a notice link. HTTPS, an exact trusted host, no user information, query, fragment, or non-default port
     * are mandatory. The project site root is accepted for compatibility; {@code /hermod} is preferred. The GitHub
     * link names exactly the Hermod repository, not a lookalike or a different repository.
     *
     * @param value the URL
     * @return the validated URI, immutable and with no credentials
     * @throws IllegalArgumentException if it is not trusted
     */
    static URI noticeLink(String value) {
        var uri = https(value, "notice link");
        var host = uri.getHost();
        var path = safePath(uri, "notice link");
        if (host.equalsIgnoreCase("wyrdsekai.org")) {
            if (path.isEmpty() || path.equals("/") || path.equals("/hermod") || path.equals("/hermod/")
                    || path.startsWith("/hermod/") && safeSegments(path.substring("/hermod/".length()), true)) {
                return uri;
            }
        } else if (host.equalsIgnoreCase("github.com")
                && (path.equals("/Wyrdsekai/hermod") || path.equals("/Wyrdsekai/hermod/")
                    || path.startsWith("/Wyrdsekai/hermod/")
                        && safeSegments(path.substring("/Wyrdsekai/hermod/".length()), false))) {
            return uri;
        }
        throw new IllegalArgumentException("notice link is not a trusted Hermod address");
    }

    /**
     * Validate an asset URL under a Hermod release directory.
     *
     * @param value the URL
     * @return the validated immutable URI
     * @throws IllegalArgumentException unless it is an HTTPS URL on the exact project host, under either
     *         {@code /Wyrdsekai/hermod/releases/download/} on GitHub or {@code /hermod/} on wyrdsekai.org
     */
    static URI assetUrl(String value) {
        var uri = https(value, "asset URL");
        var path = safePath(uri, "asset URL");
        var github = "/Wyrdsekai/hermod/releases/download/";
        if (uri.getHost().equalsIgnoreCase("github.com") && path.startsWith(github)
                && safeSegments(path.substring(github.length()), false)) {
            return uri;
        }
        if (uri.getHost().equalsIgnoreCase("wyrdsekai.org") && path.startsWith("/hermod/")
                && safeSegments(path.substring("/hermod/".length()), false)) {
            return uri;
        }
        throw new IllegalArgumentException("asset URL is not in a trusted Hermod release directory");
    }

    /**
     * Validate display text for a notice.
     *
     * @param value the text
     * @param what a fixed description for errors
     * @return the same text
     * @throws IllegalArgumentException if empty, over 400 UTF-16 characters, or containing controls other than tab
     *         and line breaks
     */
    static String noticeText(String value, String what) {
        if (value == null || value.isEmpty() || value.length() > 400) {
            throw new IllegalArgumentException(what + " must have 1 to 400 characters");
        }
        for (int i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t') {
                throw new IllegalArgumentException(what + " contains a control character");
            }
        }
        return value;
    }

    /** Decode canonical RFC 4648 base64, optionally requiring one exact decoded length. */
    private static byte[] base64(String value, String what, int requiredLength) {
        if (value.isEmpty() || value.length() % 4 != 0) {
            throw new IllegalArgumentException(what + " is not canonical base64");
        }
        var padding = value.endsWith("==") ? 2 : value.endsWith("=") ? 1 : 0;
        for (int i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            var alphabet = c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '+' || c == '/';
            if (!alphabet && !(c == '=' && i >= value.length() - padding)) {
                throw new IllegalArgumentException(what + " is not canonical base64");
            }
        }
        try {
            var decoded = Base64.getDecoder().decode(value);
            if (!Base64.getEncoder().encodeToString(decoded).equals(value)
                    || requiredLength >= 0 && decoded.length != requiredLength) {
                throw new IllegalArgumentException(what + (requiredLength >= 0 ? " must decode to exactly 64 bytes" : " is not canonical base64"));
            }
            return decoded;
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().startsWith(what)) throw e;
            throw new IllegalArgumentException(what + " is not canonical base64");
        }
    }

    /** Common HTTPS and authority checks. URI parsing, rather than string prefixes, decides the host. */
    private static URI https(String value, String what) {
        if (value == null || value.isEmpty() || value.length() > MAX_URL) {
            throw new IllegalArgumentException(what + " is missing or too long");
        }
        try {
            var uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque() || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getPort() != -1 && uri.getPort() != 443) {
                throw new IllegalArgumentException(what + " must be plain HTTPS on the default port");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(what + " is not a valid URI");
        }
    }

    /** Reject encoded and dot-segment aliases instead of trusting a path after normalization. */
    private static String safePath(URI uri, String what) {
        var raw = uri.getRawPath();
        var path = uri.getPath();
        if (path == null) path = "";
        if (raw == null) raw = "";
        if (!path.equals(raw) || !uri.normalize().equals(uri)) {
            throw new IllegalArgumentException(what + " has an encoded or aliased path");
        }
        return path;
    }

    /** Asset and project-site descendants use plain, nonempty path segments only. */
    private static boolean safeSegments(String path, boolean allowEmpty) {
        if (path.isEmpty()) return allowEmpty;
        var parts = path.split("/", -1);
        for (var part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
            for (int i = 0; i < part.length(); i++) {
                var c = part.charAt(i);
                if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                        || c == '.' || c == '_' || c == '-')) return false;
            }
        }
        return true;
    }

    /** Convert a Java string to UTF-8 only after rejecting unpaired UTF-16 surrogates. */
    private static byte[] utf8(String value, String what) {
        for (int i = 0; i < value.length(); i++) {
            var c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i >= value.length() || !Character.isLowSurrogate(value.charAt(i))) {
                    throw new IllegalArgumentException(what + " is not valid Unicode");
                }
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException(what + " is not valid Unicode");
            }
        }
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** A JSON number token. Release metadata has no numeric fields, so retaining it only aids type refusal. */
    private record NumberToken(String spelling) {}

    /** The actual byte parser. All offsets are UTF-8 offsets, never UTF-16 offsets. */
    private static final class Parser {
        private final byte[] input;
        private final String what;
        private int at;

        private Parser(byte[] input, String what) {
            this.input = input;
            this.what = what;
        }

        private Object value(int depth) {
            whiteSpace();
            if (atEnd()) throw refuse("ends where a value was expected");
            return switch (input[at]) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> { literal("true"); yield Boolean.TRUE; }
                case 'f' -> { literal("false"); yield Boolean.FALSE; }
                case 'n' -> { literal("null"); yield null; }
                default -> number();
            };
        }

        private Map<String, Object> object(int depth) {
            if (depth >= MAX_DEPTH) throw refuse("is nested too deeply");
            at++; // {
            var result = new LinkedHashMap<String, Object>();
            whiteSpace();
            if (take('}')) return Collections.unmodifiableMap(result);
            while (true) {
                whiteSpace();
                if (atEnd() || input[at] != '"') throw refuse("has an object name that is not a string");
                var name = string();
                if (result.containsKey(name)) throw refuse("has a duplicate field");
                whiteSpace();
                if (!take(':')) throw refuse("has an object name without a colon");
                result.put(name, value(depth + 1));
                if (result.size() > MAX_MEMBERS) throw refuse("has too many fields");
                whiteSpace();
                if (take('}')) return Collections.unmodifiableMap(result);
                if (!take(',')) throw refuse("has an object without a comma or closing brace");
            }
        }

        private List<Object> array(int depth) {
            if (depth >= MAX_DEPTH) throw refuse("is nested too deeply");
            at++; // [
            var result = new ArrayList<Object>();
            whiteSpace();
            if (take(']')) return Collections.unmodifiableList(result);
            while (true) {
                result.add(value(depth + 1));
                if (result.size() > MAX_MEMBERS) throw refuse("has too many array elements");
                whiteSpace();
                if (take(']')) return Collections.unmodifiableList(result);
                if (!take(',')) throw refuse("has an array without a comma or closing bracket");
            }
        }

        private String string() {
            at++; // opening quote
            var result = new StringBuilder();
            while (!atEnd()) {
                int b = input[at++] & 0xff;
                if (b == '"') return result.toString();
                if (b < 0x20) throw refuse("has an unescaped control in a string");
                if (b == '\\') {
                    escape(result);
                } else if (b < 0x80) {
                    result.append((char) b);
                } else {
                    at--;
                    result.appendCodePoint(utf8CodePoint());
                }
            }
            throw refuse("has an unterminated string");
        }

        private void escape(StringBuilder result) {
            if (atEnd()) throw refuse("has an unfinished escape");
            var escaped = (char) input[at++];
            switch (escaped) {
                case '"', '\\', '/' -> result.append(escaped);
                case 'b' -> result.append('\b');
                case 'f' -> result.append('\f');
                case 'n' -> result.append('\n');
                case 'r' -> result.append('\r');
                case 't' -> result.append('\t');
                case 'u' -> unicodeEscape(result);
                default -> throw refuse("has an unknown string escape");
            }
        }

        private void unicodeEscape(StringBuilder result) {
            var first = (char) hex4();
            if (Character.isHighSurrogate(first)) {
                if (at + 2 > input.length || input[at] != '\\' || input[at + 1] != 'u') {
                    throw refuse("has an unpaired surrogate escape");
                }
                at += 2;
                var second = (char) hex4();
                if (!Character.isLowSurrogate(second)) throw refuse("has an unpaired surrogate escape");
                result.append(first).append(second);
            } else if (Character.isLowSurrogate(first)) {
                throw refuse("has an unpaired surrogate escape");
            } else {
                result.append(first);
            }
        }

        private int hex4() {
            if (at + 4 > input.length) throw refuse("has a short Unicode escape");
            var value = 0;
            for (int i = 0; i < 4; i++) {
                var c = (char) input[at++];
                var digit = Character.digit(c, 16);
                if (digit < 0) throw refuse("has a non-hex Unicode escape");
                value = value * 16 + digit;
            }
            return value;
        }

        /** Decode exactly one shortest-form UTF-8 scalar; UTF-8 encodings of surrogates are refused. */
        private int utf8CodePoint() {
            int first = input[at++] & 0xff;
            int count;
            int codePoint;
            int minimum;
            if (first >= 0xc2 && first <= 0xdf) {
                count = 1; codePoint = first & 0x1f; minimum = 0x80;
            } else if (first >= 0xe0 && first <= 0xef) {
                count = 2; codePoint = first & 0x0f; minimum = 0x800;
            } else if (first >= 0xf0 && first <= 0xf4) {
                count = 3; codePoint = first & 0x07; minimum = 0x10000;
            } else {
                throw refuse("has invalid UTF-8");
            }
            for (int i = 0; i < count; i++) {
                if (atEnd()) throw refuse("has truncated UTF-8");
                int next = input[at++] & 0xff;
                if ((next & 0xc0) != 0x80) throw refuse("has invalid UTF-8");
                codePoint = codePoint << 6 | next & 0x3f;
            }
            if (codePoint < minimum || codePoint > Character.MAX_CODE_POINT
                    || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                throw refuse("has non-canonical UTF-8");
            }
            return codePoint;
        }

        private NumberToken number() {
            var start = at;
            take('-');
            if (take('0')) {
                if (!atEnd() && input[at] >= '0' && input[at] <= '9') throw refuse("has a number with a leading zero");
            } else {
                digits(true);
            }
            if (take('.')) digits(true);
            if (!atEnd() && (input[at] == 'e' || input[at] == 'E')) {
                at++;
                if (!atEnd() && (input[at] == '+' || input[at] == '-')) at++;
                digits(true);
            }
            if (at == start) throw refuse("has a value it does not understand");
            return new NumberToken(new String(input, start, at - start, StandardCharsets.US_ASCII));
        }

        private void digits(boolean atLeastOne) {
            var start = at;
            while (!atEnd() && input[at] >= '0' && input[at] <= '9') at++;
            if (atLeastOne && at == start) throw refuse("has a malformed number");
        }

        private void literal(String literal) {
            for (int i = 0; i < literal.length(); i++) {
                if (atEnd() || input[at++] != (byte) literal.charAt(i)) throw refuse("has a malformed literal");
            }
        }

        private void whiteSpace() {
            while (!atEnd()) {
                var b = input[at];
                if (b == ' ' || b == '\t' || b == '\n' || b == '\r') at++;
                else break;
            }
        }

        private boolean take(char expected) {
            if (!atEnd() && input[at] == (byte) expected) {
                at++;
                return true;
            }
            return false;
        }

        private boolean atEnd() { return at == input.length; }

        private IllegalArgumentException refuse(String problem) {
            return new IllegalArgumentException(what + " " + problem);
        }
    }
}
