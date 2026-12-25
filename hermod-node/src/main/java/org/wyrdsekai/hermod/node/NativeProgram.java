package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Hermod as one native program, on its way to a machine: which kind an install takes, whether that machine can run the
 * native one, and the file that has it. The file holds one folder, with the program and every part that a Linux machine
 * needs beside it. {@code scripts/build-native.sh} makes it, and it is published with a release.
 */
final class NativeProgram {

    private NativeProgram() {}

    /** The one kind of machine that it is made for so far, called as {@link Install#kind} calls it. */
    static final String FOR = "linux-amd64";

    /** The oldest C library that it runs on. scripts/build-native.sh reads this, and makes no program that needs a newer one. */
    static final String C_LIBRARY = "2.34";

    /** What goes beside it: every part of hermod but those that are for a Java, for a Mac and for Windows. */
    static final List<String> PARTS = Install.PARTS.stream().filter(p -> !Install.FOR_WINDOWS.contains(p) && !p.equals("runtime.sh") && !p.contains("-mac.")).toList();

    private static String one(Map<String, List<String>> found, String what) { return found.getOrDefault(what, List.of("")).get(0); }

    /**
     * Which kind this install puts there: the one that was said; or the one that is there already; or the usual one, and
     * where that is the native one, only on a machine that can run it, and only if there is one to give.
     *
     * @param ready whether there is a native program here that goes with this hermod
     */
    static Kind wanted(Map<String, List<String>> found, Map<String, String> options, Kind usual, java.util.function.BooleanSupplier ready) {
        boolean java = options.containsKey("java") || options.containsKey("runtime");
        if (options.containsKey("native") && java) throw new IllegalArgumentException("--native is hermod without a Java, so nothing about a Java goes with it");
        if (options.containsKey("native")) return Kind.NATIVE;
        if (java) return Kind.JAVA;
        for (var k : Kind.values()) if (one(found, "kind").equals(k.word)) return k;
        return couldBeNative(found, options, usual) && ready.getAsBoolean() ? Kind.NATIVE : Kind.JAVA;
    }

    /** Whether the machine would be given the native one, by nothing but which is the usual one, if there is one to give. */
    static boolean couldBeNative(Map<String, List<String>> found, Map<String, String> options, Kind usual) {
        return usual == Kind.NATIVE && List.of("native", "java", "runtime").stream().noneMatch(options::containsKey) && one(found, "kind").isEmpty() && whyNot(found) == null;
    }

    /** Why that machine cannot run it, or null if it can. */
    static String whyNot(Map<String, List<String>> found) {
        if (!Install.kind(one(found, "system"), one(found, "processor")).equals(FOR)) {
            return "the native program is only for Linux on an x86-64 processor (Intel or AMD), and this is " + one(found, "system") + " on " + one(found, "processor");
        }
        var has = one(found, "libc");
        if (!has.matches("[0-9]+\\.[0-9]+")) return "the native program needs the GNU C library, " + C_LIBRARY + " or later, and none was found there";
        if (number(has) < number(C_LIBRARY)) return "its C library is " + has + ", and the native program needs " + C_LIBRARY + " or later";
        return null;
    }

    private static int number(String version) {
        var v = version.split("\\.");
        return Integer.parseInt(v[0]) * 1000 + Integer.parseInt(v[1]);
    }

    /** Refuses a machine that cannot run it, before anything is done there. */
    static void needed(Map<String, List<String>> found, boolean said) {
        var why = whyNot(found);
        if (why != null) throw new IllegalArgumentException("not on " + one(found, "name") + ": " + why + ". The same command " + (said ? "without --native" : "with --java") + " installs hermod with Java");
    }

    /** Whether the hermod in that folder is the native one. */
    static boolean isIn(Path dist) { return Files.isRegularFile(dist.resolve("bin/hermod")) && !Files.isDirectory(dist.resolve("lib")); }

    /** What the file is called that has this version, here and where a release is published. */
    static String fileName() { return "hermod-" + Kind.VERSION + "-" + FOR + ".tar.gz"; }

    /** The file that says of which source a hermod was made, beside the program. The build writes it: the same for the jars and for the native program of one build. */
    static final String MADE_FROM = "made-from";
    static final String BRING_IT = "./scripts/build-native.sh builds it here, and ./scripts/fetch-native.sh takes the one that was published with this version";

    /** Why the native program that is on this computer, if there is one, cannot go along with this hermod; or null if it can. The hermod that is the native one gives itself. */
    static String notReady(Path dist, Path cache) {
        if (isIn(dist)) return null;
        var file = cache.resolve(fileName());
        if (!Files.isRegularFile(file)) return "the native program of hermod " + Kind.VERSION + " is not on this computer yet. One of these two brings it: " + BRING_IT;
        String its, mine;
        try { mine = Files.readString(dist.resolve(MADE_FROM)).strip(); } catch (IOException e) { mine = ""; }
        try { its = new String(Install.output(List.of("tar", "-xzOf", file.toString(), file.getFileName().toString().replace(".tar.gz", "") + "/" + MADE_FROM), new byte[0]), java.nio.charset.StandardCharsets.UTF_8).strip(); } catch (IOException e) { its = ""; }
        // Of one version there can be many builds, and an older one would go to the machine as if it were this one, with whatever was mended since still in it.
        return !mine.isEmpty() && its.equals(mine) ? null : "the native program on this computer was not made from the same source as this hermod, so it is an older or another one. Bring the one that goes with it: " + BRING_IT + ", which goes only with the source of the release as it is";
    }

    /** Where the program comes from that goes along: the file that was built or fetched here, or null where the hermod that installs gives itself. */
    static Path file(Path dist, Path cache) {
        var why = notReady(dist, cache);
        if (why != null) throw new IllegalArgumentException(why + ". Then this once more");
        return isIn(dist) ? null : cache.resolve(fileName());
    }

    /** What the native one, which has no jars, says when it is to give another machine the one on Java. */
    static void hasJars(Path dist, Map<String, List<String>> found) {
        if (isIn(dist)) throw new IllegalArgumentException("this hermod is the native program, and has none to give that runs on Java." + (whyNot(found) == null ? " With --native it puts itself there." : "")
            + " For one on Java, install with the hermod that was built from the repository: hermod-node/build/install/hermod-node/bin/hermod");
    }

    /** About how much it takes there, in MB. */
    static long megabytes(Path dist, Path file) throws IOException { return file == null ? Math.max(1, Math.round(Files.size(dist.resolve("bin/hermod")) / 1e6)) : Install.unpacked(file); }

    interface Sends { void send(Path file) throws IOException; }

    /** Hands over the file, or one that this hermod makes of itself for the purpose. */
    static void give(Path dist, Path file, Sends to) throws IOException {
        if (file != null) { to.send(file); return; }
        var own = Files.createTempFile("hermod-native", ".tar.gz"); // it is larger than this command's memory likes
        try {
            var command = new ArrayList<>(List.of("tar", "-czf", own.toString(), "--transform", "s|^|hermod/|", "-C", dist.toString(), "bin/hermod"));
            if (Files.isDirectory(dist.resolve("licenses"))) command.add("licenses");
            if (Files.exists(dist.resolve(MADE_FROM))) command.add(MADE_FROM);
            command.addAll(PARTS);
            Install.output(command, new byte[0]);
            to.send(own);
        } finally {
            Files.deleteIfExists(own);
        }
    }
}
