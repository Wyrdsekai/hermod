package org.wyrdsekai.hermod;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Reads the fields of a body, and refuses anything that is missing or not what it should be. */
final class FieldReader {
    private final Map<String, List<String>> fields;
    FieldReader(Map<String, List<String>> fields) { this.fields = fields; }

    List<String> many(String name) { return Protocol.need(fields.get(name), name); }

    String one(String name) {
        var v = many(name);
        if (v.size() != 1) throw new IllegalArgumentException("'" + name + "' must have one value");
        return v.get(0);
    }

    /** A field that may be left out, and says something where it is there. */
    String oneOrNone(String name) {
        if (!fields.containsKey(name)) return "";
        var v = one(name);
        if (v.isEmpty()) throw new IllegalArgumentException("'" + name + "' says nothing");
        return v;
    }

    boolean flag(String name) { return either(name, "yes", "no"); }

    /** True for the first word, false for the second, and nothing else will do. */
    boolean either(String name, String yes, String no) {
        var v = one(name);
        if (v.equals(yes)) return true;
        if (v.equals(no)) return false;
        throw new IllegalArgumentException("'" + name + "' must be " + yes + " or " + no);
    }

    long number(String name) {
        try { return Long.parseLong(one(name)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("'" + name + "' is not a number"); }
    }

    Instant moment(String name) {
        try { return Instant.parse(one(name)); }
        catch (java.time.DateTimeException e) { throw new IllegalArgumentException("'" + name + "' is not a moment"); }
    }

    ZoneId zone(String name) {
        try { return ZoneId.of(one(name)); }
        catch (java.time.DateTimeException e) { throw new IllegalArgumentException("'" + name + "' is not a time zone"); }
    }

    byte[] bytes(String name) { return Base64.getDecoder().decode(one(name)); }

    byte[] key(String name) {
        var k = bytes(name);
        if (!Keys.isKey(k)) throw new IllegalArgumentException("'" + name + "' is not an Ed25519 key");
        return k;
    }
}
