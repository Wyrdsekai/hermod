package org.wyrdsekai.hermod.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Hermod comes as one native program too, for a machine that can run it and for whoever asks for it. What is on such a
 * machine has nothing of a Java. That the program works is proved on whole machines, and not here: here it is a script.
 */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class TheNativeProgramGoesOnlyWhereItCanRunAndWhereItWasAskedForTest {

    @TempDir Path dir;

    private static final Path PARTS = Path.of("src/main/dist").toAbsolutePath();
    private static final Path SCRIPTS = Path.of("../scripts").toAbsolutePath().normalize();
    private static final String BOX = "system=Linux\nprocessor=x86_64\nname=box\nuser=sam\nservice=systemd\nroot=yes\naddresses=eth0:10.0.0.7/24\nfree=9000\njava=21\nlibc=2.39\n";
    private static final String HAS_JAVA = "hermod=yes\nkind=java\nruntime=yes\n";
    private static final String HAS_NATIVE = "hermod=yes\nkind=native\n";
    private static final String UNPACK = "tar -xzf - --strip-components 1 -C /tmp/came";

    private final List<String> ran = new ArrayList<>();
    private final Map<String, List<String>> sent = new TreeMap<>();
    private final List<String> said = new ArrayList<>();
    private byte[] typed;

    private Path cache() throws IOException { return Files.createDirectories(dir.resolve("cache")); }

    /** The file as one of the two scripts leaves it. */
    private Path brought() throws IOException { return brought("this source"); }

    private Path brought(String madeFrom) throws IOException {
        var folder = Files.createDirectories(dir.resolve("packed").resolve(NativeProgram.fileName().replace(".tar.gz", "")));
        Files.writeString(folder.resolve(NativeProgram.MADE_FROM), madeFrom + "\n");
        Files.write(Files.createDirectories(folder.resolve("bin")).resolve("hermod"), new byte[37_000_000]);
        var file = cache().resolve(NativeProgram.fileName());
        Install.output(List.of("tar", "-czf", file.toString(), "-C", folder.getParent().toString(), folder.getFileName().toString()), new byte[0]);
        return file;
    }

    private Path jars() throws IOException {
        var dist = Files.createDirectories(dir.resolve("dist"));
        for (var name : Install.PARTS) Files.writeString(dist.resolve(name), "");
        for (var name : List.of("bin", "lib")) Files.createDirectories(dist.resolve(name));
        Files.writeString(dist.resolve(NativeProgram.MADE_FROM), "this source\n");
        return dist;
    }

    private static Path executable(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return file;
    }

    /** A folder with the native one, made as the script makes it. */
    private Path natives() throws Exception {
        Assumptions.assumeTrue(Files.exists(SCRIPTS.resolve("build-native.sh")) && Files.isExecutable(Path.of("/bin/bash")));
        var to = dir.resolve("native");
        var built = Files.createDirectories(dir.resolve("built"));
        for (var p : Install.PARTS) Files.copy(PARTS.resolve(p), built.resolve(p), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(built.resolve(NativeProgram.MADE_FROM), "this source\n");
        assertThat(run(Map.of(), "/bin/bash", SCRIPTS.resolve("build-native.sh").toString(), "parts", built.toString(), to.toString())).isEqualTo("0 ");
        executable(to.resolve("bin/hermod"), "#!/bin/sh\necho the native one\n");
        return to;
    }

    private void install(Path dist, Kind usual, String found, String... options) throws IOException {
        var o = new HashMap<String, String>();
        for (int i = 0; i < options.length; i += 2) o.put(options[i], options[i + 1]);
        ran.clear();
        sent.clear();
        said.clear();
        new Install(new Install.Shell() {
            @Override public String run(String command, byte[] in) throws IOException {
                ran.add(command);
                if (command.equals("tar -xzf - -C /tmp/came")) typed = in;
                return command.equals("sh -s") ? found : command.equals("mktemp -d") ? "/tmp/came" : "";
            }
            @Override public String run(String command, Path in) throws IOException {
                ran.add(command);
                List<String> has;
                try { has = in.getFileName().toString().startsWith("hermod-native") ? new String(Install.output(List.of("tar", "-tzf", in.toString()), new byte[0])).lines().toList() : List.of(in.toString()); } catch (IOException e) { has = List.of(); }
                sent.put(command, has);
                return "";
            }
        }, (what, args) -> { throw new IOException("nobody to ask"); }, q -> "yes", said::add, Map.of(), cache(), usual).install(dist, o, "box", true);
    }

    private String what() { return sent.containsKey(UNPACK) ? "native" : ran.stream().anyMatch(c -> c.equals("tar -xzf - -C /tmp/came")) ? "java" : "nothing"; }

    // ── asked for ──

    @Test
    void asked_for_it_goes_in_the_place_of_the_jars_and_of_the_java() throws Exception {
        var file = brought();
        Files.writeString(cache().resolve("java-linux-amd64.tar.gz"), "a Java that was fetched as well");
        install(jars(), Kind.USUAL, BOX, "native", "yes");
        assertThat(sent).isEqualTo(Map.of(UNPACK, List.of(file.toString())));
        assertThat(ran).as("and no jars").containsExactly("sh -s", "mktemp -d", UNPACK, "sudo -n sh /tmp/came/install.sh /tmp/came  2>&1; r=$?; rm -rf /tmp/came; echo ended=$r", Install.HEARD.replace("@", "/tmp/came"));
        assertThat(said).contains("  as one native program, about 37 MB, which needs no Java. A Java that the machine has is not used and not changed").noneMatch(l -> l.contains("Java 21"));
    }

    @Test
    void the_programs_of_others_go_along_with_it_and_nothing_of_the_one_on_java() throws Exception {
        brought();
        Files.writeString(cache().resolve("restic-linux-amd64"), "restic");
        install(jars(), Kind.USUAL, BOX, "native", "yes");
        assertThat(sent).containsKey(UNPACK);
        var came = Files.write(dir.resolve("came.tar.gz"), typed);
        assertThat(new String(Install.output(List.of("tar", "-tzf", came.toString()), new byte[0])).strip()).isEqualTo("restic");
    }

    @Test
    void where_nothing_is_said_everything_is_as_before() throws Exception {
        brought();
        install(jars(), Kind.USUAL, BOX);
        assertThat(what()).isEqualTo("java");
        assertThat(said).anyMatch(l -> l.startsWith("  It will run on the Java 21 that box has"));
    }

    @Test
    void where_it_cannot_run_it_is_refused_before_anything_is_done_and_the_way_that_works_is_said() throws Exception {
        brought();
        var other = "the native program is only for Linux on an x86-64 processor (Intel or AMD), and this is ";
        var why = new TreeMap<>(Map.of(
            BOX.replace("x86_64", "aarch64"), other + "Linux on aarch64",
            BOX.replace("Linux", "Darwin"), other + "Darwin on x86_64",
            BOX.replace("system=Linux", "system=Windows"), other + "Windows on x86_64",
            BOX.replace("libc=2.39\n", ""), "the native program needs the GNU C library, 2.34 or later, and none was found there",
            BOX.replace("2.39", "2.31"), "its C library is 2.31, and the native program needs 2.34 or later",
            BOX.replace("2.39", "2.9"), "its C library is 2.9, and the native program needs 2.34 or later"));
        for (var each : why.entrySet()) {
            assertThatThrownBy(() -> install(jars(), Kind.USUAL, each.getKey(), "native", "yes")).hasMessage("not on box: " + each.getValue() + ". The same command without --native installs hermod with Java");
            assertThat(ran).as("nothing but looking").containsExactly("sh -s");
        }
        install(jars(), Kind.USUAL, BOX.replace("2.39", "2.34"), "native", "yes");
        assertThat(what()).as("the oldest one that will do").isEqualTo("native");
    }

    @Test
    void where_there_is_none_yet_the_two_commands_that_bring_it_are_named() throws Exception {
        assertThatThrownBy(() -> install(jars(), Kind.USUAL, BOX, "native", "yes")).hasMessageContaining("./scripts/build-native.sh builds it here").hasMessageContaining("./scripts/fetch-native.sh takes the one that was published");
        assertThat(ran).containsExactly("sh -s");
        Files.writeString(cache().resolve("hermod-0.0.1-linux-amd64.tar.gz"), "of another version");
        assertThatThrownBy(() -> install(jars(), Kind.USUAL, BOX, "native", "yes")).as("one of another version is none").hasMessageContaining("the native program of hermod " + Kind.VERSION + " is not on this computer yet");
        for (var script : List.of("build-native.sh", "fetch-native.sh")) {
            Assumptions.assumeTrue(Files.isDirectory(SCRIPTS));
            assertThat(SCRIPTS.resolve(script)).isExecutable();
        }
    }

    @Test
    void one_that_was_made_from_other_source_is_not_given_away_as_this_version() throws Exception {
        for (var other : List.of("the source of last week", "")) {
            brought(other);
            assertThatThrownBy(() -> install(jars(), Kind.USUAL, BOX, "native", "yes")).hasMessageContaining("was not made from the same source as this hermod").hasMessageContaining("./scripts/build-native.sh").hasMessageContaining("./scripts/fetch-native.sh");
            assertThatThrownBy(() -> install(jars(), Kind.USUAL, BOX + HAS_NATIVE)).as("nor where nothing was said").hasMessageContaining("was not made from the same source");
            assertThat(ran).containsExactly("sh -s");
        }
        var folder = Path.of(System.getProperty("hermod.dist", "/no/such"));
        Assumptions.assumeTrue(Files.isDirectory(folder));
        assertThat(folder.resolve(NativeProgram.MADE_FROM)).as("the build says of what it was made").content().matches("[0-9a-f]{64}\n");
        assertThat(new String(Install.output(List.of("tar", "-tzf", Files.write(dir.resolve("sent.tar.gz"), Install.packed(folder, null, null, null)).toString()), new byte[0]))).as("and an installed machine, which installs others, has it too").contains("\n" + NativeProgram.MADE_FROM + "\n");
    }

    // ── from one to the other ──

    @Test
    void a_machine_keeps_the_kind_that_it_has_until_the_other_is_asked_for() throws Exception {
        brought();
        install(jars(), Kind.USUAL, BOX + HAS_NATIVE);
        assertThat(what()).isEqualTo("native");
        install(jars(), Kind.NATIVE, BOX + HAS_JAVA);
        assertThat(what()).as("also when the native one has become the usual one").isEqualTo("java");
        install(jars(), Kind.USUAL, BOX + HAS_JAVA, "native", "yes");
        assertThat(what()).isEqualTo("native");
        assertThat(said).anyMatch(l -> l.endsWith(". The one that hermod has there of its own goes"));
        for (var word : List.of(List.of("java", "yes"), List.of("runtime", "none"))) {
            install(jars(), Kind.USUAL, BOX + HAS_NATIVE, word.get(0), word.get(1));
            assertThat(what()).as(word.toString()).isEqualTo("java");
            assertThat(said).anyMatch(l -> l.endsWith(". The native program that is there goes"));
        }
        assertThatThrownBy(() -> install(jars(), Kind.USUAL, BOX, "native", "yes", "java", "yes")).hasMessageContaining("--native is hermod without a Java");
        assertThatThrownBy(() -> install(jars(), Kind.USUAL, BOX, "native", "yes", "runtime", "none")).hasMessageContaining("--native is hermod without a Java");
    }

    /** An install that the power cut off leaves two, and they may be of two kinds: the machine has the one that worked. */
    @Test
    void where_an_install_was_cut_off_the_machine_has_the_kind_of_the_one_that_answered() throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        var opt = dir.resolve("opt");
        for (var both : List.of(List.of("java", "native"), List.of("native", "java"))) for (boolean answers : List.of(false, true)) {
            for (var gone : List.of("hermod", "hermod.old")) Install.output(List.of("rm", "-rf", opt.resolve(gone).toString()), new byte[0]);
            var older = both.get(0);
            var newer = both.get(1);
            for (var it : Map.of("hermod.old", older, "hermod", newer).entrySet()) {
                executable(opt.resolve(it.getKey()).resolve("bin/hermod"), "#!/bin/sh\nexit " + (answers ? 0 : 1) + "\n");
                if (it.getValue().equals("java")) Files.createDirectories(opt.resolve(it.getKey()).resolve("lib"));
            }
            var said = run(Map.of(), "/bin/sh", "-c", Install.LOOK.replace("/opt/", opt + "/"));
            assertThat(said.lines()).as(older + ", and then " + newer + (answers ? ", which answers" : ", which does not")).contains("kind=" + (answers ? newer : older), "hermod=yes");
        }
        Install.output(List.of("rm", "-rf", opt.resolve("hermod").toString()), new byte[0]);
        assertThat(run(Map.of(), "/bin/sh", "-c", Install.LOOK.replace("/opt/", opt + "/")).lines()).as("and where only the older one is left").contains("kind=native", "hermod=yes");
    }

    @Test
    void which_kind_is_the_usual_one_is_decided_in_one_place() throws Exception {
        brought();
        install(jars(), Kind.NATIVE, BOX);
        assertThat(what()).isEqualTo("native");
        for (var cannot : List.of(BOX.replace("x86_64", "aarch64"), BOX.replace("Linux", "Darwin"), BOX.replace("2.39", "2.31"), BOX.replace("libc=2.39\n", ""))) {
            install(jars(), Kind.NATIVE, cannot);
            assertThat(what()).as("and Java for the others, without a word more").isEqualTo("java");
        }
        for (var none : List.of("", "other source")) { // nothing was built or fetched, or it is an older one
            if (none.isEmpty()) Files.delete(cache().resolve(NativeProgram.fileName())); else brought(none);
            install(jars(), Kind.NATIVE, BOX);
            assertThat(what()).isEqualTo("java");
            assertThat(said).anyMatch(l -> l.startsWith("  It could run the native program, which needs no Java, and there is none here that goes with this hermod: ./scripts/build-native.sh"));
            assertThatThrownBy(() -> install(jars(), Kind.NATIVE, BOX, "native", "yes")).as("and only who asks for it is refused").hasMessageContaining("./scripts/fetch-native.sh");
            assertThatThrownBy(() -> install(jars(), Kind.NATIVE, BOX + HAS_NATIVE)).as("or who has it: that machine keeps its kind").hasMessageContaining("./scripts/fetch-native.sh");
        }
        install(jars(), Kind.USUAL, BOX);
        assertThat(said).as("nobody hears of it while Java is the usual one").noneMatch(l -> l.contains("native program"));
        var main = Path.of("src/main/java");
        Assumptions.assumeTrue(Files.isDirectory(main));
        try (var all = Files.walk(main)) {
            var lines = new ArrayList<String>();
            for (var f : all.filter(f -> f.toString().endsWith(".java")).toList()) Files.readAllLines(f).stream().filter(l -> l.matches(".*\\bUSUAL\\b.*")).forEach(l -> lines.add(f.getFileName() + ": " + l.strip()));
            assertThat(lines).hasSize(2).anyMatch(l -> l.matches("Kind\\.java: static final Kind USUAL = [A-Z]+;")).anyMatch(l -> l.startsWith("Install.java: ") && l.endsWith("cache, Kind.USUAL); }"));
        }
    }

    // ── what is on such a machine ──

    @Test
    void a_machine_that_has_it_puts_itself_on_another_and_says_that_it_has_no_jars_to_give() throws Exception {
        var its = natives();
        install(its, Kind.USUAL, BOX, "native", "yes");
        var parts = NativeProgram.PARTS.stream().map(p -> "hermod/" + p).toList();
        assertThat(sent.get(UNPACK)).contains("hermod/bin/hermod", "hermod/licenses/NOTICE", "hermod/" + NativeProgram.MADE_FROM).containsAll(parts).noneMatch(n -> n.contains("/lib"));
        assertThatThrownBy(() -> install(its, Kind.USUAL, BOX)).hasMessageContaining("this hermod is the native program, and has none to give that runs on Java. With --native it puts itself there");
        assertThat(ran).containsExactly("sh -s");
        for (var cannot : List.of(BOX.replace("Linux", "Darwin"), BOX.replace("x86_64", "aarch64"), BOX.replace("2.39", "2.31"))) {
            assertThatThrownBy(() -> install(its, Kind.USUAL, cannot)).as("what would not help is not named").hasMessageContaining("has none to give that runs on Java").satisfies(e -> assertThat(e.getMessage()).doesNotContain("--native"));
        }
    }

    @Test
    void it_comes_with_every_part_that_a_linux_machine_needs_and_none_of_them_names_a_java() throws Exception {
        var its = natives();
        try (var all = Files.list(its)) {
            var names = all.filter(Files::isRegularFile).map(f -> f.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
            assertThat(names).containsAll(NativeProgram.PARTS).hasSize(NativeProgram.PARTS.size() + 1).contains(NativeProgram.MADE_FROM, "install.sh", "uninstall.sh", "devices.sh", "hermod.service");
        }
        for (var part : NativeProgram.PARTS) {
            // The word that asks for the other kind is not a Java.
            assertThat(Files.readString(its.resolve(part)).replace("--java", "")).as(part).doesNotContainIgnoringCase("java").doesNotContain("keytool", ".jar", "/runtime/");
        }
        // What an installed machine keeps of it, so that it can install another one.
        var kept = Files.createDirectories(dir.resolve("kept"));
        assertThat(run(Map.of(), "/bin/sh", its.resolve("install.sh").toString(), "kept", its.toString(), kept.toString())).isEqualTo("0 ");
        try (var all = Files.list(kept)) { assertThat(all.map(f -> f.getFileName().toString())).containsAll(NativeProgram.PARTS).contains("bin", "licenses", NativeProgram.MADE_FROM).doesNotContain("lib", "runtime", "java-modules.txt"); }
        assertThat(NativeProgram.isIn(kept)).isTrue();
        assertThat(NativeProgram.isIn(jars())).isFalse();
    }

    @Test
    void the_machine_tries_it_before_it_touches_the_hermod_that_is_there() throws Exception {
        RootScriptRig.assumeItCanRun();
        var rig = new RootScriptRig(dir.resolve("machine"), "install.sh");
        rig.file("opt/hermod/bin/hermod", "the older one");
        rig.standIns("systemctl", "useradd", "setpriv");
        var its = natives();
        executable(its.resolve("bin/hermod"), "\u007fELF of another processor");
        var said = rig.root(its.toString());
        assertThat(said.code()).isEqualTo(1);
        assertThat(said.last()).isEqualTo("hermod: the native program does not run on this machine. The same command with --java in the place of --native installs the other kind");
        assertThat(rig.ran()).noneMatch(l -> l.startsWith("systemctl") || l.startsWith("useradd"));
        assertThat(rig.at("opt/hermod/bin/hermod")).hasContent("the older one");
        assertThat(rig.at("opt/hermod.new")).doesNotExist();
    }

    // ── what the build keeps ──

    @Test
    void a_program_that_needs_more_than_an_install_says_is_not_kept() throws Exception {
        Assumptions.assumeTrue(Files.exists(SCRIPTS.resolve("build-native.sh")) && Files.isExecutable(Path.of("/bin/bash")));
        var program = executable(dir.resolve("made/hermod"), "#!/bin/sh\necho 'hermod install --here'\n");
        var said = Files.writeString(dir.resolve("said"), " - Graal compiler: optimization level: s, target machine: compatibility\n");
        executable(dir.resolve("tools/readelf"), "#!/bin/sh\ncat \"" + dir + "/readelf$1\"\n");
        var needs = Files.writeString(dir.resolve("readelf-V"), "  0x0060:   Name: GLIBC_2.14  Flags: none\n  0x0070:   Name: GLIBC_2.34  Flags: none\n  0x0080:   Name: GLIBC_2.4\n");
        var libraries = Files.writeString(dir.resolve("readelf-d"), " 0x01 (NEEDED)   Shared library: [libc.so.6]\n");
        var env = Map.of("PATH", dir.resolve("tools") + ":/usr/bin:/bin");
        String[] look = {"/bin/bash", SCRIPTS.resolve("build-native.sh").toString(), "looked-at", program.toString(), said.toString()};
        assertThat(run(env, look)).isEqualTo("0 ");
        record Wrong(Path file, String has, String says) {}
        for (var w : List.of(
            new Wrong(needs, "Name: GLIBC_2.34\nName: GLIBC_2.38\n", "it needs version 2.38 of the C library, and an install says that " + NativeProgram.C_LIBRARY + " is enough"),
            new Wrong(needs, "nothing that this understands\n", "it needs version ? of the C library"),
            new Wrong(libraries, " (NEEDED) Shared library: [libc.so.6]\n (NEEDED) Shared library: [libz.so.1]\n", "it needs more of a machine than the C library: libc.so.6 libz.so.1"),
            new Wrong(said, " - target machine: x86-64-v3\n", "it is not for every x86-64 processor"),
            new Wrong(said, "nothing of it\n", "GraalVM did not say for which"),
            new Wrong(program, "#!/bin/sh\nexit 1\n", "it does not run"))) {
            var good = Files.readString(w.file());
            Files.writeString(w.file(), w.has());
            assertThat(run(env, look)).startsWith("1 the program that was made is not kept: ").contains(w.says());
            Files.writeString(w.file(), good);
        }
        assertThat(run(env, look)).as("and all of it as it was").isEqualTo("0 ");
    }

    @Test
    void the_license_of_everything_that_is_inside_goes_along() throws Exception {
        try (var all = Files.list(natives().resolve("licenses"))) {
            assertThat(all.map(f -> f.getFileName().toString())).contains("LICENSE", "NOTICE", "slf4j-api.txt", "slf4j-simple.txt", "qrcodegen.txt", "bip39-words.txt", "jnats.txt", "eddsa.txt", "jackson-core.txt", "jackson-databind.txt", "jackson-annotations.txt", "jackson-datatype-jsr310.txt");
        }
        for (var mit : List.of("slf4j-api.txt", "qrcodegen.txt", "bip39-words.txt")) assertThat(Files.readString(dir.resolve("native/licenses").resolve(mit)).replaceAll("\\s+", " ")).as(mit).contains("Permission is hereby granted, free of charge", "Copyright (c)");
    }

    // ── what is seen of it ──

    @Test
    void whoever_looks_at_a_machine_reads_which_kind_it_runs_and_not_where_it_lies() throws Exception {
        var json = new ObjectMapper();
        assertThat(Hermod.status(json.readTree("{\"house\": \"\", \"runs\": \"native\"}"))).endsWith("Hermod runs as a native program here.\n");
        assertThat(Hermod.status(json.readTree("{\"house\": \"home\", \"runs\": \"java\", \"person\": \"sam\", \"carrier\": \"north\"}"))).endsWith("Hermod runs on Java here.\n");
        assertThat(Hermod.status(json.readTree("{\"house\": \"home\", \"person\": \"sam\", \"carrier\": \"north\"}"))).as("a program that asks is not told").doesNotContain("Hermod runs");
        assertThat(Kind.here()).as("the tests run on Java").isEqualTo(Kind.JAVA);
        for (var k : Kind.values()) assertThat(k.word + k.how).doesNotContain("/");
    }

    // ── the one that is published ──

    @Test
    void the_published_one_is_kept_only_if_it_is_what_was_published() throws Exception {
        Assumptions.assumeTrue(Files.exists(SCRIPTS.resolve("fetch-native.sh")) && Files.isExecutable(Path.of("/usr/bin/curl")));
        var program = "the program".getBytes();
        var sum = new String[]{HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(program)) + "  " + NativeProgram.fileName() + "\n"};
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v" + Kind.VERSION + "/", x -> {
            var what = x.getRequestURI().getPath().endsWith("/" + NativeProgram.fileName()) ? program : x.getRequestURI().getPath().endsWith(NativeProgram.fileName() + ".sha256") && sum[0] != null ? sum[0].getBytes() : null;
            x.sendResponseHeaders(what == null ? 404 : 200, what == null ? -1 : what.length);
            if (what != null) x.getResponseBody().write(what);
            x.close();
        });
        server.start();
        try {
            var env = Map.of("HERMOD_RELEASES", "http://127.0.0.1:" + server.getAddress().getPort(), "XDG_CACHE_HOME", dir.resolve("theirs").toString());
            var file = dir.resolve("theirs/hermod").resolve(NativeProgram.fileName());
            var fetch = SCRIPTS.resolve("fetch-native.sh").toString();
            var good = sum[0];
            for (var bad : new String[]{good.replaceFirst("^.", good.charAt(0) == '0' ? "1" : "0"), "", null}) {
                sum[0] = bad;
                assertThat(run(env, "/bin/bash", fetch)).startsWith("1 ").contains(bad == null ? "A version that is not released yet has none" : "what came is not what was published");
                assertThat(file).doesNotExist();
            }
            sum[0] = good;
            assertThat(run(env, "/bin/bash", fetch)).isEqualTo("0 " + file);
            assertThat(file).hasBinaryContent(program);
            try (var left = Files.list(file.getParent())) { assertThat(left).as("and nothing else is left").containsExactly(file); }
        } finally {
            server.stop(0);
        }
    }

    private static String run(Map<String, String> env, String... command) throws Exception {
        var b = new ProcessBuilder(command).redirectErrorStream(true);
        b.environment().clear();
        b.environment().put("PATH", "/usr/bin:/bin");
        b.environment().putAll(env);
        var p = b.start();
        p.getOutputStream().close();
        var said = Ends.said(p, 45);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return p.exitValue() + " " + said.strip();
    }
}
