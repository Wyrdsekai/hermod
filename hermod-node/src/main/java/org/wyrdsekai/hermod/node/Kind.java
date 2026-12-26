package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;

/**
 * The two kinds in which hermod comes: as jars that run on a Java, and as one native program, which needs none. They are
 * made from the same code and do the same.
 */
enum Kind {
    JAVA("java", "on Java"),
    NATIVE("native", "as a native program");

    /**
     * What an install takes where nothing is said and the machine has no hermod yet. This is the one place that decides
     * it: with NATIVE here, the native program is what a machine is given that can run it, and Java what the others are.
     */
    static final Kind USUAL = JAVA;

    /** Which version this is, for what is named after it. The build holds it to its own. */
    static final String VERSION = "0.4.1";

    /** As the program says it to itself. */
    final String word;
    /** As a person reads it: hermod runs ... */
    final String how;

    Kind(String word, String how) {
        this.word = word;
        this.how = how;
    }

    /** Which one this is. GraalVM sets this property in every program that it makes. */
    static Kind here() { return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode")) ? NATIVE : JAVA; }

    /** The file that this program came from: a jar in the folder lib of a hermod, or the program in its folder bin. */
    static Path file() throws IOException {
        if (here() == NATIVE) return Path.of(ProcessHandle.current().info().command().orElseThrow(() -> new IOException("this system does not say where the program lies")));
        try { return Path.of(Kind.class.getProtectionDomain().getCodeSource().getLocation().toURI()); } catch (URISyntaxException e) { throw new IOException(e.getMessage()); }
    }
}
