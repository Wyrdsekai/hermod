package org.wyrdsekai.hermod;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Builds the fields of a body. */
final class FieldWriter {
    private final TreeMap<String, List<String>> fields = new TreeMap<>();
    FieldWriter many(String name, List<String> v) { fields.put(name, List.copyOf(v)); return this; }
    FieldWriter one(String name, String v) { return many(name, List.of(Protocol.need(v, name))); }
    FieldWriter flag(String name, boolean v) { return one(name, v ? "yes" : "no"); }
    FieldWriter bytes(String name, byte[] v) { return one(name, Base64.getEncoder().encodeToString(v)); }
    FieldWriter key(String name, byte[] v) { return bytes(name, v); }
    Map<String, List<String>> done() { return fields; }
}
